package com.pixellive.bridge.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixellive.bridge.PixelLiveBridgeApp

class LiveUpdateDismissReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_DISMISSED) return
        val orderKey = intent.getStringExtra(EXTRA_ORDER_KEY) ?: return
        val stageSignature = intent.getStringExtra(EXTRA_STAGE_SIGNATURE).orEmpty()

        val app = context.applicationContext as? PixelLiveBridgeApp ?: return
        app.coordinator.handleUserDismissed(orderKey, stageSignature)
    }

    companion object {
        const val ACTION_DISMISSED = "com.pixellive.bridge.ACTION_LIVE_UPDATE_DISMISSED"
        const val EXTRA_ORDER_KEY = "extra_order_key"
        const val EXTRA_STAGE_SIGNATURE = "extra_stage_signature"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
