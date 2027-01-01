package com.pixellive.bridge.liveupdate

import android.app.PendingIntent
import com.pixellive.bridge.data.BridgeStateStore
import com.pixellive.bridge.data.RuleRepository
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.ActiveLiveTask
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.ParsedLiveUpdate
import com.pixellive.bridge.data.model.RawNotificationInput
import com.pixellive.bridge.data.model.TrafficSegment
import com.pixellive.bridge.engine.EtaTimeParser
import com.pixellive.bridge.engine.OrderStateReducer
import com.pixellive.bridge.engine.RuleEngine
import com.pixellive.bridge.navigation.AmapAutoBroadcastParser
import com.pixellive.bridge.navigation.AmapAutoEvent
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
    private val orderVirtualStartByKey = ConcurrentHashMap<String, Long>()
    private var navWatchdogJob: Job? = null
    private var orderTtlPrunerJob: Job? = null
    private var orderTimeProgressJob: Job? = null

    @Volatile
    private var ongoingCheckProvider: ((String) -> Boolean)? = null

    @Volatile
    private var lastRichNavUpdate: Pair<Long, ParsedLiveUpdate>? = null

    @Volatile
    private var lastTrafficSegments: List<TrafficSegment> = emptyList()

    // Dedicated state for Amap Auto (高德地图车机版) official broadcast channel
    @Volatile
    private var amapAutoInitialRouteMeters: Int = 0

    @Volatile
    private var amapAutoLaneState: Pair<Long, String>? = null

    @Volatile
    private var amapAutoTrafficSegments: List<TrafficSegment> = emptyList()

    @Volatile
    private var lastAmapAutoLogMillis: Long = 0L

    @Volatile
    private var lastAmapAutoSummary: String = ""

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

        // Merge with previous state:
        // - For Amap phone navigation: keep rich accessibility data from being wiped by generic "正在导航>>"
        // - For Meituan / Ele.me / Didi: apply OrderStateReducer (Sticky Merge + Monotonic guard + Driver Reassign reset)
        //   AND drive the progress bar proportionally from actual elapsed time toward ETA so it never jumps to 90% with 19 min left!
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
        } else if (!isSimulation && (rawParsed.category == AppCategory.DELIVERY || rawParsed.category == AppCategory.RIDE_HAILING)) {
            val prev = stateStore.getLatestParsed(rawParsed.packageName)
            val reduced = OrderStateReducer.reduce(
                previous = prev,
                incoming = rawParsed,
                rawText = input.combinedText
            )
            if (reduced.isTerminal) {
                orderVirtualStartByKey.remove(reduced.orderKey)
                reduced
            } else if (reduced.etaMillis != null && reduced.etaMillis > nowMillis) {
                // Anchor virtual start time once per active order (reset if new order or Didi reassigned)
                val isFreshOrder = prev == null || prev.isTerminal ||
                    (reduced.category == AppCategory.RIDE_HAILING &&
                        prev.licensePlate != null && reduced.licensePlate != null &&
                        prev.licensePlate != reduced.licensePlate)
                val virtualStart = if (isFreshOrder || !orderVirtualStartByKey.containsKey(reduced.orderKey)) {
                    OrderStateReducer.computeVirtualStartMillis(
                        stageProgress = rawParsed.progress,
                        etaMillis = reduced.etaMillis,
                        nowMillis = nowMillis
                    ).also { orderVirtualStartByKey[reduced.orderKey] = it }
                } else {
                    orderVirtualStartByKey[reduced.orderKey]!!
                }
                val timeProgress = OrderStateReducer.computeTimeBasedProgress(
                    virtualStartMillis = virtualStart,
                    etaMillis = reduced.etaMillis,
                    nowMillis = nowMillis,
                    stageId = reduced.stageId
                )
                reduced.copy(progress = timeProgress)
            } else {
                reduced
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
            } else if ((parsed.category == AppCategory.DELIVERY || parsed.category == AppCategory.RIDE_HAILING) && !parsed.isTerminal) {
                ensureOrderTtlPrunerRunning()
                if (parsed.etaMillis != null) {
                    ensureOrderTimeProgressTickerRunning()
                }
            }
        }
        return result
    }

    /**
     * Phase 2 AccessibilityService hook: bootstraps a brand-new Live Update OR updates an existing
     * Didi / Meituan / Meituan Takeout / Ele.me Live Update directly from the active order screen.
     * Solves the critical Pixel issue where Didi & Meituan suppress push notifications while in-app
     * or fail to deliver background pushes without domestic OEM push frameworks (MiPush/HMS).
     */
    fun bootstrapOrUpdateOrderFromPage(packageName: String, pageText: String): Boolean {
        val rule = ruleRepository.getRuleForPackage(packageName) ?: return false
        if (!rule.enabled) return false

        val nowMillis = System.currentTimeMillis()
        val syntheticInput = RawNotificationInput(
            packageName = packageName,
            notificationKey = "$packageName:a11y_order",
            notificationId = 0,
            tag = "a11y_order",
            title = "",
            text = "",
            subText = "",
            bigText = "",
            infoText = "",
            remoteViewTexts = listOf(pageText),
            channelId = "a11y_order",
            category = "progress",
            isOngoing = true,
            postTimeMillis = nowMillis
        )
        val result = handleIncomingNotification(
            input = syntheticInput,
            originalContentIntent = stateStore.getOriginalContentIntent("${rule.packageName}:${if (rule.category == AppCategory.RIDE_HAILING) "ride" else "active"}"),
            isSimulation = false
        )
        if (result.posted) return true
        return enrichActiveOrderFromPage(packageName, pageText)
    }

    /**
     * Enriches an already-active delivery/ride Live Update with precise ETA, distance, plate,
     * and vehicle info read from the order page when no explicit stage keyword matched.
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

        val finalPlate = extractedPlate?.replace(Regex("[·•\\-\\s]"), "")?.uppercase() ?: latest.licensePlate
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
     * Handles real-time official broadcasts from Amap Auto (高德地图车机版, com.autonavi.amapauto).
     * Works seamlessly in background and on Lock Screen with zero Root and exact turn/lane/TMC data.
     */
    fun handleAmapAutoGuideUpdate(
        guide: AmapAutoEvent.GuideUpdate,
        isSimulation: Boolean = false
    ): BridgeProcessResult {
        val amapRule = ruleRepository.getRuleForPackage(TargetPackages.AMAP)
        if (!isSimulation && amapRule != null && !amapRule.enabled) {
            return BridgeProcessResult(
                matched = false,
                posted = false,
                parseSummary = "高德规则已关闭，跳过车机版广播"
            )
        }

        val now = System.currentTimeMillis()
        if (guide.routeAllDisMeters > amapAutoInitialRouteMeters) {
            amapAutoInitialRouteMeters = guide.routeAllDisMeters
        } else if (amapAutoInitialRouteMeters == 0 && guide.routeRemainDisMeters > 0) {
            amapAutoInitialRouteMeters = guide.routeRemainDisMeters
        }

        if (!guide.inlineLaneDisplay.isNullOrBlank()) {
            amapAutoLaneState = now to guide.inlineLaneDisplay
        }
        val activeLane = amapAutoLaneState?.let { (ts, lane) ->
            if (now - ts <= AMAP_AUTO_LANE_TTL_MS) lane else null
        }

        val brandColor = amapRule?.brandColorHex ?: "#1E88E5"
        val baseParsed = AmapAutoBroadcastParser.buildLiveUpdate(
            guide = guide,
            initialRouteMeters = amapAutoInitialRouteMeters,
            brandColorHex = brandColor,
            laneDisplay = activeLane,
            trafficSegments = amapAutoTrafficSegments,
            nowMillis = now
        )
        val parsed = if (isSimulation) {
            baseParsed.copy(orderKey = "sim:${baseParsed.orderKey}", isSimulation = true)
        } else {
            baseParsed
        }

        val result = publishParsedUpdate(parsed, originalContentIntent = null, nowMillis = now)

        val summaryLine = "${parsed.title} · ${parsed.subText.orEmpty()} · ${parsed.contentText}"
        if (!isSimulation && (summaryLine != lastAmapAutoSummary) && (now - lastAmapAutoLogMillis >= 6_000L)) {
            lastAmapAutoLogMillis = now
            lastAmapAutoSummary = summaryLine
            stateStore.recordLog(
                timestampMillis = now,
                packageName = TargetPackages.AMAP_AUTO,
                appDisplayName = "高德车机版 (官方广播)",
                title = parsed.title,
                text = parsed.contentText,
                subText = parsed.subText.orEmpty(),
                bigText = "maneuver=${guide.maneuver.name} segDis=${guide.segRemainDisMeters}m routeDis=${guide.routeRemainDisMeters}m/${guide.routeAllDisMeters}m remainSec=${guide.routeRemainTimeSec}s lane=${activeLane.orEmpty()}",
                channelId = "amap_auto_broadcast",
                isOngoing = true,
                extras = mapOf(
                    "KEY_TYPE" to "10001",
                    "SEG_REMAIN_DIS" to guide.segRemainDisMeters.toString(),
                    "ROUTE_REMAIN_DIS" to guide.routeRemainDisMeters.toString(),
                    "ROUTE_REMAIN_TIME" to guide.routeRemainTimeSec.toString(),
                    "NEXT_ROAD_NAME" to guide.nextRoadName.orEmpty(),
                    "LANE" to activeLane.orEmpty()
                ),
                parseSummary = result.parseSummary,
                matched = result.matched
            )
        }
        return result
    }

    fun handleAmapAutoLaneUpdate(laneDisplay: String?) {
        amapAutoLaneState = if (laneDisplay.isNullOrBlank()) {
            null
        } else {
            System.currentTimeMillis() to laneDisplay
        }
    }

    fun handleAmapAutoTrafficUpdate(segments: List<TrafficSegment>) {
        if (segments.isNotEmpty()) {
            amapAutoTrafficSegments = segments
        }
    }

    fun handleAmapAutoNavStarted() {
        amapAutoInitialRouteMeters = 0
        amapAutoLaneState = null
        amapAutoTrafficSegments = emptyList()
    }

    fun handleAmapAutoNavArrived() {
        val now = System.currentTimeMillis()
        val amapRule = ruleRepository.getRuleForPackage(TargetPackages.AMAP)
        val arrived = AmapAutoBroadcastParser.buildLiveUpdate(
            guide = AmapAutoEvent.GuideUpdate(
                maneuver = com.pixellive.bridge.data.model.NavigationManeuver.ARRIVE,
                segRemainDisMeters = 0,
                routeRemainDisMeters = 0,
                routeAllDisMeters = amapAutoInitialRouteMeters,
                routeRemainTimeSec = 0,
                nextRoadName = null,
                curRoadName = null,
                trafficLightNum = 0,
                isSimulationNav = false
            ),
            initialRouteMeters = amapAutoInitialRouteMeters,
            brandColorHex = amapRule?.brandColorHex ?: "#1E88E5",
            nowMillis = now
        )
        publishParsedUpdate(arrived, originalContentIntent = null, nowMillis = now)
        amapAutoInitialRouteMeters = 0
        amapAutoLaneState = null
        amapAutoTrafficSegments = emptyList()
    }

    fun handleAmapAutoNavStopped() {
        amapAutoInitialRouteMeters = 0
        amapAutoLaneState = null
        amapAutoTrafficSegments = emptyList()
        manualCancelTask("${TargetPackages.AMAP_AUTO}:nav", TargetPackages.AMAP_AUTO)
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
     * Lost-push fail-safe TTL pruner for Meituan / Ele.me / Didi:
     * Runs every 60s ONLY while there is an active non-terminal real delivery/ride order.
     * Clears zombie Live Updates if ETA + 30 min (or last update + 45 min) has elapsed without push.
     */
    private fun ensureOrderTtlPrunerRunning() {
        if (orderTtlPrunerJob?.isActive == true) return
        orderTtlPrunerJob = scope.launch {
            while (true) {
                delay(60_000L)
                val activeOrders = stateStore.activeTasks.value.filter {
                    !it.isSimulation &&
                        (it.category == AppCategory.DELIVERY || it.category == AppCategory.RIDE_HAILING) &&
                        it.progress < 100
                }
                if (activeOrders.isEmpty()) break

                val now = System.currentTimeMillis()
                activeOrders.forEach { task ->
                    if (OrderStateReducer.isOrderExpired(task, now)) {
                        manualCancelTask(task.orderKey, task.packageName)
                    }
                }
            }
            orderTtlPrunerJob = null
        }
    }

    /**
     * Smoothly updates Delivery (Meituan / Ele.me) and Ride-Hailing (Didi) progress bar every 30s
     * to track actual elapsed time toward the real ETA (capped at 95% until terminal arrival).
     * Strictly NEVER runs for Amap navigation.
     */
    private fun ensureOrderTimeProgressTickerRunning() {
        if (orderTimeProgressJob?.isActive == true) return
        orderTimeProgressJob = scope.launch {
            while (true) {
                delay(30_000L)
                val activeOrders = stateStore.activeTasks.value.filter {
                    !it.isSimulation &&
                        (it.category == AppCategory.DELIVERY || it.category == AppCategory.RIDE_HAILING) &&
                        it.progress < 100 &&
                        it.etaMillis != null
                }
                if (activeOrders.isEmpty()) break

                val now = System.currentTimeMillis()
                activeOrders.forEach { task ->
                    val etaMs = task.etaMillis ?: return@forEach
                    val latest = stateStore.getLatestParsed(task.packageName) ?: return@forEach
                    if (latest.orderKey != task.orderKey || latest.isTerminal) return@forEach

                    val virtualStart = orderVirtualStartByKey[task.orderKey]
                        ?: OrderStateReducer.computeVirtualStartMillis(
                            stageProgress = latest.progress,
                            etaMillis = etaMs,
                            nowMillis = now
                        ).also { orderVirtualStartByKey[task.orderKey] = it }

                    val nextProg = OrderStateReducer.computeTimeBasedProgress(
                        virtualStartMillis = virtualStart,
                        etaMillis = etaMs,
                        nowMillis = now,
                        stageId = latest.stageId
                    )
                    if (nextProg != latest.progress) {
                        val updated = latest.copy(progress = nextProg)
                        publishParsedUpdate(
                            parsed = updated,
                            originalContentIntent = stateStore.getOriginalContentIntent(updated.orderKey),
                            nowMillis = now
                        )
                    }
                }
            }
            orderTimeProgressJob = null
        }
    }

    /**
     * Lightweight watchdog active ONLY while a real navigation Live Update is on screen.
     * Checks every 2.5s whether Amap still has an active ongoing notification; if Amap closed
     * navigation (or was force-stopped), immediately clears the Live Update & status bar pill.
     */
    private fun ensureNavWatchdogRunning(orderKey: String, packageName: String) {
        if (navWatchdogJob?.isActive == true) return
        navWatchdogJob = scope.launch {
            while (true) {
                delay(2_500L)
                val stillActiveInStore = stateStore.activeTasks.value.any { it.orderKey == orderKey }
                if (!stillActiveInStore) break

                val check = ongoingCheckProvider
                if (check != null && !check(packageName)) {
                    manualCancelTask(orderKey, packageName)
                    break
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
        stateStore.removeActiveTask(orderKey)
    }

    fun manualCancelTask(orderKey: String, packageName: String) {
        cancelScheduledAutoCancel(orderKey)
        orderVirtualStartByKey.remove(orderKey)
        renderer.cancelLiveUpdate(orderKey)
        stateStore.removeActiveTask(orderKey)
        stateStore.clearDismissal(orderKey)
        ruleEngine.clearSessionState(orderKey)
        if (packageName == TargetPackages.AMAP && !orderKey.startsWith("sim:")) {
            lastRichNavUpdate = null
            lastTrafficSegments = emptyList()
        }
        if (packageName == TargetPackages.AMAP_AUTO && !orderKey.startsWith("sim:")) {
            amapAutoInitialRouteMeters = 0
            amapAutoLaneState = null
            amapAutoTrafficSegments = emptyList()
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
            orderVirtualStartByKey.remove(orderKey)
            renderer.cancelLiveUpdate(orderKey)
            stateStore.removeActiveTask(orderKey)
            stateStore.clearDismissal(orderKey)
            ruleEngine.clearSessionState(orderKey)
            if (packageName == TargetPackages.AMAP && !orderKey.startsWith("sim:")) {
                lastRichNavUpdate = null
                lastTrafficSegments = emptyList()
            }
            if (packageName == TargetPackages.AMAP_AUTO && !orderKey.startsWith("sim:")) {
                amapAutoInitialRouteMeters = 0
                amapAutoLaneState = null
                amapAutoTrafficSegments = emptyList()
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
        private const val AMAP_AUTO_LANE_TTL_MS = 12_000L
    }
}
