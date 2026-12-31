package com.pixellive.bridge.travel

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.Telephony
import androidx.core.content.ContextCompat

data class TripScanSummary(
    val smsScanned: Boolean,
    val calendarScanned: Boolean,
    val tripsImportedOrUpdated: Int
)

/**
 * On-device scanner that imports already-booked 12306 train tickets and Ctrip/airline flights
 * from recent SMS (last 30 days) and upcoming Google/system Calendar events (next 14 days).
 */
object TripInboxScanner {

    fun scanDeviceForTrips(
        context: Context,
        tripStore: TripScheduleStore,
        nowMillis: Long = System.currentTimeMillis()
    ): TripScanSummary {
        var smsScanned = false
        var calendarScanned = false
        var updatedCount = 0

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            smsScanned = true
            updatedCount += scanRecentSms(context, tripStore, nowMillis)
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            calendarScanned = true
            updatedCount += scanUpcomingCalendar(context, tripStore, nowMillis)
        }

        return TripScanSummary(
            smsScanned = smsScanned,
            calendarScanned = calendarScanned,
            tripsImportedOrUpdated = updatedCount
        )
    }

    private fun scanRecentSms(
        context: Context,
        tripStore: TripScheduleStore,
        nowMillis: Long
    ): Int {
        val cutoffMillis = nowMillis - 30L * 24 * 60 * 60_000L
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )
        val selection = "${Telephony.Sms.DATE} >= ?"
        val selectionArgs = arrayOf(cutoffMillis.toString())
        val sortOrder = "${Telephony.Sms.DATE} ASC"

        var count = 0
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                var inspected = 0
                while (cursor.moveToNext() && inspected < 400) {
                    inspected++
                    val sender = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    val msgDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else nowMillis
                    if (!TravelTripParser.looksLikeTravelSms(body, sender)) continue

                    val outcome = TravelTripParser.parseText(
                        rawText = body,
                        referenceTimeMillis = msgDate,
                        sourceLabel = "短信识别"
                    ) ?: continue
                    if (tripStore.applyParseOutcome(outcome, nowMillis)) {
                        count++
                    }
                }
            }
        }
        return count
    }

    private fun scanUpcomingCalendar(
        context: Context,
        tripStore: TripScheduleStore,
        nowMillis: Long
    ): Int {
        val endWindow = nowMillis + 14L * 24 * 60 * 60_000L
        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DTSTART
        )
        val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
        val selectionArgs = arrayOf(
            (nowMillis - 30 * 60_000L).toString(),
            endWindow.toString()
        )
        var count = 0
        runCatching {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { cursor ->
                val titleIdx = cursor.getColumnIndex(CalendarContract.Events.TITLE)
                val descIdx = cursor.getColumnIndex(CalendarContract.Events.DESCRIPTION)
                val locIdx = cursor.getColumnIndex(CalendarContract.Events.EVENT_LOCATION)
                val startIdx = cursor.getColumnIndex(CalendarContract.Events.DTSTART)
                var inspected = 0
                while (cursor.moveToNext() && inspected < 150) {
                    inspected++
                    val title = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty() else ""
                    val desc = if (descIdx >= 0) cursor.getString(descIdx).orEmpty() else ""
                    val loc = if (locIdx >= 0) cursor.getString(locIdx).orEmpty() else ""
                    val dtStart = if (startIdx >= 0) cursor.getLong(startIdx) else continue

                    val combined = "$title $loc $desc".trim()
                    if (!TravelTripParser.looksLikeTravelSms(combined)) continue

                    val parsed = TravelTripParser.parseText(
                        rawText = "$combined 预计出发",
                        referenceTimeMillis = dtStart,
                        sourceLabel = "日历同步"
                    )
                    // Calendar events always carry exact DTSTART even when text omits clock time
                    val outcome = if (parsed?.trip != null) {
                        parsed.copy(trip = parsed.trip.copy(departureTimeMillis = dtStart))
                    } else {
                        val clockFallback = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                            .format(java.util.Date(dtStart))
                        TravelTripParser.parseText(
                            rawText = "$combined $clockFallback",
                            referenceTimeMillis = dtStart,
                            sourceLabel = "日历同步"
                        )
                    } ?: continue

                    if (tripStore.applyParseOutcome(outcome, nowMillis)) {
                        count++
                    }
                }
            }
        }
        return count
    }
}
