package com.pixellive.bridge.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixellive.bridge.PixelLiveBridgeApp
import com.pixellive.bridge.data.model.AppRuleConfig
import com.pixellive.bridge.liveupdate.SimulationScenario
import com.pixellive.bridge.util.PermissionHelper
import com.pixellive.bridge.util.PermissionSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as PixelLiveBridgeApp

    val rulesConfig = app.ruleRepository.config
    val activeTasks = app.stateStore.activeTasks
    val captureLogs = app.stateStore.captureLogs
    val listenerConnected = app.stateStore.listenerConnected
    val promotionPermissionWarning = app.stateStore.promotionPermissionWarning
    val simulationStatus = app.simulator.status
    val shizukuState = app.shizukuManager.state
    val scheduledTrips = app.tripStore.trips

    private val _shizukuBusy = MutableStateFlow(false)
    val shizukuBusy: StateFlow<Boolean> = _shizukuBusy.asStateFlow()

    private val _permissions = MutableStateFlow(PermissionHelper.snapshot(application))
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    fun refreshPermissions() {
        app.shizukuManager.refreshStatus()
        val snapshot = PermissionHelper.snapshot(app)
        _permissions.value = snapshot
        if (snapshot.promotedNotificationsGranted) {
            app.stateStore.setPromotionPermissionWarning(false)
        }
        if (snapshot.accessibilityServiceEnabled && !app.ruleRepository.config.value.phase2AccessibilityEnabled) {
            app.ruleRepository.setPhase2AccessibilityEnabled(true)
        }
        app.tripScheduler.evaluateAllTripsAndReschedule()
    }

    fun scanTripsFromDevice(onResult: (String) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val summary = com.pixellive.bridge.travel.TripInboxScanner.scanDeviceForTrips(app, app.tripStore)
            app.tripScheduler.evaluateAllTripsAndReschedule()
            val msg = when {
                !summary.smsScanned && !summary.calendarScanned ->
                    "尚未授予短信或日历读取权限，请先授权或使用 Shizuku 一键配置"
                summary.tripsImportedOrUpdated > 0 ->
                    "已从短信/日历导入或更新 ${summary.tripsImportedOrUpdated} 条行程（将在出发前5小时自动亮起）"
                else ->
                    "扫描完成，暂未发现新的未出行 12306/航班行程（也可直接粘贴短信导入）"
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                refreshPermissions()
                onResult(msg)
            }
        }
    }

    fun importTripFromText(rawText: String, onResult: (String) -> Unit) {
        val now = System.currentTimeMillis()
        val outcome = com.pixellive.bridge.travel.TravelTripParser.parseText(
            rawText = rawText,
            referenceTimeMillis = now,
            sourceLabel = "手动粘贴导入"
        )
        if (outcome == null) {
            onResult("未识别到有效车次或航班信息（请确保包含车次/航班号与日期时间，如“12月31日 G123次 14:30开”）")
            return
        }
        val changed = app.tripStore.applyParseOutcome(outcome, now)
        app.tripScheduler.evaluateAllTripsAndReschedule(now)
        val msg = when {
            outcome.cancelledCode != null -> "已识别退票信息并移除行程 ${outcome.cancelledCode}"
            outcome.trip != null && changed -> "已添加行程 ${outcome.trip.code}，将于出发前 5 小时自动亮起，最后 1 小时切换强提醒"
            outcome.trip != null -> "该行程已过期或已存在相同记录"
            outcome.partialUpdateCode != null && changed -> "已将检票口/登机口更新至行程 ${outcome.partialUpdateCode}"
            else -> "未找到对应的已有行程可供更新"
        }
        onResult(msg)
    }

    fun deleteScheduledTrip(trip: com.pixellive.bridge.data.model.ScheduledTrip) {
        app.tripScheduler.deleteTripAndCancelNotification(trip)
    }

    fun previewScheduledTrip(trip: com.pixellive.bridge.data.model.ScheduledTrip, urgent: Boolean) {
        app.tripScheduler.previewTripNow(trip, urgentPreview = urgent)
    }

    fun requestShizukuPermission() {
        app.shizukuManager.requestPermission()
    }

    fun runShizukuAutoConfigure(onResult: (String) -> Unit) {
        if (_shizukuBusy.value) return
        viewModelScope.launch {
            _shizukuBusy.value = true
            try {
                val res = app.shizukuManager.autoConfigureAllPermissions()
                app.ruleRepository.setPhase2AccessibilityEnabled(true)
                refreshPermissions()
                onResult(res.getOrElse { "Shizuku 执行失败：${it.message}" })
            } finally {
                _shizukuBusy.value = false
            }
        }
    }

    fun startSimulation(
        scenario: SimulationScenario,
        onPromotionPermissionMissing: () -> Unit
    ) {
        refreshPermissions()
        app.simulator.startSimulation(
            scenario = scenario,
            onPromotionPermissionMissing = onPromotionPermissionMissing
        )
    }

    fun stopSimulation() {
        app.simulator.stopSimulation()
    }

    fun cancelActiveTask(orderKey: String, packageName: String) {
        app.coordinator.manualCancelTask(orderKey, packageName)
    }

    fun updateAppRule(updated: AppRuleConfig) {
        app.ruleRepository.updateAppRule(updated)
    }

    fun setPhase2AccessibilityEnabled(enabled: Boolean) {
        app.ruleRepository.setPhase2AccessibilityEnabled(enabled)
    }

    fun exportRulesJson(): String = app.ruleRepository.exportJson()

    fun importRulesJson(rawJson: String): Result<Unit> {
        return app.ruleRepository.importJson(rawJson).map { }
    }

    fun resetRulesToDefaults() {
        app.ruleRepository.resetToDefaults()
    }

    fun clearLogs() {
        app.stateStore.clearLogs()
    }
}
