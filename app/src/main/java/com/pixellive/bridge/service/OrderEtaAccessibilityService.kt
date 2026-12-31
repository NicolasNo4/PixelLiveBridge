package com.pixellive.bridge.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.pixellive.bridge.PixelLiveBridgeApp
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.NavigationManeuver
import com.pixellive.bridge.engine.TurnArrowBitmapClassifier

/**
 * Phase 2 optional enhancement:
 * - Automatically activates when enabled in System Accessibility Settings (or via Shizuku 1-tap setup).
 * - For Meituan / Ele.me / Didi: SINGLE-SHOT read when entering an order page to supplement ETA & distance.
 * - For Amap (com.autonavi.minimap): scans foreground navigation UI nodes (text, contentDescription,
 *   direction viewIds, announcements) AND if Amap renders the turn arrow as an unlabeled bitmap next to
 *   "20米后", uses Android's native takeScreenshot API on the tiny arrow region (<2ms geometric classifier)
 *   to detect Left/Right/Straight/U-Turn accurately. Stops immediately upon leaving Amap.
 */
class OrderEtaAccessibilityService : AccessibilityService() {

    private var lastReadWindowSignature: String? = null
    private var lastReadTimestampMillis: Long = 0L
    private var lastAmapReadMillis: Long = 0L
    private var lastAmapLogMillis: Long = 0L
    private var lastArrowCaptureMillis: Long = 0L
    private var lastAmapSnapshot: String = ""
    private var lastDetectedArrowManeuver: NavigationManeuver = NavigationManeuver.UNKNOWN
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var bgPollScheduled = false

    private val bgAmapPollRunnable = object : Runnable {
        override fun run() {
            bgPollScheduled = false
            val app = applicationContext as? PixelLiveBridgeApp ?: return
            if (!app.ruleRepository.config.value.phase2AccessibilityEnabled) return
            val hasActiveRealAmapNav = app.stateStore.activeTasks.value.any {
                it.packageName == TargetPackages.AMAP && !it.isSimulation
            }
            if (!hasActiveRealAmapNav) {
                lastDetectedArrowManeuver = NavigationManeuver.UNKNOWN
                return
            }
            val pm = getSystemService(android.os.PowerManager::class.java)
            if (pm != null && pm.isInteractive) {
                scanAllAmapWindows(app, event = null)
            }
            scheduleBgAmapPoll()
        }
    }

    private fun scheduleBgAmapPoll() {
        if (bgPollScheduled) return
        bgPollScheduled = true
        mainHandler.postDelayed(bgAmapPollRunnable, BG_AMAP_POLL_MS)
    }

    private val orderPackages = setOf(
        TargetPackages.MEITUAN,
        TargetPackages.ELEME,
        TargetPackages.DIDI
    )

    private val orderPageHints = listOf(
        "预计", "送达", "骑手", "配送", "备餐",
        "司机", "上车点", "行程中", "距您", "接驾", "车牌"
    )

