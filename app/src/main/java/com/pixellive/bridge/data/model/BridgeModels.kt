package com.pixellive.bridge.data.model

import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
enum class AppCategory {
    NAVIGATION,
    DELIVERY,
    RIDE_HAILING,
    TRAIN,
    FLIGHT
}

@Serializable
enum class TripType {
    TRAIN,
    FLIGHT
}

enum class TripUrgencyPhase {
    DORMANT,       // > 5 hours before departure (not shown in notification shade)
    PRE_DEPARTURE, // 5h .. 1h before departure (calm detailed blue card)
    FINAL_HOUR,    // 1h .. 20m before departure (prominent amber gate/boarding card + countdown pill)
    LAST_CALL,     // <= 20m before departure (urgent crimson sprint card + countdown pill)
    DEPARTED       // > 15m past departure (auto-cleared)
}

@Serializable
data class ScheduledTrip(
    val id: String,
    val type: TripType,
    val code: String,               // e.g. "G123" or "CA1501"
    val sourceLabel: String,        // e.g. "铁路12306" / "携程旅行" / "短信识别" / "日历同步"
    val sourcePackage: String,      // Launch target when tapping card (12306 / Ctrip)
    val departureTimeMillis: Long,
    val arrivalTimeMillis: Long? = null,
    val origin: String,             // e.g. "北京南站" or "首都T3"
    val destination: String? = null,// e.g. "上海虹桥" or "虹桥T2"
    val terminal: String? = null,   // e.g. "T3"
    val gate: String? = null,       // 检票口 "B12" or 登机口 "C23"
    val checkInCounter: String? = null, // 值机柜台 "H岛"
    val seat: String? = null,       // "05车08F" or "18A"
    val statusNote: String? = null, // e.g. "正在检票" / "正在登机" / "预计延误20分钟"
    val isCancelled: Boolean = false,
    val urgentAlertFired: Boolean = false,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
enum class HideStrategy {
    SNOOZE,
    CANCEL
}

enum class NavigationMode {
    WALKING,
    CYCLING,
    DRIVING,
    UNKNOWN
}

enum class NavigationManeuver(
    val symbol: String,
    val label: String
) {
    TURN_LEFT("↰", "左转"),
    TURN_RIGHT("↱", "右转"),
    SLIGHT_LEFT("↖", "靠左"),
    SLIGHT_RIGHT("↗", "靠右"),
    U_TURN("↺", "掉头"),
    ROUNDABOUT("⟳", "环岛"),
    MERGE("⤤", "并入"),
    STRAIGHT("↑", "直行"),
    ARRIVE("⚑", "到达"),
    UNKNOWN("➤", "导航中")
}

@Serializable
data class StageRule(
    val id: String,
    val label: String,
    val progress: Int,
    val keywords: List<String>,
    val autoCancelDelaySeconds: Int = 0
)

@Serializable
data class AppRuleConfig(
    val packageName: String,
    val displayName: String,
    val category: AppCategory,
    val enabled: Boolean = true,
    val brandColorHex: String,
    val autoHideOriginal: Boolean = false,
    val hideStrategy: HideStrategy = HideStrategy.SNOOZE,
    val snoozeDurationMinutes: Int = 15,
    val stages: List<StageRule> = emptyList(),
    val etaTimeRegex: String = """预计\s*(\d{1,2}:\d{2})""",
    val etaMinutesRegex: String = """(\d+)\s*分钟""",
    val distanceRegex: String = """距您\s*(\d+\.?\d*\s*[米m公里km]+)""",
    val licensePlateRegex: String = "",
    val turnInstructionRegex: String = "",
    val segmentLengths: List<Int> = listOf(25, 25, 25, 25),
    val pointPositions: List<Int> = listOf(25, 50, 75)
)

@Serializable
data class BridgeRulesConfig(
    val version: Int = 2,
    val phase2AccessibilityEnabled: Boolean = false,
    val apps: List<AppRuleConfig>
)

data class RawNotificationInput(
    val packageName: String,
    val notificationKey: String,
    val notificationId: Int,
    val tag: String?,
    val title: String,
    val text: String,
    val subText: String,
    val bigText: String,
    val infoText: String,
    val tickerText: String = "",
    val remoteViewTexts: List<String> = emptyList(),
    val channelId: String?,
    val category: String?,
    val isOngoing: Boolean,
    val progress: Int = -1,
    val progressMax: Int = 0,
    val postTimeMillis: Long = System.currentTimeMillis(),
    val extrasSummary: Map<String, String> = emptyMap()
) {
    val combinedText: String
        get() = (listOf(title, text, subText, bigText, infoText, tickerText) + remoteViewTexts)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
}

enum class TrafficCondition(val colorHex: String) {
    SMOOTH("#00C853"),
    SLOW("#FFAB00"),
    CONGESTED("#FF1744"),
    SEVERE("#B71C1C"),
    NO_DATA("#2F80ED")
}

data class TrafficSegment(
    val length: Int,
    val condition: TrafficCondition
)

data class ParsedLiveUpdate(
    val orderKey: String,
    val packageName: String,
    val appDisplayName: String,
    val category: AppCategory,
    val brandColorHex: String,
    val stageId: String,
    val stageLabel: String,
    val progress: Int,
    val title: String,
    val contentText: String,
    val subText: String?,
    val shortCriticalText: String?,
    val etaMillis: Long?,
    val etaDisplay: String?,
    val distanceText: String?,
    val licensePlate: String?,
    val vehicleInfo: String? = null,
    val merchantName: String? = null,
    val turnInstruction: String?,
    val maneuver: NavigationManeuver = NavigationManeuver.UNKNOWN,
    val navigationMode: NavigationMode = NavigationMode.UNKNOWN,
    val maneuverDistanceText: String? = null,
    val roadName: String? = null,
    val segmentLengths: List<Int>,
    val pointPositions: List<Int>,
    val trafficSegments: List<TrafficSegment> = emptyList(),
    val gateCode: String? = null,
    val tripUrgencyPhase: TripUrgencyPhase? = null,
    val useUrgentAlertChannel: Boolean = false,
    val autoCancelDelaySeconds: Int = 0,
    val isTerminal: Boolean = false,
    val isSimulation: Boolean = false
) {
    val stageSignature: String
        get() = "$stageId:$progress"
}

data class ActiveLiveTask(
    val orderKey: String,
    val notificationId: Int,
    val packageName: String,
    val appDisplayName: String,
    val category: AppCategory,
    val brandColorHex: String,
    val stageId: String,
    val stageLabel: String,
    val progress: Int,
    val title: String,
    val contentText: String,
    val etaMillis: Long?,
    val etaDisplay: String?,
    val distanceText: String?,
    val licensePlate: String?,
    val vehicleInfo: String? = null,
    val merchantName: String? = null,
    val turnInstruction: String?,
    val maneuver: NavigationManeuver = NavigationManeuver.UNKNOWN,
    val navigationMode: NavigationMode = NavigationMode.UNKNOWN,
    val maneuverDistanceText: String? = null,
    val roadName: String? = null,
    val promotedEligible: Boolean,
    val promotedPermissionGranted: Boolean,
    val isSimulation: Boolean,
    val autoCancelAtMillis: Long? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

data class CapturedNotificationLog(
    val id: Long,
    val timestampMillis: Long,
    val packageName: String,
    val appDisplayName: String,
    val title: String,
    val text: String,
    val subText: String,
    val bigText: String,
    val channelId: String?,
    val isOngoing: Boolean,
    val extras: Map<String, String>,
    val parseSummary: String,
    val matched: Boolean
) {
    fun toCopyableText(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        val timeStr = formatter.format(Date(timestampMillis))
        val extrasStr = if (extras.isEmpty()) {
            "  (无)"
        } else {
            extras.entries.joinToString("\n") { (k, v) -> "  $k: $v" }
        }
        return buildString {
            appendLine("[Pixel Live Bridge 通知抓包]")
            appendLine("时间: $timeStr")
            appendLine("应用: $appDisplayName ($packageName)")
            appendLine("Channel: ${channelId ?: "null"} | Ongoing: $isOngoing")
            appendLine("Title: $title")
            appendLine("Text: $text")
            if (subText.isNotBlank()) appendLine("SubText: $subText")
            if (bigText.isNotBlank() && bigText != text) appendLine("BigText: $bigText")
            appendLine("解析结果: $parseSummary")
            appendLine("Extras:")
            append(extrasStr)
        }
    }
}
