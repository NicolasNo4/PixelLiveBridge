package com.pixellive.bridge.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.pixellive.bridge.data.model.TrafficCondition
import com.pixellive.bridge.data.model.TrafficSegment
import kotlin.math.roundToInt

/**
 * Extracts REAL live traffic conditions from Amap's right-edge vertical traffic bar (路况光柱 / TMA bar).
 *
 * Verified against real Pixel Amap driving & walking screenshots:
 * - Driving bar sits around x ≈ 96%..97.5% of screen width (slender width ≈ 1.5% of width),
 *   spanning y ≈ 18%..72% of screen height (bottom = current position, top = destination).
 * - Walking screen has no right-side vertical traffic bar (max run = 1px -> returns emptyList).
 */
object AmapTrafficBarExtractor {

    fun extractFromScreenshot(screenshot: Bitmap): List<TrafficSegment> {
        val w = screenshot.width
        val h = screenshot.height
        if (w < 200 || h < 400) return emptyList()

        val xStart = (w * 0.90f).toInt().coerceIn(0, w - 1)
        val xEnd = (w * 0.995f).toInt().coerceIn(xStart + 1, w)
        val yStart = (h * 0.16f).toInt().coerceIn(0, h - 1)
        val yEnd = (h * 0.78f).toInt().coerceIn(yStart + 1, h)

        val stripW = xEnd - xStart
        val stripH = yEnd - yStart
        if (stripW < 8 || stripH < 80) return emptyList()

        val pixels = IntArray(stripW * stripH)
        screenshot.getPixels(pixels, 0, stripW, xStart, yStart, stripW, stripH)

        val hsv = FloatArray(3)
        val minBarHeight = (h * 0.14f).toInt().coerceAtLeast(60)
        val maxBarWidth = (w * 0.045f).toInt().coerceAtLeast(16)
        val xStep = if (w > 600) 2 else 1

        var bestLocalX = -1
        var bestRunLen = 0
        var bestRunTop = 0
        var bestRunBottom = 0

        var lx = 0
        while (lx < stripW) {
            var curStart = -1
            var curEnd = -1
            var curCount = 0
            var gap = 0

            for (ly in 0 until stripH) {
                val cond = classifyTrafficPixel(pixels[ly * stripW + lx], hsv)
                if (cond != null) {
                    if (curStart < 0) curStart = ly
                    curEnd = ly
                    curCount++
                    gap = 0
                } else if (curStart >= 0) {
                    gap++
                    if (gap > 4) {
                        val span = curEnd - curStart + 1
                        if (curCount >= minBarHeight && span > bestRunLen) {
                            bestRunLen = span
                            bestLocalX = lx
                            bestRunTop = curStart
                            bestRunBottom = curEnd
                        }
                        curStart = -1
                        curEnd = -1
                        curCount = 0
                        gap = 0
                    }
                }
            }
            if (curStart >= 0) {
                val span = curEnd - curStart + 1
                if (curCount >= minBarHeight && span > bestRunLen) {
                    bestRunLen = span
                    bestLocalX = lx
                    bestRunTop = curStart
                    bestRunBottom = curEnd
                }
            }
            lx += xStep
        }

        if (bestLocalX < 0 || bestRunLen < minBarHeight) {
            return emptyList()
        }

        // Validate that this is Amap's slender vertical traffic bar (width <= 4.5% of screen)
        // rather than a wide green park or blue body of water on the right edge of the map.
        val sampleYs = listOf(
            bestRunTop + bestRunLen / 4,
            bestRunTop + bestRunLen / 2,
            bestRunTop + (bestRunLen * 3) / 4
        )
        val widths = sampleYs.map { sy ->
            measureHorizontalWidth(pixels, stripW, bestLocalX, sy.coerceIn(0, stripH - 1), hsv)
        }.sorted()
        val medianWidth = widths[1]
        if (medianWidth < 2 || medianWidth > maxBarWidth) {
            return emptyList()
        }

        // Recenter X inside the bar at its midpoint for cleanest pixel sampling
        val midY = (bestRunTop + bestRunBottom) / 2
        val barBounds = measureHorizontalBounds(pixels, stripW, bestLocalX, midY, hsv)
        val centerX = ((barBounds.first + barBounds.second) / 2).coerceIn(0, stripW - 1)

        // Sample bottom-to-top (current position -> destination)
        val bottomToTop = ArrayList<TrafficCondition>(bestRunLen)
        val rowStep = if (bestRunLen > 400) 2 else 1
        var ly = bestRunBottom
        while (ly >= bestRunTop) {
            val cond = sampleRowMajority(pixels, stripW, centerX, ly, hsv)
            if (cond != null) {
                bottomToTop.add(cond)
            }
            ly -= rowStep
        }

        return compressTrafficColumn(bottomToTop)
    }

    /**
     * Pure-Kotlin segment compressor & noise filter (unit-tested):
     * - Compresses bottom-to-top pixel labels into runs summing to 100
     * - Absorbs tiny anti-aliasing/bridge blips (<3%, or <5% NO_DATA slivers) into neighbors
     * - Merges adjacent identical conditions so an all-green Amap bar yields [SMOOTH(100)]
     */
    private class MutableRun(var condition: TrafficCondition, var count: Int)

