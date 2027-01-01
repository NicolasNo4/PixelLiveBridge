package com.pixellive.bridge.data

import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.AppRuleConfig
import com.pixellive.bridge.data.model.BridgeRulesConfig
import com.pixellive.bridge.data.model.HideStrategy
import com.pixellive.bridge.data.model.StageRule

object TargetPackages {
    const val AMAP = "com.autonavi.minimap"
    const val AMAP_AUTO = "com.autonavi.amapauto"
    const val MEITUAN = "com.sankuai.meituan"
    const val MEITUAN_TAKEOUT = "com.sankuai.meituan.takeoutnew"
    const val ELEME = "me.ele"
    const val DIDI = "com.sdu.didi.psnger"
    const val DIDI_GLOBAL = "com.didiglobal.passenger"

    const val RAILWAY_12306 = "com.MobileTicket"
    const val CTRIP = "ctrip.android.view"
    const val UMETRIP = "com.umetrip.android.msky.app"
    const val VARIFLIGHT = "com.veryzhun.pro"
    const val QUNAR = "com.Qunar"

    val ALL = setOf(AMAP, MEITUAN, MEITUAN_TAKEOUT, ELEME, DIDI, DIDI_GLOBAL)
    val TRAVEL_ALL = setOf(RAILWAY_12306, CTRIP, UMETRIP, VARIFLIGHT, QUNAR)
    val ALL_LISTENED = ALL + TRAVEL_ALL
}

object DefaultRules {

    const val DEFAULT_LICENSE_PLATE_REGEX =
        """[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼使领][A-Z][·•\-\s]?[A-HJ-NP-Z0-9]{4,5}[A-HJ-NP-Z0-9挂学警港澳]"""

    const val DEFAULT_ETA_TIME_REGEX = """(?:预计|约)?\s*(\d{1,2}:\d{2})(?:\s*(?:前)?(?:到达|送达|上车))?"""
    const val DEFAULT_ETA_MINUTES_REGEX = """(\d+)\s*分钟"""
    const val DEFAULT_DELIVERY_DISTANCE_REGEX = """(?:距您|距离您|距离)\s*(\d+\.?\d*\s*[米m公里km]+)"""
    const val DEFAULT_NAV_DISTANCE_REGEX = """(?:剩余|全程|距离目的地|还剩)\s*(\d+\.?\d*\s*(?:公里|千米|km|米|m))"""
    const val DEFAULT_NAV_TURN_REGEX =
        """((?:前方)?\s*\d+\.?\d*\s*(?:公里|千米|km|米|m)\s*(?:后)?\s*(?:左前方转弯|右前方转弯|左后方转弯|右后方转弯|左转|右转|直行|掉头|调头|靠左|靠右|进入[^，,。|\s]{1,12}|驶入[^，,。|\s]{1,12}|环岛[^，,。|\s]{0,10})|左前方转弯|右前方转弯|左转|右转|直行|掉头|调头|靠左行驶|靠右行驶|即将到达[^，,。|\s]{0,10})"""

    val BRAND_COLOR_SWATCHES = listOf(
        "#1E88E5" to "高德蓝",
        "#FFC300" to "美团黄",
        "#0096FF" to "饿了么蓝",
        "#FF7D00" to "滴滴橙",
        "#34A853" to "Pixel 绿",
        "#EA4335" to "珊瑚红",
        "#8E24AA" to "极光紫",
        "#00897B" to "青瓷绿"
    )

    fun createDefaultConfig(): BridgeRulesConfig = BridgeRulesConfig(
        version = 5,
        phase2AccessibilityEnabled = false,
        apps = listOf(
            amapRule(),
            meituanRule(),
            elemeRule(),
            didiRule()
        )
    )

