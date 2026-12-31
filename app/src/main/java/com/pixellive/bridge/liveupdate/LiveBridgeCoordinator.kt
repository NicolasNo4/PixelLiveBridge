package com.pixellive.bridge.liveupdate

import android.app.PendingIntent
import com.pixellive.bridge.data.BridgeStateStore
import com.pixellive.bridge.data.RuleRepository
import com.pixellive.bridge.data.model.ActiveLiveTask
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.ParsedLiveUpdate
import com.pixellive.bridge.data.model.RawNotificationInput
import com.pixellive.bridge.engine.EtaTimeParser
import com.pixellive.bridge.engine.RuleEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class BridgeProcessResult(
    val matched: Boolean,
    val posted: Boolean,
    val suppressedByDismiss: Boolean = false,
    val promotionPermissionMissing: Boolean = false,
    val parseSummary: String
)

class LiveBridgeCoordinator(
    private val ruleRepository: RuleRepository,
    private val ruleEngine: RuleEngine,
    private val stateStore: BridgeStateStore,
    private val renderer: LiveUpdateRenderer
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val autoCancelJobs = ConcurrentHashMap<String, Job>()
    private var navWatchdogJob: Job? = null

    @Volatile
    private var ongoingCheckProvider: ((String) -> Boolean)? = null

    @Volatile
    private var lastRichNavUpdate: Pair<Long, ParsedLiveUpdate>? = null

    @Volatile
    private var lastTrafficSegments: List<com.pixellive.bridge.data.model.TrafficSegment> = emptyList()

    fun setOngoingCheckProvider(provider: (String) -> Boolean) {
        ongoingCheckProvider = provider
    }

    fun handleIncomingNotification(
        input: RawNotificationInput,
        originalContentIntent: PendingIntent?,
        isSimulation: Boolean = false
    ): BridgeProcessResult {
        val rule = ruleRepository.getRuleForPackage(input.packageName)
            ?: return BridgeProcessResult(
                matched = false,
                posted = false,
                parseSummary = "未配置该包名规则"
            )

        if (!rule.enabled && !isSimulation) {
            return BridgeProcessResult(
                matched = false,
                posted = false,
                parseSummary = "规则已关闭，跳过转译"
            )
        }

        val effectiveRule = if (isSimulation) rule.copy(enabled = true) else rule
        val nowMillis = System.currentTimeMillis()

        // When a brand-new real Amap navigation notification arrives (no active real task yet),
        // reset any stale initial distance & traffic segments from a previous trip so the new trip starts clean.
        if (!isSimulation && effectiveRule.category == AppCategory.NAVIGATION) {
            val existingReal = stateStore.activeTasks.value.firstOrNull {
                it.packageName == effectiveRule.packageName && !it.isSimulation
            }
            if (existingReal == null) {
                ruleEngine.clearSessionState("${effectiveRule.packageName}:nav")
                lastRichNavUpdate = null
                lastTrafficSegments = emptyList()
            }
        }

        val rawParsed = ruleEngine.parse(
            input = input,
            rule = effectiveRule,
            nowMillis = nowMillis,
            isSimulation = isSimulation
        )

        if (rawParsed == null) {
            return BridgeProcessResult(
                matched = false,
                posted = false,
                parseSummary = "未命中阶段关键词/导航字段（忽略营销或无关通知）"
            )
        }

        if (originalContentIntent != null) {
            stateStore.putOriginalContentIntent(rawParsed.orderKey, originalContentIntent)
        }
        val cachedIntent = originalContentIntent ?: stateStore.getOriginalContentIntent(rawParsed.orderKey)

        // Prevent Amap's generic ongoing notification ("正在为您步行导航>>") from wiping out
        // rich turn/distance/ETA/traffic data just captured from Amap's foreground navigation screen.
        val parsed = if (!isSimulation && rawParsed.category == AppCategory.NAVIGATION) {
            val isRich = hasRichNavDetails(rawParsed)
            if (isRich) {
                val withTraffic = rawParsed.copy(trafficSegments = lastTrafficSegments)
                lastRichNavUpdate = nowMillis to withTraffic
                withTraffic
            } else {
                val cached = lastRichNavUpdate
                if (cached != null && (nowMillis - cached.first) <= RICH_NAV_TTL_MS && !cached.second.isTerminal) {
                    val mergedMode = if (rawParsed.navigationMode != com.pixellive.bridge.data.model.NavigationMode.UNKNOWN) {
                        rawParsed.navigationMode
                    } else {
                        cached.second.navigationMode
                    }
                    cached.second.copy(
                        navigationMode = mergedMode,
                        trafficSegments = lastTrafficSegments
                    )
                } else {
                    rawParsed.copy(trafficSegments = lastTrafficSegments)
                }
            }
        } else {
            rawParsed
        }

        // Anti-disturb check: do not re-pop an order swiped away by the user until its stage changes
        if (!isSimulation && stateStore.isSuppressedForStage(parsed.orderKey, parsed.stageSignature)) {
            return BridgeProcessResult(
                matched = true,
                posted = false,
                suppressedByDismiss = true,
                parseSummary = "已匹配 [${parsed.stageLabel} ${parsed.progress}%]，用户已划掉同阶段卡片，防打扰跳过"
            )
        }

        val result = publishParsedUpdate(parsed, cachedIntent, nowMillis)
        if (!isSimulation && result.posted) {
            if (parsed.category == AppCategory.NAVIGATION) {
                ensureNavWatchdogRunning(parsed.orderKey, parsed.packageName)
            } else if ((parsed.category == AppCategory.DELIVERY || parsed.category == AppCategory.RIDE_HAILING) &&
                !parsed.isTerminal && parsed.etaMillis != null
            ) {
                startOrderEtaProgressTicker(parsed, nowMillis)
            }
        }
        return result
    }

    private val orderTickerJobs = ConcurrentHashMap<String, Job>()

    /**
     * Keeps Delivery (Meituan/Ele.me) and Ride-Hailing (Didi) Live Updates smoothly advancing
     * in the background and on Lock Screen between cloud push notifications using the real ETA.
     */
    private fun startOrderEtaProgressTicker(initialParsed: ParsedLiveUpdate, startedAtMillis: Long) {
        orderTickerJobs.remove(initialParsed.orderKey)?.cancel()
        val etaMs = initialParsed.etaMillis ?: return
        if (etaMs <= startedAtMillis + 60_000L) return

        val ceilingProgress = when {
            initialParsed.category == AppCategory.DELIVERY && initialParsed.progress < 45 -> 44
            initialParsed.category == AppCategory.DELIVERY && initialParsed.progress < 75 -> 74
            initialParsed.category == AppCategory.DELIVERY -> 96
            initialParsed.category == AppCategory.RIDE_HAILING && initialParsed.progress < 45 -> 44
            initialParsed.category == AppCategory.RIDE_HAILING && initialParsed.progress < 70 -> 69
            else -> 96
        }

        orderTickerJobs[initialParsed.orderKey] = scope.launch {
            while (true) {
                delay(45_000L)
                val active = stateStore.activeTasks.value.firstOrNull { it.orderKey == initialParsed.orderKey }
                    ?: break
                if (active.progress >= 100) break
                val latest = stateStore.getLatestParsed(initialParsed.packageName)
                if (latest == null || latest.orderKey != initialParsed.orderKey || latest.isTerminal) break
                if (latest.stageId != initialParsed.stageId) break

                val now = System.currentTimeMillis()
                if (now >= etaMs) break

                val frac = ((now - startedAtMillis).toDouble() / (etaMs - startedAtMillis).toDouble())
                    .coerceIn(0.0, 0.95)
                val interpolated = (initialParsed.progress + (ceilingProgress - initialParsed.progress) * frac)
                    .toInt()
                    .coerceIn(initialParsed.progress, ceilingProgress)

                if (interpolated > latest.progress) {
                    val ticked = latest.copy(progress = interpolated)
                    publishParsedUpdate(
                        parsed = ticked,
                        originalContentIntent = stateStore.getOriginalContentIntent(ticked.orderKey),
                        nowMillis = now
                    )
                }
            }
            orderTickerJobs.remove(initialParsed.orderKey)
        }
    }

    /**
     * Phase 2 optional AccessibilityService hook: enriches the active delivery/ride Live Update
     * with precise ETA and distance read once when the user opens the order page.
     */
    fun enrichActiveOrderFromPage(packageName: String, pageText: String): Boolean {
        val rule = ruleRepository.getRuleForPackage(packageName) ?: return false
        if (!rule.enabled) return false
        val latest = stateStore.getLatestParsed(packageName) ?: return false
        if (latest.isTerminal) return false

        val nowMillis = System.currentTimeMillis()
        val eta = EtaTimeParser.extractEta(
            text = pageText,
            etaTimeRegexPattern = rule.etaTimeRegex,
            etaMinutesRegexPattern = rule.etaMinutesRegex,
            nowMillis = nowMillis
        )
        val distance = EtaTimeParser.extractDistance(pageText, rule.distanceRegex)
        val extractedPlate = if (rule.licensePlateRegex.isNotBlank()) {
            runCatching { Regex(rule.licensePlateRegex).find(pageText)?.value?.trim() }.getOrNull()
        } else null
        val extractedVehicle = ruleEngine.extractVehicleInfo(pageText)

        if (eta == null && distance == null && extractedPlate == null && extractedVehicle == null) {
            return false
        }

        val finalPlate = extractedPlate ?: latest.licensePlate
        val finalVehicle = extractedVehicle ?: latest.vehicleInfo
        val formattedPlate = finalPlate?.let { p ->
            val clean = p.replace("·", "").replace(" ", "")
            if (clean.length >= 7) "${clean.substring(0, 2)}·${clean.substring(2)}" else clean
        }

        val updatedTitle = if (rule.category == AppCategory.RIDE_HAILING && !formattedPlate.isNullOrBlank()) {
            "$formattedPlate · ${latest.stageLabel}"
        } else {
            latest.title
        }

        val mergedContent = buildList {
            if (distance != null) add("距您${distance.displayText}")
            if (eta != null) add(eta.displayLabel)
            if (isEmpty() && latest.contentText.isNotBlank()) add(latest.contentText)
        }.distinct().joinToString(" · ")

        val enriched = latest.copy(
            title = updatedTitle,
            subText = if (rule.category == AppCategory.RIDE_HAILING) null else latest.subText,
            etaMillis = eta?.epochMillis ?: latest.etaMillis,
            etaDisplay = eta?.displayLabel ?: latest.etaDisplay,
            distanceText = distance?.displayText ?: latest.distanceText,
            licensePlate = finalPlate,
            vehicleInfo = finalVehicle,
            contentText = mergedContent
        )

        val result = publishParsedUpdate(
            parsed = enriched,
            originalContentIntent = stateStore.getOriginalContentIntent(enriched.orderKey),
            nowMillis = nowMillis
        )
        return result.posted
    }

    /**
     * Phase 2 optional AccessibilityService hook for Amap:
     * Feeds foreground navigation UI texts (turn arrow, maneuver distance, road name, remaining
     * distance, ETA) through RuleEngine ONLY while a real Amap navigation session is active.
     */
    fun updateNavigationFromAmapScreen(
        screenText: String,
        maneuverOverride: com.pixellive.bridge.data.model.NavigationManeuver? = null,
        trafficSegmentsOverride: List<com.pixellive.bridge.data.model.TrafficSegment>? = null
    ): Boolean {
        val rule = ruleRepository.getRuleForPackage(com.pixellive.bridge.data.TargetPackages.AMAP)
            ?: return false
        if (!rule.enabled) return false

        // Guard: never resurrect a Live Update after the user already closed Amap navigation!
        val hasActiveRealNav = stateStore.activeTasks.value.any {
            it.packageName == rule.packageName && !it.isSimulation
        }
        if (!hasActiveRealNav) return false

        val ongoingCheck = ongoingCheckProvider
        if (ongoingCheck != null && !ongoingCheck(rule.packageName)) {
            handleOriginalNotificationRemoved(rule.packageName)
            return false
        }

        if (!trafficSegmentsOverride.isNullOrEmpty()) {
            lastTrafficSegments = trafficSegmentsOverride
        }

        val enrichedText = if (maneuverOverride != null &&
            maneuverOverride != com.pixellive.bridge.data.model.NavigationManeuver.UNKNOWN
        ) {
            "$screenText ${maneuverOverride.label}"
        } else {
            screenText
        }

        val nowMillis = System.currentTimeMillis()
        val syntheticInput = RawNotificationInput(
            packageName = rule.packageName,
            notificationKey = "${rule.packageName}:a11y",
            notificationId = 0,
            tag = "a11y",
            title = "",
            text = "",
            subText = "",
            bigText = "",
            infoText = "",
            remoteViewTexts = listOf(enrichedText),
            channelId = "a11y_nav",
            category = "navigation",
            isOngoing = true,
            postTimeMillis = nowMillis
        )
        val rawParsed = ruleEngine.parse(syntheticInput, rule, nowMillis) ?: return false
        if (!hasRichNavDetails(rawParsed)) return false

        val parsed = rawParsed.copy(trafficSegments = lastTrafficSegments)
        lastRichNavUpdate = nowMillis to parsed
        val result = publishParsedUpdate(
            parsed = parsed,
            originalContentIntent = stateStore.getOriginalContentIntent(parsed.orderKey),
            nowMillis = nowMillis
        )
        return result.posted
    }

    /**
     * Publishes a scheduled 12306 train or Ctrip/airline flight Live Update (T-5h detailed blue card,
     * escalating to prominent amber/crimson gate & countdown card in the last 1 hour).
     */
    fun publishScheduledTripUpdate(
        parsed: ParsedLiveUpdate,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!parsed.isSimulation && stateStore.isSuppressedForStage(parsed.orderKey, parsed.stageSignature)) {
            return false
        }
        val result = publishParsedUpdate(
            parsed = parsed,
            originalContentIntent = null,
            nowMillis = nowMillis
        )
        return result.posted
    }

    /**
     * Lightweight watchdog active ONLY while a real navigation Live Update is on screen.
     * Checks every 2.5s whether Amap still has an active ongoing notification; if Amap closed
     * navigation (or was force-stopped), immediately clears the Live Update & status bar pill.
     */
    private fun ensureNavWatchdogRunning(orderKey: String, packageName: String) {
        if (navWatchdogJob?.isActive == true) return
        navWatchdogJob = scope.launch {
            var lastLockTickMillis = 0L
            while (true) {
                delay(2_500L)
                val stillActiveInStore = stateStore.activeTasks.value.any { it.orderKey == orderKey }
                if (!stillActiveInStore) break

                val check = ongoingCheckProvider
                if (check != null && !check(packageName)) {
                    manualCancelTask(orderKey, packageName)
                    break
                }

                // When locked or in background without floating window, smoothly keep ETA countdown
                // & route progress bar alive every 30s based on the real captured ETA timestamp.
                val now = System.currentTimeMillis()
                val cached = lastRichNavUpdate
                if (cached != null && !cached.second.isTerminal &&
                    (now - cached.first) >= 25_000L &&
                    (now - lastLockTickMillis) >= 30_000L
                ) {
                    val etaMs = cached.second.etaMillis
                    if (etaMs != null && etaMs > now) {
                        val remMin = ((etaMs - now) / 60_000L).coerceAtLeast(1L)
                        val durLabel = if (remMin >= 60) {
                            "${remMin / 60}时${remMin % 60}分"
                        } else {
                            "${remMin}分"
                        }
                        val totalSpan = (etaMs - cached.first).coerceAtLeast(60_000L)
                        val elapsedFrac = ((now - cached.first).toDouble() / totalSpan.toDouble()).coerceIn(0.0, 0.95)
                        val baseProg = cached.second.progress.coerceIn(0, 95)
                        val smoothProg = (baseProg + (98 - baseProg) * elapsedFrac).toInt().coerceIn(baseProg, 98)
                        val etaClock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(etaMs))
                        val ticked = cached.second.copy(
                            progress = smoothProg,
                            contentText = buildList {
                                if (!cached.second.distanceText.isNullOrBlank()) add(cached.second.distanceText)
                                add(durLabel)
                                add("${etaClock}到")
                            }.joinToString(" · ")
                        )
                        publishParsedUpdate(
                            parsed = ticked,
                            originalContentIntent = stateStore.getOriginalContentIntent(orderKey),
                            nowMillis = now
                        )
                        lastLockTickMillis = now
                    }
                }
            }
            navWatchdogJob = null
        }
    }

    private fun hasRichNavDetails(parsed: ParsedLiveUpdate): Boolean {
        return parsed.maneuver != com.pixellive.bridge.data.model.NavigationManeuver.UNKNOWN ||
            !parsed.maneuverDistanceText.isNullOrBlank() ||
            !parsed.distanceText.isNullOrBlank() ||
            parsed.etaMillis != null
    }

    private fun publishParsedUpdate(
        parsed: ParsedLiveUpdate,
        originalContentIntent: PendingIntent?,
        nowMillis: Long
    ): BridgeProcessResult {
        val postResult = renderer.postLiveUpdate(
            parsed = parsed,
            originalContentIntent = originalContentIntent,
            nowMillis = nowMillis
        )

        if (!postResult.promotedPermissionGranted) {
            stateStore.setPromotionPermissionWarning(true)
            return BridgeProcessResult(
                matched = true,
                posted = false,
                promotionPermissionMissing = true,
                parseSummary = "已匹配 [${parsed.stageLabel} ${parsed.progress}%]，但未授予实时更新权限（canPostPromotedNotifications=false）"
            )
        }

        stateStore.setPromotionPermissionWarning(false)

        if (!parsed.isSimulation) {
            stateStore.putLatestParsed(parsed.packageName, parsed)
        }

        val autoCancelAt = if (parsed.autoCancelDelaySeconds > 0) {
            scheduleAutoCancel(parsed.orderKey, parsed.packageName, parsed.autoCancelDelaySeconds)
            nowMillis + parsed.autoCancelDelaySeconds * 1000L
        } else {
            cancelScheduledAutoCancel(parsed.orderKey)
            null
        }

        val activeTask = ActiveLiveTask(
            orderKey = parsed.orderKey,
            notificationId = postResult.notificationId,
            packageName = parsed.packageName,
            appDisplayName = parsed.appDisplayName,
            category = parsed.category,
            brandColorHex = parsed.brandColorHex,
            stageId = parsed.stageId,
            stageLabel = parsed.stageLabel,
            progress = parsed.progress,
            title = parsed.title,
            contentText = parsed.contentText,
            etaMillis = parsed.etaMillis,
            etaDisplay = parsed.etaDisplay,
            distanceText = parsed.distanceText,
            licensePlate = parsed.licensePlate,
            vehicleInfo = parsed.vehicleInfo,
            merchantName = parsed.merchantName,
            turnInstruction = parsed.turnInstruction,
            maneuver = parsed.maneuver,
            navigationMode = parsed.navigationMode,
            maneuverDistanceText = parsed.maneuverDistanceText,
            roadName = parsed.roadName,
            promotedEligible = postResult.hasPromotableCharacteristics,
            promotedPermissionGranted = postResult.promotedPermissionGranted,
            isSimulation = parsed.isSimulation,
            autoCancelAtMillis = autoCancelAt,
            updatedAtMillis = nowMillis
        )
        stateStore.upsertActiveTask(activeTask)

        val summary = buildString {
            append("已推送实况 [${parsed.stageLabel} ${parsed.progress}%]")
            if (!parsed.licensePlate.isNullOrBlank()) append(" 车牌:${parsed.licensePlate}")
            if (!parsed.etaDisplay.isNullOrBlank()) append(" ${parsed.etaDisplay}")
            if (!parsed.distanceText.isNullOrBlank()) append(" 距离:${parsed.distanceText}")
            if (parsed.autoCancelDelaySeconds > 0) append(" (${parsed.autoCancelDelaySeconds}s后自动清除)")
        }

        return BridgeProcessResult(
            matched = true,
            posted = true,
            parseSummary = summary
        )
    }

    fun handleUserDismissed(orderKey: String, stageSignature: String) {
        stateStore.markDismissed(orderKey, stageSignature)
        cancelScheduledAutoCancel(orderKey)
        orderTickerJobs.remove(orderKey)?.cancel()
        stateStore.removeActiveTask(orderKey)
    }

    fun manualCancelTask(orderKey: String, packageName: String) {
        cancelScheduledAutoCancel(orderKey)
        orderTickerJobs.remove(orderKey)?.cancel()
        renderer.cancelLiveUpdate(orderKey)
        stateStore.removeActiveTask(orderKey)
        stateStore.clearDismissal(orderKey)
        ruleEngine.clearSessionState(orderKey)
        if (packageName == com.pixellive.bridge.data.TargetPackages.AMAP && !orderKey.startsWith("sim:")) {
            lastRichNavUpdate = null
            lastTrafficSegments = emptyList()
        }
        if (!orderKey.startsWith("sim:")) {
            stateStore.clearLatestParsed(packageName)
        }
    }

    fun handleOriginalNotificationRemoved(packageName: String) {
        val rule = ruleRepository.getRuleForPackage(packageName) ?: return
        // When Amap ends navigation and removes its ongoing notification, dismiss the bridged navigation card.
        if (rule.category == AppCategory.NAVIGATION) {
            lastRichNavUpdate = null
            lastTrafficSegments = emptyList()
            val navOrderKey = "${rule.packageName}:nav"
            if (!autoCancelJobs.containsKey(navOrderKey)) {
                manualCancelTask(navOrderKey, packageName)
            }
        }
    }

    private fun scheduleAutoCancel(orderKey: String, packageName: String, delaySeconds: Int) {
        cancelScheduledAutoCancel(orderKey)
        autoCancelJobs[orderKey] = scope.launch {
            delay(delaySeconds * 1000L)
            renderer.cancelLiveUpdate(orderKey)
            stateStore.removeActiveTask(orderKey)
            stateStore.clearDismissal(orderKey)
            ruleEngine.clearSessionState(orderKey)
            if (packageName == com.pixellive.bridge.data.TargetPackages.AMAP && !orderKey.startsWith("sim:")) {
                lastRichNavUpdate = null
                lastTrafficSegments = emptyList()
            }
            if (!orderKey.startsWith("sim:")) {
                stateStore.clearLatestParsed(packageName)
            }
            autoCancelJobs.remove(orderKey)
        }
    }

    private fun cancelScheduledAutoCancel(orderKey: String) {
        autoCancelJobs.remove(orderKey)?.cancel()
    }

    companion object {
        private const val RICH_NAV_TTL_MS = 10 * 60_000L
    }
}
