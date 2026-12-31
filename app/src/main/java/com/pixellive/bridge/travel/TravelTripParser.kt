package com.pixellive.bridge.travel

import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.ScheduledTrip
import com.pixellive.bridge.data.model.TripType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class TripParseOutcome(
    val trip: ScheduledTrip? = null,
    val cancelledCode: String? = null,
    val partialUpdateCode: String? = null,
    val gate: String? = null,
    val checkInCounter: String? = null,
    val seat: String? = null,
    val terminal: String? = null,
    val statusNote: String? = null
)

/**
 * Pure-Kotlin multi-source parser for:
 * - 铁路12306 SMS & App notifications (ticket purchase, gate assignment, delay, refund/cancel)
 * - 携程旅行 SMS & App notifications (both train tickets and flights)
 * - Major Chinese & international airline SMS / 航旅纵横 / 飞常准 / 去哪儿 / Google Calendar events
 */
object TravelTripParser {

    fun parseText(
        rawText: String,
        referenceTimeMillis: Long = System.currentTimeMillis(),
        sourceLabel: String = "自动识别",
        sourcePackage: String? = null,
        timeZone: TimeZone = TimeZone.getDefault()
    ): TripParseOutcome? {
        val text = rawText.replace("\r", " ").replace("\n", " ").replace(Regex("\\s+"), " ").trim()
        if (text.length < 8) return null

        val trainCode = extractTrainCode(text)
        val flightCode = extractFlightCode(text)
        if (trainCode == null && flightCode == null) return null

        val isRefundOrCancel = REFUND_KEYWORDS.any { text.contains(it) }
        val isTrain = when {
            trainCode != null && flightCode == null -> true
            flightCode != null && trainCode == null -> false
            // Both regexes matched (rare): decide by strong domain keywords
            else -> text.contains("次") || text.contains("车厢") || text.contains("检票口") || text.contains("12306")
        }

        val code = if (isTrain) trainCode!! else flightCode!!
        if (isRefundOrCancel) {
            return TripParseOutcome(cancelledCode = code)
        }

        val gate = if (isTrain) extractTrainGate(text) else extractFlightGate(text)
        val checkInCounter = if (!isTrain) extractCheckInCounter(text) else null
        val seat = if (isTrain) extractTrainSeat(text) else extractFlightSeat(text)
        val terminal = if (!isTrain) extractTerminal(text) else null
        val statusNote = extractStatusNote(text, isTrain)

        val departureMillis = extractDepartureTimeMillis(text, referenceTimeMillis, timeZone)
        val resolvedSourcePkg = sourcePackage ?: inferSourcePackage(text, isTrain)
        val resolvedSourceLabel = inferSourceLabel(text, sourceLabel, resolvedSourcePkg)

        // If this is a live gate/delay/boarding update notification without a full departure timestamp,
        // return a partialUpdate so TripScheduleStore can merge it into an existing stored trip!
        if (departureMillis == null) {
            if (gate != null || checkInCounter != null || seat != null || terminal != null || statusNote != null) {
                return TripParseOutcome(
                    partialUpdateCode = code,
                    gate = gate,
                    checkInCounter = checkInCounter,
                    seat = seat,
                    terminal = terminal,
                    statusNote = statusNote
                )
            }
            return null
        }

        val (origin, destination) = if (isTrain) {
            extractTrainRoute(text)
        } else {
            extractFlightRoute(text, terminal)
        }

        val dayTag = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            this.timeZone = timeZone
        }.format(Date(departureMillis))
        val tripId = "${if (isTrain) "train" else "flight"}:${code}:$dayTag"