    fun amapRule(): AppRuleConfig = AppRuleConfig(
        packageName = TargetPackages.AMAP,
        displayName = "高德地图",
        category = AppCategory.NAVIGATION,
        enabled = true,
        brandColorHex = "#1E88E5",
        // 默认高德关闭自动隐藏原通知，避免误杀导航前台服务
        autoHideOriginal = false,
        hideStrategy = HideStrategy.SNOOZE,
        snoozeDurationMinutes = 10,
        stages = listOf(
            StageRule(
                id = "nav_start",
                label = "导航中",
                progress = 0,
                keywords = listOf("开始导航", "导航中", "正在导航", "后台导航", "驾车导航", "步行导航", "骑行导航", "路线规划", "点击返回导航", "高德导航")
            ),
            StageRule(
                id = "nav_enroute",
                label = "引导中",
                progress = 0,
                keywords = listOf("前方", "左转", "右转", "直行", "掉头", "调头", "靠左", "靠右", "进入", "驶入", "环岛", "剩余", "预计", "到达")
            ),
            StageRule(
                id = "nav_approaching",
                label = "即将到达",
                progress = 95,
                keywords = listOf("即将到达", "目的地在")
            ),
            StageRule(
                id = "nav_arrived",
                label = "已到达目的地",
                progress = 100,
                keywords = listOf("已到达目的地", "到达目的地", "导航结束"),
                autoCancelDelaySeconds = 60
            )
        ),
        etaTimeRegex = DEFAULT_ETA_TIME_REGEX,
        etaMinutesRegex = DEFAULT_ETA_MINUTES_REGEX,
        distanceRegex = DEFAULT_NAV_DISTANCE_REGEX,
        turnInstructionRegex = DEFAULT_NAV_TURN_REGEX,
        segmentLengths = listOf(42, 20, 10, 28),
        pointPositions = emptyList()
    )

    fun meituanRule(): AppRuleConfig = AppRuleConfig(
        packageName = TargetPackages.MEITUAN,
        displayName = "美团",
        category = AppCategory.DELIVERY,
        enabled = true,
        brandColorHex = "#FFC300",
        autoHideOriginal = false,
        hideStrategy = HideStrategy.SNOOZE,
        snoozeDurationMinutes = 15,
        stages = deliveryStages(),
        etaTimeRegex = DEFAULT_ETA_TIME_REGEX,
        etaMinutesRegex = DEFAULT_ETA_MINUTES_REGEX,
        distanceRegex = DEFAULT_DELIVERY_DISTANCE_REGEX,
        segmentLengths = listOf(20, 25, 30, 25),
        pointPositions = listOf(20, 45, 75, 90)
    )

    fun elemeRule(): AppRuleConfig = AppRuleConfig(
        packageName = TargetPackages.ELEME,
        displayName = "饿了么",
        category = AppCategory.DELIVERY,
        enabled = true,
        brandColorHex = "#0096FF",
        autoHideOriginal = false,
        hideStrategy = HideStrategy.SNOOZE,
        snoozeDurationMinutes = 15,
        stages = deliveryStages(),
        etaTimeRegex = DEFAULT_ETA_TIME_REGEX,
        etaMinutesRegex = DEFAULT_ETA_MINUTES_REGEX,
        distanceRegex = DEFAULT_DELIVERY_DISTANCE_REGEX,
        segmentLengths = listOf(20, 25, 30, 25),
        pointPositions = listOf(20, 45, 75, 90)
    )