    private val navPageHints = listOf(
        "米后", "公里后", "到达", "左转", "左拐", "右转", "右拐",
        "直行", "掉头", "调头", "靠左", "靠右", "环岛", "剩余", "分钟", "公里", "km"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        val app = applicationContext as? PixelLiveBridgeApp ?: return
        if (!app.ruleRepository.config.value.phase2AccessibilityEnabled) {
            app.ruleRepository.setPhase2AccessibilityEnabled(true)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        val app = applicationContext as? PixelLiveBridgeApp ?: return
        if (!app.ruleRepository.config.value.phase2AccessibilityEnabled) return

        val hasActiveRealAmapNav = app.stateStore.activeTasks.value.any {
            it.packageName == TargetPackages.AMAP && !it.isSimulation
        }

        // 1. Amap real-time navigation reader — works BOTH when Amap is fullscreen AND when user
        // switches to WeChat/Home while Amap's Floating Window / PiP mini-window is visible!
        if (pkg == TargetPackages.AMAP) {
            if (hasActiveRealAmapNav) {
                scheduleBgAmapPoll()
                scanAllAmapWindows(app, event)
            }
            return
        }

        if (hasActiveRealAmapNav) {
            // Keep scanning Amap's Floating Window / PiP while user uses other apps!
            scheduleBgAmapPoll()
            scanAllAmapWindows(app, event = null)
        } else {
            lastDetectedArrowManeuver = NavigationManeuver.UNKNOWN
        }

        // 2. Delivery / Ride single-shot order page ETA supplement
        if (pkg !in orderPackages) {
            lastReadWindowSignature = null
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (app.stateStore.findActiveTaskByPackage(pkg) == null) return

        val className = event.className?.toString().orEmpty()
        val windowSignature = "$pkg|$className|${event.windowId}"
        val now = System.currentTimeMillis()
        if (windowSignature == lastReadWindowSignature && (now - lastReadTimestampMillis) < 10_000L) {
            return
        }

        val root = rootInActiveWindow ?: return
        val collected = LinkedHashSet<String>(64)
        collectVisibleTextsBounded(root, collected, includeDirectionIds = false, maxNodes = 200)

        val snapshot = collected.joinToString(" ")
        if (orderPageHints.none { snapshot.contains(it) }) {
            return
        }

        lastReadWindowSignature = windowSignature
        lastReadTimestampMillis = now
        app.coordinator.enrichActiveOrderFromPage(pkg, snapshot)
    }

    private fun scanAllAmapWindows(app: PixelLiveBridgeApp, event: AccessibilityEvent?) {
        val hasActiveRealAmapNav = app.stateStore.activeTasks.value.any {
            it.packageName == TargetPackages.AMAP && !it.isSimulation
        }
        if (!hasActiveRealAmapNav) return

        val now = System.currentTimeMillis()
        val isAnnouncement = event?.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT
        if (!isAnnouncement && (now - lastAmapReadMillis) < AMAP_THROTTLE_MS) return

        val collected = LinkedHashSet<String>(96)
        var turnTextBounds: Rect? = null
        var turnArrowImageBounds: Rect? = null
        var amapFloatingWindowBounds: Rect? = null
        var amapIsFullscreen = false

        event?.text?.forEach { cs ->
            val s = cs?.toString()?.trim()
            if (!s.isNullOrEmpty() && s.length <= 120) {
                collected.add(s)
            }
        }

        rootInActiveWindow?.let { root ->
            if (root.packageName?.toString() == TargetPackages.AMAP) {
                amapIsFullscreen = true
                val found = collectVisibleTextsBounded(root, collected, includeDirectionIds = true, maxNodes = 400)
                if (found.turnTextBounds != null) turnTextBounds = found.turnTextBounds
                if (found.turnArrowImageBounds != null) turnArrowImageBounds = found.turnArrowImageBounds
            }
        }
        runCatching { windows }.getOrNull()?.forEach { window ->
            val root = window.root ?: return@forEach
            if (root.packageName?.toString() == TargetPackages.AMAP) {
                val wb = Rect()
                window.getBoundsInScreen(wb)
                if (!amapIsFullscreen && !wb.isEmpty && wb.width() >= 120 && wb.height() >= 80) {
                    amapFloatingWindowBounds = wb
                }
                val found = collectVisibleTextsBounded(root, collected, includeDirectionIds = true, maxNodes = 250)
                if (turnTextBounds == null && found.turnTextBounds != null) {
                    turnTextBounds = found.turnTextBounds
                }
                if (turnArrowImageBounds == null && found.turnArrowImageBounds != null) {
                    turnArrowImageBounds = found.turnArrowImageBounds
                }
            }
        }

        if (collected.isEmpty()) return
        val snapshot = collected.joinToString(" ")
        val hasStrongNavHint = navPageHints.any { snapshot.contains(it, ignoreCase = true) }
        if (!hasStrongNavHint) return

        val textManeuver = app.ruleEngine.detectNavigationManeuver(snapshot)
        if (textManeuver != NavigationManeuver.UNKNOWN) {
            lastDetectedArrowManeuver = textManeuver
        }

        val snapshotChanged = snapshot != lastAmapSnapshot
        lastAmapReadMillis = now
        lastAmapSnapshot = snapshot

        val effectiveManeuver = if (textManeuver != NavigationManeuver.UNKNOWN) {
            textManeuver
        } else {
            lastDetectedArrowManeuver
        }
        val posted = app.coordinator.updateNavigationFromAmapScreen(
            screenText = snapshot,
            maneuverOverride = effectiveManeuver.takeIf { it != NavigationManeuver.UNKNOWN }
        )

        // Capture throttled screenshot to classify turn arrow (inside fullscreen banner OR floating/PiP window!)
        // AND sample Amap's right-side vertical traffic bar (when fullscreen).
        val hudThrottle = if (lastDetectedArrowManeuver == NavigationManeuver.UNKNOWN) {
            ARROW_RETRY_THROTTLE_MS
        } else {
            ARROW_CAPTURE_THROTTLE_MS
        }
        if ((now - lastArrowCaptureMillis) >= hudThrottle) {
            lastArrowCaptureMillis = now
            captureAndClassifyAmapHud(
                app = app,
                snapshot = snapshot,
                textManeuver = textManeuver,
                turnTextBounds = turnTextBounds,
                turnArrowImageBounds = turnArrowImageBounds,
                floatingWindowBounds = amapFloatingWindowBounds,
                scanTrafficBar = amapIsFullscreen
            )
        }

        if (snapshotChanged && (now - lastAmapLogMillis) >= 5_000L) {
            lastAmapLogMillis = now
            app.stateStore.recordLog(
                timestampMillis = now,
                packageName = TargetPackages.AMAP,
                appDisplayName = "高德地图 (无障碍前台读取)",
                title = collected.take(3).joinToString(" "),
                text = snapshot.take(260),
                subText = "Accessibility · ${effectiveManeuver.label}",
                bigText = snapshot.take(400),
                channelId = "accessibility_nav",
                isOngoing = true,
                extras = mapOf(
                    "source" to "OrderEtaAccessibilityService",
                    "detectedManeuver" to effectiveManeuver.name,
                    "nodeCount" to collected.size.toString()
                ),
                parseSummary = if (posted) {
                    "已同步高德转向 [${effectiveManeuver.label}] 与距离到实况卡片"
                } else {
                    "已读取前台文本，等待匹配或权限"
                },
                matched = posted
            )
        }
    }

    private fun captureAndClassifyAmapHud(
        app: PixelLiveBridgeApp,
        snapshot: String,
        textManeuver: NavigationManeuver,
        turnTextBounds: Rect?,
        turnArrowImageBounds: Rect?,
        floatingWindowBounds: Rect? = null,
        scanTrafficBar: Boolean = true
    ) {
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBuffer = screenshot.hardwareBuffer
                        try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                                ?: return
                            val swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap.recycle()
                            try {
                                var classified = textManeuver
                                if (classified == NavigationManeuver.UNKNOWN) {
                                    val candidateRegions = buildCandidateArrowRegions(
                                        screenWidth = swBitmap.width,
                                        screenHeight = swBitmap.height,
                                        turnTextBounds = turnTextBounds,
                                        turnArrowImageBounds = turnArrowImageBounds,
                                        floatingWindowBounds = floatingWindowBounds
                                    )
                                    for (region in candidateRegions) {
                                        classified = TurnArrowBitmapClassifier.classifyFromDarkPill(swBitmap, region)
                                        if (classified != NavigationManeuver.UNKNOWN) break
                                    }
                                }

                                val realTrafficSegments = if (scanTrafficBar) {
                                    com.pixellive.bridge.engine.AmapTrafficBarExtractor
                                        .extractFromScreenshot(swBitmap)
                                } else {
                                    emptyList()
                                }

                                if (classified != NavigationManeuver.UNKNOWN) {
                                    lastDetectedArrowManeuver = classified
                                }

                                val effectiveManeuver = classified.takeIf { it != NavigationManeuver.UNKNOWN }
                                    ?: lastDetectedArrowManeuver.takeIf { it != NavigationManeuver.UNKNOWN }

                                if (effectiveManeuver != null || realTrafficSegments.isNotEmpty()) {
                                    app.coordinator.updateNavigationFromAmapScreen(
                                        screenText = snapshot,
                                        maneuverOverride = effectiveManeuver,
                                        trafficSegmentsOverride = realTrafficSegments.takeIf { it.isNotEmpty() }
                                    )
                                }
                            } finally {
                                swBitmap.recycle()
                            }
                        } finally {
                            hwBuffer.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        val nowErr = System.currentTimeMillis()
                        if ((nowErr - lastAmapLogMillis) >= 5_000L) {
                            lastAmapLogMillis = nowErr
                            app.stateStore.recordLog(
                                timestampMillis = nowErr,
                                packageName = TargetPackages.AMAP,
                                appDisplayName = "高德地图 (箭头识别诊断)",
                                title = "takeScreenshot 失败",
                                text = "errorCode=$errorCode (若为2请重新开关一次无障碍权限或点Shizuku一键配置)",
                                subText = "Accessibility",
                                bigText = "",
                                channelId = "accessibility_nav",
                                isOngoing = false,
                                extras = mapOf("errorCode" to errorCode.toString()),
                                parseSummary = "截屏识别转向失败(code=$errorCode)",
                                matched = false
                            )
                        }
                    }
                }
            )
        }
    }

    private fun buildCandidateArrowRegions(
        screenWidth: Int,
        screenHeight: Int,
        turnTextBounds: Rect?,
        turnArrowImageBounds: Rect?,
        floatingWindowBounds: Rect? = null
    ): List<Rect> {
        val list = mutableListOf<Rect>()
        // 0. If Amap is currently running in background as a Floating Window / PiP mini-window,
        // scan inside that exact floating window bounds!
        if (floatingWindowBounds != null && !floatingWindowBounds.isEmpty) {
            list.add(floatingWindowBounds)
        }
        // 1. Direct sibling ImageView inside the turn pill
        if (turnArrowImageBounds != null && turnArrowImageBounds.width() in 24..420 && turnArrowImageBounds.height() in 24..420) {
            list.add(turnArrowImageBounds)
        }
        // 2. Full top navigation banner/pill area below status bar (BFS isolates dark pill + largest arrow!)
        list.add(
            Rect(
                0,
                (screenHeight * 0.055f).toInt(),
                (screenWidth * 0.95f).toInt(),
                (screenHeight * 0.21f).toInt()
            )
        )
        // 3. Expanded around turnTextBounds if located outside top-left
        if (turnTextBounds != null && turnTextBounds.height() > 12) {
            val h = turnTextBounds.height()
            list.add(
                Rect(
                    (turnTextBounds.left - h * 3.0f).toInt().coerceAtLeast(0),
                    (turnTextBounds.top - h * 1.2f).toInt().coerceAtLeast(0),
                    (turnTextBounds.right + h * 3.5f).toInt().coerceAtMost(screenWidth),
                    (turnTextBounds.bottom + h * 1.2f).toInt().coerceAtMost(screenHeight)
                )
            )
        }
        return list
    }

    override fun onInterrupt() {
        mainHandler.removeCallbacks(bgAmapPollRunnable)
        bgPollScheduled = false
        lastReadWindowSignature = null
        lastAmapSnapshot = ""
        lastDetectedArrowManeuver = NavigationManeuver.UNKNOWN
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(bgAmapPollRunnable)
        bgPollScheduled = false
        super.onDestroy()
    }

    private data class ScanBoundsResult(
        val turnTextBounds: Rect? = null,
        val turnArrowImageBounds: Rect? = null
    )

    private fun collectVisibleTextsBounded(
        node: AccessibilityNodeInfo?,
        out: MutableSet<String>,
        includeDirectionIds: Boolean,
        maxNodes: Int
    ): ScanBoundsResult {
        if (node == null) return ScanBoundsResult()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        var visited = 0
        var turnTextBounds: Rect? = null
        var turnArrowImageBounds: Rect? = null

        while (queue.isNotEmpty() && visited < maxNodes) {
            val current = queue.removeFirst()
            visited++

            val text = current.text?.toString()?.trim()
            if (!text.isNullOrEmpty() && text.length <= 80) {
                out.add(text)
                if (includeDirectionIds && turnTextBounds == null &&
                    (text.contains("米后") || text.contains("公里后"))
                ) {
                    val r = Rect()
                    current.getBoundsInScreen(r)
                    if (!r.isEmpty) {
                        turnTextBounds = r
                        // Inspect parent siblings for the turn arrow ImageView
                        val parent = current.parent
                        if (parent != null) {
                            for (i in 0 until parent.childCount) {
                                val sibling = parent.getChild(i) ?: continue
                                val cls = sibling.className?.toString().orEmpty()
                                if (cls.contains("Image", ignoreCase = true)) {
                                    val sr = Rect()
                                    sibling.getBoundsInScreen(sr)
                                    if (!sr.isEmpty && sr.width() >= 24 && sr.height() >= 24) {
                                        turnArrowImageBounds = sr
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val desc = current.contentDescription?.toString()?.trim()
            if (!desc.isNullOrEmpty() && desc != text && desc.length <= 80) {
                out.add(desc)
            }
            for (i in 0 until current.childCount) {
                current.getChild(i)?.let { queue.add(it) }
            }
        }
        return ScanBoundsResult(turnTextBounds, turnArrowImageBounds)
    }

    companion object {
        private const val AMAP_THROTTLE_MS = 1_000L
        private const val BG_AMAP_POLL_MS = 1_500L
        private const val ARROW_RETRY_THROTTLE_MS = 1_000L
        private const val ARROW_CAPTURE_THROTTLE_MS = 2_200L
    }
}