        return TripParseOutcome(
            trip = ScheduledTrip(
                id = tripId,
                type = if (isTrain) TripType.TRAIN else TripType.FLIGHT,
                code = code,
                sourceLabel = resolvedSourceLabel,
                sourcePackage = resolvedSourcePkg,
                departureTimeMillis = departureMillis,
                origin = origin ?: if (isTrain) "火车站" else (terminal?.let { "机场$it" } ?: "出发机场"),
                destination = destination,
                terminal = terminal,
                gate = gate,
                checkInCounter = checkInCounter,
                seat = seat,
                statusNote = statusNote,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    fun looksLikeTravelSms(body: String, sender: String = ""): Boolean {
        val combined = "$sender $body"
        if (sender.contains("12306")) return true
        val hasDomainHint = SMS_DOMAIN_HINTS.any { combined.contains(it, ignoreCase = true) }
        if (!hasDomainHint) return false
        return extractTrainCode(combined) != null || extractFlightCode(combined) != null
    }

    private fun extractTrainCode(text: String): String? {
        // Require either "次" suffix OR railway context so random strings like "G50" don't false-match
        val explicit = TRAIN_CODE_WITH_CI_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase()
        if (!explicit.isNullOrBlank()) return explicit

        val hasTrainContext = TRAIN_CONTEXT_HINTS.any { text.contains(it) }
        if (!hasTrainContext) return null
        return TRAIN_CODE_BARE_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase()
    }

    private fun extractFlightCode(text: String): String? {
        val hasFlightContext = FLIGHT_CONTEXT_HINTS.any { text.contains(it, ignoreCase = true) }
        val match = AIRLINE_FLIGHT_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase()
        if (match != null) {
            if (hasFlightContext || text.contains("携程") || text.contains("航班") || text.contains("登机") || text.contains("起飞")) {
                return match
            }
        }
        return null
    }

    private fun extractDepartureTimeMillis(
        text: String,
        referenceMillis: Long,
        timeZone: TimeZone
    ): Long? {
        val refCal = Calendar.getInstance(timeZone).apply { timeInMillis = referenceMillis }

        // 1. Explicit YYYY年MM月DD日 HH:mm or YYYY-MM-DD HH:mm
        val fullDate = FULL_DATE_TIME_REGEX.find(text)
        if (fullDate != null) {
            val year = fullDate.groupValues[1].toIntOrNull() ?: return null
            val month = fullDate.groupValues[2].toIntOrNull() ?: return null
            val day = fullDate.groupValues[3].toIntOrNull() ?: return null
            val hour = fullDate.groupValues[4].toIntOrNull() ?: return null
            val minute = fullDate.groupValues[5].toIntOrNull() ?: return null
            return buildEpochMillis(year, month, day, hour, minute, timeZone)
        }

        // 2. Date + time separated by intermediate text (very common in 12306 & Ctrip SMS!):
        //    e.g. "12月31日G123次2车05F号北京南站14:30开"
        //    e.g. "12月31日 国航CA1501 首都机场T3 15:20起飞"
        val dateMatch = MONTH_DAY_REGEX.find(text)
        val depTimeMatch = DEPARTURE_CLOCK_REGEX.find(text) ?: GENERIC_CLOCK_REGEX.find(text)

        if (dateMatch != null && depTimeMatch != null) {
            val month = dateMatch.groupValues[1].toIntOrNull() ?: return null
            val day = dateMatch.groupValues[2].toIntOrNull() ?: return null
            val hour = depTimeMatch.groupValues[1].toIntOrNull() ?: return null
            val minute = depTimeMatch.groupValues[2].toIntOrNull() ?: return null

            var year = refCal.get(Calendar.YEAR)
            var candidate = buildEpochMillis(year, month, day, hour, minute, timeZone) ?: return null
            // Smart year rollover: e.g. booking a Jan 3 ticket in late Dec -> next year
            if (candidate < referenceMillis - 60L * 24 * 60 * 60_000L) {
                year += 1
                candidate = buildEpochMillis(year, month, day, hour, minute, timeZone) ?: return null
            }
            return candidate
        }

        // 3. Relative day ("今天 14:30", "今日 15:20起飞", "明天 08:15开", "明日 09:00")
        if (depTimeMatch != null) {
            val hour = depTimeMatch.groupValues[1].toIntOrNull() ?: return null
            val minute = depTimeMatch.groupValues[2].toIntOrNull() ?: return null
            val dayOffset = when {
                text.contains("后天") -> 2
                text.contains("明天") || text.contains("明日") -> 1
                text.contains("今天") || text.contains("今日") || text.contains("本日") -> 0
                else -> return null
            }
            val cal = Calendar.getInstance(timeZone).apply {
                timeInMillis = referenceMillis
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return cal.timeInMillis
        }

        return null
    }

    private fun buildEpochMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        timeZone: TimeZone
    ): Long? {
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) return null
        return Calendar.getInstance(timeZone).apply {
            isLenient = false
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.runCatching { timeInMillis }.getOrNull()
    }

    private fun extractTrainRoute(text: String): Pair<String?, String?> {
        // 1. Pair route: "(杭州东-上海虹桥)" / "北京南站→上海虹桥站" / "北京南至上海虹桥"
        val pair = TRAIN_ROUTE_PAIR_REGEX.find(text)
        if (pair != null) {
            val from = cleanStationName(pair.groupValues[1])
            val to = cleanStationName(pair.groupValues[2])
            if (from.length in 2..8 && to.length in 2..8) {
                return from to to
            }
        }
        // 2. 12306 classic SMS: "北京南站14:30开"
        val single = TRAIN_ORIGIN_BEFORE_TIME_REGEX.find(text)?.groupValues?.getOrNull(1)
        if (!single.isNullOrBlank()) {
            return cleanStationName(single) to null
        }
        return null to null
    }

    private fun extractFlightRoute(text: String, terminal: String?): Pair<String?, String?> {
        // 1. Pair: "首都机场T3 15:20起飞 → 虹桥机场T2" or "北京首都T3-上海虹桥T2"
        val arrowPair = FLIGHT_ROUTE_ARROW_REGEX.find(text)
        if (arrowPair != null) {
            val from = cleanAirportName(arrowPair.groupValues[1])
            val to = cleanAirportName(arrowPair.groupValues[2])
            if (from.length in 2..12 && to.length in 2..12) {
                return from to to
            }
        }
        val dashPair = FLIGHT_ROUTE_DASH_REGEX.find(text)
        if (dashPair != null) {
            val from = cleanAirportName(dashPair.groupValues[1])
            val to = cleanAirportName(dashPair.groupValues[2])
            if (from.length in 2..12 && to.length in 2..12) {
                return from to to
            }
        }
        // 2. Single airport name + optional terminal
        val airports = AIRPORT_NAME_REGEX.findAll(text).map { cleanAirportName(it.value) }.distinct().toList()
        if (airports.size >= 2) {
            return airports[0] to airports[1]
        }
        if (airports.size == 1) {
            val origin = if (terminal != null && !airports[0].contains(terminal, ignoreCase = true)) {
                "${airports[0]}$terminal"
            } else {
                airports[0]
            }
            return origin to null
        }
        return null to null
    }

    private fun extractTrainSeat(text: String): String? {
        val m = TRAIN_SEAT_REGEX.find(text)
        if (m != null) {
            val coach = m.groupValues[1].trimStart('0').ifBlank { "0" }
            val seat = m.groupValues[2].uppercase()
            return "${coach}车${seat}"
        }
        if (text.contains("无座")) return "无座"
        return null
    }

    private fun extractFlightSeat(text: String): String? {
        return FLIGHT_SEAT_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase()
    }

    private fun extractTrainGate(text: String): String? {
        val m1 = TRAIN_GATE_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!m1.isNullOrBlank()) return m1.uppercase()
        val m2 = TRAIN_GATE_SUFFIX_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!m2.isNullOrBlank()) return m2.uppercase()
        return null
    }

