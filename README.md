# Pixel Live Bridge — Android 16 原生实况通知桥接器

[![Android 16+](https://img.shields.io/badge/Android-16%2B%20(API%2036)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/16/features/progress-centric-notifications)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20%2B%20Material%203-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Version](https://img.shields.io/badge/Release-v1.5.3-1A73E8)](https://github.com/NicolasNo4/PixelLiveBridge/blob/main/PixelLiveBridge.apk)
[![APK Size](https://img.shields.io/badge/APK-2.4%20MB%20%E5%85%8D%20Root-00C853)](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk)

**Pixel Live Bridge** 是一款专为 **Pixel / Android 16+（API 36）** 打造的**免 Root 实况通知桥接器**（可选配合 Shizuku 一键配置）。  
它实时监听 **高德地图、滴滴出行、美团外卖、饿了么** 的系统通知与导航动态，将国内主流出行/外卖进度转译为 **Android 16 原生 Live Updates（`Notification.ProgressStyle`）**，直接在 **状态栏胶囊、锁屏顶部、下拉通知栏置顶** 展示。

> ### 📦 立即下载安装（v1.5.3 · 2.4 MB · 精简签名 Release APK）
> - **一键直接下载**：👉 **[点击下载 PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk)**
> - **GitHub 文件页**：[查看 PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/blob/main/PixelLiveBridge.apk)

![Pixel Live Bridge 实况通知效果展示](docs/images/hero_showcase.jpg)

---

## ✨ 核心特性

- **Android 16 原生实况通知（`Notification.ProgressStyle`）**
  - 原生接入 `POST_PROMOTED_NOTIFICATIONS`、`Notification.ProgressStyle`、`setShortCriticalText`、`setRequestPromotedOngoing` 与 `setPublicVersion`。
  - **状态栏胶囊**：导航自动显示实时转向箭头 + 距离（如 `↰ 200m`）；外卖/打车在距预计时间 > 2 分钟时自动由系统渲染实时倒计时胶囊。
  - **锁屏 & 下拉栏同款卡片**：采用静音 `IMPORTANCE_HIGH` + `VISIBILITY_PUBLIC` 通知通道，即使开启“锁屏隐藏敏感内容”，锁屏卡片依然完整显示大箭头、实车模型与高饱和粗进度条。
- **高德地图深度适配（驾车 / 步行 / 骑行）**
  - **真实转向箭头识别**：支持解析高德通知与前台导航横幅，通过纯本地极速几何分类器识别左转/右转/靠左/靠右/直行/掉头/环岛/到达（锁定横幅顶部转向行，防“卫星信号异常”展开横幅与悬浮通知遮挡误判）。
  - **同步右侧真实路况光柱**：驾车模式实时采样高德右侧竖向路况条——全绿畅通就只显示全绿，真实出现缓行（黄）、拥堵（红）、严重拥堵（深红）才按真实路段比例渲染，绝不虚构拥堵。
  - **步行/骑行专属蓝色进度条**：自动识别出行方式，步行与骑行使用高饱和纯蓝进度条与蓝色无边框大箭头；出发严格从 0% 开始，关闭导航后自动清除实况卡片与状态栏胶囊。
- **滴滴出行 & 美团 / 饿了么视觉精雕**
  - **滴滴出行**：单行程稳定卡片（呼叫派单 → 司机接单 → 到达上车点 → 行程中 → 到达目的地无缝切换，无重复通知），标题置顶带点车牌号（`京A·D88666`），右侧自动按车辆颜色与级别渲染 **无边框 3/4 立体实车模型**（轿车 / SUV / MPV 商务车 + 12 种烤漆颜色）。
  - **美团外卖 / 饿了么**：自动提取真实商家名、距离与送达 ETA，分阶段切换可爱无边框卡通图标（**已接单小店铺 → 备餐冒热气厨师帽小炖锅 → 配送卡通袋鼠耳/蓝盔骑手骑电瓶车 → 已送达外卖袋绿勾**），送达 60 秒后自动清除。
- **防打扰 & 一键回跳原 App**
  - 绑定 `setDeleteIntent`：手动划掉实况卡片后，在阶段未变化前绝不重复弹出。
  - 点击实况卡片直接触发原通知的 `PendingIntent`（无则直接拉起原 App）。
  - 每款应用可独立开关「转译后自动隐藏原通知」（高德默认关闭防止误杀导航前台服务）。

![分场景实况图标与进度条体系](docs/images/stages_artwork.jpg)

---

## 📱 四款应用适配一览

| 应用 | 包名 | 进度与视觉亮点 | 完结自动清除 |
| :--- | :--- | :--- | :---: |
| **高德地图** | `com.autonavi.minimap` | 无边框大号转向箭头 + 状态栏方向胶囊 + 驾车同步右侧真实路况光柱 / 步行纯蓝进度条 + 优先显示前方转入路名 | 退出导航即时清除 |
| **滴滴出行** | `com.sdu.didi.psnger` | 呼叫(15%) → 接单(45%) → 上车点(70%) → 行程中(85%) → 到达(100%)；车牌置顶 + 右侧 3/4 实车颜色/车型模型 | 60 秒 |
| **美团外卖** | `com.sankuai.meituan` | 已接单(20%) → 备餐(45%) → 配送中(75%) → 即将送达(90%) → 已送达(100%)；备餐小炖锅 / 配送卡通袋鼠耳骑手 | 60 秒 |
| **饿了么** | `me.ele` | 同上 5 阶段映射；备餐小炖锅 / 配送蓝盔卡通骑手 + 商家名与精准 ETA 提取 | 60 秒 |

---

## 🛠️ 应用内三大页面

1. **首页（状态与测试）**
   - 顶部 **4 项权限自检卡片**（通知权限 / Android 16 实时更新权限 / 通知读取权限 / 电池不受限制）+ **Shizuku 一键 ADB 配置全部权限** 按钮。
   - 当前活跃实况任务列表（支持一键手动清除）。
   - **一键模拟测试**：分别模拟「美团外卖」「滴滴打车」「高德导航」完整阶段流转（每 3 秒推进一个阶段），无需实际下单即可真机验收状态栏胶囊、锁屏与下拉栏效果。
2. **适配规则（Apps）**
   - 4 个目标 App 独立管理卡片，支持开关监听、自定义品牌主题色、开关“自动隐藏原通知”、可视化微调关键词/正则或直接编辑本地 JSON 规则。
3. **抓包日志（Log）**
   - 实时记录目标 App 发出的原始通知（时间、包名、Title、Text、SubText、RemoteViews 文本与 Extras 字段），支持一键复制单条日志用于快速调优规则。

---

## 🚀 安装与配置指南

### 方式一：Shizuku 一键配置（推荐，免 Root）
1. 安装 [PixelLiveBridge.apk](https://github.com/NicolasNo4/PixelLiveBridge/raw/main/PixelLiveBridge.apk) 并打开。
2. 确保设备已启动 **Shizuku**（无线调试即可）。
3. 点击首页的 **「Shizuku 一键配置全部权限」**，自动授予通知权限、通知监听、电池白名单、无障碍服务（并热刷新截屏转向识别能力）。
4. 最后点击首页的「实时更新权限」卡片，在系统页中开启 **允许发布实时更新** 即可。

### 方式二：纯手动配置（无需 Shizuku / 免 Root）
在 App 首页依次点亮顶部 4 项权限，并按需在系统无障碍设置中开启 **Pixel Live Bridge**（仅在打开高德导航前台或美团/滴滴订单页时轻量化补全转向、真实路况与精准 ETA，离开界面即停）。

### ⚠️ Pixel 真机必配的 2 项系统设置
1. **放行后台保活**：在系统「应用信息 → 电池用量」中，将 **Pixel Live Bridge** 以及 **高德地图、美团、饿了么、滴滴出行** 全部设为 **不受限制（Unrestricted）**，防止 Pixel 后台省电策略杀死推送。
2. **开启目标 App 子通知通道**：进入高德 / 美团 / 饿了么 / 滴滴的系统通知设置，确保「导航通知」「订单进度」「行程提醒」等核心子通道全部开启（仅可关闭营销推广通道）。

---

## 🏗️ 架构与本地编译

```mermaid
flowchart LR
    A["高德 / 滴滴 / 美团 / 饿了么"] -->|"系统通知 & RemoteViews"| B["LiveBridgeNotificationListenerService"]
    A -->|"前台导航/订单补全 (可选无障碍)"| C["OrderEtaAccessibilityService<br/>转向箭头 & 真实路况光柱采样"]
    B --> D["RuleEngine 规则解析引擎"]
    C --> D
    D --> E["LiveBridgeCoordinator 状态与防打扰协调"]
    E --> F["LiveUpdateArtworkFactory<br/>无边框箭头 / 3/4实车 / 卡通骑手"]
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

编译产物位于 `app/build/outputs/apk/release/app-release.apk`（R8 压缩后约 2.4 MB）。

---

## 📄 开源说明
本项目仅在设备本地解析通知与界面辅助信息，不联网上传任何个人行程、位置或订单数据。