    fun didiRule(): AppRuleConfig = AppRuleConfig(
        packageName = TargetPackages.DIDI,
        displayName = "滴滴出行",
        category = AppCategory.RIDE_HAILING,
        enabled = true,
        brandColorHex = "#FF7D00",
        autoHideOriginal = false,
        hideStrategy = HideStrategy.SNOOZE,
        snoozeDurationMinutes = 15,
        stages = listOf(
            StageRule(
                id = "ride_calling",
                label = "呼叫派单中",
                progress = 15,
                keywords = listOf(
                    "正在呼叫", "呼叫中", "呼叫", "派单中", "正在为您派单", "为您派单",
                    "等待接单", "排队中", "为您呼叫", "应答中"
                )
            ),
            StageRule(
                id = "ride_pickup",
                label = "司机赶来中",
                progress = 45,
                keywords = listOf(
                    "司机已接单", "师傅已接单", "已接单", "赶来中", "正赶来", "正向您赶来",
                    "接驾中", "正在前往上车点", "正驶向上车点", "请前往上车点", "上车点候车",
                    "距您", "距离您", "距上车点", "到达上车点"
                )
            ),
            StageRule(
                id = "ride_arrived_pickup",
                label = "已到达上车点",
                progress = 70,
                keywords = listOf(
                    "已到达上车点", "司机已到达", "师傅已到达", "等待您上车", "等您上车",
                    "请尽快上车", "正在等您", "已到达指定位置", "已到达约定地点", "车辆已到达"
                )
            ),
            StageRule(
                id = "ride_in_trip",
                label = "行程中",
                progress = 85,
                keywords = listOf(
                    "行程中", "正在前往目的地", "已上车", "前往目的地", "开始行程",
                    "行程已开始", "已开始计费", "距目的地", "到达目的地", "安全守护中"
                )
            ),
            StageRule(
                id = "ride_arrived_dest",
                label = "已到达目的地",
                progress = 100,
                keywords = listOf(
                    "已到达目的地", "行程结束", "行程已结束", "已抵达目的地",
                    "订单已完成", "请支付", "待支付", "已支付", "感谢乘坐"
                ),
                autoCancelDelaySeconds = 60
            )
        ),
        etaTimeRegex = DEFAULT_ETA_TIME_REGEX,
        etaMinutesRegex = DEFAULT_ETA_MINUTES_REGEX,
        distanceRegex = DEFAULT_DELIVERY_DISTANCE_REGEX,
        licensePlateRegex = DEFAULT_LICENSE_PLATE_REGEX,
        segmentLengths = listOf(15, 30, 25, 30),
        pointPositions = listOf(15, 45, 70, 85)
    )

    private fun deliveryStages(): List<StageRule> = listOf(
        StageRule(
            id = "delivery_ordered",
            label = "已接单",
            progress = 20,
            keywords = listOf(
                "已下单", "已接单", "商家已接单", "门店已接单", "药店已接单", "超市已接单",
                "订单已提交", "接单成功", "等待商家接单"
            )
        ),
        StageRule(
            id = "delivery_preparing",
            label = "备餐中",
            progress = 45,
            keywords = listOf(
                "备餐中", "正在备餐", "待取餐", "正在出餐", "制作中", "正在打包", "拣货中", "正在拣货",
                "骑手已接单", "小哥已接单", "配送员已接单", "正赶往商家", "正赶往门店",
                "骑手已到店", "小哥已到店", "已到店", "等待骑手取餐", "等待取餐",
                "商家已出餐", "已出餐", "餐品已打包", "商品已打包"
            )
        ),
        StageRule(
            id = "delivery_delivering",
            label = "配送中",
            progress = 75,
            keywords = listOf(
                "已送出", "订单已送出", "商品已送出", "美食已送出", "配送小哥", "飞奔到您身边",
                "骑手已取餐", "小哥已取餐", "配送员已取餐", "已取餐", "配送中", "正在配送",
                "正在派送", "派送中", "骑手正赶往", "正赶往您", "快马加鞭",
                "骑手已出发", "小哥已出发", "已离开商家", "已离开门店",
                "正在送餐", "送餐中", "为您配送", "正在送货", "正在赶来", "在路上"
            )
        ),
        StageRule(
            id = "delivery_arriving",
            label = "即将送达",
            progress = 90,
            keywords = listOf("即将送达", "快到了", "马上送达", "即将到达", "准备取餐", "就在附近")
        ),
        StageRule(
            id = "delivery_delivered",
            label = "已送达",
            progress = 100,
            keywords = listOf(
                "已送达", "已完成", "订单已完成", "订单已送达", "商品已送达", "外卖已送达",
                "已放至", "已放置", "已放入外卖柜", "已放入取餐柜", "请及时取餐", "已签收", "送达成功"
            ),
            autoCancelDelaySeconds = 60
        )
    )
}