    private fun extractFlightGate(text: String): String? {
        return FLIGHT_GATE_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()?.uppercase()
    }

    private fun extractCheckInCounter(text: String): String? {
        return CHECKIN_COUNTER_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()?.uppercase()
    }

    private fun extractTerminal(text: String): String? {
        return TERMINAL_REGEX.find(text)?.groupValues?.getOrNull(1)?.uppercase()
    }

    private fun extractStatusNote(text: String, isTrain: Boolean): String? {
        return when {
            text.contains("催促登机") || text.contains("最后登机") -> "催促登机，请立即前往"
            text.contains("正在登机") || text.contains("开始登机") -> "正在登机"
            text.contains("正在检票") || text.contains("开始检票") -> "正在检票"
            text.contains("停止检票") -> "即将停止检票"
            text.contains("登机口变更") || text.contains("变更登机口") -> "登机口已变更"
            text.contains("检票口变更") || text.contains("变更检票口") -> "检票口已变更"
            text.contains("延误") || text.contains("晚点") -> if (isTrain) "列车晚点提醒" else "航班延误提醒"
            else -> null
        }
    }

    private fun inferSourcePackage(text: String, isTrain: Boolean): String {
        return when {
            text.contains("携程") -> TargetPackages.CTRIP
            text.contains("航旅纵横") -> TargetPackages.UMETRIP
            text.contains("飞常准") -> TargetPackages.VARIFLIGHT
            text.contains("去哪儿") -> TargetPackages.QUNAR
            isTrain -> TargetPackages.RAILWAY_12306
            else -> TargetPackages.CTRIP
        }
    }

