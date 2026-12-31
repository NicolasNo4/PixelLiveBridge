package com.pixellive.bridge.navigation

import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.NavigationManeuver
import com.pixellive.bridge.data.model.NavigationMode
import com.pixellive.bridge.data.model.ParsedLiveUpdate
import com.pixellive.bridge.data.model.TrafficCondition
import com.pixellive.bridge.data.model.TrafficSegment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Pure Kotlin parser for Amap Auto (高德地图车机版, com.autonavi.amapauto) official
 * standard broadcast protocol (`AUTONAVI_STANDARD_BROADCAST_SEND`).
 *
 * Works 100% in background and on Lock Screen with zero Root / zero reverse-engineering:
 * - KEY_TYPE = 10001: Real-time TBT guide info (ICON, SEG_REMAIN_DIS, NEXT_ROAD_NAME,
 *   ROUTE_REMAIN_DIS, ROUTE_ALL_DIS, ROUTE_REMAIN_TIME, TRAFFIC_LIGHT_NUM)
 * - KEY_TYPE = 10011 / 13012: Real-time lane guidance arrows (BACK_LANE / FRONT_LANE / JSON)
 * - KEY_TYPE = 10066: Real-time TMC traffic bar segments (EXTRA_TMC_SEGMENT JSON)
 * - KEY_TYPE = 10019: Navigation lifecycle state (start=8/10, stop=9/12/2, arrived=39)
 */
sealed class AmapAutoEvent {
    data class GuideUpdate(
        val maneuver: NavigationManeuver,
        val segRemainDisMeters: Int,
        val routeRemainDisMeters: Int,
        val routeAllDisMeters: Int,
        val routeRemainTimeSec: Int,
        val nextRoadName: String?,
        val curRoadName: String?,
        val trafficLightNum: Int,
        val isSimulationNav: Boolean,
        val inlineLaneDisplay: String? = null
    ) : AmapAutoEvent()

    data class LaneUpdate(
        val laneDisplay: String? // null means hide / passed intersection
    ) : AmapAutoEvent()

    data class TrafficUpdate(
        val segments: List<TrafficSegment>
    ) : AmapAutoEvent()

    data object NavStarted : AmapAutoEvent()
    data object NavArrived : AmapAutoEvent()
    data object NavStopped : AmapAutoEvent()
}

object AmapAutoBroadcastParser {

    const val ACTION_AMAP_AUTO_BROADCAST = "AUTONAVI_STANDARD_BROADCAST_SEND"
    const val ACTION_AMAP_AUTO_BROADCAST_ALT = "com.autonavi.amapauto.broadcast.send"

    const val KEY_TYPE_GUIDE_INFO = 10001
    const val KEY_TYPE_LANE_INFO = 10011
    const val KEY_TYPE_LANE_INFO_ALT = 13012
    const val KEY_TYPE_NAV_STATE = 10019
    const val KEY_TYPE_TMC_INFO = 10066

    const val STATE_EXIT_APP = 2
    const val STATE_START_NAV = 8
    const val STATE_STOP_NAV = 9
    const val STATE_START_SIM_NAV = 10
    const val STATE_STOP_SIM_NAV = 12
    const val STATE_ARRIVED = 39

    fun parseExtras(extras: Map<String, Any?>): AmapAutoEvent? {
        val keyType = extras.intValue("KEY_TYPE") ?: return null
        return when (keyType) {
            KEY_TYPE_GUIDE_INFO -> parseGuideInfo(extras)
            KEY_TYPE_NAV_STATE -> parseNavState(extras)
            KEY_TYPE_LANE_INFO, KEY_TYPE_LANE_INFO_ALT -> parseLaneEvent(extras)
            KEY_TYPE_TMC_INFO -> parseTmcEvent(extras)
            else -> null
        }
    }

