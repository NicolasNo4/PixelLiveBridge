package com.pixellive.bridge.liveupdate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.pixellive.bridge.R
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.NavigationManeuver
import com.pixellive.bridge.data.model.ParsedLiveUpdate

/**
 * Generates high-craft, supersampled (192x192) Android 16 Live Update artwork:
 * - Google Maps style large, bold, rounded-stroke geometric turn arrows (fills ~74% of tile, zero cramped micro-text)
 * - Forward-facing horizontal tracker badge on ProgressStyle route bar
 * - High-legibility Chinese fuel/NEV license plate badge for Didi
 * - Bold high-contrast delivery badge for Meituan / Ele.me
 */
class LiveUpdateArtworkFactory(private val context: Context) {

    @DrawableRes
    fun smallIconResFor(parsed: ParsedLiveUpdate): Int {
        return when (parsed.category) {
            AppCategory.NAVIGATION -> maneuverIconRes(parsed.maneuver)
            AppCategory.DELIVERY -> R.drawable.ic_live_delivery
            AppCategory.RIDE_HAILING -> R.drawable.ic_live_ride
            AppCategory.TRAIN -> R.drawable.ic_live_train
            AppCategory.FLIGHT -> R.drawable.ic_live_flight
        }
    }

    @DrawableRes
    fun maneuverIconRes(maneuver: NavigationManeuver): Int = when (maneuver) {
        NavigationManeuver.TURN_LEFT -> R.drawable.ic_hud_turn_left
        NavigationManeuver.TURN_RIGHT -> R.drawable.ic_hud_turn_right
        NavigationManeuver.SLIGHT_LEFT -> R.drawable.ic_hud_slight_left
        NavigationManeuver.SLIGHT_RIGHT -> R.drawable.ic_hud_slight_right
        NavigationManeuver.U_TURN -> R.drawable.ic_hud_u_turn
        NavigationManeuver.ROUNDABOUT -> R.drawable.ic_hud_roundabout
        NavigationManeuver.MERGE -> R.drawable.ic_hud_slight_right
        NavigationManeuver.STRAIGHT -> R.drawable.ic_hud_straight
        NavigationManeuver.ARRIVE -> R.drawable.ic_hud_arrive
        NavigationManeuver.UNKNOWN -> R.drawable.ic_hud_straight
    }

    fun createLargeIcon(parsed: ParsedLiveUpdate, brandColor: Int): Icon {
        return when (parsed.category) {
            AppCategory.NAVIGATION -> createFramelessTurnArrow(
                maneuver = parsed.maneuver,
                navigationMode = parsed.navigationMode
            )
            AppCategory.RIDE_HAILING -> createRideCarModelIcon(
                vehicleInfo = parsed.vehicleInfo,
                plate = parsed.licensePlate
            )
            AppCategory.DELIVERY -> createDeliveryStageIcon(
                packageName = parsed.packageName,
                stageId = parsed.stageId,
                progress = parsed.progress,
                isTerminal = parsed.isTerminal,
                brandColor = brandColor
            )
            AppCategory.TRAIN -> createTravelLiveIcon(
                isTrain = true,
                gateCode = parsed.gateCode,
                phase = parsed.tripUrgencyPhase
            )
            AppCategory.FLIGHT -> createTravelLiveIcon(
                isTrain = false,
                gateCode = parsed.gateCode,
                phase = parsed.tripUrgencyPhase
            )
        }
    }