    fun compressTrafficColumn(conditionsBottomToTop: List<TrafficCondition>): List<TrafficSegment> {
        if (conditionsBottomToTop.isEmpty()) return emptyList()

        val runs = mutableListOf<MutableRun>()
        for (cond in conditionsBottomToTop) {
            if (runs.isNotEmpty() && runs.last().condition == cond) {
                runs.last().count++
            } else {
                runs.add(MutableRun(cond, 1))
            }
        }

        val total = conditionsBottomToTop.size.toFloat()

        // Absorb tiny noise slivers into adjacent larger neighbor
        var changed = true
        while (changed && runs.size > 1) {
            changed = false
            for (i in runs.indices) {
                val pct = (runs[i].count / total) * 100f
                val threshold = if (runs[i].condition == TrafficCondition.NO_DATA) 5.0f else 3.0f
                if (pct < threshold) {
                    val leftNeighbor = if (i > 0) runs[i - 1] else null
                    val rightNeighbor = if (i + 1 < runs.size) runs[i + 1] else null
                    val target = when {
                        leftNeighbor != null && rightNeighbor != null ->
                            if (leftNeighbor.count >= rightNeighbor.count) leftNeighbor else rightNeighbor
                        leftNeighbor != null -> leftNeighbor
                        else -> rightNeighbor
                    }
                    if (target != null) {
                        target.count += runs[i].count
                        runs.removeAt(i)
                        mergeAdjacentRuns(runs)
                        changed = true
                        break
                    }
                }
            }
        }

        // Cap to at most 8 segments by merging smallest interior sliver if needed
        while (runs.size > 8) {
            val minIdx = runs.indices.minByOrNull { runs[it].count } ?: break
            val targetIdx = when {
                minIdx == 0 -> 1
                minIdx == runs.lastIndex -> minIdx - 1
                runs[minIdx - 1].count >= runs[minIdx + 1].count -> minIdx - 1
                else -> minIdx + 1
            }
            runs[targetIdx].count += runs[minIdx].count
            runs.removeAt(minIdx)
            mergeAdjacentRuns(runs)
        }

        // Convert to integer lengths summing to exactly 100
        val lengths = runs.map { ((it.count / total) * 100f).roundToInt().coerceAtLeast(1) }.toMutableList()
        val diff = 100 - lengths.sum()
        if (diff != 0) {
            val largestIdx = lengths.indices.maxByOrNull { lengths[it] } ?: lengths.lastIndex
            lengths[largestIdx] = (lengths[largestIdx] + diff).coerceAtLeast(1)
        }

        return runs.mapIndexed { idx, run ->
            TrafficSegment(length = lengths[idx], condition = run.condition)
        }
    }

    private fun mergeAdjacentRuns(runs: MutableList<MutableRun>) {
        var i = 0
        while (i + 1 < runs.size) {
            if (runs[i].condition == runs[i + 1].condition) {
                runs[i].count += runs[i + 1].count
                runs.removeAt(i + 1)
            } else {
                i++
            }
        }
    }

    private fun sampleRowMajority(
        pixels: IntArray,
        stripW: Int,
        centerX: Int,
        y: Int,
        hsv: FloatArray
    ): TrafficCondition? {
        val row = y * stripW
        val c0 = classifyTrafficPixel(pixels[row + centerX], hsv)
        val cL = if (centerX > 0) classifyTrafficPixel(pixels[row + centerX - 1], hsv) else null
        val cR = if (centerX + 1 < stripW) classifyTrafficPixel(pixels[row + centerX + 1], hsv) else null
        return when {
            cL != null && cL == cR -> cL
            c0 != null -> c0
            cL != null -> cL
            else -> cR
        }
    }

    private fun measureHorizontalBounds(
        pixels: IntArray,
        stripW: Int,
        x: Int,
        y: Int,
        hsv: FloatArray
    ): Pair<Int, Int> {
        val row = y * stripW
        var left = x
        while (left > 0 && classifyTrafficPixel(pixels[row + left - 1], hsv) != null) {
            left--
        }
        var right = x
        while (right + 1 < stripW && classifyTrafficPixel(pixels[row + right + 1], hsv) != null) {
            right++
        }
        return left to right
    }

    private fun measureHorizontalWidth(
        pixels: IntArray,
        stripW: Int,
        x: Int,
        y: Int,
        hsv: FloatArray
    ): Int {
        val (l, r) = measureHorizontalBounds(pixels, stripW, x, y, hsv)
        return r - l + 1
    }

    fun classifyTrafficPixel(pixel: Int, hsvOut: FloatArray = FloatArray(3)): TrafficCondition? {
        Color.colorToHSV(pixel, hsvOut)
        val hue = hsvOut[0]
        val sat = hsvOut[1]
        val value = hsvOut[2]

        if (sat < 0.42f || value < 0.35f) return null

        return when {
            hue in 100f..168f -> TrafficCondition.SMOOTH
            hue in 18f..62f -> TrafficCondition.SLOW
            hue < 18f || hue >= 338f -> {
                if (value < 0.62f) TrafficCondition.SEVERE else TrafficCondition.CONGESTED
            }
            hue in 195f..250f && sat >= 0.48f -> TrafficCondition.NO_DATA
            else -> null
        }
    }
}