    private fun parseGuideInfo(extras: Map<String, Any?>): AmapAutoEvent.GuideUpdate? {
        val iconCode = extras.intValue("ICON") ?: 0
        val segRemainDis = (extras.intValue("SEG_REMAIN_DIS") ?: -1).coerceAtLeast(0)
        val routeRemainDis = (extras.intValue("ROUTE_REMAIN_DIS") ?: -1).coerceAtLeast(0)
        val routeAllDis = (extras.intValue("ROUTE_ALL_DIS") ?: 0).coerceAtLeast(0)
        val routeRemainTime = (extras.intValue("ROUTE_REMAIN_TIME") ?: -1).coerceAtLeast(0)
        val nextRoad = extras.stringValue("NEXT_ROAD_NAME")?.trim()?.takeIf { it.isNotBlank() && it != "无名道路" }
        val curRoad = extras.stringValue("CUR_ROAD_NAME")?.trim()?.takeIf { it.isNotBlank() && it != "无名道路" }
        val trafficLights = (extras.intValue("TRAFFIC_LIGHT_NUM") ?: 0).coerceAtLeast(0)
        val navType = extras.intValue("TYPE") ?: 0

        if (iconCode == 0 && segRemainDis == 0 && routeRemainDis == 0 && nextRoad == null && curRoad == null) {
            return null
        }

        val inlineLane = extractLaneDisplayFromMap(extras)
        return AmapAutoEvent.GuideUpdate(
            maneuver = mapIconToManeuver(iconCode),
            segRemainDisMeters = segRemainDis,
            routeRemainDisMeters = routeRemainDis,
            routeAllDisMeters = routeAllDis,
            routeRemainTimeSec = routeRemainTime,
            nextRoadName = nextRoad,
            curRoadName = curRoad,
            trafficLightNum = trafficLights,
            isSimulationNav = (navType == 1),
            inlineLaneDisplay = inlineLane
        )
    }

    private fun parseNavState(extras: Map<String, Any?>): AmapAutoEvent? {
        val state = extras.intValue("EXTRA_STATE") ?: return null
        return when (state) {
            STATE_START_NAV, STATE_START_SIM_NAV -> AmapAutoEvent.NavStarted
            STATE_ARRIVED -> AmapAutoEvent.NavArrived
            STATE_STOP_NAV, STATE_STOP_SIM_NAV, STATE_EXIT_APP -> AmapAutoEvent.NavStopped
            else -> null
        }
    }

    private fun parseLaneEvent(extras: Map<String, Any?>): AmapAutoEvent.LaneUpdate {
        val enabled = extras.boolValue("DRIVE_WAY_ENABLE")
        if (enabled == false) {
            return AmapAutoEvent.LaneUpdate(null)
        }
        return AmapAutoEvent.LaneUpdate(extractLaneDisplayFromMap(extras))
    }

    private fun parseTmcEvent(extras: Map<String, Any?>): AmapAutoEvent.TrafficUpdate? {
        val rawJson = extras.stringValue("EXTRA_TMC_SEGMENT")
            ?: extras.stringValue("TMC_INFO")
            ?: return null
        val segments = parseTmcJson(rawJson)
        if (segments.isEmpty()) return null
        return AmapAutoEvent.TrafficUpdate(segments)
    }

    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseTmcJson(rawJson: String): List<TrafficSegment> {
        val array = runCatching {
            val elem = lenientJson.parseToJsonElement(rawJson.trim())
            when (elem) {
                is JsonArray -> elem
                is JsonObject -> (elem["tmc_info"] ?: elem["tmcInfo"] ?: elem["segments"]) as? JsonArray
                else -> null
            }
        }.getOrNull() ?: return emptyList()

        val rawSegments = mutableListOf<Pair<TrafficCondition, Double>>()
        for (elem in array) {
            val item = elem as? JsonObject ?: continue
            val status = item["status"]?.jsonPrimitive?.intOrNull
                ?: item["tmcStatus"]?.jsonPrimitive?.intOrNull
                ?: 1
            val weight = item["percent"]?.jsonPrimitive?.doubleOrNull
                ?: item["distance"]?.jsonPrimitive?.doubleOrNull
                ?: 0.0
            if (weight <= 0.0) continue
            val condition = when (status) {
                2 -> TrafficCondition.SLOW
                3 -> TrafficCondition.CONGESTED
                4 -> TrafficCondition.SEVERE
                else -> TrafficCondition.SMOOTH
            }
            if (rawSegments.isNotEmpty() && rawSegments.last().first == condition) {
                val prev = rawSegments.removeAt(rawSegments.lastIndex)
                rawSegments.add(condition to (prev.second + weight))
            } else {
                rawSegments.add(condition to weight)
            }
        }
        val total = rawSegments.sumOf { it.second }
        if (total <= 0.0) return emptyList()

        val scaled = rawSegments.map { (cond, w) ->
            cond to ((w / total) * 100.0).roundToInt().coerceAtLeast(1)
        }.toMutableList()
        val diff = 100 - scaled.sumOf { it.second }
        if (diff != 0 && scaled.isNotEmpty()) {
            val maxIdx = scaled.indices.maxByOrNull { scaled[it].second } ?: 0
            scaled[maxIdx] = scaled[maxIdx].first to (scaled[maxIdx].second + diff).coerceAtLeast(1)
        }
        return scaled.map { TrafficSegment(length = it.second, condition = it.first) }
    }

