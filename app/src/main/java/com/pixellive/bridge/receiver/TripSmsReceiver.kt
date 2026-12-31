package com.pixellive.bridge.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.pixellive.bridge.PixelLiveBridgeApp
import com.pixellive.bridge.travel.TravelTripParser

/**
 * Listens for incoming 12306 / Ctrip / Airline SMS tickets on-device.
 * Automatically parses new bookings, gate updates, and refunds, then arms the T-5h / T-1h scheduler.
 */
class TripSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val sender = messages.firstOrNull()?.displayOriginatingAddress.orEmpty()
        val fullBody = messages.joinToString(separator = "") { it.messageBody.orEmpty() }.trim()
        if (fullBody.isBlank() || !TravelTripParser.looksLikeTravelSms(fullBody, sender)) return

        val app = context.applicationContext as? PixelLiveBridgeApp ?: return
        val now = System.currentTimeMillis()
        val outcome = TravelTripParser.parseText(
            rawText = fullBody,
            referenceTimeMillis = now,
            sourceLabel = "短信自动捕获"
        ) ?: return

        val changed = app.tripStore.applyParseOutcome(outcome, now)
        if (changed) {
            app.tripScheduler.evaluateAllTripsAndReschedule(now)
            val summary = when {
                outcome.cancelledCode != null -> "已识别退票短信，自动移除行程 ${outcome.cancelledCode}"
                outcome.trip != null -> "已捕获行程 ${outcome.trip.code}（将于出发前5小时自动亮起）"
                outcome.partialUpdateCode != null -> "已更新 ${outcome.partialUpdateCode} 检票/登机信息"
                else -> "已解析行程短信"
            }
            app.stateStore.recordLog(
                timestampMillis = now,
                packageName = outcome.trip?.sourcePackage ?: "android.sms",
                appDisplayName = "短信行程捕获 ($sender)",
                title = outcome.trip?.code ?: outcome.partialUpdateCode ?: outcome.cancelledCode.orEmpty(),
                text = fullBody.take(260),
                subText = "SMS",
                bigText = fullBody.take(400),
                channelId = "sms_travel",
                isOngoing = false,
                extras = mapOf("sender" to sender),
                parseSummary = summary,
                matched = true
            )
        }
    }
}
