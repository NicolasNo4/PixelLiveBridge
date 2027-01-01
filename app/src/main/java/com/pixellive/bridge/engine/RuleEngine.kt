package com.pixellive.bridge.engine

import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.AppRuleConfig
import com.pixellive.bridge.data.model.NavigationManeuver
import com.pixellive.bridge.data.model.ParsedLiveUpdate
import com.pixellive.bridge.data.model.RawNotificationInput
import com.pixellive.bridge.data.model.StageRule
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

class RuleEngine(
    private val timeZone: TimeZone = TimeZone.getDefault()
) {
    private val navInitialMetersByOrder = ConcurrentHashMap<String, Double>()
    private val navModeByOrder = ConcurrentHashMap<String, com.pixellive.bridge.data.model.NavigationMode>()
    private val lastKnownLicensePlateByOrder = ConcurrentHashMap<String, String>()
    private val lastKnownVehicleInfoByOrder = ConcurrentHashMap<String, String>()
    private val lastKnownMerchantByOrder = ConcurrentHashMap<String, String>()
    private val orderVirtualStartByOrder = ConcurrentHashMap<String, Long>()

    fun parse(
        input: RawNotificationInput,
        rule: AppRuleConfig,
        nowMillis: Long = System.currentTimeMillis(),
        isSimulation: Boolean = false
    ): ParsedLiveUpdate? {
        if (!rule.enabled) return null
        val fullText = input.combinedText.trim()
        if (fullText.isBlank() && !(rule.category == AppCategory.NAVIGATION && input.isOngoing)) {
            return null
        }

        val orderKey = buildOrderKey(input, rule, isSimulation)

        return when (rule.category) {
            AppCategory.NAVIGATION -> parseNavigation(orderKey, input, rule, fullText, nowMillis)
            AppCategory.DELIVERY -> parseDelivery(orderKey, input, rule, fullText, nowMillis)
            AppCategory.RIDE_HAILING -> parseRideHailing(orderKey, input, rule, fullText, nowMillis)
            AppCategory.TRAIN, AppCategory.FLIGHT -> null
        }?.let { parsed ->
            if (isSimulation) parsed.copy(isSimulation = true) else parsed
        }
    }

    fun clearSessionState(orderKey: String) {
        navInitialMetersByOrder.remove(orderKey)
        navModeByOrder.remove(orderKey)
        lastKnownLicensePlateByOrder.remove(orderKey)
        lastKnownVehicleInfoByOrder.remove(orderKey)
        lastKnownMerchantByOrder.remove(orderKey)
        orderVirtualStartByOrder.remove(orderKey)
    }

    private fun buildOrderKey(
        input: RawNotificationInput,
        rule: AppRuleConfig,
        isSimulation: Boolean
    ): String {
        val base = when (rule.category) {
            AppCategory.NAVIGATION -> "${rule.packageName}:nav"
            AppCategory.RIDE_HAILING -> "${rule.packageName}:ride"
            AppCategory.DELIVERY -> "${rule.packageName}:active"
            AppCategory.TRAIN, AppCategory.FLIGHT -> "${rule.packageName}:trip"
        }
        return if (isSimulation) "sim:$base" else base
    }

    private fun parseNavigation(
        orderKey: String,
        input: RawNotificationInput,
        rule: AppRuleConfig,
        fullText: String,
        nowMillis: Long
    ): ParsedLiveUpdate? {
        // Ignore non-navigation promos from Amap if not ongoing and no navigation signals
        val isNavCategory = input.category.equals("navigation", ignoreCase = true) ||
            input.category.equals("service", ignoreCase = true) ||
            input.category.equals("progress", ignoreCase = true)

        val maneuver = detectNavigationManeuver(fullText)
        val detectedMode = detectNavigationMode(fullText)
        val navMode = if (detectedMode != com.pixellive.bridge.data.model.NavigationMode.UNKNOWN) {
            navModeByOrder[orderKey] = detectedMode
            detectedMode
        } else {
            navModeByOrder[orderKey] ?: com.pixellive.bridge.data.model.NavigationMode.DRIVING
        }
        val turnInstruction = extractRegexFirst(fullText, rule.turnInstructionRegex)
        val maneuverDistance = extractManeuverDistance(fullText, maneuver)
        val remainingDistance = extractRemainingNavDistance(fullText, rule.distanceRegex, maneuverDistance)
        val remainingDuration = extractCompactNavDuration(fullText)
        val roadName = extractRoadName(fullText)
        val eta = EtaTimeParser.extractEta(
            text = fullText,
            etaTimeRegexPattern = rule.etaTimeRegex,
            etaMinutesRegexPattern = rule.etaMinutesRegex,
            nowMillis = nowMillis,
            timeZone = timeZone
        )
        val matchedStage = matchHighestPriorityStage(fullText, rule.stages)

        val hasNavKeywords = fullText.contains("导航") ||
            fullText.contains("路线") ||
            fullText.contains("目的地") ||
            maneuver != NavigationManeuver.UNKNOWN

        val shouldBridge = turnInstruction != null ||
            remainingDistance != null ||
            maneuverDistance != null ||
            eta != null ||
            matchedStage != null ||
            (input.isOngoing && (hasNavKeywords || isNavCategory || fullText.contains("高德")))

        if (!shouldBridge) {
            return null
        }

        val isTerminal = matchedStage?.progress == 100 || maneuver == NavigationManeuver.ARRIVE
        val effectiveManeuver = if (isTerminal) NavigationManeuver.ARRIVE else maneuver

        val progress = when {
            isTerminal -> {
                navInitialMetersByOrder.remove(orderKey)
                navModeByOrder.remove(orderKey)
                100
            }
            remainingDistance != null -> {
                val initial = navInitialMetersByOrder.compute(orderKey) { _, existing ->
                    if (existing == null || remainingDistance.meters > existing) {
                        remainingDistance.meters
                    } else {
                        existing
                    }
                } ?: remainingDistance.meters
                if (initial > 100.0) {
                    val ratio = ((initial - remainingDistance.meters) / initial).coerceIn(0.0, 1.0)
                    (ratio * 100.0).roundToInt().coerceIn(0, 98)
                } else {
                    matchedStage?.progress ?: 95
                }
            }
            input.progress in 0..input.progressMax && input.progressMax > 0 -> {
                ((input.progress.toFloat() / input.progressMax.toFloat()) * 100f)
                    .roundToInt().coerceIn(0, 99)
            }
            matchedStage != null -> matchedStage.progress
            else -> 0
        }

        // Hero Line 1 (Bold Title): Spotlight CORE distance (e.g. "20 m" / "1 km")
        val title = buildNavTitle(
            maneuver = effectiveManeuver,
            maneuverDistance = maneuverDistance,
            turnInstruction = turnInstruction
        )

        // Line 2 (Bold SubText): Upcoming turn road name
        val subText = when {
            !roadName.isNullOrBlank() -> roadName
            isTerminal -> "已到达目的地"
            else -> null
        }

        // Line 3 (ContentText): Clean car-HUD telemetry ("123公里 2时38分 · 18:09到"), no battery or redundant labels
        val distAndDur = buildList {
            if (remainingDistance != null) add(remainingDistance.displayText)
            if (!remainingDuration.isNullOrBlank()) add(remainingDuration)
        }.joinToString(" ")

        val etaClockShort = eta?.displayLabel
            ?.removePrefix("预计 ")
            ?.removePrefix("约")
            ?.let { if (it.contains(":")) "${it}到" else it }

        val contentText = buildList {
            if (distAndDur.isNotBlank()) add(distAndDur)
            if (!etaClockShort.isNullOrBlank()) add(etaClockShort)
            if (isEmpty()) {
                add("路线引导已开启")
            }
        }.joinToString(" · ")

        val shortChip = when {
            isTerminal -> "已到达"
            !maneuverDistance.isNullOrBlank() -> maneuverDistance
                .replace("公里", "km")
                .replace("米", "m")
            remainingDistance != null -> remainingDistance.displayText
                .replace("公里", "km")
                .replace("米", "m")
            else -> "导航"
        }

        return ParsedLiveUpdate(
            orderKey = orderKey,
            packageName = rule.packageName,
            appDisplayName = rule.displayName,
            category = rule.category,
            brandColorHex = rule.brandColorHex,
            stageId = matchedStage?.id ?: "nav_live",
            stageLabel = if (effectiveManeuver != NavigationManeuver.UNKNOWN) {
                effectiveManeuver.label
            } else {
                matchedStage?.label ?: "导航中"
            },
            progress = progress,
            title = title,
            contentText = contentText,
            subText = subText,
            shortCriticalText = shortChip,
            etaMillis = if (isTerminal) null else eta?.epochMillis,
            etaDisplay = if (isTerminal) null else eta?.displayLabel,
            distanceText = remainingDistance?.displayText ?: maneuverDistance,
            licensePlate = null,
            turnInstruction = turnInstruction ?: effectiveManeuver.label,
            maneuver = effectiveManeuver,
            navigationMode = navMode,
            maneuverDistanceText = maneuverDistance,
            roadName = roadName,
            segmentLengths = rule.segmentLengths,
            pointPositions = rule.pointPositions,
            autoCancelDelaySeconds = matchedStage?.autoCancelDelaySeconds ?: if (isTerminal) 60 else 0,
            isTerminal = isTerminal
        )
    }

    fun detectNavigationMode(text: String): com.pixellive.bridge.data.model.NavigationMode {
        return when {
            text.contains("步行") || text.contains("移到开阔地带") || text.contains("AR导航") || text.contains("走的对吗") ->
                com.pixellive.bridge.data.model.NavigationMode.WALKING
            text.contains("骑行") || text.contains("骑车") ->
                com.pixellive.bridge.data.model.NavigationMode.CYCLING
            text.contains("驾车") || text.contains("高速") || text.contains("车道") || text.contains("限速") || text.contains("拥堵") ->
                com.pixellive.bridge.data.model.NavigationMode.DRIVING
            else -> com.pixellive.bridge.data.model.NavigationMode.UNKNOWN
        }
    }

    private fun buildNavTitle(
        maneuver: NavigationManeuver,
        maneuverDistance: String?,
        turnInstruction: String?
    ): String {
        if (maneuver == NavigationManeuver.ARRIVE) {
            return if (!maneuverDistance.isNullOrBlank()) {
                formatSpacedDistance(maneuverDistance)
            } else {
                "已到达目的地"
            }
        }
        if (!maneuverDistance.isNullOrBlank()) {
            return formatSpacedDistance(maneuverDistance)
        }
        if (maneuver != NavigationManeuver.UNKNOWN) {
            return maneuver.label
        }
        if (!turnInstruction.isNullOrBlank()) {
            return turnInstruction
        }
        return "高德导航"
    }

    private fun formatSpacedDistance(raw: String): String {
        return raw.trim()
            .replace(Regex("""(\d+\.?\d*)\s*(公里|km|米|m)""", RegexOption.IGNORE_CASE), "$1 $2")
    }

    fun detectNavigationManeuver(text: String): NavigationManeuver {
        val lower = text.lowercase()
        return when {
            text.contains("已到达目的地") || text.contains("到达目的地") || text.contains("即将到达") ->
                NavigationManeuver.ARRIVE
            text.contains("掉头") || text.contains("调头") || lower.contains("u_turn") || lower.contains("uturn") ->
                NavigationManeuver.U_TURN
            text.contains("环岛") || lower.contains("roundabout") ->
                NavigationManeuver.ROUNDABOUT
            text.contains("左前方") || text.contains("靠左") || text.contains("向左前方") || lower.contains("slight_left") ->
                NavigationManeuver.SLIGHT_LEFT
            text.contains("右前方") || text.contains("靠右") || text.contains("向右前方") || lower.contains("slight_right") ->
                NavigationManeuver.SLIGHT_RIGHT
            text.contains("左转") || text.contains("左拐") || text.contains("向左") || lower.contains("turn_left") ->
                NavigationManeuver.TURN_LEFT
            text.contains("右转") || text.contains("右拐") || text.contains("向右") || lower.contains("turn_right") ->
                NavigationManeuver.TURN_RIGHT
            text.contains("并入") || text.contains("进入主路") || text.contains("进入辅路") || text.contains("驶入") ->
                NavigationManeuver.MERGE
            text.contains("直行") || text.contains("沿当前") || text.contains("向前走") || lower.contains("straight") ->
                NavigationManeuver.STRAIGHT
            else -> NavigationManeuver.UNKNOWN
        }
    }

    private fun extractManeuverDistance(text: String, maneuver: NavigationManeuver = NavigationManeuver.UNKNOWN): String? {
        // 1. Explicit turn distance like "前方 300米 左转" or "20 米后" (Amap splits "20" and "米后" across views)
        val m = MANEUVER_DISTANCE_REGEX.find(text)
        if (m != null) {
            return formatCompactDistance(m.groupValues[1])
        }
        val afterMatch = AFTER_DISTANCE_REGEX.find(text)
        if (afterMatch != null) {
            return formatCompactDistance(afterMatch.groupValues[1])
        }
        // 2. Fallback: if there are two distinct distances (e.g. "19m" and "222米"),
        // the smaller distance not preceded by "剩余/全程/还剩" is the next maneuver distance.
        val all = GENERIC_DISTANCE_REGEX.findAll(text).mapNotNull { match ->
            val prefixStart = (match.range.first - 4).coerceAtLeast(0)
            val prefix = text.substring(prefixStart, match.range.first)
            if (prefix.contains("剩余") || prefix.contains("全程") || prefix.contains("还剩")) {
                null
            } else {
                val raw = formatCompactDistance(match.groupValues[1])
                val meters = EtaTimeParser.normalizeMeters(raw) ?: return@mapNotNull null
                raw to meters
            }
        }.toList()

        if (all.size >= 2) {
            return all.minByOrNull { it.second }?.first
        }
        // 3. Driving banner with single distance + detected turn arrow (e.g. "[↰ 19m 元庆路]")
        if (all.size == 1 && maneuver != NavigationManeuver.UNKNOWN) {
            return all.first().first
        }
        return null
    }

    private fun extractRemainingNavDistance(
        text: String,
        distanceRegexPattern: String,
        maneuverDistance: String?
    ): ParsedDistance? {
        val explicit = EtaTimeParser.extractDistance(text, distanceRegexPattern)
        if (explicit != null) return explicit

        // Amap bottom bar format: "4分钟 223米 12:13到达" or "1分钟 222米"
        val bottomBarMatch = BOTTOM_BAR_REMAINING_DISTANCE_REGEX.find(text)
        if (bottomBarMatch != null) {
            val raw = formatCompactDistance(bottomBarMatch.groupValues[1])
            val meters = EtaTimeParser.normalizeMeters(raw)
            if (meters != null) {
                return ParsedDistance(raw, meters)
            }
        }

        // Otherwise pick the largest distance in text as remaining route distance
        val all = GENERIC_DISTANCE_REGEX.findAll(text).mapNotNull { match ->
            val raw = formatCompactDistance(match.groupValues[1])
            val meters = EtaTimeParser.normalizeMeters(raw) ?: return@mapNotNull null
            ParsedDistance(raw, meters)
        }.toList()

        if (all.size >= 2) {
            return all.maxByOrNull { it.meters }
        }
        if (all.size == 1 && all[0].displayText != maneuverDistance) {
            return all[0]
        }
        return null
    }

    private fun extractCompactNavDuration(text: String): String? {
        val hm = NAV_HOUR_MIN_REGEX.find(text)
        if (hm != null) {
            val h = hm.groupValues[1]
            val m = hm.groupValues[2]
            return if (m.isNotBlank()) "${h}时${m}分" else "${h}小时"
        }
        val mins = NAV_MINUTES_ONLY_REGEX.find(text)?.groupValues?.getOrNull(1)
        if (!mins.isNullOrBlank()) {
            return "${mins}分"
        }
        return null
    }

    private fun extractRoadName(text: String): String? {
        val prefixed = ROAD_NAME_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!prefixed.isNullOrBlank() && prefixed.length in 2..14) return prefixed

        // Prioritize the upcoming turn road right next to distance in Amap's top banner (e.g. "1 km 攀高路")
        val afterDistance = DISTANCE_ROAD_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!afterDistance.isNullOrBlank() && afterDistance.length in 2..12) return afterDistance

        // Fallback: standalone Chinese road names like "北四环西路"
        val standalone = STANDALONE_ROAD_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!standalone.isNullOrBlank() && standalone.length in 2..12) return standalone
        return null
    }

    private fun formatCompactDistance(raw: String): String {
        return raw.replace(" ", "")
            .replace("千米", "公里")
            .replace("KM", "km")
            .replace("M", "m")
    }

    fun isMarketingNoise(fullText: String, isOngoing: Boolean): Boolean {
        // Never treat a notification with a valid Chinese license plate as marketing noise
        if (DEFAULT_PLATE_FALLBACK_REGEX.containsMatchIn(fullText)) {
            return false
        }
        if (MARKETING_NOISE_REGEX.containsMatchIn(fullText) &&
            !STRONG_ORDER_VERB_REGEX.containsMatchIn(fullText)
        ) {
            return true
        }
        if (!isOngoing && !ORDER_LIFECYCLE_VERB_REGEX.containsMatchIn(fullText)) {
            return true
        }
        return false
    }

    private fun parseDelivery(
        orderKey: String,
        input: RawNotificationInput,
        rule: AppRuleConfig,
        fullText: String,
        nowMillis: Long
    ): ParsedLiveUpdate? {
        if (isMarketingNoise(fullText, input.isOngoing)) return null

        if (ORDER_CANCELLED_REGEX.containsMatchIn(fullText)) {
            lastKnownMerchantByOrder.remove(orderKey)
            return ParsedLiveUpdate(
                orderKey = orderKey,
                packageName = rule.packageName,
                appDisplayName = rule.displayName,
                category = rule.category,
                brandColorHex = rule.brandColorHex,
                stageId = "delivery_cancelled",
                stageLabel = "订单已取消",
                progress = 100,
                title = "订单已取消",
                contentText = "该外卖订单已取消或退款，15秒后自动清除",
                subText = extractMerchantName(fullText, input.title) ?: rule.displayName,
                shortCriticalText = "已取消",
                etaMillis = null,
                etaDisplay = null,
                distanceText = null,
                licensePlate = null,
                turnInstruction = null,
                segmentLengths = rule.segmentLengths,
                pointPositions = emptyList(),
                autoCancelDelaySeconds = 15,
                isTerminal = true
            )
        }

        val rawMatchedStage = matchHighestPriorityStage(fullText, rule.stages) ?: return null
        val eta = EtaTimeParser.extractEta(
            text = fullText,
            etaTimeRegexPattern = rule.etaTimeRegex,
            etaMinutesRegexPattern = rule.etaMinutesRegex,
            nowMillis = nowMillis,
            timeZone = timeZone
        )
        val distance = EtaTimeParser.extractDistance(fullText, rule.distanceRegex)
        // Promote "配送中" -> "即将送达" automatically ONLY when the rider is genuinely close (<= 500m)
        val matchedStage = if (rawMatchedStage.id == "delivery_delivering" &&
            distance != null && distance.meters in 1.0..500.0
        ) {
            rule.stages.firstOrNull { it.id == "delivery_arriving" } ?: rawMatchedStage
        } else {
            rawMatchedStage
        }
        val extractedMerchant = extractMerchantName(fullText, input.title)
        if (!extractedMerchant.isNullOrBlank()) {
            lastKnownMerchantByOrder[orderKey] = extractedMerchant
        }
        val merchant = extractedMerchant ?: lastKnownMerchantByOrder[orderKey]
        val isTerminal = matchedStage.progress >= 100
        if (isTerminal) {
            lastKnownMerchantByOrder.remove(orderKey)
        }

        // Clean Hero Title: spotlight stage + distance (no redundant "美团 ·" or "进度%")
        val title = buildString {
            append(matchedStage.label)
            if (!isTerminal && distance != null) {
                append(" · 距您")
                append(distance.displayText)
            }
        }

        val subText = merchant ?: rule.displayName

        val contentText = buildList {
            if (!isTerminal && eta != null) add("${eta.displayLabel}送达")
            if (isTerminal) add("外卖已送达，祝您用餐愉快")
            if (isEmpty() && input.text.isNotBlank()) add(input.text)
        }.distinct().joinToString(" · ").ifBlank { matchedStage.label }

        val shortChip = when {
            isTerminal -> "已送达"
            distance != null -> distance.displayText.replace("公里", "km").replace("米", "m")
            else -> matchedStage.label
        }

        return ParsedLiveUpdate(
            orderKey = orderKey,
            packageName = rule.packageName,
            appDisplayName = rule.displayName,
            category = rule.category,
            brandColorHex = rule.brandColorHex,
            stageId = matchedStage.id,
            stageLabel = matchedStage.label,
            progress = matchedStage.progress.coerceIn(0, 100),
            title = title,
            contentText = contentText,
            subText = subText,
            shortCriticalText = shortChip,
            etaMillis = if (isTerminal) null else eta?.epochMillis,
            etaDisplay = if (isTerminal) null else eta?.displayLabel,
            distanceText = distance?.displayText,
            licensePlate = null,
            vehicleInfo = null,
            merchantName = merchant,
            turnInstruction = null,
            segmentLengths = rule.segmentLengths,
            pointPositions = emptyList(),
            autoCancelDelaySeconds = matchedStage.autoCancelDelaySeconds,
            isTerminal = isTerminal
        )
    }

    private fun parseRideHailing(
        orderKey: String,
        input: RawNotificationInput,
        rule: AppRuleConfig,
        fullText: String,
        nowMillis: Long
    ): ParsedLiveUpdate? {
        if (isMarketingNoise(fullText, input.isOngoing)) return null

        if (ORDER_CANCELLED_REGEX.containsMatchIn(fullText)) {
            lastKnownLicensePlateByOrder.remove(orderKey)
            lastKnownVehicleInfoByOrder.remove(orderKey)
            return ParsedLiveUpdate(
                orderKey = orderKey,
                packageName = rule.packageName,
                appDisplayName = rule.displayName,
                category = rule.category,
                brandColorHex = rule.brandColorHex,
                stageId = "ride_cancelled",
                stageLabel = "行程已取消",
                progress = 100,
                title = "${rule.displayName} · 行程已取消",
                contentText = "该打车订单已取消，15秒后自动清除",
                subText = null,
                shortCriticalText = "已取消",
                etaMillis = null,
                etaDisplay = null,
                distanceText = null,
                licensePlate = null,
                turnInstruction = null,
                segmentLengths = rule.segmentLengths,
                pointPositions = emptyList(),
                autoCancelDelaySeconds = 15,
                isTerminal = true
            )
        }

        val rawExtractedPlate = extractRegexFirst(fullText, rule.licensePlateRegex)
            ?: DEFAULT_PLATE_FALLBACK_REGEX.find(fullText)?.value
        val extractedPlate = rawExtractedPlate
            ?.replace(Regex("[·•\\-\\s]"), "")
            ?.uppercase()
            ?.takeIf { it.length in 7..8 }

        val extractedVehicle = extractVehicleInfo(fullText)
        val eta = EtaTimeParser.extractEta(
            text = fullText,
            etaTimeRegexPattern = rule.etaTimeRegex,
            etaMinutesRegexPattern = rule.etaMinutesRegex,
            nowMillis = nowMillis,
            timeZone = timeZone
        )
        val distance = EtaTimeParser.extractDistance(fullText, rule.distanceRegex)

        val matchedStage = matchHighestPriorityStage(fullText, rule.stages) ?: run {
            // Fallback: many real Didi notifications only show "粤B·12345 白色丰田雷凌 / 预计3分钟到达"
            // without explicitly saying "司机已接单". If a valid license plate + ride clue is present,
            // classify as pickup stage instead of silently dropping!
            if (extractedPlate != null && (distance != null || eta != null || extractedVehicle != null || RIDE_FALLBACK_HINT_REGEX.containsMatchIn(fullText))) {
                rule.stages.firstOrNull { it.id == "ride_pickup" }
                    ?: rule.stages.firstOrNull { it.progress in 30..60 }
                    ?: return null
            } else {
                return null
            }
        }

        if (!extractedPlate.isNullOrBlank()) {
            lastKnownLicensePlateByOrder[orderKey] = extractedPlate
        }
        val plate = extractedPlate ?: lastKnownLicensePlateByOrder[orderKey]

        if (!extractedVehicle.isNullOrBlank()) {
            lastKnownVehicleInfoByOrder[orderKey] = extractedVehicle
        }
        val vehicleInfo = extractedVehicle ?: lastKnownVehicleInfoByOrder[orderKey]

        val isTerminal = matchedStage.progress >= 100
        if (isTerminal) {
            lastKnownLicensePlateByOrder.remove(orderKey)
            lastKnownVehicleInfoByOrder.remove(orderKey)
        }

        // Giant prominent license plate right in Hero Title (e.g. "京A·D88666 · 司机赶来中")
        val formattedPlate = plate?.let { formatPlateWithDot(it) }
        val title = if (!formattedPlate.isNullOrBlank()) {
            "$formattedPlate · ${matchedStage.label}"
        } else {
            "${rule.displayName} · ${matchedStage.label}"
        }

        // Vehicle color & body style are now shown visually via the right-side 3/4 car model icon
        val subText: String? = null

        // Core telemetry: distance + ETA
        val contentText = buildList {
            if (!isTerminal && distance != null) add("距您${distance.displayText}")
            if (!isTerminal && eta != null) add(eta.displayLabel)
            if (isTerminal) add("行程已结束，请携带好随身物品")
            if (isEmpty() && input.text.isNotBlank()) add(input.text)
        }.distinct().joinToString(" · ").ifBlank { matchedStage.label }

        val shortChip = when {
            isTerminal -> "已到达"
            !plate.isNullOrBlank() -> plate
            distance != null -> distance.displayText.replace("公里", "km").replace("米", "m")
            else -> matchedStage.label
        }

        return ParsedLiveUpdate(
            orderKey = orderKey,
            packageName = rule.packageName,
            appDisplayName = rule.displayName,
            category = rule.category,
            brandColorHex = rule.brandColorHex,
            stageId = matchedStage.id,
            stageLabel = matchedStage.label,
            progress = matchedStage.progress.coerceIn(0, 100),
            title = title,
            contentText = contentText,
            subText = subText,
            shortCriticalText = shortChip,
            etaMillis = if (isTerminal) null else eta?.epochMillis,
            etaDisplay = if (isTerminal) null else eta?.displayLabel,
            distanceText = distance?.displayText,
            licensePlate = plate,
            vehicleInfo = vehicleInfo,
            merchantName = null,
            turnInstruction = null,
            segmentLengths = rule.segmentLengths,
            pointPositions = emptyList(),
            autoCancelDelaySeconds = matchedStage.autoCancelDelaySeconds,
            isTerminal = isTerminal
        )
    }

    fun extractVehicleInfo(text: String): String? {
        // 1. Color + brand/model (e.g. "白色比亚迪秦PLUS", "银色广汽埃安S", "黑色极氪009")
        val colorModel = VEHICLE_COLOR_MODEL_REGEX.find(text)?.value?.trim()
        if (!colorModel.isNullOrBlank()) return colorModel
        // 2. Brand + model without color (e.g. "比亚迪秦PLUS", "广汽埃安S")
        val brandModel = VEHICLE_BRAND_MODEL_REGEX.find(text)?.value?.trim()
        if (!brandModel.isNullOrBlank()) return brandModel
        return null
    }

    private fun extractMerchantName(text: String, notificationTitle: String = ""): String? {
        val genericWords = setOf(
            "商家", "商户", "您的", "订单", "骑手", "外卖", "门店", "餐厅", "店铺", "商品",
            "美团", "美团外卖", "美团买药", "美团闪购", "饿了么", "淘宝闪购", "系统通知", "订单通知"
        )
        val bracketed = MERCHANT_BRACKET_REGEX.findAll(text)
            .mapNotNull { it.groupValues.getOrNull(1)?.trim() }
            .firstOrNull { it.length in 2..20 && it !in genericWords }
        if (!bracketed.isNullOrBlank()) return bracketed

        val storeSuffix = MERCHANT_STORE_REGEX.findAll(text)
            .mapNotNull { it.groupValues.getOrNull(1)?.trim() }
            .firstOrNull { it.length in 2..20 && it !in genericWords }
        if (!storeSuffix.isNullOrBlank()) return storeSuffix

        // Real Meituan / Flash / Medicine notifications often put the exact store name in EXTRA_TITLE
        // (e.g. "海王星辰(博印名邸店.隐形眼镜)" or "瑞幸咖啡(中关村店)")
        val cleanTitle = notificationTitle.trim()
        if (cleanTitle.length in 2..24 &&
            cleanTitle !in genericWords &&
            !GENERIC_STATUS_TITLE_REGEX.containsMatchIn(cleanTitle)
        ) {
            return cleanTitle
        }
        return null
    }

    private fun formatPlateWithDot(plate: String): String {
        val clean = plate.replace("·", "").replace(" ", "").trim()
        return if (clean.length >= 7) {
            "${clean.substring(0, 2)}·${clean.substring(2)}"
        } else {
            clean
        }
    }

    private fun matchHighestPriorityStage(fullText: String, stages: List<StageRule>): StageRule? {
        return stages
            .sortedByDescending { it.progress }
            .firstOrNull { stage ->
                stage.keywords.any { keyword ->
                    keyword.isNotBlank() && fullText.contains(keyword, ignoreCase = true)
                }
            }
    }

    private fun extractRegexFirst(text: String, pattern: String): String? {
        if (pattern.isBlank()) return null
        val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull() ?: return null
        val match = regex.find(text) ?: return null
        return if (match.groupValues.size > 1 && match.groupValues[1].isNotBlank()) {
            match.groupValues[1].trim()
        } else {
            match.value.trim()
        }
    }

    companion object {
        private val MANEUVER_DISTANCE_REGEX = Regex(
            """(?:前方\s*)?(\d+\.?\d*\s*(?:公里|千米|km|米|m))\s*(?:后)?\s*(?:左前方|右前方|左转|左拐|右转|右拐|直行|掉头|调头|靠左|靠右|进入|驶入|环岛|到达)""",
            RegexOption.IGNORE_CASE
        )
        private val AFTER_DISTANCE_REGEX = Regex(
            """(\d+\.?\d*\s*(?:公里|千米|km|米|m))\s*后""",
            RegexOption.IGNORE_CASE
        )
        private val BOTTOM_BAR_REMAINING_DISTANCE_REGEX = Regex(
            """(?:分钟|小时)\s*(\d+\.?\d*\s*(?:公里|千米|km|米|m))""",
            RegexOption.IGNORE_CASE
        )
        private val NAV_HOUR_MIN_REGEX = Regex("""(\d{1,2})\s*(?:小时|时)\s*(\d{1,2})?\s*分?""")
        private val NAV_MINUTES_ONLY_REGEX = Regex("""(?<!\d)(\d{1,3})\s*分钟""")
        private val GENERIC_DISTANCE_REGEX = Regex(
            """(\d+\.?\d*\s*(?:公里|千米|km|米|m))""",
            RegexOption.IGNORE_CASE
        )
        private val ROAD_NAME_REGEX = Regex(
            """(?:进入|驶入|沿)\s*([^\s，,。·|]{2,14})"""
        )
        private val DISTANCE_ROAD_REGEX = Regex(
            """\d+\.?\d*\s*(?:公里|千米|km|米|m)\s+([\u4e00-\u9fa5]{2,10}(?:大道|高速|高架|环路|隧道|路|街|巷|桥))""",
            RegexOption.IGNORE_CASE
        )
        private val STANDALONE_ROAD_REGEX = Regex(
            """([\u4e00-\u9fa5]{2,10}(?:大道|高速|高架|环路|隧道|路|街|巷|桥))"""
        )
        private val VEHICLE_COLOR_MODEL_REGEX = Regex(
            """[白黑银灰红蓝绿金棕紫橙黄]色\s*[\u4e00-\u9fa5A-Za-z0-9·\-]{2,14}(?:\s*[A-Za-z0-9]{1,5})?"""
        )
        private val VEHICLE_BRAND_MODEL_REGEX = Regex(
            """(?:比亚迪|广汽埃安|埃安|荣威|大众|丰田|本田|日产|特斯拉|小米|蔚来|小鹏|理想|极氪|红旗|吉利|长安|奇瑞|北汽|现代|起亚|别克|雪佛兰|宝马|奔驰|奥迪|曹操|几何|深蓝|哪吒|零跑|问界|智界|极狐|启辰|传祺|东风|五菱|宝骏)[\u4e00-\u9fa5A-Za-z0-9·\-]{1,10}"""
        )
        private val MERCHANT_BRACKET_REGEX = Regex("""【([^】]{2,20})】""")
        private val MERCHANT_STORE_REGEX = Regex("""([\u4e00-\u9fa5A-Za-z0-9]{2,12}(?:\([^)]{2,10}\))?)已接单""")
        private val GENERIC_STATUS_TITLE_REGEX = Regex(
            """(已接单|备餐|出餐|取餐|配送|送达|送出|已完成|已取消|已放至|外卖柜|正在|即将|骑手|小哥|订单|通知|提醒|支付|退款)"""
        )
        private val MARKETING_NOISE_REGEX = Regex(
            """(红包|神券|满减|立减|限时|签到|活动|特惠活动|限时特惠|特惠券|免费领|大额券|邀请好友|借钱|买菜|拼好饭广告|优惠券|返现|下单立省|外卖节|领券)"""
        )
        private val STRONG_ORDER_VERB_REGEX = Regex(
            """(骑手|小哥|配送员|司机|师傅|上车点|备餐|出餐|拣货|打包|取餐|配送|派送|送出|飞奔|正赶往|正赶来|已到达|已送达|行程中|已接单|距您|距离您|已取消|已退款|正在呼叫|呼叫中|派单中|为您派单|快车|专车|顺风车|出租车)"""
        )
        private val ORDER_LIFECYCLE_VERB_REGEX = Regex(
            """(接单|出餐|备餐|拣货|打包|取餐|配送|派送|送出|送达|呼叫|赶来|到达|上车|行程|取消|派单|骑手|小哥|配送员|司机|师傅|距您|距离您|退款|已完成|下单|更换司机|改派|放至|外卖柜|支付|快车|专车|签收|飞奔)"""
        )
        private val ORDER_CANCELLED_REGEX = Regex(
            """(订单已取消|已取消订单|行程已取消|已退单|退款成功|订单已退款|订单关闭)"""
        )
        private val DEFAULT_PLATE_FALLBACK_REGEX = Regex(
            """[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼使领][A-Z][·•\-\s]?[A-HJ-NP-Z0-9]{4,5}[A-HJ-NP-Z0-9挂学警港澳]"""
        )
        private val RIDE_FALLBACK_HINT_REGEX = Regex(
            """(距您|距离|分钟|上车|到达|快车|专车|出租车|顺风车|师傅|司机|接驾|行程|预计|候车)"""
        )
    }
}
