package com.pixellive.bridge.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.pixellive.bridge.data.model.NavigationManeuver
import kotlin.math.abs

/**
 * Pure-Kotlin (<2ms) dark-pill connected-component geometric classifier for Amap's white-on-dark
 * turn arrow icons in BOTH Driving mode ("[ ↰ 19m 元庆路 ]") and Walking mode ("[ 20米后 ↰ ]").
 *
 * Isolates the dark navigation banner/pill first, extracts interior white connected components via
 * BFS, excludes closed ovals (like digit '0'), and selects the LARGEST area arrow component so it
 * works regardless of whether the arrow is on the far left (driving) or far right (walking).
 */
object TurnArrowBitmapClassifier {

    fun classifyFromDarkPill(screenshot: Bitmap, searchRect: Rect): NavigationManeuver {
        val left = searchRect.left.coerceIn(0, screenshot.width - 1)
        val top = searchRect.top.coerceIn(0, screenshot.height - 1)
        val right = searchRect.right.coerceIn(left + 1, screenshot.width)
        val bottom = searchRect.bottom.coerceIn(top + 1, screenshot.height)
        val rawW = right - left
        val rawH = bottom - top
        if (rawW < 48 || rawH < 32) return NavigationManeuver.UNKNOWN

        val rawPixels = IntArray(rawW * rawH)
        screenshot.getPixels(rawPixels, 0, rawW, left, top, rawW, rawH)

        // Downsample 2x on high-DPI Pixel screens (>540px crop width) for <1.5ms BFS execution
        val step = if (rawW > 540) 2 else 1
        val width = (rawW + step - 1) / step
        val height = (rawH + step - 1) / step
        val luma = IntArray(width * height)
        for (y in 0 until height) {
            val srcRow = (y * step) * rawW
            val dstRow = y * width
            for (x in 0 until width) {
                val c = rawPixels[srcRow + x * step]
                luma[dstRow + x] = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
            }
        }

        // Step 1: Locate dark pill/banner interior bounding box (luma <= 75)
        var dMinX = Int.MAX_VALUE
        var dMaxX = Int.MIN_VALUE
        var dMinY = Int.MAX_VALUE
        var dMaxY = Int.MIN_VALUE
        var darkCount = 0

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (luma[row + x] <= 75) {
                    darkCount++
                    if (x < dMinX) dMinX = x
                    if (x > dMaxX) dMaxX = x
                    if (y < dMinY) dMinY = y
                    if (y > dMaxY) dMaxY = y
                }
            }
        }

        val pillW = dMaxX - dMinX + 1
        val pillH = dMaxY - dMinY + 1
        if (darkCount < 250 || pillW < 36 || pillH < 24) {
            return NavigationManeuver.UNKNOWN
        }

        // Restrict scan strictly to the TOP TURN ROW of the dark banner (<= 8.2% of screen height).
        // Prevents expanded GPS warnings ("位于遮挡区域...") and bottom lane-guidance icons ("↑↱")
        // from inflating pillH or causing false right-turn matches.
        val screenHDownsampled = screenshot.height.toFloat() / step.toFloat()
        val topRowBottom = minOf(dMaxY, dMinY + (screenHDownsampled * 0.082f).toInt())

        // Verify the top row is actually a solid dark navigation banner (>= 45% dark pixels),
        // rejecting frames where a white heads-up notification covers Amap's dark banner!
        var topRowDark = 0
        val topRowTotal = ((dMaxX - dMinX + 1) * (topRowBottom - dMinY + 1)).coerceAtLeast(1)
        for (y in dMinY..topRowBottom) {
            val row = y * width
            for (x in dMinX..dMaxX) {
                if (luma[row + x] <= 75) topRowDark++
            }
        }
        if (topRowDark.toFloat() / topRowTotal.toFloat() < 0.45f) {
            return NavigationManeuver.UNKNOWN
        }

        // Step 2: Inset inside the dark pill top turn row to exclude bright outer map pixels
        val topRowH = topRowBottom - dMinY + 1
        val inset = 4.coerceAtMost(minOf(pillW, topRowH) / 6)
        val scanLeft = (dMinX + inset).coerceAtLeast(0)
        val scanRight = (dMaxX - inset).coerceAtMost(width - 1)
        val scanTop = (dMinY + inset).coerceAtLeast(0)
        val scanBottom = (topRowBottom - inset).coerceAtMost(height - 1)
        if (scanRight <= scanLeft || scanBottom <= scanTop) return NavigationManeuver.UNKNOWN

        // Step 3: Connected-component BFS over white pixels (luma >= 190) inside top turn row
        val visited = BooleanArray(width * height)
        val queue = IntArray(width * height)
        val compXs = IntArray(width * height)
        val compYs = IntArray(width * height)

        data class ArrowCandidate(
            val area: Int,
            val heightPx: Int,
            val maneuver: NavigationManeuver
        )

        val candidates = mutableListOf<ArrowCandidate>()
        val minArrowHeight = (screenHDownsampled * 0.025f).toInt().coerceAtLeast(16)
        val maxArrowHeight = (screenHDownsampled * 0.075f).toInt().coerceAtLeast(40)

        for (y in scanTop..scanBottom) {
            for (x in scanLeft..scanRight) {
                val startIdx = y * width + x
                if (visited[startIdx] || luma[startIdx] < 190) continue

                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true

                var count = 0
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var touchesScanEdge = false

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % width
                    val cy = idx / width

                    if (cx == scanLeft || cx == scanRight || cy == scanTop || cy == scanBottom) {
                        touchesScanEdge = true
                    }

                    compXs[count] = cx
                    compYs[count] = cy
                    count++

                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    if (cx + 1 <= scanRight) {
                        val ni = idx + 1
                        if (!visited[ni] && luma[ni] >= 190) {
                            visited[ni] = true
                            queue[tail++] = ni
                        }
                    }
                    if (cx - 1 >= scanLeft) {
                        val ni = idx - 1
                        if (!visited[ni] && luma[ni] >= 190) {
                            visited[ni] = true
                            queue[tail++] = ni
                        }
                    }
                    if (cy + 1 <= scanBottom) {
                        val ni = idx + width
                        if (!visited[ni] && luma[ni] >= 190) {
                            visited[ni] = true
                            queue[tail++] = ni
                        }
                    }
                    if (cy - 1 >= scanTop) {
                        val ni = idx - width
                        if (!visited[ni] && luma[ni] >= 190) {
                            visited[ni] = true
                            queue[tail++] = ni
                        }
                    }
                }

                if (touchesScanEdge || count < 40) continue

                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                val aspect = bw.toFloat() / bh.toFloat()
                if (bh < minArrowHeight || bh > maxArrowHeight || aspect < 0.50f || aspect > 1.75f) continue

                var tl = 0
                var tr = 0
                var bl = 0
                var br = 0
                var bottomTotal = 0
                var bottomCenter = 0
                var bottomEdgeCenter = 0

                for (i in 0 until count) {
                    val nx = (compXs[i] - minX).toFloat() / (bw - 1).coerceAtLeast(1)
                    val ny = (compYs[i] - minY).toFloat() / (bh - 1).coerceAtLeast(1)
                    if (nx < 0.5f && ny < 0.5f) tl++
                    else if (nx >= 0.5f && ny < 0.5f) tr++
                    else if (nx < 0.5f && ny >= 0.5f) bl++
                    else br++

                    if (ny >= 0.55f) {
                        bottomTotal++
                        if (nx in 0.32f..0.68f) bottomCenter++
                    }
                    // Real U-turn is OPEN at bottom-middle; closed digit '0' has white pixels at bottom-middle
                    if (ny >= 0.85f && nx in 0.38f..0.62f) {
                        bottomEdgeCenter++
                    }
                }

                val n = count.toFloat()
                val bottomCenterR = if (bottomTotal > 0) bottomCenter.toFloat() / bottomTotal else 0f
                val isBottomOpen = bottomEdgeCenter == 0
                val classified = classifyQuadrants(
                    tlRatio = tl / n,
                    trRatio = tr / n,
                    blRatio = bl / n,
                    brRatio = br / n,
                    bottomCenterRatio = bottomCenterR,
                    isBottomMiddleOpen = isBottomOpen
                )
                if (classified != NavigationManeuver.UNKNOWN) {
                    candidates.add(ArrowCandidate(area = bw * bh, heightPx = bh, maneuver = classified))
                }
            }
        }

        // Select the LARGEST bounding-box area arrow component — works for BOTH Amap driving
        // (arrow on far left, ~2x larger than digits) and walking (arrow on right, ~2x larger than digits).
        return candidates
            .maxWithOrNull(compareBy<ArrowCandidate> { it.area }.thenBy { it.heightPx })
            ?.maneuver
            ?: NavigationManeuver.UNKNOWN
    }

    /**
     * Pure geometric classifier verified against real Amap driving & walking left-turn arrows:
     * - Driving screenshot: TL=0.41, TR=0.29, BL=0.01, BR=0.29 -> TURN_LEFT
     * - Walking screenshot: TL=0.41, TR=0.31, BL=0.00, BR=0.29 -> TURN_LEFT
     */
    fun classifyQuadrants(
        tlRatio: Float,
        trRatio: Float,
        blRatio: Float,
        brRatio: Float,
        bottomCenterRatio: Float,
        isBottomMiddleOpen: Boolean = true
    ): NavigationManeuver {
        // Left turn (↰): shaft on right (BR), head extending top-left (TL), bottom-left empty (BL ≈ 0)
        if (blRatio < 0.08f && brRatio > 0.16f && tlRatio > 0.18f) {
            return NavigationManeuver.TURN_LEFT
        }
        // Right turn (↱): mirror image — shaft on left (BL), head extending top-right (TR), bottom-right empty
        if (brRatio < 0.08f && blRatio > 0.16f && trRatio > 0.18f) {
            return NavigationManeuver.TURN_RIGHT
        }
        // U-turn (↺): dual lower vertical legs (both BL and BR populated) AND open bottom middle (excludes '0')
        if (isBottomMiddleOpen && blRatio > 0.15f && brRatio > 0.15f && (tlRatio + trRatio) > 0.25f && bottomCenterRatio < 0.55f) {
            return NavigationManeuver.U_TURN
        }
        // Straight (↑): left-right symmetric with centered lower vertical shaft
        if (abs(tlRatio - trRatio) < 0.12f && abs(blRatio - brRatio) < 0.12f && bottomCenterRatio > 0.65f) {
            return NavigationManeuver.STRAIGHT
        }
        // Slight left / slight right diagonal arrows
        if (brRatio > blRatio * 1.6f && tlRatio > trRatio * 1.25f) {
            return NavigationManeuver.SLIGHT_LEFT
        }
        if (blRatio > brRatio * 1.6f && trRatio > tlRatio * 1.25f) {
            return NavigationManeuver.SLIGHT_RIGHT
        }
        return NavigationManeuver.UNKNOWN
    }
}