    private fun inferSourceLabel(text: String, fallback: String, pkg: String): String {
        return when {
            text.contains("携程") -> "携程旅行"
            text.contains("12306") -> "铁路12306"
            text.contains("航旅纵横") -> "航旅纵横"
            text.contains("飞常准") -> "飞常准"
            pkg == TargetPackages.RAILWAY_12306 -> "铁路12306"
            pkg == TargetPackages.CTRIP -> "携程旅行"
            else -> fallback
        }
    }

    private fun cleanStationName(raw: String): String {
        return raw.trim()
            .replace(Regex("""^(?:二等座|一等座|商务座|特等座|硬座|软座|硬卧|软卧|无座|动卧|[号座铺日次于从由在乘])+"""), "")
            .removeSuffix("火车站")
            .trim()
    }

    private fun cleanAirportName(raw: String): String {
        return raw.trim()
            .replace("国际机场", "机场")
            .replace("航站楼", "")
            .trim()
    }

    private val REFUND_KEYWORDS = listOf("退票成功", "已退票", "退票通知", "已取消出票", "取消行程", "退款成功")
    private val SMS_DOMAIN_HINTS = listOf(
        "12306", "携程", "检票口", "登机口", "车厢", "起飞", "发车", "航班", "高铁", "动车",
        "航站楼", "值机", "国航", "东航", "南航", "海航", "厦航", "春秋", "吉祥", "川航", "深航", "山航",
        "航旅纵横", "飞常准", "去哪儿"
    )
    private val TRAIN_CONTEXT_HINTS = listOf("12306", "检票口", "车厢", "发车", "站", "高铁", "动车", "火车", "无座", "二等座", "一等座", "商务座")
    private val FLIGHT_CONTEXT_HINTS = listOf("航班", "起飞", "登机", "航站楼", "机场", "值机", "机票", "航司", "T1", "T2", "T3", "T4")

    private val TRAIN_CODE_WITH_CI_REGEX = Regex("""(?<![A-Z0-9])([GDCZTKYL]\d{1,4})\s*次""", RegexOption.IGNORE_CASE)
    private val TRAIN_CODE_BARE_REGEX = Regex("""(?<![A-Z0-9])([GDCZTK]\d{1,4})(?![A-Z0-9])""", RegexOption.IGNORE_CASE)

    // Common Chinese domestic + international IATA 2-letter airline prefixes + 3-4 digits
    private val AIRLINE_FLIGHT_REGEX = Regex(
        """(?<![A-Z0-9])((?:CA|MU|CZ|HU|ZH|MF|3U|9C|HO|FM|SC|GS|JD|PN|KN|EU|8L|G5|TV|GJ|NS|BK|DR|QW|Y8|DZ|UQ|FU|OQ|AQ|GY|RY|NH|JL|SQ|CX|BR|CI|KE|OZ|TG|UA|AA|DL|BA|LH|AF|KL|EK|QR)\d{3,4})(?![A-Z0-9])""",
        RegexOption.IGNORE_CASE
    )