    /**
     * Circular high-contrast tracker icon for ProgressStyle.setProgressTrackerIcon.
     * For navigation: forward-facing (pointing right along the route bar) bold Google Maps chevron.
     * For delivery: cooking pot while preparing, e-scooter once rider picks up / delivering.
     */
    fun createTrackerBadgeIcon(parsed: ParsedLiveUpdate, brandColor: Int): Icon {
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f

        val fillColor = when (parsed.category) {
            AppCategory.NAVIGATION -> Color.parseColor("#1A73E8")
            else -> brandColor
        }

        // Crisp white halo ring
        canvas.drawCircle(cx, cy, size * 0.48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawCircle(cx, cy, size * 0.40f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor })

        val isPreDeliveryStage = parsed.stageId == "delivery_ordered" ||
            parsed.stageId == "delivery_preparing" ||
            (parsed.stageId.isBlank() && parsed.progress < 66)

        if (parsed.category == AppCategory.NAVIGATION) {
            // Bold forward-facing navigation chevron pointing right along the progress track
            val arrowPath = Path().apply {
                moveTo(cx + 22f, cy)
                lineTo(cx - 14f, cy - 17f)
                lineTo(cx - 7f, cy)
                lineTo(cx - 14f, cy + 17f)
                close()
            }
            canvas.drawPath(arrowPath, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            })
        } else if (parsed.category == AppCategory.DELIVERY && isPreDeliveryStage && !parsed.isTerminal) {
            // Cute mini cooking pot glyph inside tracker dot during order accepted / preparing stages
            val glyphTint = if (isVeryBrightColor(fillColor)) Color.parseColor("#1C1B1F") else Color.WHITE
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = glyphTint; style = Paint.Style.FILL }
            canvas.drawRoundRect(RectF(30f, 44f, 66f, 66f), 8f, 8f, p)
            canvas.drawRoundRect(RectF(28f, 38f, 68f, 43f), 3f, 3f, p)
            canvas.drawCircle(48f, 34f, 4.5f, p)
        } else {
            val iconRes = when (parsed.category) {
                AppCategory.DELIVERY -> R.drawable.ic_live_delivery
                AppCategory.RIDE_HAILING -> R.drawable.ic_live_ride
                AppCategory.NAVIGATION -> R.drawable.ic_live_nav
                AppCategory.TRAIN -> R.drawable.ic_live_train
                AppCategory.FLIGHT -> R.drawable.ic_live_flight
            }
            val glyphTint = if (isVeryBrightColor(fillColor)) Color.parseColor("#1C1B1F") else Color.WHITE
            drawTintedDrawable(canvas, iconRes, glyphTint, 22, 22, size - 22, size - 22)
        }

        return Icon.createWithBitmap(bitmap)
    }

    fun createStartBadgeIcon(brandColor: Int, category: AppCategory = AppCategory.NAVIGATION): Icon {
        val size = 64
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f
        canvas.drawCircle(cx, cy, size * 0.44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawCircle(cx, cy, size * 0.35f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = brandColor })
        if (category == AppCategory.DELIVERY) {
            // Crisp "¥" order-paid emblem matching Meituan's Node 1
            val textColor = if (isVeryBrightColor(brandColor)) Color.parseColor("#1C1B1F") else Color.WHITE
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textColor
                textSize = 28f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText("¥", cx, baseline, textPaint)
        }
        return Icon.createWithBitmap(bitmap)
    }

    fun createEndBadgeIcon(category: AppCategory): Icon {
        val size = 76
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f

        val badgeBg = if (category == AppCategory.NAVIGATION) {
            Color.parseColor("#EA4335")
        } else {
            Color.parseColor("#1E8E3E")
        }

        canvas.drawCircle(cx, cy, size * 0.47f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawCircle(cx, cy, size * 0.39f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = badgeBg })

        val endRes = if (category == AppCategory.NAVIGATION) {
            R.drawable.ic_hud_arrive
        } else {
            R.drawable.ic_live_destination
        }
        drawTintedDrawable(canvas, endRes, Color.WHITE, 18, 18, size - 18, size - 18)
        return Icon.createWithBitmap(bitmap)
    }

    /**
     * Huge, frameless, box-free directional turn arrow (192x192 supersampled on transparent canvas):
     * No rectangle border or background box — pure bold turn arrow filling ~88% of the icon area,
     * colored vibrant Google Blue (#007AFF) for walking/cycling or Emerald Green (#16803C) for driving.
     */
    private fun createFramelessTurnArrow(
        maneuver: NavigationManeuver,
        navigationMode: com.pixellive.bridge.data.model.NavigationMode
    ): Icon {
        val size = 192
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val arrowColor = when {
            maneuver == NavigationManeuver.ARRIVE -> Color.parseColor("#EA4335")
            navigationMode == com.pixellive.bridge.data.model.NavigationMode.WALKING ||
                navigationMode == com.pixellive.bridge.data.model.NavigationMode.CYCLING ->
                Color.parseColor("#007AFF")
            else -> Color.parseColor("#16803C")
        }

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = arrowColor
            style = Paint.Style.STROKE
            strokeWidth = 28f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = arrowColor
            style = Paint.Style.FILL
        }

        when (maneuver) {
            NavigationManeuver.TURN_LEFT -> {
                val stem = Path().apply {
                    moveTo(140f, 174f)
                    lineTo(140f, 92f)
                    quadTo(140f, 64f, 112f, 64f)
                    lineTo(64f, 64f)
                }
                canvas.drawPath(stem, strokePaint)
                drawArrowHead(canvas, fillPaint, tipX = 14f, tipY = 64f, baseX = 74f, baseY = 64f, halfWidth = 42f)
            }

            NavigationManeuver.TURN_RIGHT -> {
                val stem = Path().apply {
                    moveTo(52f, 174f)
                    lineTo(52f, 92f)
                    quadTo(52f, 64f, 80f, 64f)
                    lineTo(128f, 64f)
                }
                canvas.drawPath(stem, strokePaint)
                drawArrowHead(canvas, fillPaint, tipX = 178f, tipY = 64f, baseX = 118f, baseY = 64f, halfWidth = 42f)
            }

            NavigationManeuver.SLIGHT_LEFT -> {
                val stem = Path().apply {
                    moveTo(132f, 174f)
                    lineTo(132f, 122f)
                    quadTo(132f, 100f, 114f, 82f)
                    lineTo(68f, 40f)
                }
                canvas.drawPath(stem, strokePaint)
                drawArrowHead(canvas, fillPaint, tipX = 28f, tipY = 16f, baseX = 76f, baseY = 50f, halfWidth = 38f)
            }

            NavigationManeuver.SLIGHT_RIGHT, NavigationManeuver.MERGE -> {
                val stem = Path().apply {
                    moveTo(60f, 174f)
                    lineTo(60f, 122f)
                    quadTo(60f, 100f, 78f, 82f)
                    lineTo(124f, 40f)
                }
                canvas.drawPath(stem, strokePaint)
                drawArrowHead(canvas, fillPaint, tipX = 164f, tipY = 16f, baseX = 116f, baseY = 50f, halfWidth = 38f)
            }

            NavigationManeuver.STRAIGHT, NavigationManeuver.UNKNOWN -> {
                canvas.drawLine(96f, 176f, 96f, 68f, strokePaint)
                drawArrowHead(canvas, fillPaint, tipX = 96f, tipY = 14f, baseX = 96f, baseY = 76f, halfWidth = 44f)
            }

            NavigationManeuver.U_TURN -> {
                val uPath = Path().apply {
                    moveTo(142f, 170f)
                    lineTo(142f, 72f)
                    arcTo(RectF(54f, 26f, 142f, 114f), 0f, -180f, false)
                    lineTo(54f, 124f)
                }
                canvas.drawPath(uPath, strokePaint)
                drawArrowHead(canvas, fillPaint, tipX = 54f, tipY = 176f, baseX = 54f, baseY = 116f, halfWidth = 36f)
            }

            NavigationManeuver.ROUNDABOUT -> {
                val ringPaint = Paint(strokePaint).apply { strokeWidth = 20f }
                canvas.drawCircle(88f, 98f, 42f, ringPaint)
                canvas.drawLine(88f, 176f, 88f, 140f, ringPaint)
                canvas.drawLine(120f, 68f, 148f, 40f, ringPaint)
                drawArrowHead(canvas, fillPaint, tipX = 176f, tipY = 14f, baseX = 136f, baseY = 52f, halfWidth = 30f)
            }

            NavigationManeuver.ARRIVE -> {
                drawTintedDrawable(canvas, R.drawable.ic_hud_arrive, arrowColor, 14, 10, size - 14, size - 10)
            }
        }

        return Icon.createWithBitmap(bitmap)
    }

    private fun drawArrowHead(
        canvas: Canvas,
        paint: Paint,
        tipX: Float,
        tipY: Float,
        baseX: Float,
        baseY: Float,
        halfWidth: Float
    ) {
        val dx = tipX - baseX
        val dy = tipY - baseY
        val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
        val perpX = -dy / len
        val perpY = dx / len

        val path = Path().apply {
            moveTo(tipX, tipY)
            lineTo(baseX + perpX * halfWidth, baseY + perpY * halfWidth)
            lineTo(baseX - perpX * halfWidth, baseY - perpY * halfWidth)
            close()
        }
        canvas.drawPath(path, paint)
    }

    private enum class VehicleBodyType { SEDAN, SUV, MPV }

    private data class VehiclePaintPalette(
        val topHighlight: Int,
        val bodyMid: Int,
        val bodyDark: Int,
        val strokeColor: Int,
        val trimColor: Int
    )

    /**
     * Frameless, sculpted 3/4 front-left car model (192x192 supersampled on transparent canvas)
     * automatically matching the ride's paint color (12 finishes) and body silhouette (Sedan / SUV / MPV).
     */
    private fun createRideCarModelIcon(
        vehicleInfo: String?,
        plate: String?
    ): Icon {
        val size = 192
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bodyType = detectVehicleBodyType(vehicleInfo)
        val palette = detectVehiclePaint(vehicleInfo, plate)

        // Soft ground contact shadow
        canvas.drawOval(
            RectF(12f, 134f, 180f, 166f),
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 15, 23, 42) }
        )

        when (bodyType) {
            VehicleBodyType.MPV -> drawMpvModel(canvas, palette)
            VehicleBodyType.SUV -> drawSuvModel(canvas, palette)
            VehicleBodyType.SEDAN -> drawSedanModel(canvas, palette)
        }

        return Icon.createWithBitmap(bitmap)
    }

    private fun detectVehicleBodyType(vehicleInfo: String?): VehicleBodyType {
        val text = vehicleInfo.orEmpty().uppercase()
        val mpvKeywords = listOf(
            "009", "D9", "GL8", "M8", "MPV", "梦想家", "赛那", "塞那", "埃尔法",
            "商务", "六座", "七座", "嘉华", "奥德赛", "艾力绅", "库斯途", "腾势", "小鹏X9"
        )
        if (mpvKeywords.any { text.contains(it) }) return VehicleBodyType.MPV

        val suvKeywords = listOf(
            "SUV", "MODEL Y", "元PLUS", "宋", "唐", "理想", "问界", "ES6", "ES8", "EC6",
            "G6", "G9", "埃安Y", "AION Y", "极氪X", "极氪7X", "CR-V", "CRV", "RAV4",
            "途观", "途岳", "探岳", "X3", "X5", "Q5", "GLC", "星越L", "博越", "哈弗", "坦克"
        )
        if (suvKeywords.any { text.contains(it) }) return VehicleBodyType.SUV

        return VehicleBodyType.SEDAN
    }

    private fun detectVehiclePaint(vehicleInfo: String?, plate: String?): VehiclePaintPalette {
        val text = vehicleInfo.orEmpty()
        return when {
            text.contains("黑") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#475569"),
                bodyMid = Color.parseColor("#1E242D"),
                bodyDark = Color.parseColor("#0B0E14"),
                strokeColor = Color.parseColor("#090C10"),
                trimColor = Color.parseColor("#CBD5E1")
            )
            text.contains("白") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#FFFFFF"),
                bodyMid = Color.parseColor("#EDF2F7"),
                bodyDark = Color.parseColor("#CBD5E1"),
                strokeColor = Color.parseColor("#64748B"),
                trimColor = Color.parseColor("#94A3B8")
            )
            text.contains("银") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#F1F5F9"),
                bodyMid = Color.parseColor("#CBD5E1"),
                bodyDark = Color.parseColor("#8C98A8"),
                strokeColor = Color.parseColor("#475569"),
                trimColor = Color.parseColor("#F8FAFC")
            )
            text.contains("灰") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#94A3B8"),
                bodyMid = Color.parseColor("#64748B"),
                bodyDark = Color.parseColor("#334155"),
                strokeColor = Color.parseColor("#1E293B"),
                trimColor = Color.parseColor("#CBD5E1")
            )
            text.contains("蓝") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#60A5FA"),
                bodyMid = Color.parseColor("#2563EB"),
                bodyDark = Color.parseColor("#1E3A8A"),
                strokeColor = Color.parseColor("#172554"),
                trimColor = Color.parseColor("#DBEAFE")
            )
            text.contains("红") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#F87171"),
                bodyMid = Color.parseColor("#DC2626"),
                bodyDark = Color.parseColor("#7F1D1D"),
                strokeColor = Color.parseColor("#450A0A"),
                trimColor = Color.parseColor("#FECACA")
            )
            text.contains("绿") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#4ADE80"),
                bodyMid = Color.parseColor("#16A34A"),
                bodyDark = Color.parseColor("#14532D"),
                strokeColor = Color.parseColor("#052E16"),
                trimColor = Color.parseColor("#DCFCE7")
            )
            text.contains("金") || text.contains("香槟") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#F3E5C0"),
                bodyMid = Color.parseColor("#C9AD6B"),
                bodyDark = Color.parseColor("#8A7039"),
                strokeColor = Color.parseColor("#57441E"),
                trimColor = Color.parseColor("#FEF9C3")
            )
            text.contains("棕") || text.contains("咖") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#A1887F"),
                bodyMid = Color.parseColor("#6D4C41"),
                bodyDark = Color.parseColor("#3E2723"),
                strokeColor = Color.parseColor("#261614"),
                trimColor = Color.parseColor("#D7CCC8")
            )
            text.contains("紫") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#A78BFA"),
                bodyMid = Color.parseColor("#7C3AED"),
                bodyDark = Color.parseColor("#4C1D95"),
                strokeColor = Color.parseColor("#2E1065"),
                trimColor = Color.parseColor("#EDE9FE")
            )
            text.contains("橙") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#FDBA74"),
                bodyMid = Color.parseColor("#EA580C"),
                bodyDark = Color.parseColor("#9A3412"),
                strokeColor = Color.parseColor("#431407"),
                trimColor = Color.parseColor("#FFEDD5")
            )
            text.contains("黄") -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#FDE047"),
                bodyMid = Color.parseColor("#EAB308"),
                bodyDark = Color.parseColor("#A16207"),
                strokeColor = Color.parseColor("#713F12"),
                trimColor = Color.parseColor("#FEF9C3")
            )
            plate == null -> VehiclePaintPalette(
                // Searching / dispatching neutral sleek silver-pearl car
                topHighlight = Color.parseColor("#F1F5F9"),
                bodyMid = Color.parseColor("#CBD5E1"),
                bodyDark = Color.parseColor("#94A3B8"),
                strokeColor = Color.parseColor("#475569"),
                trimColor = Color.parseColor("#FF7A00")
            )
            else -> VehiclePaintPalette(
                topHighlight = Color.parseColor("#FFFFFF"),
                bodyMid = Color.parseColor("#E2E8F0"),
                bodyDark = Color.parseColor("#94A3B8"),
                strokeColor = Color.parseColor("#475569"),
                trimColor = Color.parseColor("#CBD5E1")
            )
        }
    }

    private fun drawSedanModel(canvas: Canvas, p: VehiclePaintPalette) {
        val bodyPath = Path().apply {
            moveTo(16f, 128f)
            quadTo(14f, 108f, 24f, 100f)
            lineTo(54f, 90f)
            quadTo(76f, 64f, 106f, 62f)
            lineTo(146f, 64f)
            quadTo(168f, 70f, 176f, 92f)
            quadTo(182f, 110f, 176f, 128f)
            lineTo(162f, 134f)
            lineTo(26f, 138f)
            close()
        }
        drawCarBodyWithGradient(canvas, bodyPath, p, topY = 60f, bottomY = 140f)

        // Front windshield + sleek side glass
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                54f, 64f, 160f, 100f,
                Color.parseColor("#334155"),
                Color.parseColor("#0F172A"),
                Shader.TileMode.CLAMP
            )
        }
        val windshield = Path().apply {
            moveTo(56f, 92f)
            quadTo(76f, 69f, 98f, 68f)
            lineTo(96f, 92f)
            close()
        }
        val sideGlass = Path().apply {
            moveTo(102f, 68f)
            lineTo(144f, 70f)
            quadTo(158f, 74f, 164f, 90f)
            lineTo(100f, 92f)
            close()
        }
        canvas.drawPath(windshield, glassPaint)
        canvas.drawPath(sideGlass, glassPaint)

        // Chrome beltline + specular glass glint
        canvas.drawLine(100f, 93f, 165f, 91f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.trimColor
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
        })
        canvas.drawLine(68f, 84f, 84f, 72f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 255, 255, 255)
            strokeWidth = 3.5f
            strokeCap = Paint.Cap.ROUND
        })

        // Sharp LED headlight + front intake grille
        canvas.drawRoundRect(
            RectF(20f, 104f, 44f, 113f),
            4f, 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FEF9C3") }
        )
        canvas.drawRoundRect(
            RectF(22f, 120f, 46f, 130f),
            4f, 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") }
        )

        drawAlloyWheel(canvas, cx = 64f, cy = 136f, radius = 21f)
        drawAlloyWheel(canvas, cx = 148f, cy = 131f, radius = 19f)
    }

    private fun drawSuvModel(canvas: Canvas, p: VehiclePaintPalette) {
        val bodyPath = Path().apply {
            moveTo(16f, 128f)
            quadTo(14f, 104f, 24f, 94f)
            lineTo(54f, 86f)
            quadTo(74f, 54f, 102f, 52f)
            lineTo(156f, 54f)
            quadTo(174f, 60f, 178f, 90f)
            lineTo(178f, 126f)
            lineTo(164f, 133f)
            lineTo(24f, 138f)
            close()
        }
        drawCarBodyWithGradient(canvas, bodyPath, p, topY = 50f, bottomY = 140f)

        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                54f, 54f, 168f, 96f,
                Color.parseColor("#334155"),
                Color.parseColor("#0F172A"),
                Shader.TileMode.CLAMP
            )
        }
        val windshield = Path().apply {
            moveTo(56f, 88f)
            quadTo(74f, 60f, 96f, 58f)
            lineTo(94f, 88f)
            close()
        }
        val sideGlass = Path().apply {
            moveTo(100f, 58f)
            lineTo(154f, 60f)
            quadTo(166f, 64f, 170f, 86f)
            lineTo(98f, 88f)
            close()
        }
        canvas.drawPath(windshield, glassPaint)
        canvas.drawPath(sideGlass, glassPaint)

        // Roof rail + chrome beltline
        canvas.drawLine(98f, 54f, 156f, 56f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.trimColor
            strokeWidth = 3.5f
            strokeCap = Paint.Cap.ROUND
        })
        canvas.drawLine(98f, 89f, 170f, 87f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.trimColor
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
        })

        // LED headlights + dark grille
        canvas.drawRoundRect(
            RectF(20f, 98f, 44f, 108f),
            4f, 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FEF9C3") }
        )
        canvas.drawRoundRect(
            RectF(22f, 114f, 46f, 128f),
            4f, 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") }
        )

        drawAlloyWheel(canvas, cx = 64f, cy = 135f, radius = 22f)
        drawAlloyWheel(canvas, cx = 148f, cy = 130f, radius = 20f)
    }

    /**
     * Luxury upright 3/4 MPV silhouette (Zeekr 009 / Denza D9 / GL8 style) with vertical chrome grille.
     */
    private fun drawMpvModel(canvas: Canvas, p: VehiclePaintPalette) {
        val bodyPath = Path().apply {
            moveTo(18f, 130f)
            lineTo(18f, 96f)
            quadTo(20f, 84f, 36f, 80f)
            lineTo(54f, 76f)
            quadTo(72f, 46f, 96f, 44f)
            lineTo(164f, 46f)
            quadTo(176f, 48f, 178f, 66f)
            lineTo(178f, 124f)
            lineTo(164f, 132f)
            lineTo(26f, 138f)
            close()
        }
        drawCarBodyWithGradient(canvas, bodyPath, p, topY = 44f, bottomY = 140f)

        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                52f, 48f, 174f, 92f,
                Color.parseColor("#3B4554"),
                Color.parseColor("#0F172A"),
                Shader.TileMode.CLAMP
            )
        }
        val windshield = Path().apply {
            moveTo(52f, 82f)
            quadTo(72f, 52f, 92f, 50f)
            lineTo(90f, 84f)
            close()
        }
        val sideGlass = Path().apply {
            moveTo(96f, 50f)
            lineTo(168f, 52f)
            lineTo(172f, 84f)
            lineTo(94f, 86f)
            close()
        }
        canvas.drawPath(windshield, glassPaint)
        canvas.drawPath(sideGlass, glassPaint)

        // Chrome upper window trim + sliding door handle accent
        canvas.drawLine(94f, 50f, 168f, 52f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.trimColor
            strokeWidth = 4f
            strokeCap = Paint.Cap.ROUND
        })
        canvas.drawLine(112f, 98f, 134f, 97f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.trimColor
            strokeWidth = 4f
            strokeCap = Paint.Cap.ROUND
        })

        // Signature luxury vertical chrome grille (Zeekr 009 style)
        val grilleRect = RectF(21f, 96f, 48f, 132f)
        canvas.drawRoundRect(grilleRect, 5f, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#111827") })
        val slatPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            strokeWidth = 2.4f
        }
        for (sx in listOf(26f, 32f, 38f, 44f)) {
            canvas.drawLine(sx, 99f, sx, 129f, slatPaint)
        }

        // Sharp LED DRL headlights
        canvas.drawRoundRect(
            RectF(22f, 86f, 38f, 93f),
            3f, 3f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FEF9C3") }
        )

        drawAlloyWheel(canvas, cx = 66f, cy = 136f, radius = 22f)
        drawAlloyWheel(canvas, cx = 148f, cy = 130f, radius = 20f)
    }

    private fun drawCarBodyWithGradient(
        canvas: Canvas,
        bodyPath: Path,
        p: VehiclePaintPalette,
        topY: Float,
        bottomY: Float
    ) {
        canvas.drawPath(
            bodyPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    0f, topY, 0f, bottomY,
                    intArrayOf(p.topHighlight, p.bodyMid, p.bodyDark),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        )
        canvas.drawPath(
            bodyPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = p.strokeColor
                strokeWidth = 3.5f
                strokeJoin = Paint.Join.ROUND
            }
        )
    }

    private fun drawAlloyWheel(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        // Tire
        canvas.drawCircle(cx, cy, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#111827") })
        // Alloy rim ring
        canvas.drawCircle(cx, cy, radius * 0.64f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8") })
        canvas.drawCircle(cx, cy, radius * 0.48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#334155") })
        // Multi-spoke metallic sheen
        val spokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            strokeWidth = 2.4f
            strokeCap = Paint.Cap.ROUND
        }
        val r = radius * 0.56f
        canvas.drawLine(cx - r, cy, cx + r, cy, spokePaint)
        canvas.drawLine(cx, cy - r, cx, cy + r, spokePaint)
        canvas.drawLine(cx - r * 0.7f, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f, spokePaint)
        canvas.drawLine(cx - r * 0.7f, cy + r * 0.7f, cx + r * 0.7f, cy - r * 0.7f, spokePaint)
        // Center hubcap
        canvas.drawCircle(cx, cy, radius * 0.18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") })
    }

    /**
     * Stage-aware, cute frameless Delivery illustrations (192x192 supersampled on transparent canvas):
     * - Stage 1 (<=25%, 已接单): Cozy storefront awning & order bag
     * - Stage 2 (26..59%, 备餐中/待取餐): Cute steaming cooking pot + puffy chef hat (NO scooter!)
     * - Stage 3..4 (60..99%, 配送中/即将送达): Adorable cartoon Meituan kangaroo-ear helmet rider / Ele.me blue rider on e-scooter!
     * - Stage 5 (100% / terminal, 已送达): Takeout meal bag + green checkmark
     */
    private fun createDeliveryStageIcon(
        packageName: String,
        stageId: String,
        progress: Int,
        isTerminal: Boolean,
        brandColor: Int
    ): Icon {
        val size = 192
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val isMeituan = packageName == com.pixellive.bridge.data.TargetPackages.MEITUAN ||
            packageName == com.pixellive.bridge.data.TargetPackages.MEITUAN_TAKEOUT

        when {
            isTerminal || progress >= 100 -> drawDeliveredBagIllustration(canvas, brandColor)
            stageId == "delivery_ordered" -> drawStoreOrderIllustration(canvas, brandColor)
            stageId == "delivery_preparing" -> drawCookingPotIllustration(canvas, brandColor)
            stageId == "delivery_delivering" || stageId == "delivery_arriving" ->
                drawCartoonRiderIllustration(canvas, isMeituan, brandColor)
            progress >= 66 -> drawCartoonRiderIllustration(canvas, isMeituan, brandColor)
            progress >= 33 -> drawCookingPotIllustration(canvas, brandColor)
            else -> drawStoreOrderIllustration(canvas, brandColor)
        }
        return Icon.createWithBitmap(bitmap)
    }

    /** Stage 1 (已下单/已接单): Cozy cute storefront awning */
    private fun drawStoreOrderIllustration(canvas: Canvas, brandColor: Int) {
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeJoin = Paint.Join.ROUND
        }
        // Ground shadow
        canvas.drawOval(RectF(26f, 154f, 166f, 174f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(38, 15, 23, 42) })

        // Shop walls
        val wallRect = RectF(34f, 84f, 158f, 162f)
        canvas.drawRoundRect(wallRect, 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFDF7") })
        canvas.drawRoundRect(wallRect, 16f, 16f, outline)

        // Warm door + window
        canvas.drawRoundRect(RectF(52f, 114f, 92f, 162f), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = brandColor })
        canvas.drawRoundRect(RectF(52f, 114f, 92f, 162f), 10f, 10f, outline)
        canvas.drawRoundRect(RectF(104f, 110f, 144f, 142f), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#BAE6FD") })
        canvas.drawRoundRect(RectF(104f, 110f, 144f, 142f), 10f, 10f, outline)

        // Striped scalloped awning roof
        val awningRect = RectF(22f, 44f, 170f, 92f)
        canvas.drawRoundRect(awningRect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = brandColor })
        val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRect(54f, 47f, 78f, 89f, stripePaint)
        canvas.drawRect(114f, 47f, 138f, 89f, stripePaint)
        canvas.drawRoundRect(awningRect, 18f, 18f, outline)
    }

    /** Stage 2 (备餐中/待取餐): Cute steaming cooking pot + puffy chef toque hat (NO e-scooter!) */
    private fun drawCookingPotIllustration(canvas: Canvas, brandColor: Int) {
        val darkStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // Ground shadow
        canvas.drawOval(RectF(32f, 158f, 160f, 178f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 15, 23, 42) })

        // Cute side pot handles
        canvas.drawRoundRect(RectF(16f, 110f, 44f, 128f), 9f, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#374151") })
        canvas.drawRoundRect(RectF(148f, 110f, 176f, 128f), 9f, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#374151") })

        // Pot body in brand color gradient
        val potRect = RectF(34f, 102f, 158f, 166f)
        canvas.drawRoundRect(
            potRect, 24f, 24f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(34f, 102f, 158f, 166f, brandColor, darkenColor(brandColor, 0.85f), Shader.TileMode.CLAMP)
            }
        )
        canvas.drawRoundRect(potRect, 24f, 24f, darkStroke)

        // Glossy shine on pot
        canvas.drawLine(52f, 120f, 52f, 146f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 255, 255, 255)
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
        })

        // Pot lid rim
        val lidRect = RectF(28f, 92f, 164f, 108f)
        canvas.drawRoundRect(lidRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") })
        canvas.drawRoundRect(lidRect, 8f, 8f, darkStroke)

        // Puffy cute chef hat floating above the pot
        val chefFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle(72f, 50f, 22f, chefFill)
        canvas.drawCircle(96f, 38f, 24f, chefFill)
        canvas.drawCircle(120f, 50f, 22f, chefFill)
        canvas.drawRoundRect(RectF(66f, 54f, 126f, 80f), 10f, 10f, chefFill)

        // Crisp outline for chef hat
        canvas.drawArc(RectF(50f, 28f, 94f, 72f), 125f, 165f, false, darkStroke)
        canvas.drawArc(RectF(72f, 14f, 120f, 62f), 195f, 150f, false, darkStroke)
        canvas.drawArc(RectF(98f, 28f, 142f, 72f), 250f, 165f, false, darkStroke)
        canvas.drawRoundRect(RectF(66f, 66f, 126f, 82f), 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = brandColor })
        canvas.drawRoundRect(RectF(66f, 66f, 126f, 82f), 6f, 6f, darkStroke)

        // Cute rising warm steam waves on left & right
        val steamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F97316")
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
        }
        val leftSteam = Path().apply {
            moveTo(34f, 80f)
            quadTo(26f, 68f, 34f, 56f)
            quadTo(42f, 44f, 34f, 34f)
        }
        val rightSteam = Path().apply {
            moveTo(158f, 80f)
            quadTo(150f, 68f, 158f, 56f)
            quadTo(166f, 44f, 158f, 34f)
        }
        canvas.drawPath(leftSteam, steamPaint)
        canvas.drawPath(rightSteam, steamPaint)
    }

    /**
     * Stage 3 & 4 (配送中/即将送达): Super cute cartoon Meituan kangaroo-ear helmet rider (or Ele.me blue rider) on e-scooter!
     */
    private fun drawCartoonRiderIllustration(canvas: Canvas, isMeituan: Boolean, brandColor: Int) {
        val suitColor = if (isMeituan) Color.parseColor("#FFC300") else Color.parseColor("#0095FF")
        val accentDark = Color.parseColor("#1F2937")
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentDark
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // Ground shadow
        canvas.drawOval(RectF(20f, 156f, 174f, 178f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 15, 23, 42) })

        // Cute zoom speed lines on the left
        val windPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isMeituan) Color.parseColor("#F59E0B") else Color.parseColor("#38BDF8")
            strokeWidth = 5f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(10f, 56f, 34f, 56f, windPaint)
        canvas.drawLine(6f, 74f, 24f, 74f, windPaint)

        // Rear delivery thermal food box
        val boxRect = RectF(18f, 84f, 70f, 128f)
        canvas.drawRoundRect(boxRect, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = suitColor })
        canvas.drawLine(18f, 98f, 70f, 98f, outline)
        canvas.drawRoundRect(boxRect, 12f, 12f, outline)

        // Scooter rear & front wheels
        drawCuteScooterWheel(canvas, cx = 52f, cy = 152f, radius = 20f)
        drawCuteScooterWheel(canvas, cx = 148f, cy = 152f, radius = 20f)

        // Scooter deck & cute curved front fairing
        val scooterBody = Path().apply {
            moveTo(34f, 134f)
            lineTo(106f, 134f)
            quadTo(124f, 134f, 132f, 96f)
            lineTo(148f, 96f)
            quadTo(164f, 114f, 162f, 144f)
            lineTo(126f, 148f)
            lineTo(34f, 148f)
            close()
        }
        canvas.drawPath(scooterBody, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawPath(scooterBody, outline)

        // Front yellow headlight + handlebar
        canvas.drawCircle(159f, 108f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FEF08A") })
        canvas.drawCircle(159f, 108f, 8f, outline)
        canvas.drawLine(134f, 84f, 146f, 96f, outline)
        canvas.drawLine(126f, 84f, 144f, 84f, outline)

        // Chibi rider torso (brand jacket) + arm reaching handlebar
        val torsoRect = RectF(74f, 84f, 118f, 132f)
        canvas.drawRoundRect(torsoRect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = suitColor })
        canvas.drawRoundRect(torsoRect, 18f, 18f, outline)
        canvas.drawLine(104f, 96f, 132f, 88f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = suitColor
            strokeWidth = 14f
            strokeCap = Paint.Cap.ROUND
        })
        canvas.drawLine(104f, 96f, 132f, 88f, outline)

        // Chibi cute head (big friendly proportion)
        val headCx = 104f
        val headCy = 58f
        val headR = 26f
        canvas.drawCircle(headCx, headCy, headR, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFE2C2") })
        canvas.drawCircle(headCx, headCy, headR, outline)

        // Brand helmet dome covering upper half of head
        val helmetRect = RectF(headCx - headR - 3f, headCy - headR - 3f, headCx + headR + 3f, headCy + headR + 1f)
        canvas.drawArc(helmetRect, 175f, 195f, true, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = suitColor })
        canvas.drawArc(helmetRect, 175f, 195f, true, outline)

        if (isMeituan) {
            // Iconic cute Meituan black kangaroo ears on top of the yellow helmet!
            val leftEar = Path().apply {
                moveTo(86f, 34f)
                quadTo(78f, 10f, 94f, 12f)
                quadTo(104f, 16f, 100f, 32f)
                close()
            }
            val rightEar = Path().apply {
                moveTo(106f, 32f)
                quadTo(108f, 10f, 124f, 14f)
                quadTo(130f, 22f, 118f, 35f)
                close()
            }
            val earFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentDark }
            canvas.drawPath(leftEar, earFill)
            canvas.drawPath(rightEar, earFill)
            // Warm yellow inner ear dots
            val innerEar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = suitColor }
            canvas.drawCircle(93f, 22f, 4f, innerEar)
            canvas.drawCircle(116f, 23f, 4f, innerEar)
        } else {
            // Ele.me cute white visor + helmet crest
            canvas.drawRoundRect(
                RectF(112f, 38f, 136f, 50f),
                6f, 6f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            )
            canvas.drawRoundRect(RectF(112f, 38f, 136f, 50f), 6f, 6f, outline)
        }

        // Cute smiling face: eyes + rosy blush cheek + happy smile
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentDark }
        canvas.drawCircle(113f, 62f, 3.6f, eyePaint)
        canvas.drawCircle(124f, 62f, 3.2f, eyePaint)
        canvas.drawCircle(107f, 69f, 4.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FDA4AF") })
        canvas.drawArc(
            RectF(112f, 66f, 124f, 75f),
            10f, 155f, false,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentDark
                style = Paint.Style.STROKE
                strokeWidth = 3.2f
                strokeCap = Paint.Cap.ROUND
            }
        )
    }

    private fun drawCuteScooterWheel(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.drawCircle(cx, cy, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1F2937") })
        canvas.drawCircle(cx, cy, radius * 0.48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") })
        canvas.drawCircle(cx, cy, radius * 0.22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#64748B") })
    }

    /** Stage 5 (已送达): Cute takeout meal bag + emerald green checkmark badge */
    private fun drawDeliveredBagIllustration(canvas: Canvas, brandColor: Int) {
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawOval(RectF(30f, 156f, 156f, 176f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(38, 15, 23, 42) })

        // Bag handles
        canvas.drawArc(RectF(66f, 24f, 120f, 76f), 180f, 180f, false, outline)

        // Takeout bag body
        val bagRect = RectF(34f, 56f, 152f, 164f)
        canvas.drawRoundRect(
            bagRect, 18f, 18f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(34f, 56f, 152f, 164f, brandColor, darkenColor(brandColor, 0.86f), Shader.TileMode.CLAMP)
            }
        )
        canvas.drawRoundRect(bagRect, 18f, 18f, outline)

        // White seal label across bag
        canvas.drawRoundRect(RectF(56f, 88f, 130f, 118f), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })

        // Green delivered checkmark badge on bottom-right
        val badgeCx = 144f
        val badgeCy = 140f
        canvas.drawCircle(badgeCx, badgeCy, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawCircle(badgeCx, badgeCy, 26f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#16A34A") })
        val check = Path().apply {
            moveTo(badgeCx - 12f, badgeCy + 1f)
            lineTo(badgeCx - 3f, badgeCy + 10f)
            lineTo(badgeCx + 13f, badgeCy - 9f)
        }
        canvas.drawPath(check, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        })
    }

    /**
     * Two-phase 12306 Train & Ctrip/Airline Flight artwork (192x192 supersampled):
     * - Phase 1 (T-5h .. T-1h): Frameless sleek Fuxing bullet train / ascending jetliner in calm blue
     * - Phase 2 (Last 1 hour): Ultra-prominent glowing Amber (#F97316) or Crimson (#EF4444) badge
     *   with white train/plane glyph + GIANT bold Gate code (e.g. "B12" / "C23") for instant glanceability!
     */
    private fun createTravelLiveIcon(
        isTrain: Boolean,
        gateCode: String?,
        phase: com.pixellive.bridge.data.model.TripUrgencyPhase?
    ): Icon {
        val size = 192
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val isUrgent = phase == com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR ||
            phase == com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL

        if (isUrgent) {
            val isLastCall = phase == com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL
            val topCol = if (isLastCall) Color.parseColor("#FF3B30") else Color.parseColor("#FF9500")
            val botCol = if (isLastCall) Color.parseColor("#B91C1C") else Color.parseColor("#EA580C")
            val rect = RectF(6f, 6f, size - 6f, size - 6f)

            canvas.drawRoundRect(
                rect, 44f, 44f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, 0f, 0f, size.toFloat(), topCol, botCol, Shader.TileMode.CLAMP)
                }
            )
            // Crisp inner highlight border
            canvas.drawRoundRect(
                RectF(14f, 14f, size - 14f, size - 14f),
                36f, 36f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(160, 255, 255, 255)
                    style = Paint.Style.STROKE
                    strokeWidth = 5f
                }
            )

            val iconRes = if (isTrain) R.drawable.ic_live_train else R.drawable.ic_live_flight
            drawTintedDrawable(canvas, iconRes, Color.WHITE, 56, 22, size - 56, 98)

            val badgeLabel = when {
                !gateCode.isNullOrBlank() -> gateCode.take(5)
                isTrain -> "检票"
                else -> "登机"
            }
            canvas.drawText(
                badgeLabel,
                size / 2f,
                158f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textSize = if (badgeLabel.length <= 3) 56f else 44f
                }
            )
            return Icon.createWithBitmap(bitmap)
        }

        // Phase 1 (T-5h .. T-1h): Frameless calm sleek vehicle illustration
        if (isTrain) {
            drawBulletTrainIllustration(canvas)
        } else {
            drawJetlinerIllustration(canvas)
        }
        return Icon.createWithBitmap(bitmap)
    }

    /** Frameless streamlined high-speed Fuxing bullet train nose (calm railway blue) */
    private fun drawBulletTrainIllustration(canvas: Canvas) {
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E3A8A")
            style = Paint.Style.STROKE
            strokeWidth = 5f
            strokeJoin = Paint.Join.ROUND
        }
        // Track shadow
        canvas.drawOval(RectF(18f, 146f, 174f, 170f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(38, 15, 23, 42) })

        // Aerodynamic bullet body
        val body = Path().apply {
            moveTo(22f, 140f)
            quadTo(22f, 92f, 70f, 58f)
            quadTo(96f, 44f, 134f, 44f)
            lineTo(174f, 44f)
            lineTo(174f, 142f)
            lineTo(28f, 148f)
            close()
        }
        canvas.drawPath(
            body,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 44f, 0f, 148f,
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#DBEAFE"),
                    Shader.TileMode.CLAMP
                )
            }
        )
        canvas.drawPath(body, outline)

        // Signature blue/crimson aerodynamic speed stripe along flank
        val stripe = Path().apply {
            moveTo(26f, 118f)
            quadTo(66f, 108f, 172f, 104f)
            lineTo(172f, 122f)
            quadTo(68f, 124f, 26f, 132f)
            close()
        }
        canvas.drawPath(stripe, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D63DC") })

        // Dark aerodynamic cockpit windshield + passenger windows
        val cockpit = Path().apply {
            moveTo(56f, 88f)
            quadTo(76f, 62f, 108f, 60f)
            lineTo(106f, 88f)
            close()
        }
        canvas.drawPath(cockpit, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") })
        canvas.drawRoundRect(RectF(116f, 64f, 142f, 86f), 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") })
        canvas.drawRoundRect(RectF(150f, 64f, 170f, 86f), 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") })

        // Warm LED nose headlight
        canvas.drawOval(RectF(30f, 104f, 48f, 114f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FEF08A") })
    }

    /** Frameless modern jet airliner climbing right-upward (calm aviation sky blue) */
    private fun drawJetlinerIllustration(canvas: Canvas) {
        // Subtle sky contrail arcs
        val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 56, 189, 248)
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(16f, 152f, 52f, 128f, trailPaint)
        canvas.drawLine(28f, 168f, 64f, 144f, trailPaint)

        canvas.save()
        canvas.rotate(-28f, 96f, 96f)

        val fuselage = Path().apply {
            moveTo(22f, 100f)
            lineTo(148f, 82f)
            quadTo(176f, 82f, 180f, 96f)
            quadTo(176f, 110f, 148f, 110f)
            lineTo(22f, 108f)
            close()
        }
        val mainWing = Path().apply {
            moveTo(84f, 98f)
            lineTo(124f, 96f)
            lineTo(86f, 158f)
            lineTo(66f, 154f)
            close()
        }
        val farWing = Path().apply {
            moveTo(92f, 86f)
            lineTo(122f, 84f)
            lineTo(94f, 38f)
            lineTo(76f, 42f)
            close()
        }
        val tailFin = Path().apply {
            moveTo(26f, 98f)
            lineTo(54f, 94f)
            lineTo(30f, 56f)
            lineTo(16f, 60f)
            close()
        }

        val darkBlue = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0369A1") }
        val brightBlue = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(20f, 70f, 180f, 120f, Color.parseColor("#38BDF8"), Color.parseColor("#0284C7"), Shader.TileMode.CLAMP)
        }
        val wingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0284C7") }
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0C4A6E")
            style = Paint.Style.STROKE
            strokeWidth = 4f
            strokeJoin = Paint.Join.ROUND
        }

        canvas.drawPath(farWing, darkBlue)
        canvas.drawPath(tailFin, darkBlue)
        canvas.drawPath(tailFin, outline)
        canvas.drawPath(fuselage, brightBlue)
        canvas.drawPath(fuselage, outline)
        canvas.drawPath(mainWing, wingPaint)
        canvas.drawPath(mainWing, outline)

        // Cockpit glass glint
        canvas.drawOval(RectF(152f, 87f, 170f, 95f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") })
        canvas.restore()
    }

    private fun drawTintedDrawable(
        canvas: Canvas,
        @DrawableRes resId: Int,
        tintColor: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int
    ) {
        val drawable = ContextCompat.getDrawable(context, resId)?.mutate() ?: return
        drawable.setTint(tintColor)
        drawable.setBounds(left, top, right, bottom)
        drawable.draw(canvas)
    }

    private fun isVeryBrightColor(color: Int): Boolean {
        val luminance = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
        return luminance > 0.68
    }

    private fun darkenColor(color: Int, factor: Float): Int {
        return Color.argb(
            Color.alpha(color),
            (Color.red(color) * factor).toInt().coerceIn(0, 255),
            (Color.green(color) * factor).toInt().coerceIn(0, 255),
            (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        )
    }
}
