package com.pixellive.bridge.engine

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt

data class ParsedEta(
    val epochMillis: Long,
    val displayLabel: String
)

data class ParsedDistance(
    val displayText: String,
    val meters: Double
)

object EtaTimeParser {

    const val MIN_COUNTDOWN_THRESHOLD_MS = 2 * 60_000L
    private const val MAX_FUTURE_WINDOW_MS = 12 * 60 * 60_000L
    private val HOURS_MINUTES_REGEX = Regex("""(\d+)\s*小时\s*(\d+)\s*分""")
    private val DISTANCE_VALUE_REGEX = Regex("""(\d+\.?\d*)\s*(公里|千米|km|米|m)""", RegexOption.IGNORE_CASE)

    /**
     * Parses ETA from either explicit clock time (e.g. "预计 18:25 送达")
     * or relative duration (e.g. "1小时12分", "还有 8 分钟").
     */
    fun extractEta(
        text: String,
        etaTimeRegexPattern: String,
        etaMinutesRegexPattern: String,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): ParsedEta? {
        // 1. Prefer explicit clock time like "预计 18:25"
        if (etaTimeRegexPattern.isNotBlank()) {
            val clockRegex = runCatching { Regex(etaTimeRegexPattern) }.getOrNull()
            val match = clockRegex?.find(text)
            val hhmm = match?.groupValues?.getOrNull(1)
            if (!hhmm.isNullOrBlank()) {
                val epoch = parseClockTimeToFutureMillis(hhmm, nowMillis, timeZone)
                if (epoch != null) {
                    return ParsedEta(epochMillis = epoch, displayLabel = "预计 $hhmm")
                }
            }
        }

        // 2. Check "X小时Y分" (common in Amap navigation)
        val hmMatch = HOURS_MINUTES_REGEX.find(text)
        if (hmMatch != null) {
            val hours = hmMatch.groupValues[1].toIntOrNull() ?: 0
            val minutes = hmMatch.groupValues[2].toIntOrNull() ?: 0
            val totalMinutes = hours * 60 + minutes
            if (totalMinutes > 0) {
                val epoch = nowMillis + totalMinutes * 60_000L
                val label = if (hours > 0) "${hours}小时${minutes}分钟" else "${minutes}分钟"
                return ParsedEta(epochMillis = epoch, displayLabel = "约$label")
            }
        }

        // 3. Check relative minutes like "还有 8 分钟"
        if (etaMinutesRegexPattern.isNotBlank()) {
            val minutesRegex = runCatching { Regex(etaMinutesRegexPattern) }.getOrNull()
            val match = minutesRegex?.find(text)
            val minutes = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (minutes != null && minutes in 1..720) {
                val epoch = nowMillis + minutes * 60_000L
                return ParsedEta(epochMillis = epoch, displayLabel = "约${minutes}分钟")
            }
        }

        return null
    }

    /**
     * Converts "HH:mm" into a future timestamp relative to [nowMillis].
     * Handles midnight rollover (e.g., 23:50 -> 00:15 next day).
     * Returns null if the parsed time is clearly in the past or >12h ahead.
     */
    fun parseClockTimeToFutureMillis(
        hhmm: String,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null

        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        var candidate = cal.timeInMillis
        // If candidate is earlier than now by more than 12 hours, assume next day (midnight rollover)
        if (candidate < nowMillis - MAX_FUTURE_WINDOW_MS) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
            candidate = cal.timeInMillis
        }

        val delta = candidate - nowMillis
        return if (delta in 1..MAX_FUTURE_WINDOW_MS) candidate else null
    }

    /**
     * Per specification: enable setShowWhen(true) + setWhen(futureMillis) ONLY when
     * parsed future ETA is strictly more than 2 minutes from now.
     */
    fun shouldShowPillCountdown(etaMillis: Long?, nowMillis: Long): Boolean {
        if (etaMillis == null) return false
        return (etaMillis - nowMillis) > MIN_COUNTDOWN_THRESHOLD_MS
    }

    fun extractDistance(text: String, distanceRegexPattern: String): ParsedDistance? {
        if (distanceRegexPattern.isBlank()) return null
        val regex = runCatching { Regex(distanceRegexPattern, RegexOption.IGNORE_CASE) }.getOrNull()
            ?: return null
        val match = regex.find(text) ?: return null
        val rawValue = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (rawValue.isBlank()) return null

        val normalized = normalizeMeters(rawValue) ?: return null
        return ParsedDistance(
            displayText = rawValue.replace(" ", ""),
            meters = normalized
        )
    }

    fun normalizeMeters(distanceToken: String): Double? {
        val m = DISTANCE_VALUE_REGEX.find(distanceToken) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].lowercase()
        return when (unit) {
            "公里", "千米", "km" -> value * 1000.0
            "米", "m" -> value
            else -> null
        }
    }

    fun formatRemainingMinutesShort(etaMillis: Long?, nowMillis: Long): String? {
        if (etaMillis == null) return null
        val diffMs = etaMillis - nowMillis
        if (diffMs <= 0L) return null
        val mins = (diffMs / 60_000.0).roundToInt().coerceAtLeast(1)
        return "${mins}分钟"
    }
}
