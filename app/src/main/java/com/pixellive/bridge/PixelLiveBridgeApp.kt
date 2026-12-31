package com.pixellive.bridge

import android.app.Application
import android.content.Context
import android.content.IntentFilter
import com.pixellive.bridge.data.BridgeStateStore
import com.pixellive.bridge.data.RuleRepository
import com.pixellive.bridge.engine.RuleEngine
import com.pixellive.bridge.liveupdate.LiveBridgeCoordinator
import com.pixellive.bridge.liveupdate.LiveUpdateRenderer
import com.pixellive.bridge.liveupdate.LiveUpdateSimulator
import com.pixellive.bridge.navigation.AmapAutoBroadcastParser
import com.pixellive.bridge.receiver.AmapAutoBroadcastReceiver
import com.pixellive.bridge.shizuku.ShizukuManager
import com.pixellive.bridge.travel.TripScheduleStore
import com.pixellive.bridge.travel.TripScheduler

class PixelLiveBridgeApp : Application() {

    lateinit var ruleRepository: RuleRepository
        private set

    lateinit var ruleEngine: RuleEngine
        private set

    lateinit var stateStore: BridgeStateStore
        private set

    lateinit var renderer: LiveUpdateRenderer
        private set

    lateinit var coordinator: LiveBridgeCoordinator
        private set

    lateinit var simulator: LiveUpdateSimulator
        private set

    lateinit var shizukuManager: ShizukuManager
        private set

    lateinit var tripStore: TripScheduleStore
        private set

    lateinit var tripScheduler: TripScheduler
        private set

    private val amapAutoReceiver = AmapAutoBroadcastReceiver()

    override fun onCreate() {
        super.onCreate()
        ruleRepository = RuleRepository(this)
        ruleEngine = RuleEngine()
        stateStore = BridgeStateStore()
        renderer = LiveUpdateRenderer(this)
        coordinator = LiveBridgeCoordinator(
            ruleRepository = ruleRepository,
            ruleEngine = ruleEngine,
            stateStore = stateStore,
            renderer = renderer
        )
        simulator = LiveUpdateSimulator(
            coordinator = coordinator,
            stateStore = stateStore
        )
        shizukuManager = ShizukuManager(this)
        tripStore = TripScheduleStore(this)
        tripScheduler = TripScheduler(
            context = this,
            tripStore = tripStore,
            coordinator = coordinator
        )
        tripScheduler.evaluateAllTripsAndReschedule()

        // Dynamic exported registration is mandatory on Android 8+ / Android 16 to receive
        // implicit cross-app AUTONAVI_STANDARD_BROADCAST_SEND intents from Amap Auto.
        runCatching {
            val filter = IntentFilter().apply {
                addAction(AmapAutoBroadcastParser.ACTION_AMAP_AUTO_BROADCAST)
                addAction(AmapAutoBroadcastParser.ACTION_AMAP_AUTO_BROADCAST_ALT)
            }
            registerReceiver(amapAutoReceiver, filter, Context.RECEIVER_EXPORTED)
        }
    }
}
