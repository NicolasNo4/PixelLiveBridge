package com.pixellive.bridge.data

import android.app.PendingIntent
import com.pixellive.bridge.data.model.ActiveLiveTask
import com.pixellive.bridge.data.model.CapturedNotificationLog
import com.pixellive.bridge.data.model.ParsedLiveUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class BridgeStateStore {

    private val logIdGen = AtomicLong(1L)

    private val _activeTasks = MutableStateFlow<List<ActiveLiveTask>>(emptyList())
    val activeTasks: StateFlow<List<ActiveLiveTask>> = _activeTasks.asStateFlow()

    private val _captureLogs = MutableStateFlow<List<CapturedNotificationLog>>(emptyList())
    val captureLogs: StateFlow<List<CapturedNotificationLog>> = _captureLogs.asStateFlow()

    private val _promotionPermissionWarning = MutableStateFlow(false)
    val promotionPermissionWarning: StateFlow<Boolean> = _promotionPermissionWarning.asStateFlow()

    private val _listenerConnected = MutableStateFlow(false)
    val listenerConnected: StateFlow<Boolean> = _listenerConnected.asStateFlow()

    // orderKey -> dismissed stageSignature
    private val dismissedStageByOrder = ConcurrentHashMap<String, String>()

    // orderKey -> original notification PendingIntent
    private val originalContentIntentByOrder = ConcurrentHashMap<String, PendingIntent>()

    // packageName -> latest ParsedLiveUpdate (for Phase 2 Accessibility ETA enrichment)
    private val latestParsedByPackage = ConcurrentHashMap<String, ParsedLiveUpdate>()

    fun setListenerConnected(connected: Boolean) {
        _listenerConnected.value = connected
    }

    fun setPromotionPermissionWarning(missing: Boolean) {
        _promotionPermissionWarning.value = missing
    }

    fun upsertActiveTask(task: ActiveLiveTask) {
        _activeTasks.update { current ->
            val filtered = current.filterNot { it.orderKey == task.orderKey }
            (listOf(task) + filtered).sortedByDescending { it.updatedAtMillis }
        }
    }

    fun removeActiveTask(orderKey: String) {
        _activeTasks.update { current -> current.filterNot { it.orderKey == orderKey } }
        originalContentIntentByOrder.remove(orderKey)
    }

    fun removeActiveTasksForPackage(packageName: String, includeSimulations: Boolean = false) {
        _activeTasks.update { current ->
            current.filterNot { it.packageName == packageName && (includeSimulations || !it.isSimulation) }
        }
    }

    fun findActiveTaskByPackage(packageName: String): ActiveLiveTask? {
        return _activeTasks.value.firstOrNull { it.packageName == packageName }
    }

    fun recordLog(
        timestampMillis: Long,
        packageName: String,
        appDisplayName: String,
        title: String,
        text: String,
        subText: String,
        bigText: String,
        channelId: String?,
        isOngoing: Boolean,
        extras: Map<String, String>,
        parseSummary: String,
        matched: Boolean
    ) {
        val entry = CapturedNotificationLog(
            id = logIdGen.getAndIncrement(),
            timestampMillis = timestampMillis,
            packageName = packageName,
            appDisplayName = appDisplayName,
            title = title,
            text = text,
            subText = subText,
            bigText = bigText,
            channelId = channelId,
            isOngoing = isOngoing,
            extras = extras,
            parseSummary = parseSummary,
            matched = matched
        )
        _captureLogs.update { current ->
            (listOf(entry) + current).take(MAX_LOG_ENTRIES)
        }
    }

    fun clearLogs() {
        _captureLogs.value = emptyList()
    }

    fun markDismissed(orderKey: String, stageSignature: String) {
        dismissedStageByOrder[orderKey] = stageSignature
    }

    /**
     * Returns true if the user explicitly swiped away this order at the exact same stage.
     * Automatically clears the suppression record as soon as the stage changes.
     */
    fun isSuppressedForStage(orderKey: String, currentStageSignature: String): Boolean {
        val dismissedSignature = dismissedStageByOrder[orderKey] ?: return false
        return if (dismissedSignature == currentStageSignature) {
            true
        } else {
            dismissedStageByOrder.remove(orderKey)
            false
        }
    }

    fun clearDismissal(orderKey: String) {
        dismissedStageByOrder.remove(orderKey)
    }

    fun putOriginalContentIntent(orderKey: String, pendingIntent: PendingIntent?) {
        if (pendingIntent != null) {
            originalContentIntentByOrder[orderKey] = pendingIntent
        }
    }

    fun getOriginalContentIntent(orderKey: String): PendingIntent? {
        return originalContentIntentByOrder[orderKey]
    }

    fun putLatestParsed(packageName: String, parsed: ParsedLiveUpdate) {
        latestParsedByPackage[packageName] = parsed
    }

    fun getLatestParsed(packageName: String): ParsedLiveUpdate? {
        return latestParsedByPackage[packageName]
    }

    fun clearLatestParsed(packageName: String) {
        latestParsedByPackage.remove(packageName)
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 200
    }
}
