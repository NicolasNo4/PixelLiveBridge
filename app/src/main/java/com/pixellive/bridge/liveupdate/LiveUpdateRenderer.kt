package com.pixellive.bridge.liveupdate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import com.pixellive.bridge.MainActivity
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.NavigationMode
import com.pixellive.bridge.data.model.ParsedLiveUpdate
import com.pixellive.bridge.engine.EtaTimeParser
import com.pixellive.bridge.receiver.LiveUpdateDismissReceiver
import kotlin.math.abs

data class PostLiveUpdateResult(
    val posted: Boolean,
    val notificationId: Int,
    val promotedPermissionGranted: Boolean,
    val hasPromotableCharacteristics: Boolean
)

class LiveUpdateRenderer(private val context: Context) {

    private val notificationManager: NotificationManager =
        context.getSystemService(NotificationManager::class.java)

    private val artworkFactory = LiveUpdateArtworkFactory(context)

    init {
        ensureNotificationChannel()
    }

    fun ensureNotificationChannel() {
        if (notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
            // Silent IMPORTANCE_HIGH channel with VISIBILITY_PUBLIC ensures full Live Update display
            // on Lock Screen, AOD, status bar pill, and notification shade without sound/vibration spam.
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "将高德、美团、饿了么、滴滴与行程进度转译为 Android 16 原生实况通知（锁屏与下拉栏同步）"
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }

        if (notificationManager.getNotificationChannel(URGENT_TRAVEL_CHANNEL_ID) == null) {
            // Urgent last-hour channel for 12306 train & flight boarding: single gentle vibration + heads-up
            // when crossing into the final 1 hour before departure.
            val urgentChannel = NotificationChannel(
                URGENT_TRAVEL_CHANNEL_ID,
                URGENT_TRAVEL_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "火车/航班出发前最后 1 小时高醒目检票/登机提醒（仅切换阶段时轻提醒一次）"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 180, 120, 180)
                enableLights(true)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(urgentChannel)
        }
    }

    fun canPostPromotedNotifications(): Boolean {
        return notificationManager.canPostPromotedNotifications()
    }

    fun notificationIdForOrder(orderKey: String): Int {
        return NOTIFICATION_ID_BASE + (abs(orderKey.hashCode()) % 10_000)
    }

    fun postLiveUpdate(
        parsed: ParsedLiveUpdate,
        originalContentIntent: PendingIntent?,
        nowMillis: Long = System.currentTimeMillis()
    ): PostLiveUpdateResult {
        ensureNotificationChannel()
        val notificationId = notificationIdForOrder(parsed.orderKey)
        val canPromote = notificationManager.canPostPromotedNotifications()

        if (!canPromote) {
            return PostLiveUpdateResult(
                posted = false,
                notificationId = notificationId,
                promotedPermissionGranted = false,
                hasPromotableCharacteristics = false
            )
        }

        val brandColor = parseBrandColor(parsed.brandColorHex)
        val smallIconRes = artworkFactory.smallIconResFor(parsed)
        val largeIcon = artworkFactory.createLargeIcon(parsed, brandColor)
        val contentIntent = resolveContentIntent(parsed, originalContentIntent, notificationId)
        val deleteIntent = buildDeleteIntent(parsed, notificationId)

        // Build identical publicVersion so Lock Screen ALWAYS displays the exact same full
        // Live Update card even when Android's "hide sensitive content on lock screen" is enabled.
        val publicVersion = buildStyledNotification(
            parsed = parsed,
            brandColor = brandColor,
            smallIconRes = smallIconRes,
            largeIcon = largeIcon,
            contentIntent = contentIntent,
            deleteIntent = deleteIntent,
            nowMillis = nowMillis,
            publicVersion = null
        )

        val notification = buildStyledNotification(
            parsed = parsed,
            brandColor = brandColor,
            smallIconRes = smallIconRes,
            largeIcon = largeIcon,
            contentIntent = contentIntent,
            deleteIntent = deleteIntent,
            nowMillis = nowMillis,
            publicVersion = publicVersion
        )

        val promotableCharacteristics = notification.hasPromotableCharacteristics()
        notificationManager.notify(notificationId, notification)

        return PostLiveUpdateResult(
            posted = true,
            notificationId = notificationId,
            promotedPermissionGranted = true,
            hasPromotableCharacteristics = promotableCharacteristics
        )
    }

