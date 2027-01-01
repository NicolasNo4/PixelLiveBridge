# Pixel Live Bridge — Android 16 原生实况通知桥接器

[![Android 16+](https://img.shields.io/badge/Android-16%2B%20(API%2036)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/16/features/progress-centric-notifications)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20%2B%20Material%203-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Version](https://img.shields.io/badge/Release-v2.2.2-1A73E8)](https://github.com/NicolasNo4/PixelLiveBridge/blob/main/PixelLiveBridge.apk)
[![APK Size](https://img.shields.io/badge/APK-2.6%20MB%20%E5%85%8D%20Root-00C853)](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk)

**Pixel Live Bridge** 是一款专为 **Pixel / Android 16+（API 36）** 打造的**免 Root 实况通知桥接器**（推荐配合 Shizuku 一键配置）。  
它实时监听 **高德地图（手机版 + 车机版官方广播）、滴滴出行、美团 / 美团外卖独立版、饿了么** 以及 **铁路 12306 / 携程旅行 / 航司航班**，将国内主流出行、外卖与高铁/航班行程转译为 **Android 16 原生 Live Updates（`Notification.ProgressStyle`）**，直接在 **状态栏胶囊、锁屏顶部、下拉通知栏置顶** 展示。

> ### 📦 立即下载安装（v2.2.2 · 精简签名 Release APK）
> - **一键直接下载**：👉 **[点击下载 PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk)**
> - **GitHub 文件页**：[查看 PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/blob/main/PixelLiveBridge.apk)

![Pixel Live Bridge 实况通知效果展示](docs/images/hero_showcase.jpg)

---

## ✨ v2.2.0 核心特性

### 🚗 滴滴出行 & 🛵 美团 / 美团外卖独立版 / 饿了么：双通道保底 + 防坑状态机
- **彻底解决 Pixel 上滴滴 / 美团“不弹实况通知”问题（v2.2.0 重点修复）**：
  - **双通道保底（推送 + 订单页自动拉起）**：Pixel 缺少国内厂商推送通道且 App 在前台常抑制通知，现已打通无障碍订单页直接建卡——即使滴滴/美团没发系统推送，只要打开打车页或外卖订单页，自动触发并实时同步 Android 16 实况卡片（首页/菜单页零误触）。
  - **补齐「美团外卖」独立版包名（`com.sankuai.meituan.takeoutnew`）** 与滴滴国际/多版本包名。
  - **修复滴滴带点车牌（`京A·D88666`）、“特惠快车”防误杀与高频文案全覆盖**（如无“司机已接单”字样仅含车牌+分钟数的精简通知也能精准识别）。
- **`OrderStateReducer` 防坑状态机（零假推算）**：字段粘性合并（绝不刷丢置顶车牌）、单调递增防乱序、滴滴换司机自动重置、丢推送 TTL 自动自毁、取消单 15 秒快清、营销黑名单拦截。
- **视觉精雕**：滴滴置顶车牌 + 右侧 **无边框 3/4 实车颜色/车型模型**；美团/饿了么分阶段切换 **小店铺 → 厨师帽炖锅 → 卡通骑手骑电瓶车 → 绿勾外卖袋**。

### 🧭 高德地图双通道：车机版官方广播（锁屏 100% 真·实时 + 车道线）& 手机版共存
- **高德车机版（AMap Auto）官方广播通道（免 Root 锁屏真解）**：
  - 自动监听高德地图车机版（`com.autonavi.amapauto`，可与手机版共存）的官方标准明文广播 `AUTONAVI_STANDARD_BROADCAST_SEND`，**切后台与完全息屏锁屏状态下均 100% 持续实时刷新**！
  - 直接读取官方转向编号 `ICON`（零误判）、下个路口精确米数 `SEG_REMAIN_DIS`、**真实车道线方向指引（如 `元庆路 · [↰] ↑ ↑ ↱`）**、总里程精确进度与实时 TMC 路况光柱，退出导航即刻自动清除。
- **高德手机版（`com.autonavi.minimap`）深度适配**：
  - 车机 HUD 风格遥测行 `123公里 2时38分 · 18:09到`（无电量、无冗余词），支持前台与后台悬浮窗/画中画抓取、右侧真实路况光柱采样、步行纯蓝进度条，绝不造假推算。

### 🚄 铁路 12306 车票 & 携程 / 航司航班两阶段实况
- **四路无感自动捕获**：出票/改签/退票短信实时捕获与扫描 + 12306/携程/航旅纵横/飞常准通知补全检票口/登机口 + 系统日历同步 + 粘贴文本导入。
- **平时完全隐藏，精准闹钟两阶段自动浮现（锁屏/息屏均准点触发）**：
  - **出发前 5 小时 ～ 1 小时**：静默浮现铁路蓝 / 航空蓝详细卡片；
  - **出发前最后 1 小时**：切换高饱和 **琥珀橙**（最后 20 分钟 **朱红冲刺**）+ **发光检票口/登机口大号标牌** + 状态栏倒计时胶囊 + 轻震提醒一次；出发后 15 分钟自动清除。

### 🛡️ Android 16 原生特性、应用内检查更新 & 防打扰
- **应用内检查更新（新增）**：顶栏自动静默检测 GitHub Releases 新版本，支持手动点击「检查更新」、查看更新日志、**应用内带进度条一键下载并调起安装**（同时提供浏览器下载兜底）。
- 原生接入 `POST_PROMOTED_NOTIFICATIONS`、`Notification.ProgressStyle`、`setShortCriticalText`、`setRequestPromotedOngoing` 与 `setPublicVersion`（锁屏与下拉栏同款呈现）。
- `setDeleteIntent` 防打扰：手动划掉实况卡片后，在阶段未变化前不重复弹出；点击卡片直接回跳原 App。
- 每款应用可独立开关「转译后自动隐藏原通知」。

![分场景实况图标与进度条体系](docs/images/stages_artwork.jpg)

---

## 📱 全场景适配一览

| 场景 / 应用 | 包名 / 来源 | 进度与视觉亮点 | 完结自动清除 |
| :--- | :--- | :--- | :---: |
| **铁路 12306 / 携程火车** | `com.MobileTicket` / `ctrip.android.view` / 短信 / 日历 | 出发前 5h 静默蓝卡详情 → 最后 1h 琥珀橙/朱红检票口大标牌 + 倒计时胶囊 | 发车后 15 分钟 |
| **携程 / 航司航班** | `ctrip.android.view` / `com.umetrip.android.msky.app` / `com.veryzhun.pro` / 短信 / 日历 | 出发前 5h 航站楼/值机/登机口蓝卡 → 最后 1h 醒目登机口大标牌 + 倒计时胶囊 | 起飞后 15 分钟 |
| **高德地图** | `com.autonavi.minimap` | 无边框大转向箭头 + 车机风格 `里程 时长 · 到达` + 后台悬浮窗实时更新 + 真实路况光柱 / 步行纯蓝 | 退出导航即时清除 |
| **滴滴出行** | `com.sdu.didi.psnger` | 呼叫(15%) → 接单(45%) → 上车点(70%) → 行程中(85%) → 到达(100%)；车牌置顶 + 3/4 实车模型 | 60 秒 |
| **美团外卖** | `com.sankuai.meituan` | 已接单(20%) → 备餐(45%) → 配送中(75%) → 即将送达(90%) → 已送达(100%)；备餐炖锅 / 袋鼠耳骑手 | 60 秒 |
| **饿了么** | `me.ele` | 同上 5 阶段映射；备餐炖锅 / 蓝盔卡通骑手 + 商家名与精准 ETA 后台平滑推进 | 60 秒 |

---

## 🛠️ 应用内三大页面

1. **首页（状态与测试）**
   - 顶部权限自检卡片（通知权限 / Android 16 实时更新权限 / 通知读取权限 / 电池不受限制）+ **Shizuku 一键 ADB 配置全部权限**（一步搞定通知监听、无障碍、短信/日历/精确闹钟、高德悬浮窗以及 8 款应用后台保活）。
   - **高铁 & 航班自动日程卡片**：一键扫描最近短信与日历行程、粘贴短信手动导入、查看即将生效的行程列表与倒计时状态。
   - **一键模拟测试**：支持直接模拟「美团外卖」「滴滴打车」「高德导航」「12306 高铁（5h→1h→20m）」「携程航班（5h→1h→20m）」5 种全流程实况效果。
2. **适配规则（Apps）**
   - 目标 App 独立管理卡片，支持开关监听、自定义品牌主题色、开关“自动隐藏原通知”、可视化微调关键词/正则或编辑本地 JSON 规则。
3. **抓包日志（Log）**
   - 实时记录目标 App 发出的原始通知（时间、包名、Title、Text、SubText、RemoteViews 文本与 Extras 字段），支持一键复制单条日志用于快速调优。

---

## 🚀 安装与配置指南

### 方式一：Shizuku 一键配置（强烈推荐，免 Root）
1. 安装 [PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk) 并打开。
2. 确保设备已启动 **Shizuku**（无线调试即可）。
3. 点击首页的 **「Shizuku 一键配置全部权限」**，自动授予：
   - 通知权限、通知监听权限、无障碍服务（含热刷新截屏能力）；
   - 短信读取、日历读取、精确闹钟权限（用于 12306 / 携程 / 航班 5h→1h 自动提醒）；
   - 高德地图悬浮窗与画中画权限（切后台持续刷新）；
   - 8 款出行/外卖 App 的系统电池白名单与后台运行放行（`RUN_ANY_IN_BACKGROUND`）。
4. 点击首页「实时更新权限」卡片，在系统页中开启 **允许发布实时更新** 即可。

### 方式二：纯手动配置（无需 Shizuku / 免 Root）
在 App 首页依次点亮权限卡片；如需自动识别 12306/携程/航班，在「高铁 & 航班日程」卡片点「扫描短信/日历」并允许权限（或直接使用「粘贴导入」无需短信权限）。

### ⚠️ Pixel 真机必配建议
1. **高德后台刷新**：在高德地图内开启 **「导航悬浮窗 / 小窗模式」**，切去回复消息时即可持续同步转向箭头与距离。
2. **开启目标 App 子通知通道**：确保美团 / 饿了么 / 滴滴 / 12306 / 携程系统通知中的「订单进度」「行程提醒」「出行动态」子通道全部开启（仅关闭营销推广通道）。

---

## 🏗️ 架构与本地编译

```mermaid
flowchart LR
    A["高德 / 滴滴 / 美团 / 饿了么<br/>12306 / 携程 / 航旅纵横"] -->|"系统通知 & RemoteViews"| B["LiveBridgeNotificationListenerService"]
    A -->|"前台 / 后台悬浮窗 PiP (无障碍)"| C["OrderEtaAccessibilityService<br/>转向箭头 & 真实路况采样"]
    S["系统短信 / 日历 / 粘贴文案"] -->|"TripSmsReceiver & TripInboxScanner"| T["TravelTripParser & TripScheduleStore"]
    B -->|"车票/航班检票口补全"| T
    T -->|"AlarmManager 精确闹钟<br/>T-5h 蓝卡 → T-1h 醒目警报"| E["LiveBridgeCoordinator<br/>状态、防打扰 & 后台平滑推演"]
    B --> D["RuleEngine 规则解析引擎"]
    C --> D
    D --> E
    E --> F["LiveUpdateArtworkFactory<br/>无边框箭头 / 3/4实车 / 卡通骑手 / 检票口大标牌"]
    E --> G["LiveUpdateRenderer<br/>Android 16 Notification.ProgressStyle"]
    G --> H["状态栏胶囊 · 锁屏卡片 · 下拉置顶"]
```

### 环境要求 & 本地构建
- **Android SDK**：`compileSdk = 36`、`targetSdk = 36`、`minSdk = 36`（Android 16+）
- **JDK**：Java 21
- **构建与单元测试**：

```bash
./gradlew testDebugUnitTest assembleRelease
```

编译产物位于 `app/build/outputs/apk/release/app-release.apk`。

---

## 📄 开源说明
本项目 100% 在设备本地解析通知、短信、日历与界面辅助信息，不联网上传任何个人行程、位置或订单数据。
