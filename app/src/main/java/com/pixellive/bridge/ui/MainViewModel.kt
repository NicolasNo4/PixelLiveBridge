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
