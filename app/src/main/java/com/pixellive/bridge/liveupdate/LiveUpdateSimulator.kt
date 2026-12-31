package com.pixellive.bridge.liveupdate

import com.pixellive.bridge.data.BridgeStateStore
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.RawNotificationInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SimulationScenario(val displayName: String, val packageName: String) {
    MEITUAN("美团外卖", TargetPackages.MEITUAN),
    DIDI("滴滴打车", TargetPackages.DIDI),
    AMAP("高德导航", TargetPackages.AMAP)
}

data class SimulationStatus(
    val activeScenario: SimulationScenario? = null,
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val stepLabel: String = ""
)

class LiveUpdateSimulator(
    private val coordinator: LiveBridgeCoordinator,
    private val stateStore: BridgeStateStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var runningJob: Job? = null

    private val _status = MutableStateFlow(SimulationStatus())
    val status: StateFlow<SimulationStatus> = _status.asStateFlow()

    fun startSimulation(
        scenario: SimulationScenario,
        onPromotionPermissionMissing: () -> Unit
    ) {
        stopSimulation()
        val steps = buildSteps(scenario)

        runningJob = scope.launch {
            for ((index, step) in steps.withIndex()) {
                _status.value = SimulationStatus(
                    activeScenario = scenario,
                    currentStep = index + 1,
                    totalSteps = steps.size,
                    stepLabel = step.title
                )

                val result = coordinator.handleIncomingNotification(
                    input = step,
                    originalContentIntent = null,
                    isSimulation = true
                )

                stateStore.recordLog(
                    timestampMillis = System.currentTimeMillis(),
                    packageName = step.packageName,
                    appDisplayName = "${scenario.displayName} (模拟)",
                    title = step.title,
                    text = step.text,
                    subText = step.subText,
                    bigText = step.bigText,
                    channelId = step.channelId,
                    isOngoing = step.isOngoing,
                    extras = step.extrasSummary,
                    parseSummary = result.parseSummary,
                    matched = result.matched
                )

                if (result.promotionPermissionMissing) {
                    _status.value = SimulationStatus()
                    onPromotionPermissionMissing()
                    return@launch
                }

                if (index < steps.lastIndex) {
                    delay(STEP_INTERVAL_MS)
                }
            }
            _status.value = SimulationStatus()
        }
    }

    fun stopSimulation() {
        runningJob?.cancel()
        runningJob = null
        _status.value = SimulationStatus()
    }

    private fun buildSteps(scenario: SimulationScenario): List<RawNotificationInput> {
        return when (scenario) {
            SimulationScenario.MEITUAN -> listOf(
                simInput(
                    pkg = TargetPackages.MEITUAN,
                    title = "商家已接单",
                    text = "瑞幸咖啡(中关村店)已接单，预计 25 分钟送达",
                    subText = "美团外卖",
                    channelId = "order_progress"
                ),
                simInput(
                    pkg = TargetPackages.MEITUAN,
                    title = "商家备餐中",
                    text = "商品正在制作中，待取餐，预计 18 分钟送达",
                    subText = "美团外卖",
                    channelId = "order_progress"
                ),
                simInput(
                    pkg = TargetPackages.MEITUAN,
                    title = "骑手已取餐，配送中",
                    text = "骑手正在赶往您的位置，距您 1.2km，还有 10 分钟",
                    subText = "美团外卖",
                    channelId = "order_progress"
                ),
                simInput(
                    pkg = TargetPackages.MEITUAN,
                    title = "即将送达",
                    text = "骑手距您 180米，请准备取餐",
                    subText = "美团外卖",
                    channelId = "order_progress"
                ),
                simInput(
                    pkg = TargetPackages.MEITUAN,
                    title = "订单已送达",
                    text = "您的外卖已送达，祝您用餐愉快（60秒后自动清除）",
                    subText = "美团外卖",
                    channelId = "order_progress"
                )
            )

            SimulationScenario.DIDI -> listOf(
                simInput(
                    pkg = TargetPackages.DIDI,
                    title = "正在为您呼叫快车",
                    text = "派单中，预计 1 分钟内应答",
                    subText = "滴滴出行",
                    channelId = "trip_status"
                ),
                simInput(
                    pkg = TargetPackages.DIDI,
                    title = "司机已接单，正向您赶来",
                    text = "京AD88666 白色比亚迪秦PLUS 距您 1.4公里，还有 6 分钟到达上车点",
                    subText = "滴滴出行",
                    channelId = "trip_status"
                ),
                simInput(
                    pkg = TargetPackages.DIDI,
                    title = "司机已到达上车点",
                    text = "京AD88666 白色比亚迪秦PLUS 已到达上车点，请尽快上车",
                    subText = "滴滴出行",
                    channelId = "trip_status"
                ),
                simInput(
                    pkg = TargetPackages.DIDI,
                    title = "行程中 · 前往首都机场T3",
                    text = "京AD88666 白色比亚迪秦PLUS 正在前往目的地，还有 18 分钟到达",
                    subText = "滴滴出行",
                    channelId = "trip_status"
                ),
                simInput(
                    pkg = TargetPackages.DIDI,
                    title = "已到达目的地",
                    text = "京AD88666 行程结束，请携带好随身物品（60秒后自动清除）",
                    subText = "滴滴出行",
                    channelId = "trip_status"
                )
            )

            SimulationScenario.AMAP -> listOf(
                simInput(
                    pkg = TargetPackages.AMAP,
                    title = "前方 300米 左转",
                    text = "进入北四环西路 · 剩余 12.5公里 · 24 分钟",
                    subText = "高德地图导航",
                    channelId = "amap_nav_ongoing",
                    isOngoing = true
                ),
                simInput(
                    pkg = TargetPackages.AMAP,
                    title = "前方 500米 靠右进入主路",
                    text = "进入京承高速 · 剩余 8.2公里 · 16 分钟",
                    subText = "高德地图导航",
                    channelId = "amap_nav_ongoing",
                    isOngoing = true
                ),
                simInput(
                    pkg = TargetPackages.AMAP,
                    title = "前方 200米 右转",
                    text = "进入望京街 · 剩余 3.1公里 · 7 分钟",
                    subText = "高德地图导航",
                    channelId = "amap_nav_ongoing",
                    isOngoing = true
                ),
                simInput(
                    pkg = TargetPackages.AMAP,
                    title = "前方 150米 掉头",
                    text = "进入阜通东大街 · 剩余 900米 · 3 分钟",
                    subText = "高德地图导航",
                    channelId = "amap_nav_ongoing",
                    isOngoing = true
                ),
                simInput(
                    pkg = TargetPackages.AMAP,
                    title = "即将到达目的地",
                    text = "目的地在右侧 · 剩余 120米 · 1 分钟",
                    subText = "高德地图导航",
                    channelId = "amap_nav_ongoing",
                    isOngoing = true
                )
            )
        }
    }

    private fun simInput(
        pkg: String,
        title: String,
        text: String,
        subText: String,
        channelId: String,
        isOngoing: Boolean = false
    ): RawNotificationInput = RawNotificationInput(
        packageName = pkg,
        notificationKey = "sim|$pkg",
        notificationId = 1,
        tag = "sim",
        title = title,
        text = text,
        subText = subText,
        bigText = text,
        infoText = "",
        channelId = channelId,
        category = "progress",
        isOngoing = isOngoing,
        extrasSummary = mapOf("simulated" to "true", "channelId" to channelId)
    )

    companion object {
        private const val STEP_INTERVAL_MS = 3_000L
    }
}
