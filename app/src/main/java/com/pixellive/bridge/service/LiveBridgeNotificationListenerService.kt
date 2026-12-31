package com.pixellive.bridge.service

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.pixellive.bridge.PixelLiveBridgeApp
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.HideStrategy
import com.pixellive.bridge.data.model.RawNotificationInput

class LiveBridgeNotificationListenerService : NotificationListenerService() {

    private val app: PixelLiveBridgeApp
        get() = applicationContext as PixelLiveBridgeApp

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        app.stateStore.setListenerConnected(true)
        app.coordinator.setOngoingCheckProvider { pkg -> hasActiveOngoingNotification(pkg) }
        // Inspect already-active notifications from target apps upon reconnecting
        runCatching { activeNotifications }
            .getOrNull()
            ?.filter { it.packageName in TargetPackages.ALL_LISTENED }
            ?.forEach { processStatusBarNotification(it) }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (activeInstance === this) activeInstance = null
        app.stateStore.setListenerConnected(false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        // Never intercept our own notifications to prevent recursion
        if (sbn.packageName == packageName) return
        if (sbn.packageName !in TargetPackages.ALL_LISTENED) return

        processStatusBarNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName !in TargetPackages.ALL) return
        if (sbn.packageName == TargetPackages.AMAP) {
            if (!hasActiveOngoingNotification(TargetPackages.AMAP)) {
                app.coordinator.handleOriginalNotificationRemoved(TargetPackages.AMAP)
            }
        } else {
            app.coordinator.handleOriginalNotificationRemoved(sbn.packageName)
        }
    }

    fun hasActiveOngoingNotification(targetPackage: String): Boolean {
        val current = runCatching { activeNotifications }.getOrNull() ?: return true
        return current.any { sbn ->
            sbn.packageName == targetPackage &&
                ((sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        }
    }

    private fun processStatusBarNotification(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        val extras = notification.extras

        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val infoText = extras?.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString().orEmpty()
        val tickerText = notification.tickerText?.toString().orEmpty()
        val textLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        // Many Chinese apps (especially Amap navigation) render HUD turn/distance/ETA
        // inside custom RemoteViews instead of standard EXTRA_TITLE / EXTRA_TEXT.
        val remoteViewTexts = extractRemoteViewsTexts(sbn.packageName, notification) + textLines

        val progress = extras?.getInt(Notification.EXTRA_PROGRESS, -1) ?: -1
        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0

        val extrasSummary = buildExtrasSummary(sbn, notification, remoteViewTexts)

        // Travel Apps (12306 / 携程 / 航旅纵横 / 飞常准 / 去哪儿): parse ticket & gate/boarding updates
        // into TripScheduleStore and evaluate T-5h / T-1h two-phase scheduling.
        if (sbn.packageName in TargetPackages.TRAVEL_ALL) {
            val combined = (listOf(title, text, subText, bigText, infoText, tickerText) + remoteViewTexts)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
            val outcome = com.pixellive.bridge.travel.TravelTripParser.parseText(
                rawText = combined,
                referenceTimeMillis = sbn.postTime,
                sourceLabel = travelDisplayName(sbn.packageName),
                sourcePackage = sbn.packageName
            )
            val changed = if (outcome != null) {
                app.tripStore.applyParseOutcome(outcome, System.currentTimeMillis())
            } else {
                false
            }
            if (changed) {
                app.tripScheduler.evaluateAllTripsAndReschedule()
            }
            val summary = when {
                outcome == null -> "未包含车次/航班信息（已忽略营销或普通通知）"
                outcome.cancelledCode != null -> "已识别退票通知，自动移除行程 ${outcome.cancelledCode}"
                outcome.trip != null -> "已同步行程 ${outcome.trip.code}（出发前5小时自动亮起，最后1小时强提醒）"
                outcome.partialUpdateCode != null -> "已更新 ${outcome.partialUpdateCode} 检票口/登机口/状态"
                else -> "行程通知已处理"
            }
            app.stateStore.recordLog(
                timestampMillis = sbn.postTime,
                packageName = sbn.packageName,
                appDisplayName = travelDisplayName(sbn.packageName),
                title = title.ifBlank { remoteViewTexts.firstOrNull().orEmpty() },
                text = text.ifBlank { remoteViewTexts.drop(1).joinToString(" | ") },
                subText = subText,
                bigText = bigText,
                channelId = notification.channelId,
                isOngoing = isOngoing,
                extras = extrasSummary,
                parseSummary = summary,
                matched = outcome != null
            )
            return
        }

        val rawInput = RawNotificationInput(
            packageName = sbn.packageName,
            notificationKey = sbn.key,
            notificationId = sbn.id,
            tag = sbn.tag,
            title = title,
            text = text,
            subText = subText,
            bigText = bigText,
            infoText = infoText,
            tickerText = tickerText,
            remoteViewTexts = remoteViewTexts.distinct(),
            channelId = notification.channelId,
            category = notification.category,
            isOngoing = isOngoing,
            progress = progress,
            progressMax = progressMax,
            postTimeMillis = sbn.postTime,
            extrasSummary = extrasSummary
        )

        val result = app.coordinator.handleIncomingNotification(
            input = rawInput,
            originalContentIntent = notification.contentIntent,
            isSimulation = false
        )

        val rule = app.ruleRepository.getRuleForPackage(sbn.packageName)
        app.stateStore.recordLog(
            timestampMillis = sbn.postTime,
            packageName = sbn.packageName,
            appDisplayName = rule?.displayName ?: sbn.packageName,
            title = title.ifBlank { remoteViewTexts.firstOrNull().orEmpty() },
            text = text.ifBlank { remoteViewTexts.drop(1).joinToString(" | ") },
            subText = subText,
            bigText = bigText,
            channelId = notification.channelId,
            isOngoing = isOngoing,
            extras = extrasSummary,
            parseSummary = result.parseSummary,
            matched = result.matched
        )

        // Optional deduplication: hide original notification after successful Live Update bridging
        if (result.posted && rule != null && rule.autoHideOriginal) {
            hideOriginalNotification(sbn, rule.hideStrategy, rule.snoozeDurationMinutes)
        }
    }

    private fun travelDisplayName(pkg: String): String = when (pkg) {
        TargetPackages.RAILWAY_12306 -> "铁路12306"
        TargetPackages.CTRIP -> "携程旅行"
        TargetPackages.UMETRIP -> "航旅纵横"
        TargetPackages.VARIFLIGHT -> "飞常准"
        TargetPackages.QUNAR -> "去哪儿"
        else -> pkg
    }

    @Suppress("DEPRECATION")
    private fun extractRemoteViewsTexts(
        targetPackage: String,
        notification: Notification
    ): List<String> {
        val views = listOfNotNull(
            notification.bigContentView,
            notification.contentView,
            notification.headsUpContentView
        )
        if (views.isEmpty()) return emptyList()

        val collected = LinkedHashSet<String>()
        val targetContext = runCatching {
            createPackageContext(targetPackage, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull() ?: this

        for (rv in views) {
            // Strategy 1: Inflate RemoteViews in the target package context and read TextView texts
            val inflated = runCatching {
                val container = FrameLayout(targetContext)
                rv.apply(targetContext, container)
            }.getOrNull()

            if (inflated != null) {
                collectTextFromViewTree(inflated, collected)
            } else {
                // Strategy 2: Fallback reflection on RemoteViews.mActions (in case OEM blocks cross-pkg inflation)
                extractStringsFromRemoteViewsActions(rv, collected)
            }
        }
        return collected.toList()
    }

    private fun collectTextFromViewTree(view: View, out: MutableSet<String>) {
        if (view is TextView) {
            val t = view.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && t.length <= 120) {
                out.add(t)
            }
        }
        val desc = view.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty() && desc.length <= 120) {
            out.add(desc)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextFromViewTree(view.getChildAt(i), out)
            }
        }
    }

    private fun extractStringsFromRemoteViewsActions(
        remoteViews: RemoteViews,
        out: MutableSet<String>
    ) {
        runCatching {
            val actionsField = RemoteViews::class.java.getDeclaredField("mActions")
            actionsField.isAccessible = true
            val actions = actionsField.get(remoteViews) as? List<*> ?: return
            for (action in actions) {
                if (action == null) continue
                val fields = action.javaClass.declaredFields
                for (field in fields) {
                    field.isAccessible = true
                    val value = field.get(action)
                    if (value is CharSequence) {
                        val s = value.toString().trim()
                        if (s.isNotEmpty() && s.length <= 120 && !s.startsWith("set")) {
                            out.add(s)
                        }
                    }
                }
            }
        }
    }

    private fun hideOriginalNotification(
        sbn: StatusBarNotification,
        strategy: HideStrategy,
        snoozeMinutes: Int
    ) {
        runCatching {
            when (strategy) {
                HideStrategy.SNOOZE -> {
                    val durationMs = snoozeMinutes.coerceIn(1, 60) * 60_000L
                    snoozeNotification(sbn.key, durationMs)
                }
                HideStrategy.CANCEL -> {
                    cancelNotification(sbn.key)
                }
            }
        }
    }

    private fun buildExtrasSummary(
        sbn: StatusBarNotification,
        notification: Notification,
        remoteViewTexts: List<String>
    ): Map<String, String> {
        val out = linkedMapOf<String, String>()
        out["key"] = sbn.key
        out["id"] = sbn.id.toString()
        if (!sbn.tag.isNullOrBlank()) out["tag"] = sbn.tag
        if (!notification.category.isNullOrBlank()) out["category"] = notification.category
        if (!notification.channelId.isNullOrBlank()) out["channelId"] = notification.channelId
        if (!notification.tickerText.isNullOrBlank()) {
            out["tickerText"] = notification.tickerText.toString().take(180)
        }
        if (remoteViewTexts.isNotEmpty()) {
            out["remoteViewsText"] = remoteViewTexts.distinct().joinToString(" | ").take(260)
        }
        out["flags"] = "0x${notification.flags.toString(16)}"

        val extras = notification.extras ?: return out
        val keysOfInterest = listOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_INFO_TEXT,
            Notification.EXTRA_SUMMARY_TEXT,
            Notification.EXTRA_PROGRESS,
            Notification.EXTRA_PROGRESS_MAX,
            Notification.EXTRA_TEMPLATE
        )
        for (k in keysOfInterest) {
            val textVal = when (k) {
                Notification.EXTRA_PROGRESS,
                Notification.EXTRA_PROGRESS_MAX -> {
                    if (extras.containsKey(k)) extras.getInt(k).toString() else ""
                }
                else -> extras.getCharSequence(k)?.toString()?.trim()
                    ?: extras.getString(k)?.trim()
                    ?: ""
            }
            if (textVal.isNotEmpty()) {
                out[k] = textVal.take(180)
            }
        }
        return out
    }

    companion object {
        @Volatile
        var activeInstance: LiveBridgeNotificationListenerService? = null
    }
}