    private fun buildStyledNotification(
        parsed: ParsedLiveUpdate,
        brandColor: Int,
        smallIconRes: Int,
        largeIcon: Icon,
        contentIntent: PendingIntent,
        deleteIntent: PendingIntent,
        nowMillis: Long,
        publicVersion: Notification?
    ): Notification {
        val progressStyle = buildProgressStyle(parsed, brandColor)
        val styledTitle = formatHeroTitle(parsed)
        val channelId = if (parsed.useUrgentAlertChannel) URGENT_TRAVEL_CHANNEL_ID else CHANNEL_ID

        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(smallIconRes)
            .setLargeIcon(largeIcon)
            .setContentTitle(styledTitle)
            .setContentText(parsed.contentText)
            .setCategory(
                when (parsed.category) {
                    AppCategory.NAVIGATION -> Notification.CATEGORY_NAVIGATION
                    AppCategory.TRAIN, AppCategory.FLIGHT -> Notification.CATEGORY_EVENT
                    else -> Notification.CATEGORY_PROGRESS
                }
            )
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(!parsed.useUrgentAlertChannel)
            .setColorized(false)
            .setGroupSummary(false)
            .setColor(brandColor)
            .setStyle(progressStyle)
            .setContentIntent(contentIntent)
            .setDeleteIntent(deleteIntent)

        if (publicVersion != null) {
            builder.setPublicVersion(publicVersion)
        }

        if (!parsed.subText.isNullOrBlank()) {
            val shouldBoldSub = parsed.category == AppCategory.NAVIGATION ||
                parsed.category == AppCategory.TRAIN ||
                parsed.category == AppCategory.FLIGHT
            val subTextVal: CharSequence = if (shouldBoldSub) {
                SpannableString(parsed.subText).apply {
                    setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            } else {
                parsed.subText
            }
            builder.setSubText(subTextVal)
        }

        builder.setRequestPromotedOngoingCompat(true)

        val showCountdown = EtaTimeParser.shouldShowPillCountdown(parsed.etaMillis, nowMillis)
        val navChipDistance = if (parsed.category == AppCategory.NAVIGATION) {
            parsed.shortCriticalText?.take(10)
        } else {
            null
        }

        if (!navChipDistance.isNullOrBlank()) {
            // Google Maps navigation style status bar pill: [Direction Arrow Icon] + [19m]
            builder.setShowWhen(false)
            builder.setShortCriticalText(navChipDistance)
        } else if (parsed.category != AppCategory.NAVIGATION && showCountdown && parsed.etaMillis != null) {
            // Live system countdown pill (used for Delivery/Didi >2m and Train/Flight FINAL HOUR!)
            builder.setShowWhen(true)
            builder.setWhen(parsed.etaMillis)
        } else {
            builder.setShowWhen(false)
            val chipText = parsed.shortCriticalText?.take(10)
            if (!chipText.isNullOrBlank()) {
                builder.setShortCriticalText(chipText)
            }
        }

        return builder.build()
    }

    private fun formatHeroTitle(parsed: ParsedLiveUpdate): CharSequence {
        val raw = parsed.title.ifBlank { parsed.appDisplayName }
        return SpannableString(raw).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun cancelLiveUpdate(orderKey: String) {
        notificationManager.cancel(notificationIdForOrder(orderKey))
    }

    private fun buildProgressStyle(
        parsed: ParsedLiveUpdate,
        brandColor: Int
    ): Notification.ProgressStyle {
        val isSingleColorBlueNav = parsed.category == AppCategory.NAVIGATION &&
            (parsed.navigationMode == NavigationMode.WALKING ||
                parsed.navigationMode == NavigationMode.CYCLING)

        val walkingBlue = Color.parseColor("#007AFF")
        val smoothGreen = Color.parseColor("#00C853")

        val segments: List<Notification.ProgressStyle.Segment>
        val startDotColor: Int

        if (isSingleColorBlueNav) {
            segments = listOf(
                Notification.ProgressStyle.Segment(100)
                    .setId(1)
                    .setColor(walkingBlue)
            )
            startDotColor = walkingBlue
        } else if (parsed.category == AppCategory.TRAIN || parsed.category == AppCategory.FLIGHT) {
            when (parsed.tripUrgencyPhase) {
                com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL -> {
                    val crimson = Color.parseColor("#FF1744")
                    segments = listOf(
                        Notification.ProgressStyle.Segment(100)
                            .setId(1)
                            .setColor(crimson)
                    )
                    startDotColor = crimson
                }
                com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR -> {
                    val amber = Color.parseColor("#FF6D00")
                    val crimson = Color.parseColor("#FF1744")
                    segments = listOf(
                        Notification.ProgressStyle.Segment(80).setId(1).setColor(amber),
                        Notification.ProgressStyle.Segment(20).setId(2).setColor(crimson)
                    )
                    startDotColor = amber
                }
                else -> {
                    val calmBlue = if (parsed.category == AppCategory.TRAIN) {
                        Color.parseColor("#1D63DC")
                    } else {
                        Color.parseColor("#0284C7")
                    }
                    segments = listOf(
                        Notification.ProgressStyle.Segment(100)
                            .setId(1)
                            .setColor(calmBlue)
                    )
                    startDotColor = calmBlue
                }
            }
        } else if (parsed.category == AppCategory.DELIVERY || parsed.category == AppCategory.RIDE_HAILING) {
            // 4-stage milestone progress bar matching Meituan's own UI:
            // [0% Start (¥)] ---33--- (● 33% 备餐) ---33--- (● 66% 配送) ---34--- [100% End (✓)]
            // setStyledByProgress(true) renders completed track in vibrant Meituan Yellow (#FFD000) / brand color
            // and remaining track in clean soft grey!
            val barColor = if (parsed.isTerminal) smoothGreen else brandColor
            segments = listOf(
                Notification.ProgressStyle.Segment(33).setId(1).setColor(barColor),
                Notification.ProgressStyle.Segment(33).setId(2).setColor(barColor),
                Notification.ProgressStyle.Segment(34).setId(3).setColor(barColor)
            )
            startDotColor = barColor
        } else if (parsed.trafficSegments.isNotEmpty()) {
            // REAL driving traffic bar sampled directly from Amap's right-edge vertical traffic bar!
            val combined = buildRealDrivingTrafficSegments(parsed.trafficSegments, parsed.progress)
            segments = combined.mapIndexed { index, seg ->
                Notification.ProgressStyle.Segment(seg.length)
                    .setId(index + 1)
                    .setColor(Color.parseColor(seg.condition.colorHex))
            }
            startDotColor = Color.parseColor(combined.first().condition.colorHex)
        } else if (parsed.isSimulation) {
            // Demo simulation mode: showcase multi-color traffic conditions
            val rawSegments = parsed.segmentLengths.ifEmpty { listOf(42, 20, 10, 28) }
            val normalizedSegments = normalizeSegmentLengths(rawSegments)
            val palette = segmentPaletteFor(parsed.category, brandColor)
            segments = normalizedSegments.mapIndexed { index, length ->
                Notification.ProgressStyle.Segment(length)
                    .setId(index + 1)
                    .setColor(palette[index % palette.size])
            }
            startDotColor = palette.first()
        } else {
            // Real driving before Amap's right-edge traffic bar is scanned:
            // default to clean solid smooth green — NEVER display fake orange/red traffic jams!
            segments = listOf(
                Notification.ProgressStyle.Segment(100)
                    .setId(1)
                    .setColor(smoothGreen)
            )
            startDotColor = smoothGreen
        }

        val startIcon = artworkFactory.createStartBadgeIcon(startDotColor, parsed.category)
        val trackerIcon = artworkFactory.createTrackerBadgeIcon(parsed, brandColor)
        val endIcon = artworkFactory.createEndBadgeIcon(parsed.category)

        val isFourStageOrder = parsed.category == AppCategory.DELIVERY ||
            parsed.category == AppCategory.RIDE_HAILING
        val style = Notification.ProgressStyle()
            // Delivery & Ride use styledByProgress=true (vibrant Meituan Yellow completed + soft grey remaining);
            // Navigation & Travel use styledByProgress=false so full traffic/urgency colors remain vivid.
            .setStyledByProgress(isFourStageOrder)
            .setProgressSegments(segments)
            .setProgress(parsed.progress.coerceIn(0, 100))
            .setProgressStartIcon(startIcon)
            .setProgressTrackerIcon(trackerIcon)
            .setProgressEndIcon(endIcon)

        if (isFourStageOrder) {
            val pointColor = if (parsed.isTerminal) smoothGreen else brandColor
            style.setProgressPoints(
                listOf(
                    Notification.ProgressStyle.Point(33).setId(1).setColor(pointColor),
                    Notification.ProgressStyle.Point(66).setId(2).setColor(pointColor)
                )
            )
        }
        return style
    }

    /**
     * Maps Amap's remaining-route traffic segments (bottom->top above cursor) onto [progress..100],
     * keeping the already-driven [0..progress] portion smooth green and merging adjacent matching colors.
     */
    private fun buildRealDrivingTrafficSegments(
        remainingTraffic: List<com.pixellive.bridge.data.model.TrafficSegment>,
        progress: Int
    ): List<com.pixellive.bridge.data.model.TrafficSegment> {
        val clampedProgress = progress.coerceIn(0, 99)
        val remainingBudget = 100 - clampedProgress
        val rawSum = remainingTraffic.sumOf { it.length.coerceAtLeast(1) }.coerceAtLeast(1)

        val scaledRemaining = remainingTraffic.map { seg ->
            val len = ((seg.length.coerceAtLeast(1) * remainingBudget.toDouble()) / rawSum)
                .toInt()
                .coerceAtLeast(1)
            seg.copy(length = len)
        }.toMutableList()

        val remDiff = remainingBudget - scaledRemaining.sumOf { it.length }
        if (remDiff != 0 && scaledRemaining.isNotEmpty()) {
            val largestIdx = scaledRemaining.indices.maxByOrNull { scaledRemaining[it].length } ?: 0
            val cur = scaledRemaining[largestIdx]
            scaledRemaining[largestIdx] = cur.copy(length = (cur.length + remDiff).coerceAtLeast(1))
        }

        val result = mutableListOf<com.pixellive.bridge.data.model.TrafficSegment>()
        if (clampedProgress > 0) {
            result.add(
                com.pixellive.bridge.data.model.TrafficSegment(
                    length = clampedProgress,
                    condition = com.pixellive.bridge.data.model.TrafficCondition.SMOOTH
                )
            )
        }
        for (seg in scaledRemaining) {
            if (result.isNotEmpty() && result.last().condition == seg.condition) {
                val prev = result.removeAt(result.lastIndex)
                result.add(prev.copy(length = prev.length + seg.length))
            } else {
                result.add(seg)
            }
        }
        return result.ifEmpty {
            listOf(
                com.pixellive.bridge.data.model.TrafficSegment(
                    100,
                    com.pixellive.bridge.data.model.TrafficCondition.SMOOTH
                )
            )
        }
    }

    private fun segmentPaletteFor(category: AppCategory, brandColor: Int): List<Int> {
        return when (category) {
            AppCategory.NAVIGATION -> listOf(
                Color.parseColor("#00C853"), // 高饱和畅通绿
                Color.parseColor("#FFAB00"), // 高饱和缓行黄
                Color.parseColor("#FF1744"), // 高饱和拥堵红
                Color.parseColor("#00C853")  // 高饱和畅通绿
            )
            AppCategory.DELIVERY,
            AppCategory.RIDE_HAILING,
            AppCategory.TRAIN,
            AppCategory.FLIGHT -> listOf(brandColor)
        }
    }

    private fun normalizeSegmentLengths(lengths: List<Int>): List<Int> {
        val positive = lengths.filter { it > 0 }
        if (positive.isEmpty()) return listOf(42, 20, 10, 28)
        val sum = positive.sum()
        if (sum == 100) return positive
        val scaled = positive.map { ((it * 100.0) / sum).toInt().coerceAtLeast(1) }.toMutableList()
        val diff = 100 - scaled.sum()
        scaled[scaled.lastIndex] = (scaled.last() + diff).coerceAtLeast(1)
        return scaled
    }

    private fun resolveContentIntent(
        parsed: ParsedLiveUpdate,
        originalContentIntent: PendingIntent?,
        notificationId: Int
    ): PendingIntent {
        if (originalContentIntent != null) {
            return originalContentIntent
        }

        val targetLaunchIntent = if (!parsed.isSimulation) {
            context.packageManager.getLaunchIntentForPackage(parsed.packageName)
        } else {
            null
        }

        val fallbackIntent = (targetLaunchIntent ?: Intent(context, MainActivity::class.java)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        return PendingIntent.getActivity(
            context,
            notificationId,
            fallbackIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildDeleteIntent(
        parsed: ParsedLiveUpdate,
        notificationId: Int
    ): PendingIntent {
        val intent = Intent(context, LiveUpdateDismissReceiver::class.java).apply {
            action = LiveUpdateDismissReceiver.ACTION_DISMISSED
            putExtra(LiveUpdateDismissReceiver.EXTRA_ORDER_KEY, parsed.orderKey)
            putExtra(LiveUpdateDismissReceiver.EXTRA_STAGE_SIGNATURE, parsed.stageSignature)
            putExtra(LiveUpdateDismissReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        return PendingIntent.getBroadcast(
            context,
            notificationId + 50_000,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun parseBrandColor(hex: String): Int {
        return runCatching { Color.parseColor(hex) }.getOrElse { Color.parseColor("#1A73E8") }
    }

    companion object {
        const val CHANNEL_ID = "pixel_live_bridge_updates_v2"
        const val CHANNEL_NAME = "实况通知桥接 (锁屏与下拉栏)"
        const val URGENT_TRAVEL_CHANNEL_ID = "pixel_live_bridge_travel_urgent_v1"
        const val URGENT_TRAVEL_CHANNEL_NAME = "火车/航班最后1小时紧急提醒"
        private const val NOTIFICATION_ID_BASE = 36_000
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        fun Notification.Builder.setRequestPromotedOngoingCompat(requested: Boolean): Notification.Builder {
            runCatching {
                val method = Notification.Builder::class.java.getMethod(
                    "setRequestPromotedOngoing",
                    Boolean::class.javaPrimitiveType
                )
                method.invoke(this, requested)
            }
            val bundle = Bundle().apply {
                putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, requested)
            }
            addExtras(bundle)
            return this
        }
    }
}
