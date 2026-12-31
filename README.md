# Pixel Live Bridge — Android 16 原生实况通知桥接器

[![Android 16+](https://img.shields.io/badge/Android-16%2B%20(API%2036)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/16/features/progress-centric-notifications)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20%2B%20Material%203-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Version](https://img.shields.io/badge/Release-v2.0.0-1A73E8)](https://github.com/NicolasNo4/PixelLiveBridge/blob/main/PixelLiveBridge.apk)
[![APK Size](https://img.shields.io/badge/APK-2.5%20MB%20%E5%85%8D%20Root-00C853)](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk)

**Pixel Live Bridge** 是一款专为 **Pixel / Android 16+（API 36）** 打造的**免 Root 实况通知桥接器**（推荐配合 Shizuku 一键配置）。  
它实时监听 **高德地图、滴滴出行、美团外卖、饿了么** 以及 **铁路 12306 / 携程旅行 / 航司航班**，将国内主流出行、外卖与高铁/航班行程转译为 **Android 16 原生 Live Updates（`Notification.ProgressStyle`）**，直接在 **状态栏胶囊、锁屏顶部、下拉通知栏置顶** 展示。

> ### 📦 立即下载安装（v2.0.0 · 精简签名 Release APK）
> - **一键直接下载**：👉 **[点击下载 PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk)**
> - **GitHub 文件页**：[查看 PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/blob/main/PixelLiveBridge.apk)

![Pixel Live Bridge 实况通知效果展示](docs/images/hero_showcase.jpg)

---

## ✨ v2.0.0 核心特性

### 🚄 铁路 12306 车票 & 携程 / 航司航班两阶段实况（新增）
- **四路无感自动捕获（无需常驻挂后台）**：
  1. **系统短信实时捕获 + 收件箱扫描**：自动解析 12306、携程旅行及国内外主流航司出票/值机/改签/退票短信（含车次/航班号、日期时间、起终站点/机场、航站楼、车厢座位、检票口/登机口）。
  2. **App 通知实时补全**：自动监听 **12306 / 携程 / 航旅纵横 / 飞常准 / 去哪儿** 推送，动态更新最新 **检票口 / 登机口 / 值机柜台 / 延误变更**；收到退票短信自动撤销对应行程。
  3. **系统日历同步**：一键读取系统日历中的高铁/航班行程（如携程“同步到日历”的行程）。
  4. **粘贴文本快速导入**：首页直接粘贴任意出票短信或携程行程文案即可导入排程。
- **平时完全隐藏，按精准闹钟两阶段自动浮现**：
  - **出发前 5 小时 ～ 1 小时（静默详情蓝卡）**：自动在锁屏与下拉通知栏浮现安静的铁路蓝 / 航空蓝详细卡片，展示车次/航班、起终站、检票口/登机口、座位号与出发时间，**不响铃不震动**。
  - **出发前最后 1 小时（高对比醒目提醒）**：自动切换为高饱和 **琥珀橙**（最后 20 分钟升级 **朱红色紧急冲刺**），右侧图标变为 **发光检票口 / 登机口大号标牌（如 `B12` / `C23`）**，状态栏胶囊开启原生实时倒计时，并仅在进入最后 1 小时瞬间轻震提示一次。
  - 发车 / 起飞后 15 分钟自动清理，绝不常驻污染通知栏。

### 🧭 高德地图车机级精简排版 & 后台/锁屏实时刷新升级
- **车机 HUD 风格遥测行**：第 3 行精简为 `123公里 2时38分 · 18:09到`（无电量、无冗余词），聚焦前方转向距离、路名、剩余里程与到达时间。
- **后台切屏实时更新**：新增 **跨窗口实时读取高德导航悬浮窗 / 画中画（PiP）** 能力——切到微信或桌面时只要开启高德小窗，状态栏方向胶囊与通知卡片持续刷新；Shizuku 一键配置已自动放行高德悬浮窗与画中画权限。
- **锁屏平滑推演**：锁屏后自动依据已知到达时间平滑递减剩余时长并推进进度条（注：因高德地图在息屏锁屏下自身暂停界面渲染且不向系统发送转向文字，免 Root 无法直接读取高德私有内存获取锁屏后的新转向）。
- **真实转向与真实路况光柱**：纯本地几何分类器识别左转/右转/靠左/靠右/直行/掉头/环岛/到达；驾车模式同步右侧竖向路况条真实颜色，步行/骑行自动切换纯蓝进度条；关闭导航即刻清除。

### 🚗 滴滴出行 & 🛵 美团 / 饿了么：后台实时推送 + 视觉精雕
- **后台与锁屏全程实时刷新**：
  - 美团、饿了么、滴滴本身基于系统通知云推送驱动，切后台或锁屏均可实时触发实况卡片。
  - **Shizuku 一键后台保活加固**：自动将桥接器与高德、美团、饿了么、滴滴、12306、携程、航旅纵横全部加入 Doze 电池白名单，并授予 `RUN_ANY_IN_BACKGROUND` / `RUN_IN_BACKGROUND`，彻底防止 Pixel 后台压制推送。
  - **后台/锁屏 ETA 进度平滑推进**：在两次服务端推送间隔期间，自动结合预计送达/到达时间平滑推进进度条，并由 Android 16 系统在状态栏胶囊实时倒计时。
- **滴滴出行**：单行程稳定卡片，车牌号置顶（`京A·D88666`），右侧按颜色与级别渲染 **无边框 3/4 立体实车模型**（轿车 / SUV / MPV + 12 种车漆）。
- **美团外卖 / 饿了么**：自动提取真实商家名、距离与送达 ETA，分阶段切换可爱无边框卡通图标（**小店铺 → 冒热气厨师帽炖锅 → 袋鼠耳/蓝盔骑手骑电瓶车 → 绿勾外卖袋**），送达 60 秒后自动清除。

### 🛡️ Android 16 原生特性 & 防打扰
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
