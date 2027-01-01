package com.pixellive.bridge

import com.pixellive.bridge.data.BridgeStateStore
import com.pixellive.bridge.data.DefaultRules
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.NavigationManeuver
import com.pixellive.bridge.data.model.RawNotificationInput
import com.pixellive.bridge.engine.EtaTimeParser
import com.pixellive.bridge.engine.RuleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RuleEngineTest {

    private val tz = TimeZone.getTimeZone("Asia/Shanghai")

    private fun timeAt(hour: Int, minute: Int): Long {
        return Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 30, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun raw(
        pkg: String,
        title: String,
        text: String,
        isOngoing: Boolean = false,
        remoteViewTexts: List<String> = emptyList()
    ) = RawNotificationInput(
        packageName = pkg,
        notificationKey = "0|$pkg|1|null|1000",
        notificationId = 1,
        tag = null,
        title = title,
        text = text,
        subText = "",
        bigText = text,
        infoText = "",
        remoteViewTexts = remoteViewTexts,
        channelId = "default",
        category = null,
        isOngoing = isOngoing
    )

    @Test
    fun meituan_fullStageProgression_andRegexExtraction() {
        val engine = RuleEngine(tz)
        val rule = DefaultRules.meituanRule()
        val now = timeAt(18, 10)

        val s1 = engine.parse(
            raw(TargetPackages.MEITUAN, "商家已接单", "瑞幸咖啡(中关村店)已接单，预计 18:40 送达"),
            rule,
            now
        )
        assertNotNull(s1)
        assertEquals(20, s1!!.progress)
        assertEquals("已接单", s1.stageLabel)
        assertEquals("瑞幸咖啡(中关村店)", s1.merchantName)
        assertEquals("瑞幸咖啡(中关村店)", s1.subText)
        assertTrue(EtaTimeParser.shouldShowPillCountdown(s1.etaMillis, now))
        assertEquals(timeAt(18, 40), s1.etaMillis)

        val s2 = engine.parse(raw(TargetPackages.MEITUAN, "商家备餐中", "待取餐，还有 18 分钟"), rule, now)
        assertEquals(45, s2!!.progress)
        assertEquals(now + 18 * 60_000L, s2.etaMillis)

        val s3 = engine.parse(raw(TargetPackages.MEITUAN, "骑手已取餐", "正在配送中，还有 8 分钟"), rule, now)
        assertEquals(75, s3!!.progress)
        assertTrue(EtaTimeParser.shouldShowPillCountdown(s3.etaMillis, now))

        val s4 = engine.parse(
            raw(TargetPackages.MEITUAN, "骑手已取餐 · 即将送达", "骑手距您 180米，还有 2 分钟"),
            rule,
            now
        )
        assertEquals(90, s4!!.progress)
        assertEquals("180米", s4.distanceText)
        assertFalse(EtaTimeParser.shouldShowPillCountdown(s4.etaMillis, now))

        val s5 = engine.parse(raw(TargetPackages.MEITUAN, "订单已送达", "祝您用餐愉快"), rule, now)
        assertEquals(100, s5!!.progress)
        assertEquals(60, s5.autoCancelDelaySeconds)
        assertTrue(s5.isTerminal)
        assertNull(s5.etaMillis)
    }

    @Test
    fun didi_extractsFuelAndNevLicensePlates_andPinsInTitle() {
        val engine = RuleEngine(tz)
        val rule = DefaultRules.didiRule()
        val now = timeAt(9, 0)

        val s1 = engine.parse(raw(TargetPackages.DIDI, "正在呼叫快车", "派单中"), rule, now)
        assertEquals(15, s1!!.progress)

        val s2 = engine.parse(
            raw(TargetPackages.DIDI, "司机已接单", "粤BD12345 白色比亚迪秦PLUS 距您 1.2公里，还有 6 分钟"),
            rule,
            now
        )
        assertEquals(45, s2!!.progress)
        // Same stable orderKey prevents duplicate Didi notification when license plate arrives!
        assertEquals(s1.orderKey, s2.orderKey)
        assertEquals("粤BD12345", s2.licensePlate)
        assertEquals("白色比亚迪秦PLUS", s2.vehicleInfo)
        assertNull(s2.subText)
        assertTrue(s2.title.startsWith("粤B·D12345"))
        assertTrue(EtaTimeParser.shouldShowPillCountdown(s2.etaMillis, now))

        val s3 = engine.parse(
            raw(TargetPackages.DIDI, "已到达上车点", "粤BD12345 等待您上车"),
            rule,
            now
        )
        assertEquals(70, s3!!.progress)
        assertEquals(s1.orderKey, s3.orderKey)
        assertTrue(s3.title.startsWith("粤B·D12345"))
        // Vehicle info carried over across stages even when later push omits car model!
        assertEquals("白色比亚迪秦PLUS", s3.vehicleInfo)

        val s4 = engine.parse(
            raw(TargetPackages.DIDI, "行程中", "京A88888 银色广汽埃安S 预计 09:25 到达"),
            rule,
            now
        )
        assertEquals(85, s4!!.progress)
        assertEquals("京A88888", s4.licensePlate)
        assertEquals("银色广汽埃安S", s4.vehicleInfo)
        assertTrue(s4.title.startsWith("京A·88888"))
        assertEquals(timeAt(9, 25), s4.etaMillis)

        val s5 = engine.parse(
            raw(TargetPackages.DIDI, "已到达目的地", "京A88888 行程结束"),
            rule,
            now
        )
        assertEquals(100, s5!!.progress)
        assertEquals(60, s5.autoCancelDelaySeconds)
        assertTrue(s5.isTerminal)
    }

    @Test
    fun amap_navigationProgressManeuverAndRemoteViewsExtraction() {
        val engine = RuleEngine(tz)
        val rule = DefaultRules.amapRule()
        assertFalse("Amap autoHideOriginal must default to false", rule.autoHideOriginal)

        val now = timeAt(14, 0)
        // RemoteViews-only notification (empty title/text, common in Amap)
        val n1 = engine.parse(
            raw(
                pkg = TargetPackages.AMAP,
                title = "",
                text = "",
                isOngoing = true,
                remoteViewTexts = listOf("280米后左转", "进入北四环西路", "剩余 10.0公里", "14:20到达")
            ),
            rule,
            now
        )
        assertNotNull(n1)
        assertEquals(0, n1!!.progress)
        assertEquals(NavigationManeuver.TURN_LEFT, n1.maneuver)
        assertEquals("280米", n1.maneuverDistanceText)
        assertEquals("280m", n1.shortCriticalText)
        assertEquals("北四环西路", n1.roadName)
        assertEquals(timeAt(14, 20), n1.etaMillis)
        assertFalse(n1.contentText.contains("进度"))
        assertFalse(n1.contentText.contains("正在导航"))
        assertTrue(n1.pointPositions.isEmpty())

        val n2 = engine.parse(
            raw(TargetPackages.AMAP, "前方 200米 右转", "进入望京街 · 剩余 3.0公里 · 7 分钟", isOngoing = true),
            rule,
            now
        )
        assertNotNull(n2)
        assertEquals(NavigationManeuver.TURN_RIGHT, n2!!.maneuver)
        assertTrue("Progress should advance as remaining distance drops", n2.progress > n1.progress)
        assertEquals("200m", n2.shortCriticalText)

        // Minimal Amap background foreground-service notification must start at 0% (never fake 15%)
        val minimal = engine.parse(
            raw(TargetPackages.AMAP, "高德地图", "正在后台导航，点击返回", isOngoing = true),
            rule,
            now
        )
        assertNotNull("Minimal ongoing Amap notification should still bridge", minimal)
        assertEquals(0, minimal!!.progress)
        assertFalse(minimal.title.contains("正在导航"))
        assertFalse(minimal.contentText.contains("进度"))
    }

    @Test
    fun etaParser_midnightRollover_andCountdownThreshold() {
        val now = timeAt(23, 50)
        val rollover = EtaTimeParser.parseClockTimeToFutureMillis("00:15", now, tz)
        assertNotNull(rollover)
        assertEquals(25 * 60_000L, rollover!! - now)
        assertTrue(EtaTimeParser.shouldShowPillCountdown(rollover, now))

        assertNull(EtaTimeParser.parseClockTimeToFutureMillis("23:30", now, tz))

        assertFalse(EtaTimeParser.shouldShowPillCountdown(now + 120_000L, now))
        assertTrue(EtaTimeParser.shouldShowPillCountdown(now + 121_000L, now))
    }

    @Test
    fun stateStore_dismissalSuppressesSameStage_andResetsOnStageChange() {
        val store = BridgeStateStore()
        val key = "${TargetPackages.MEITUAN}:active"

        store.markDismissed(key, "delivery_preparing:45")
        assertTrue(store.isSuppressedForStage(key, "delivery_preparing:45"))
        assertFalse(store.isSuppressedForStage(key, "delivery_delivering:75"))
        assertFalse(store.isSuppressedForStage(key, "delivery_preparing:45"))
    }

    @Test
    fun amapWalkingScreenshotFormat_andArrowClassifierQuadrants() {
        val engine = RuleEngine(tz)
        val rule = DefaultRules.amapRule()
        val now = timeAt(12, 9)

        // 0. Running a 12.5km simulation first must NEVER pollute real Amap initial distance!
        val sim = engine.parse(
            raw(TargetPackages.AMAP, "前方 300米 左转", "剩余 12.5公里 · 24 分钟", isOngoing = true),
            rule,
            now,
            isSimulation = true
        )
        assertNotNull(sim)
        assertTrue(sim!!.orderKey.startsWith("sim:"))

        // 1. Amap walking ongoing notification sets session mode to WALKING (solid blue bar, no traffic jam!)
        val notif = engine.parse(
            raw(TargetPackages.AMAP, "高德地图持续为您导航", "正在为您步行导航>>", isOngoing = true),
            rule,
            now
        )
        assertNotNull(notif)
        assertEquals(com.pixellive.bridge.data.model.NavigationMode.WALKING, notif!!.navigationMode)
        assertEquals(0, notif.progress)

        // 2. Subsequent screen text keeps WALKING mode and starts cleanly at 0% (223m / 223m = 0%)
        val parsed = engine.parse(
            raw(
                pkg = TargetPackages.AMAP,
                title = "",
                text = "",
                isOngoing = true,
                remoteViewTexts = listOf("20", "米后", "4分钟 223米 12:13到达", "左转")
            ),
            rule,
            now
        )
        assertNotNull(parsed)
        assertEquals(0, parsed!!.progress)
        assertEquals(com.pixellive.bridge.data.model.NavigationMode.WALKING, parsed.navigationMode)
        assertEquals(NavigationManeuver.TURN_LEFT, parsed.maneuver)
        assertEquals("20米", parsed.maneuverDistanceText)
        assertEquals("20m", parsed.shortCriticalText)
        assertEquals("223米", parsed.distanceText)
        assertEquals("20 米", parsed.title)
        assertEquals(timeAt(12, 13), parsed.etaMillis)

        // Verify pure geometric classifier against real Amap walking left-turn arrow measurements
        assertEquals(
            NavigationManeuver.TURN_LEFT,
            com.pixellive.bridge.engine.TurnArrowBitmapClassifier.classifyQuadrants(
                tlRatio = 0.32f, trRatio = 0.35f, blRatio = 0.00f, brRatio = 0.32f, bottomCenterRatio = 0.3f
            )
        )
        assertEquals(
            NavigationManeuver.TURN_RIGHT,
            com.pixellive.bridge.engine.TurnArrowBitmapClassifier.classifyQuadrants(
                tlRatio = 0.35f, trRatio = 0.32f, blRatio = 0.32f, brRatio = 0.00f, bottomCenterRatio = 0.3f
            )
        )
        assertEquals(
            NavigationManeuver.STRAIGHT,
            com.pixellive.bridge.engine.TurnArrowBitmapClassifier.classifyQuadrants(
                tlRatio = 0.28f, trRatio = 0.28f, blRatio = 0.22f, brRatio = 0.22f, bottomCenterRatio = 0.90f
            )
        )
        assertEquals(
            NavigationManeuver.U_TURN,
            com.pixellive.bridge.engine.TurnArrowBitmapClassifier.classifyQuadrants(
                tlRatio = 0.26f, trRatio = 0.26f, blRatio = 0.24f, brRatio = 0.24f, bottomCenterRatio = 0.15f
            )
        )
    }

    @Test
    fun trafficBarExtractor_compressesAllGreenAndMixedCongestion() {
        val mostlyGreen = List(334) { com.pixellive.bridge.data.model.TrafficCondition.SMOOTH } +
            List(6) { com.pixellive.bridge.data.model.TrafficCondition.NO_DATA } +
            List(76) { com.pixellive.bridge.data.model.TrafficCondition.SMOOTH }
        val compressedGreen = com.pixellive.bridge.engine.AmapTrafficBarExtractor.compressTrafficColumn(mostlyGreen)
        assertEquals(1, compressedGreen.size)
        assertEquals(com.pixellive.bridge.data.model.TrafficCondition.SMOOTH, compressedGreen[0].condition)
        assertEquals(100, compressedGreen[0].length)

        val mixed = List(50) { com.pixellive.bridge.data.model.TrafficCondition.SMOOTH } +
            List(25) { com.pixellive.bridge.data.model.TrafficCondition.SLOW } +
            List(15) { com.pixellive.bridge.data.model.TrafficCondition.CONGESTED } +
            List(10) { com.pixellive.bridge.data.model.TrafficCondition.SMOOTH }
        val compressedMixed = com.pixellive.bridge.engine.AmapTrafficBarExtractor.compressTrafficColumn(mixed)
        assertEquals(4, compressedMixed.size)
        assertEquals(100, compressedMixed.sumOf { it.length })
        assertEquals(com.pixellive.bridge.data.model.TrafficCondition.SLOW, compressedMixed[1].condition)
        assertEquals(com.pixellive.bridge.data.model.TrafficCondition.CONGESTED, compressedMixed[2].condition)

        // Verify upcoming turn road next to distance ("1 km 攀高路") wins over current road pill ("元庆路")
        val engine = RuleEngine(tz)
        val rule = DefaultRules.amapRule()
        val nav = engine.parse(
            raw(
                pkg = TargetPackages.AMAP,
                title = "",
                text = "",
                isOngoing = true,
                remoteViewTexts = listOf("元庆路", "1 km", "攀高路", "33分钟 18.4公里 14:24到达", "左转")
            ),
            rule,
            timeAt(13, 51)
        )
        assertNotNull(nav)
        assertEquals("攀高路", nav!!.roadName)
        assertEquals("攀高路", nav.subText)
        assertTrue(nav.contentText.contains("18.4公里"))
        assertTrue(nav.contentText.contains("33分"))
        assertTrue(nav.contentText.contains("14:24到"))
    }

    @Test
    fun travelTripParser_parses12306TrainAndCtripFlight_andTwoPhaseUrgency() {
        val now = timeAt(10, 0)

        // 1. 12306 Train ticket SMS (4.5 hours before departure -> PRE_DEPARTURE)
        val trainSms = "【铁路12306】订单EA1234567，您已购12月30日G123次05车08F号北京南站14:30开，检票口B12，请持有效证件乘车。"
        val trainRes = com.pixellive.bridge.travel.TravelTripParser.parseText(trainSms, now, timeZone = tz)
        assertNotNull(trainRes?.trip)
        val train = trainRes!!.trip!!
        assertEquals(com.pixellive.bridge.data.model.TripType.TRAIN, train.type)
        assertEquals("G123", train.code)
        assertEquals("5车08F号", train.seat)
        assertEquals("B12", train.gate)
        assertEquals("北京南站", train.origin)
        assertEquals(timeAt(14, 30), train.departureTimeMillis)

        // Verify phase thresholds: >5h DORMANT, 5h..1h PRE_DEPARTURE, 1h..20m FINAL_HOUR, <=20m LAST_CALL
        assertEquals(
            com.pixellive.bridge.data.model.TripUrgencyPhase.DORMANT,
            com.pixellive.bridge.travel.TripScheduler.computePhase(train.departureTimeMillis, timeAt(9, 0))
        )
        assertEquals(
            com.pixellive.bridge.data.model.TripUrgencyPhase.PRE_DEPARTURE,
            com.pixellive.bridge.travel.TripScheduler.computePhase(train.departureTimeMillis, timeAt(10, 0))
        )
        assertEquals(
            com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR,
            com.pixellive.bridge.travel.TripScheduler.computePhase(train.departureTimeMillis, timeAt(13, 45))
        )
        assertEquals(
            com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL,
            com.pixellive.bridge.travel.TripScheduler.computePhase(train.departureTimeMillis, timeAt(14, 15))
        )

        // 2. Ctrip Flight SMS
        val flightSms = "【携程】您预订的12月30日 国航CA1501 首都机场T3 15:20起飞 → 虹桥机场T2 17:35到达，已出票，值机柜台H岛，登机口C23，座位18A。"
        val flightRes = com.pixellive.bridge.travel.TravelTripParser.parseText(flightSms, now, timeZone = tz)
        assertNotNull(flightRes?.trip)
        val flight = flightRes!!.trip!!
        assertEquals(com.pixellive.bridge.data.model.TripType.FLIGHT, flight.type)
        assertEquals("CA1501", flight.code)
        assertEquals("T3", flight.terminal)
        assertEquals("C23", flight.gate)
        assertEquals("H岛", flight.checkInCounter)
        assertEquals("18A", flight.seat)
        assertEquals(timeAt(15, 20), flight.departureTimeMillis)

        // Verify urgent last-hour Live Update puts Gate FIRST and enables countdown pill
        val urgentUpdate = com.pixellive.bridge.travel.TripScheduler.buildTripLiveUpdate(
            trip = flight,
            phase = com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR,
            nowMillis = timeAt(14, 35),
            isFirstUrgentTransition = true,
            timeZone = tz
        )
        assertTrue(urgentUpdate.title.startsWith("登机口 C23"))
        assertTrue(urgentUpdate.useUrgentAlertChannel)
        assertEquals(flight.departureTimeMillis, urgentUpdate.etaMillis)

        // 3. Refund SMS cancels ticket
        val refundSms = "【铁路12306】您购买的12月30日G123次列车已退票成功，票款将原路退回。"
        val refundRes = com.pixellive.bridge.travel.TravelTripParser.parseText(refundSms, now, timeZone = tz)
        assertEquals("G123", refundRes?.cancelledCode)
    }

    @Test
    fun amapAutoBroadcast_parsesGuideLaneTmcAndLifecycle() {
        val now = timeAt(14, 0)

        // 1. Guide info (KEY_TYPE = 10001) + inline lane arrays
        val guideEvent = com.pixellive.bridge.navigation.AmapAutoBroadcastParser.parseExtras(
            mapOf(
                "KEY_TYPE" to 10001,
                "ICON" to 2, // Turn Left
                "SEG_REMAIN_DIS" to 280,
                "ROUTE_REMAIN_DIS" to 10000,
                "ROUTE_ALL_DIS" to 20000,
                "ROUTE_REMAIN_TIME" to 1980, // 33 min
                "NEXT_ROAD_NAME" to "元庆路",
                "CUR_ROAD_NAME" to "中关村大街",
                "TRAFFIC_LIGHT_NUM" to 8,
                "BACK_LANE" to intArrayOf(1, 0, 0, 3),
                "FRONT_LANE" to intArrayOf(1, 255, 255, 255)
            )
        ) as? com.pixellive.bridge.navigation.AmapAutoEvent.GuideUpdate
        assertNotNull(guideEvent)
        assertEquals(com.pixellive.bridge.data.model.NavigationManeuver.TURN_LEFT, guideEvent!!.maneuver)
        assertEquals("[↰] ↑ ↑ ↱", guideEvent.inlineLaneDisplay)

        // 2. TMC traffic bar JSON (KEY_TYPE = 10066)
        val tmcEvent = com.pixellive.bridge.navigation.AmapAutoBroadcastParser.parseExtras(
            mapOf(
                "KEY_TYPE" to 10066,
                "EXTRA_TMC_SEGMENT" to """{"tmc_info":[{"status":1,"percent":70},{"status":2,"percent":20},{"status":3,"percent":10}]}"""
            )
        ) as? com.pixellive.bridge.navigation.AmapAutoEvent.TrafficUpdate
        assertNotNull(tmcEvent)
        assertEquals(100, tmcEvent!!.segments.sumOf { it.length })
        assertEquals(com.pixellive.bridge.data.model.TrafficCondition.CONGESTED, tmcEvent.segments.last().condition)

        // 3. Build Live Update with exact 50% progress, lane arrows in subText, and car-HUD Line 3
        val live = com.pixellive.bridge.navigation.AmapAutoBroadcastParser.buildLiveUpdate(
            guide = guideEvent,
            initialRouteMeters = 20000,
            trafficSegments = tmcEvent.segments,
            nowMillis = now,
            timeZone = tz
        )
        assertEquals("280 m", live.title)
        assertEquals("元庆路 · [↰] ↑ ↑ ↱", live.subText)
        assertEquals(50, live.progress)
        assertEquals("280m", live.shortCriticalText)
        assertTrue(live.contentText.contains("10公里"))
        assertTrue(live.contentText.contains("33分"))
        assertTrue(live.contentText.contains("14:33到"))

        // 4. Nav stop lifecycle (KEY_TYPE = 10019, EXTRA_STATE = 9)
        val stopEvent = com.pixellive.bridge.navigation.AmapAutoBroadcastParser.parseExtras(
            mapOf("KEY_TYPE" to 10019, "EXTRA_STATE" to 9)
        )
        assertEquals(com.pixellive.bridge.navigation.AmapAutoEvent.NavStopped, stopEvent)
    }

    @Test
    fun orderStateReducer_stickyMergeMonotonicGuardDriverReassignAndTtl() {
        val now = timeAt(18, 0)
        val didiRule = DefaultRules.didiRule()
        val meituanRule = DefaultRules.meituanRule()
        val localEngine = RuleEngine(tz)

        // 1. Marketing noise blacklist drops promos
        val promo = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN,
                title = "美团外卖神券限时领",
                text = "满30立减15大额券免费领，点击立即下单立省"
            ),
            rule = meituanRule,
            nowMillis = now
        )
        assertNull(promo)

        // 2. Cancelled order emits fast terminal 15s auto-cancel
        val cancelled = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN,
                title = "订单已取消",
                text = "您的外卖订单已取消，退款成功"
            ),
            rule = meituanRule,
            nowMillis = now
        )
        assertNotNull(cancelled)
        assertTrue(cancelled!!.isTerminal)
        assertEquals(15, cancelled.autoCancelDelaySeconds)

        // 3. Sticky Merge preserves Didi plate & vehicle when follow-up omits plate
        val freshEngine = RuleEngine(tz)
        val msg1 = freshEngine.parse(
            input = raw(
                pkg = TargetPackages.DIDI,
                title = "司机已接单，正向您赶来",
                text = "京AD88666 白色比亚迪秦PLUS 距您 1.2公里，还有 5 分钟"
            ),
            rule = didiRule,
            nowMillis = now
        )!!
        // Simulate another engine instance (no in-memory plate cache) parsing a plate-less update
        val statelessEngine = RuleEngine(tz)
        val msg2Raw = statelessEngine.parse(
            input = raw(
                pkg = TargetPackages.DIDI,
                title = "司机已到达上车点",
                text = "司机距您 50米，请尽快上车"
            ),
            rule = didiRule,
            nowMillis = now + 180_000L
        )!!
        val merged2 = com.pixellive.bridge.engine.OrderStateReducer.reduce(msg1, msg2Raw, "司机已到达上车点")
        assertEquals("京AD88666", merged2.licensePlate)
        assertEquals("白色比亚迪秦PLUS", merged2.vehicleInfo)
        assertTrue(merged2.title.startsWith("京A·D88666"))
        assertEquals(70, merged2.progress)

        // 4. Monotonic protection blocks delayed older stage from regressing progress (70 -> 15)
        val delayedCalling = statelessEngine.parse(
            input = raw(
                pkg = TargetPackages.DIDI,
                title = "正在为您派单",
                text = "正在呼叫附近快车"
            ),
            rule = didiRule,
            nowMillis = now + 190_000L
        )!!
        val guarded = com.pixellive.bridge.engine.OrderStateReducer.reduce(merged2, delayedCalling, "正在为您派单")
        assertEquals(70, guarded.progress)
        assertEquals("已到达上车点", guarded.stageLabel)
        assertEquals("京AD88666", guarded.licensePlate)

        // 5. Driver reassignment (new distinct plate) resets stage cleanly to 45% with new plate
        val reassignedRaw = statelessEngine.parse(
            input = raw(
                pkg = TargetPackages.DIDI,
                title = "已为您更换司机",
                text = "京BD99999 黑色极氪009 司机已接单，距您 800米"
            ),
            rule = didiRule,
            nowMillis = now + 240_000L
        )!!
        val reassigned = com.pixellive.bridge.engine.OrderStateReducer.reduce(
            merged2,
            reassignedRaw,
            "已为您更换司机 京BD99999"
        )
        assertEquals(45, reassigned.progress)
        assertEquals("京BD99999", reassigned.licensePlate)
        assertTrue(reassigned.title.startsWith("京B·D99999"))

        // 6. Lost-push TTL expiration
        val staleTask = com.pixellive.bridge.data.model.ActiveLiveTask(
            orderKey = "com.sankuai.meituan:active",
            notificationId = 1,
            packageName = TargetPackages.MEITUAN,
            appDisplayName = "美团",
            category = com.pixellive.bridge.data.model.AppCategory.DELIVERY,
            brandColorHex = "#FFC300",
            stageId = "delivery_delivering",
            stageLabel = "配送中",
            progress = 75,
            title = "配送中",
            contentText = "预计 18:20 送达",
            etaMillis = timeAt(18, 20),
            etaDisplay = "预计 18:20",
            distanceText = null,
            licensePlate = null,
            turnInstruction = null,
            promotedEligible = true,
            promotedPermissionGranted = true,
            isSimulation = false,
            updatedAtMillis = now
        )
        assertFalse(com.pixellive.bridge.engine.OrderStateReducer.isOrderExpired(staleTask, timeAt(18, 45)))
        assertTrue(com.pixellive.bridge.engine.OrderStateReducer.isOrderExpired(staleTask, timeAt(18, 55)))
    }

    @Test
    fun didiAndMeituan_realWorldWordingDottedPlateAndTakeoutStandalone() {
        val now = timeAt(19, 0)
        val localEngine = RuleEngine(tz)
        val didiRule = DefaultRules.didiRule()

        // 1. Didi "特惠快车" must NOT be killed by marketing noise filter
        val tehui = localEngine.parse(
            input = raw(
                pkg = TargetPackages.DIDI,
                title = "特惠快车正在呼叫",
                text = "正在为您派单，预计1分钟内应答"
            ),
            rule = didiRule,
            nowMillis = now
        )
        assertNotNull(tehui)
        assertEquals(15, tehui!!.progress)

        // 2. Real Didi dotted plate ("粤B·12345") without explicit "司机已接单" still matches pickup!
        val dottedPlate = localEngine.parse(
            input = raw(
                pkg = TargetPackages.DIDI,
                title = "粤B·12345 白色丰田雷凌",
                text = "预计3分钟到达，距您 800米"
            ),
            rule = didiRule,
            nowMillis = now + 60_000L
        )
        assertNotNull(dottedPlate)
        assertEquals("粤B12345", dottedPlate!!.licensePlate)
        assertTrue(dottedPlate.title.startsWith("粤B·12345"))
        assertEquals(45, dottedPlate.progress)

        // 3. Standalone Meituan Takeout app (com.sankuai.meituan.takeoutnew) wording
        val takeoutRule = DefaultRules.meituanRule().copy(
            packageName = TargetPackages.MEITUAN_TAKEOUT,
            displayName = "美团外卖"
        )
        val preparing = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN_TAKEOUT,
                title = "骑手已到店",
                text = "【喜茶(三里屯店)】正在出餐，预计 19:35 送达"
            ),
            rule = takeoutRule,
            nowMillis = now
        )
        assertNotNull(preparing)
        assertEquals(45, preparing!!.progress)
        assertEquals("喜茶(三里屯店)", preparing.merchantName)

        val delivered = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN_TAKEOUT,
                title = "已放入外卖柜",
                text = "餐品已放至2号外卖柜，请及时取餐"
            ),
            rule = takeoutRule,
            nowMillis = now + 1800_000L
        )
        assertNotNull(delivered)
        assertEquals(100, delivered!!.progress)
        assertTrue(delivered.isTerminal)
    }

    @Test
    fun appUpdateChecker_comparesSemverCorrectly() {
        assertTrue(com.pixellive.bridge.update.AppUpdateChecker.isNewerVersion("v2.2.1", "2.2.0"))
        assertTrue(com.pixellive.bridge.update.AppUpdateChecker.isNewerVersion("v2.10.0", "2.2.0"))
        assertTrue(com.pixellive.bridge.update.AppUpdateChecker.isNewerVersion("3.0.0", "2.9.9"))
        assertFalse(com.pixellive.bridge.update.AppUpdateChecker.isNewerVersion("v2.2.0", "2.2.0"))
        assertFalse(com.pixellive.bridge.update.AppUpdateChecker.isNewerVersion("v2.1.9", "2.2.0"))
    }

    @Test
    fun meituan_realScreenshotSentOut_andMerchantFromTitle() {
        val now = timeAt(8, 51)
        val localEngine = RuleEngine(tz)
        val meituanRule = DefaultRules.meituanRule()

        // Step 1: Initial accepted order with ETA 09:14
        val accepted = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN,
                title = "商家已接单",
                text = "预计 09:14 送达"
            ),
            rule = meituanRule,
            nowMillis = now
        )!!
        assertEquals(20, accepted.progress)

        // Step 2: Exact real Meituan Flash/Medicine notification from user's Pixel screenshot
        val sentOutRaw = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN,
                title = "海王星辰(博印名邸店.隐形眼镜)",
                text = "[2条]亲，您的订单已送出，配送小哥正如脱缰的野马飞奔到您身边，请您准备签收，如果您遇到任何问题..."
            ),
            rule = meituanRule,
            nowMillis = now + 60_000L
        )
        assertNotNull(sentOutRaw)
        assertEquals(75, sentOutRaw!!.progress)
        assertEquals("配送中", sentOutRaw.stageLabel)
        assertEquals("海王星辰(博印名邸店.隐形眼镜)", sentOutRaw.merchantName)
        assertFalse(sentOutRaw.isTerminal)

        // Step 3: Sticky merge preserves ETA 09:14 while upgrading progress to 75% & merchant name
        val merged = com.pixellive.bridge.engine.OrderStateReducer.reduce(
            previous = accepted,
            incoming = sentOutRaw,
            rawText = "海王星辰(博印名邸店.隐形眼镜) 您的订单已送出，配送小哥正如脱缰的野马飞奔到您身边"
        )
        assertEquals(75, merged.progress)
        assertEquals("海王星辰(博印名邸店.隐形眼镜)", merged.subText)
        assertTrue(merged.contentText.contains("09:14"))

        // Step 4: Rider at 3.8km with 19 min left MUST stay "配送中" (NOT "即将送达"!) and time progress ~20..38%
        val farDelivering = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN,
                title = "",
                text = "骑手配送中 距您3.8km 预计 09:14 送达"
            ),
            rule = meituanRule,
            nowMillis = timeAt(8, 54)
        )!!
        assertEquals("配送中", farDelivering.stageLabel)
        val virtualStart = com.pixellive.bridge.engine.OrderStateReducer.computeVirtualStartMillis(
            stageProgress = 20,
            etaMillis = timeAt(9, 14),
            nowMillis = timeAt(8, 51)
        )
        val progOrdered = com.pixellive.bridge.engine.OrderStateReducer.computeTimeBasedProgress(
            virtualStartMillis = virtualStart,
            etaMillis = timeAt(9, 14),
            nowMillis = timeAt(8, 54),
            stageId = "delivery_ordered"
        )
        assertTrue("Expected ordered stage progress in 10..31%, was $progOrdered", progOrdered in 10..31)

        val progDeliveringEarly = com.pixellive.bridge.engine.OrderStateReducer.computeTimeBasedProgress(
            virtualStartMillis = virtualStart,
            etaMillis = timeAt(9, 14),
            nowMillis = timeAt(8, 54),
            stageId = "delivery_delivering"
        )
        val progDeliveringLater = com.pixellive.bridge.engine.OrderStateReducer.computeTimeBasedProgress(
            virtualStartMillis = virtualStart,
            etaMillis = timeAt(9, 14),
            nowMillis = timeAt(9, 6),
            stageId = "delivery_delivering"
        )
        assertTrue("Expected early delivering near Node 3 (66..78%), was $progDeliveringEarly", progDeliveringEarly in 66..78)
        assertTrue("Expected later delivering closer to 95%, was $progDeliveringLater", progDeliveringLater > progDeliveringEarly && progDeliveringLater <= 95)

        // Step 5: Rider within 500m promotes cleanly to "即将送达"
        val nearArriving = localEngine.parse(
            input = raw(
                pkg = TargetPackages.MEITUAN,
                title = "",
                text = "骑手配送中 距您350米 预计 09:14 送达"
            ),
            rule = meituanRule,
            nowMillis = timeAt(9, 12)
        )!!
        assertEquals("即将送达", nearArriving.stageLabel)
    }
}
