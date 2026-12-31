package com.pixellive.bridge.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixellive.bridge.PixelLiveBridgeApp

/**
 * Fires at T-5h (pre-departure detail mode), T-1h (urgent gate/boarding escalation),
 * T+15m (auto clear), and upon device reboot / app upgrade to keep scheduled travel Live Updates exact.
 */
class TripAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ACTION_TRIP_REFRESH &&
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val app = context.applicationContext as? PixelLiveBridgeApp ?: return
        app.tripScheduler.evaluateAllTripsAndReschedule(System.currentTimeMillis())
    }

    companion object {
        const val ACTION_TRIP_REFRESH = "com.pixellive.bridge.ACTION_TRIP_REFRESH"
    }
}