    /**
     * Extracts crisp lane arrows like `[↰] ↑ ↑ ↱` from Amap Auto lane extras:
     * - Supports `BACK_LANE` + `FRONT_LANE` IntArray / ByteArray
     * - Supports `EXTRA_DRIVE_WAY_INFO` / `LANE_INFO` JSON array
     */
    fun extractLaneDisplayFromMap(extras: Map<String, Any?>): String? {
        val backArr = extras.intArrayValue("BACK_LANE")
            ?: extras.intArrayValue("EXTRA_DRIVE_WAY_BACK")
        val frontArr = extras.intArrayValue("FRONT_LANE")
            ?: extras.intArrayValue("EXTRA_DRIVE_WAY_FRONT")

        if (backArr != null && backArr.isNotEmpty()) {
            return formatLaneArrays(backArr, frontArr)
        }

        val laneJson = extras.stringValue("EXTRA_DRIVE_WAY_INFO")
            ?: extras.stringValue("LANE_INFO")
            ?: extras.stringValue("EXTRA_LANE_INFO")
        if (!laneJson.isNullOrBlank()) {
            return parseLaneJson(laneJson)
        }
        return null
    }

    fun formatLaneArrays(backLanes: IntArray, frontLanes: IntArray?): String? {
        val count = backLanes.size.coerceAtMost(8)
        if (count == 0) return null
        val tokens = mutableListOf<String>()
        for (i in 0 until count) {
            val backCode = backLanes[i]
            if (backCode < 0 || backCode == 255) continue
            val frontCode = frontLanes?.getOrNull(i) ?: 255
            val isRecommended = frontCode in 0..254
            val symbol = laneCodeToArrow(if (isRecommended) frontCode else backCode)
            if (symbol.isNotEmpty()) {
                tokens.add(if (isRecommended) "[$symbol]" else symbol)
            }
        }
        return tokens.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private fun parseLaneJson(rawJson: String): String? {
        val arr = runCatching {
            val elem = lenientJson.parseToJsonElement(rawJson.trim())
            when (elem) {
                is JsonArray -> elem
                is JsonObject -> (elem["drive_way_info"] ?: elem["lane_info"] ?: elem["lanes"]) as? JsonArray
                else -> null
            }
        }.getOrNull() ?: return null

        val back = mutableListOf<Int>()
        val front = mutableListOf<Int>()
        for (elem in arr.take(8)) {
            val item = elem as? JsonObject ?: continue
            val b = item["drive_way_lane_Back_icon"]?.jsonPrimitive?.intOrNull
                ?: item["back"]?.jsonPrimitive?.intOrNull
                ?: item["backLane"]?.jsonPrimitive?.intOrNull
                ?: -1
            val f = item["drive_way_lane_Select_icon"]?.jsonPrimitive?.intOrNull
                ?: item["front"]?.jsonPrimitive?.intOrNull
                ?: item["frontLane"]?.jsonPrimitive?.intOrNull
                ?: 255
            if (b >= 0) {
                back.add(b)
                front.add(f)
            }
        }
        return if (back.isNotEmpty()) formatLaneArrays(back.toIntArray(), front.toIntArray()) else null
    }

    fun laneCodeToArrow(code: Int): String = when (code) {
        0, 13 -> "↑"
        1, 14 -> "↰"
        2 -> "↑↰"
        3 -> "↱"
        4 -> "↑↱"
        5, 8 -> "↶"
        6 -> "↰↱"
        7 -> "↑↰↱"
        9 -> "↑↶"
        10 -> "↰↶"
        11 -> "↑↰↶"
        12 -> "↱↶"
        else -> ""
    }

    /**
     * Official Amap Auto `ICON` maneuver mapping.
     */
    fun mapIconToManeuver(iconCode: Int): NavigationManeuver = when (iconCode) {
        2, 6 -> NavigationManeuver.TURN_LEFT
        3, 7 -> NavigationManeuver.TURN_RIGHT
        4, 21, 23, 25, 27 -> NavigationManeuver.SLIGHT_LEFT
        5, 22, 24, 26, 28 -> NavigationManeuver.SLIGHT_RIGHT
        8, 19 -> NavigationManeuver.U_TURN
        11, 12, 17, 18 -> NavigationManeuver.ROUNDABOUT
        15 -> NavigationManeuver.ARRIVE
        9, 10, 13, 14, 16, 20 -> NavigationManeuver.STRAIGHT
        else -> NavigationManeuver.STRAIGHT
    }

    /**
     * Converts a real Amap Auto `GuideUpdate` broadcast directly into our Android 16
     * `ParsedLiveUpdate` model with car-HUD telemetry, exact route progress, lane arrows,
     * and real TMC traffic segments.
     */
    fun buildLiveUpdate(
        guide: AmapAutoEvent.GuideUpdate,
        initialRouteMeters: Int,
        brandColorHex: String = "#1E88E5",
        laneDisplay: String? = null,
        trafficSegments: List<TrafficSegment> = emptyList(),
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): ParsedLiveUpdate {
        val isTerminal = guide.maneuver == NavigationManeuver.ARRIVE
        val effectiveLane = guide.inlineLaneDisplay ?: laneDisplay

        val maneuverDistSpaced = formatMetersSpaced(guide.segRemainDisMeters)
        val maneuverDistChip = formatMetersCompact(guide.segRemainDisMeters)
        val routeDistText = if (guide.routeRemainDisMeters > 0) {
            formatMetersChinese(guide.routeRemainDisMeters)
        } else null

        // Hero Line 1 (Bold Title): Exact next-turn distance (e.g. "180 m" / "1.2 km")
        val title = when {
            isTerminal -> "已到达目的地"
            guide.segRemainDisMeters > 0 -> maneuverDistSpaced
            else -> guide.maneuver.label
        }

        // Line 2 (Bold SubText): Upcoming road name + real lane arrows if approaching intersection!
        val primaryRoad = guide.nextRoadName ?: guide.curRoadName
        val subText = when {
            isTerminal -> "高德车机导航已到达"
            !primaryRoad.isNullOrBlank() && !effectiveLane.isNullOrBlank() -> "$primaryRoad · $effectiveLane"
            !primaryRoad.isNullOrBlank() -> primaryRoad
            !effectiveLane.isNullOrBlank() -> effectiveLane
            else -> null
        }

        // Line 3 (ContentText): Car-HUD telemetry ("18.4公里 33分 · 14:24到") + optional red lights
        val remainDurText = formatDurationChinese(guide.routeRemainTimeSec)
        val etaMillis = if (!isTerminal && guide.routeRemainTimeSec > 0) {
            nowMillis + guide.routeRemainTimeSec * 1000L
        } else null
        val etaClockText = etaMillis?.let {
            SimpleDateFormat("HH:mm", Locale.getDefault()).apply { this.timeZone = timeZone }
                .format(Date(it)) + "到"
        }

        val distAndDur = buildList {
            if (!routeDistText.isNullOrBlank()) add(routeDistText)
            if (!remainDurText.isNullOrBlank()) add(remainDurText)
        }.joinToString(" ")

        val contentText = buildList {
            if (isTerminal) {
                add("已到达目的地")
            } else {
                if (distAndDur.isNotBlank()) add(distAndDur)
                if (!etaClockText.isNullOrBlank()) add(etaClockText)
                if (guide.trafficLightNum > 0 && isEmpty()) {
                    add("${guide.trafficLightNum}个红绿灯")
                }
                if (isEmpty()) add("高德车机实时引导中")
            }
        }.joinToString(" · ")

        // Exact progress from ROUTE_ALL_DIS (or tracked max initial route distance)
        val baseline = maxOf(guide.routeAllDisMeters, initialRouteMeters, guide.routeRemainDisMeters)
        val progress = when {
            isTerminal -> 100
            baseline > 100 -> {
                val ratio = ((baseline - guide.routeRemainDisMeters).toDouble() / baseline.toDouble())
                    .coerceIn(0.0, 1.0)
                (ratio * 100.0).roundToInt().coerceIn(0, 99)
            }
            else -> 0
        }

        val shortChip = when {
            isTerminal -> "已到达"
            guide.segRemainDisMeters > 0 -> maneuverDistChip
            guide.routeRemainDisMeters > 0 -> formatMetersCompact(guide.routeRemainDisMeters)
            else -> "导航"
        }

        return ParsedLiveUpdate(
            orderKey = "${TargetPackages.AMAP_AUTO}:nav",
            packageName = TargetPackages.AMAP_AUTO,
            appDisplayName = "高德地图(车机)",
            category = AppCategory.NAVIGATION,
            brandColorHex = brandColorHex,
            stageId = if (isTerminal) "nav_arrived" else "nav_auto_live",
            stageLabel = guide.maneuver.label,
            progress = progress,
            title = title,
            contentText = contentText,
            subText = subText,
            shortCriticalText = shortChip,
            etaMillis = etaMillis,
            etaDisplay = etaClockText,
            distanceText = routeDistText,
            licensePlate = null,
            turnInstruction = "${maneuverDistChip}后${guide.maneuver.label}",
            maneuver = guide.maneuver,
            navigationMode = NavigationMode.DRIVING,
            maneuverDistanceText = maneuverDistChip,
            roadName = primaryRoad,
            trafficSegments = trafficSegments,
            segmentLengths = listOf(100),
            pointPositions = emptyList(),
            autoCancelDelaySeconds = if (isTerminal) 20 else 0,
            isTerminal = isTerminal
        )
    }

    fun formatMetersSpaced(meters: Int): String {
        val m = meters.coerceAtLeast(0)
        return if (m >= 1000) {
            val km = m / 1000.0
            if (km >= 10.0) "${km.roundToInt()} km" else String.format(Locale.US, "%.1f km", km).replace(".0 km", " km")
        } else {
            "$m m"
        }
    }

    fun formatMetersCompact(meters: Int): String {
        val m = meters.coerceAtLeast(0)
        return if (m >= 1000) {
            val km = m / 1000.0
            if (km >= 10.0) "${km.roundToInt()}km" else String.format(Locale.US, "%.1fkm", km).replace(".0km", "km")
        } else {
            "${m}m"
        }
    }

    fun formatMetersChinese(meters: Int): String {
        val m = meters.coerceAtLeast(0)
        return if (m >= 1000) {
            val km = m / 1000.0
            if (km >= 100.0) "${km.roundToInt()}公里" else String.format(Locale.US, "%.1f公里", km).replace(".0公里", "公里")
        } else {
            "${m}米"
        }
    }

    fun formatDurationChinese(seconds: Int): String? {
        if (seconds <= 0) return null
        val totalMinutes = ((seconds + 30) / 60).coerceAtLeast(1)
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return when {
            hours > 0 && mins > 0 -> "${hours}时${mins}分"
            hours > 0 -> "${hours}小时"
            else -> "${mins}分"
        }
    }

    private fun Map<String, Any?>.intValue(key: String): Int? = when (val v = this[key]) {
        is Int -> v
        is Long -> v.toInt()
        is Short -> v.toInt()
        is Byte -> v.toInt()
        is Double -> v.roundToInt()
        is Float -> v.roundToInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }

    private fun Map<String, Any?>.stringValue(key: String): String? = when (val v = this[key]) {
        is String -> v
        is CharSequence -> v.toString()
        else -> null
    }

    private fun Map<String, Any?>.boolValue(key: String): Boolean? = when (val v = this[key]) {
        is Boolean -> v
        is Int -> v != 0
        is String -> v.equals("true", ignoreCase = true) || v == "1"
        else -> null
    }

    private fun Map<String, Any?>.intArrayValue(key: String): IntArray? = when (val v = this[key]) {
        is IntArray -> v
        is ByteArray -> IntArray(v.size) { v[it].toInt() and 0xFF }
        is Array<*> -> v.mapNotNull { (it as? Number)?.toInt() }.takeIf { it.isNotEmpty() }?.toIntArray()
        else -> null
    }
}
