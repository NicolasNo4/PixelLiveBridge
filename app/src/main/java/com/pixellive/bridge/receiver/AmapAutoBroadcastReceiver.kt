package com.pixellive.bridge.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixellive.bridge.PixelLiveBridgeApp
import com.pixellive.bridge.navigation.AmapAutoBroadcastParser
import com.pixellive.bridge.navigation.AmapAutoEvent

/**
 * Receives official standard navigation broadcasts from Amap Auto (高德地图车机版, com.autonavi.amapauto)
 * via `AUTONAVI_STANDARD_BROADCAST_SEND`.
 *
 * Continues receiving real-time turn icon, meter distance, lane arrows, TMC traffic, and arrival/stop
 * events seamlessly while Pixel is in background or completely locked!
 */
class AmapAutoBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != AmapAutoBroadcastParser.ACTION_AMAP_AUTO_BROADCAST &&
            action != AmapAutoBroadcastParser.ACTION_AMAP_AUTO_BROADCAST_ALT
        ) {
            return
        }

        val bundle = intent.extras ?: return
        val app = context.applicationContext as? PixelLiveBridgeApp ?: return

        val extrasMap = HashMap<String, Any?>(bundle.size())
        for (key in bundle.keySet()) {
            @Suppress("DEPRECATION")
            extrasMap[key] = bundle.get(key)
        }

        val event = AmapAutoBroadcastParser.parseExtras(extrasMap) ?: return
        when (event) {
            is AmapAutoEvent.GuideUpdate -> app.coordinator.handleAmapAutoGuideUpdate(event)
            is AmapAutoEvent.LaneUpdate -> app.coordinator.handleAmapAutoLaneUpdate(event.laneDisplay)
            is AmapAutoEvent.TrafficUpdate -> app.coordinator.handleAmapAutoTrafficUpdate(event.segments)
            AmapAutoEvent.NavStarted -> app.coordinator.handleAmapAutoNavStarted()
            AmapAutoEvent.NavArrived -> app.coordinator.handleAmapAutoNavArrived()
            AmapAutoEvent.NavStopped -> app.coordinator.handleAmapAutoNavStopped()
        }
    }
}