    private val FULL_DATE_TIME_REGEX = Regex("""(20\d{2})[年\-/.](\d{1,2})[月\-/.](\d{1,2})日?\s*(\d{1,2}):(\d{2})""")
    private val MONTH_DAY_REGEX = Regex("""(\d{1,2})\s*[月\-/.]\s*(\d{1,2})\s*日?""")
    private val DEPARTURE_CLOCK_REGEX = Regex("""(\d{1,2}):(\d{2})\s*(?:开|发车|起飞|出发|计划起飞|预计起飞)""")
    private val GENERIC_CLOCK_REGEX = Regex("""(?<!\d)(\d{1,2}):(\d{2})(?!\d)""")

    private val TRAIN_ROUTE_PAIR_REGEX = Regex("""([\u4e00-\u9fa5]{2,7}站?)\s*(?:[-—–→到至]|开往)\s*([\u4e00-\u9fa5]{2,7}站?)""")
    private val TRAIN_ORIGIN_BEFORE_TIME_REGEX = Regex("""(?:^|[^\u4e00-\u9fa5]|[号座铺日次于从由在乘])([\u4e00-\u9fa5]{2,6}站)\s*\d{1,2}:\d{2}\s*(?:开|发车)""")

    private val FLIGHT_ROUTE_ARROW_REGEX = Regex(
        """([\u4e00-\u9fa5]{2,8}(?:国际)?机场(?:T\d)?|[\u4e00-\u9fa5]{2,6}T\d)[^→\-]{0,18}?(?:→|飞往)\s*([\u4e00-\u9fa5]{2,8}(?:国际)?机场(?:T\d)?|[\u4e00-\u9fa5]{2,6}T\d)""",
        RegexOption.IGNORE_CASE
    )
    private val FLIGHT_ROUTE_DASH_REGEX = Regex(
        """([\u4e00-\u9fa5]{2,8}(?:国际)?机场(?:T\d)?|[\u4e00-\u9fa5]{2,6}T\d)\s*[-—–至]\s*([\u4e00-\u9fa5]{2,8}(?:国际)?机场(?:T\d)?|[\u4e00-\u9fa5]{2,6}T\d)""",
        RegexOption.IGNORE_CASE
    )
    private val AIRPORT_NAME_REGEX = Regex(
        """[\u4e00-\u9fa5]{2,8}(?:国际)?机场(?:\s*T\d)?""",
        RegexOption.IGNORE_CASE
    )

    private val TRAIN_SEAT_REGEX = Regex("""(\d{1,2})\s*车(?:厢)?\s*(\d{1,2}[A-F](?:号)?|\d{1,3}(?:号|[上中下]铺))""", RegexOption.IGNORE_CASE)
    private val FLIGHT_SEAT_REGEX = Regex("""(?:座位|选座)[:：\s]*(\d{1,2}[A-HJ-K])""", RegexOption.IGNORE_CASE)
    private val TRAIN_GATE_REGEX = Regex("""检票口(?:为|变更[为至])?[:：\s]*([A-Z0-9\-]{1,8}|[东西南北]?\d{1,2}[AB]?)""", RegexOption.IGNORE_CASE)
    private val TRAIN_GATE_SUFFIX_REGEX = Regex("""([A-Z]\d{1,2}|\d{1,2}[AB])\s*检票口""", RegexOption.IGNORE_CASE)
    private val FLIGHT_GATE_REGEX = Regex("""登机口(?:为|变更[为至])?[:：\s]*([A-Z]?\d{1,3}[A-Z]?)""", RegexOption.IGNORE_CASE)
    private val CHECKIN_COUNTER_REGEX = Regex("""值机(?:柜台)?[:：\s]*([A-Z0-9\-]{1,6}[岛区]?)""", RegexOption.IGNORE_CASE)
    private val TERMINAL_REGEX = Regex("""(T[1-5])\s*(?:航站楼)?""", RegexOption.IGNORE_CASE)
}
