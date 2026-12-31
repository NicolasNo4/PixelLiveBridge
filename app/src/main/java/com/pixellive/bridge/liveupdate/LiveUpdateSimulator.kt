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
    AMAP("高德导航", TargetPackages.AMAP),
    AMAP_AUTO("高德车机", TargetPackages.AMAP_AUTO),
    TRAIN_12306("12306高铁", TargetPackages.RAILWAY_12306),
    FLIGHT_CTRIP("携程航班", TargetPackages.CTRIP)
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

        if (scenario == SimulationScenario.TRAIN_12306 || scenario == SimulationScenario.FLIGHT_CTRIP) {
            startTravelSimulation(scenario, onPromotionPermissionMissing)
            return
        }
        if (scenario == SimulationScenario.AMAP_AUTO) {
            startAmapAutoSimulation(onPromotionPermissionMissing)
            return
        }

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

    private fun startTravelSimulation(
        scenario: SimulationScenario,
        onPromotionPermissionMissing: () -> Unit
    ) {
        val isTrain = scenario == SimulationScenario.TRAIN_12306
        val stageSpecs = if (isTrain) {
            listOf(
                Triple("发车前 4 小时 · 备行详情模式（蓝色）", 4 * 60L, com.pixellive.bridge.data.model.TripUrgencyPhase.PRE_DEPARTURE),
                Triple("最后 45 分钟 · 高醒目检票模式（琥珀橙 + 倒计时）", 45L, com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR),
                Triple("最后 15 分钟 · 紧急停检提醒（朱红冲刺）", 15L, com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL)
            )
        } else {
            listOf(
                Triple("起飞前 4 小时 · 备行详情模式（航空蓝）", 4 * 60L, com.pixellive.bridge.data.model.TripUrgencyPhase.PRE_DEPARTURE),
                Triple("最后 50 分钟 · 高醒目登机口模式（琥珀橙 + 倒计时）", 50L, com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR),
                Triple("最后 15 分钟 · 催促登机提醒（朱红冲刺）", 15L, com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL)
            )
        }

        runningJob = scope.launch {
            for ((index, spec) in stageSpecs.withIndex()) {
                val (label, minutesAhead, phase) = spec
                _status.value = SimulationStatus(
                    activeScenario = scenario,
                    currentStep = index + 1,
                    totalSteps = stageSpecs.size,
                    stepLabel = label
                )
                val now = System.currentTimeMillis()
                val trip = if (isTrain) {
                    com.pixellive.bridge.data.model.ScheduledTrip(
                        id = "sim_train_g123",
                        type = com.pixellive.bridge.data.model.TripType.TRAIN,
                        code = "G123",
                        sourceLabel = "铁路12306",
                        sourcePackage = TargetPackages.RAILWAY_12306,
                        departureTimeMillis = now + minutesAhead * 60_000L,
                        origin = "北京南站",
                        destination = "上海虹桥",
                        gate = "B12",
                        seat = "5车08F",
                        statusNote = if (phase == com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL) "正在检票，请尽快进站" else null
                    )
                } else {
                    com.pixellive.bridge.data.model.ScheduledTrip(
                        id = "sim_flight_ca1501",
                        type = com.pixellive.bridge.data.model.TripType.FLIGHT,
                        code = "CA1501",
                        sourceLabel = "携程旅行",
                        sourcePackage = TargetPackages.CTRIP,
                        departureTimeMillis = now + minutesAhead * 60_000L,
                        origin = "首都T3",
                        destination = "虹桥T2",
                        terminal = "T3",
                        gate = "C23",
                        checkInCounter = "H岛",
                        seat = "18A",
                        statusNote = if (phase == com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL) "正在登机，即将关闭舱门" else null
                    )
                }
                val parsed = com.pixellive.bridge.travel.TripScheduler.buildTripLiveUpdate(
                    trip = trip,
                    phase = phase,
                    nowMillis = now,
                    isFirstUrgentTransition = (phase == com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR),
                    isSimulation = true
                )
                val posted = coordinator.publishScheduledTripUpdate(parsed, now)
                if (!posted) {
                    _status.value = SimulationStatus()
                    onPromotionPermissionMissing()
                    return@launch
                }
                if (index < stageSpecs.lastIndex) {
                    delay(4_000L)
                }
            }
            _status.value = SimulationStatus()
        }
    }

    private fun startAmapAutoSimulation(
        onPromotionPermissionMissing: () -> Unit
    ) {
        val steps = listOf(
            Triple(
                "车机广播：280m 左转进入元庆路 · 车道 [↰] ↑ ↑ ↱",
                com.pixellive.bridge.navigation.AmapAutoEvent.GuideUpdate(
                    maneuver = com.pixellive.bridge.data.model.NavigationManeuver.TURN_LEFT,
                    segRemainDisMeters = 280,
                    routeRemainDisMeters = 18400,
                    routeAllDisMeters = 22000,
                    routeRemainTimeSec = 1980,
                    nextRoadName = "元庆路",
                    curRoadName = "中关村大街",
                    trafficLightNum = 12,
                    isSimulationNav = true,
                    inlineLaneDisplay = "[↰] ↑ ↑ ↱"
                ),
                listOf(
                    com.pixellive.bridge.data.model.TrafficSegment(65, com.pixellive.bridge.data.model.TrafficCondition.SMOOTH),
                    com.pixellive.bridge.data.model.TrafficSegment(20, com.pixellive.bridge.data.model.TrafficCondition.SLOW),
                    com.pixellive.bridge.data.model.TrafficSegment(15, com.pixellive.bridge.data.model.TrafficCondition.SMOOTH)
                )
            ),
            Triple(
                "车机广播：1.2km 直行沿北四环 · 车道 ↑ [↑] [↑] ↱",
                com.pixellive.bridge.navigation.AmapAutoEvent.GuideUpdate(
                    maneuver = com.pixellive.bridge.data.model.NavigationManeuver.STRAIGHT,
                    segRemainDisMeters = 1200,
                    routeRemainDisMeters = 11000,
                    routeAllDisMeters = 22000,
                    routeRemainTimeSec = 1080,
                    nextRoadName = "北四环西路",
                    curRoadName = "元庆路",
                    trafficLightNum = 6,
                    isSimulationNav = true,
                    inlineLaneDisplay = "↑ [↑] [↑] ↱"
                ),
                listOf(
                    com.pixellive.bridge.data.model.TrafficSegment(55, com.pixellive.bridge.data.model.TrafficCondition.SMOOTH),
                    com.pixellive.bridge.data.model.TrafficSegment(15, com.pixellive.bridge.data.model.TrafficCondition.CONGESTED),
                    com.pixellive.bridge.data.model.TrafficSegment(30, com.pixellive.bridge.data.model.TrafficCondition.SMOOTH)
                )
            ),
            Triple(
                "车机广播：150m 右转进入机场高速 · 车道 ↑ ↑ [↱]",
                com.pixellive.bridge.navigation.AmapAutoEvent.GuideUpdate(
                    maneuver = com.pixellive.bridge.data.model.NavigationManeuver.TURN_RIGHT,
                    segRemainDisMeters = 150,
                    routeRemainDisMeters = 2800,
                    routeAllDisMeters = 22000,
                    routeRemainTimeSec = 300,
                    nextRoadName = "首都机场高速",
                    curRoadName = "北四环西路",
                    trafficLightNum = 1,
                    isSimulationNav = true,
                    inlineLaneDisplay = "↑ ↑ [↱]"
                ),
                listOf(
                    com.pixellive.bridge.data.model.TrafficSegment(100, com.pixellive.bridge.data.model.TrafficCondition.SMOOTH)
                )
            ),
            Triple(
                "车机广播：已到达目的地（20秒后自动清除）",
                com.pixellive.bridge.navigation.AmapAutoEvent.GuideUpdate(
                    maneuver = com.pixellive.bridge.data.model.NavigationManeuver.ARRIVE,
                    segRemainDisMeters = 0,
                    routeRemainDisMeters = 0,
                    routeAllDisMeters = 22000,
                    routeRemainTimeSec = 0,
                    nextRoadName = null,
                    curRoadName = "首都机场高速",
                    trafficLightNum = 0,
                    isSimulationNav = true,
                    inlineLaneDisplay = null
                ),
                emptyList()
            )
        )

        runningJob = scope.launch {
            coordinator.handleAmapAutoNavStarted()
            for ((index, triple) in steps.withIndex()) {
                val (label, guide, traffic) = triple
                _status.value = SimulationStatus(
                    activeScenario = SimulationScenario.AMAP_AUTO,
                    currentStep = index + 1,
                    totalSteps = steps.size,
                    stepLabel = label
                )
                coordinator.handleAmapAutoTrafficUpdate(traffic)
                val result = coordinator.handleAmapAutoGuideUpdate(guide, isSimulation = true)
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
            SimulationScenario.TRAIN_12306,
            SimulationScenario.FLIGHT_CTRIP,
            SimulationScenario.AMAP_AUTO -> emptyList()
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
