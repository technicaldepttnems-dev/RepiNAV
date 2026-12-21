package com.example.esp32

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import com.example.ble.RepiBandProtocol
import com.example.navigation.DistanceFormatter
import com.example.navigation.LatLngPoint
import com.example.navigation.NavigationUiState
import com.example.ui.components.MapTileLoader
import com.example.ui.components.MapTileStyle
import com.example.ui.components.TileLayer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

data class RenderedEsp32Frame(
    val bitmap: Bitmap,
    val jpegBytes: ByteArray
)

/**
 * Renders a crisp 240x320 (or 320x240 landscape) live navigation map frame specifically tuned
 * for the ESP32-2432S028 (CYD) 2.8" ILI9341 TFT display using real OSM / Esri Satellite tiles,
 * route geometry, speed signs, enforcement cameras, Vietnamese maneuver banner, and telemetry bar.
 */
object Esp32MapFrameRenderer {

    private const val TILE_SIZE = 256.0
    private val DEFAULT_CENTER = LatLngPoint(10.7769, 106.7009)

    private data class TileCoord(
        val layer: TileLayer,
        val z: Int,
        val tx: Int,
        val wrappedX: Int,
        val ty: Int,
        val screenX: Int,
        val screenY: Int
    )

    suspend fun render(
        navState: NavigationUiState,
        mapStyle: MapTileStyle,
        width: Int,
        height: Int,
        zoom: Int,
        useMetric: Boolean,
        jpegQuality: Int
    ): RenderedEsp32Frame {
        val safeW = width.coerceIn(160, 480)
        val safeH = height.coerceIn(160, 480)
        val tileZoom = zoom.coerceIn(11, 18)
        val center = navState.currentLocation
            ?: navState.activeRoute?.geometry?.firstOrNull()
            ?: DEFAULT_CENTER

        val worldScale = 2.0.pow(tileZoom.toDouble()) * TILE_SIZE
        val centerWorld = latLngToWorldPx(center.lat, center.lng, worldScale)
        // Shift map center slightly downward so more road ahead is visible below the top HUD
        val topBannerHeight = if (safeH >= safeW) 66f else 54f
        val bottomBarHeight = if (safeH >= safeW) 42f else 36f
        val usableCenterY = topBannerHeight + (safeH - topBannerHeight - bottomBarHeight) * 0.56f
        val topLeftX = centerWorld.first - safeW / 2.0
        val topLeftY = centerWorld.second - usableCenterY

        val numTiles = 1 shl tileZoom
        val startTileX = floor(topLeftX / TILE_SIZE).toInt()
        val endTileX = floor((topLeftX + safeW) / TILE_SIZE).toInt()
        val startTileY = floor(topLeftY / TILE_SIZE).toInt().coerceAtLeast(0)
        val endTileY = floor((topLeftY + safeH) / TILE_SIZE).toInt().coerceAtMost(numTiles - 1)

        val layers = TileLayer.activeLayersFor(mapStyle)
        val tilesToDraw = mutableListOf<TileCoord>()
        val missingTiles = mutableListOf<TileCoord>()

        for (layer in layers) {
            for (tx in startTileX..endTileX) {
                val wrappedX = ((tx % numTiles) + numTiles) % numTiles
                for (ty in startTileY..endTileY) {
                    val coord = TileCoord(
                        layer = layer,
                        z = tileZoom,
                        tx = tx,
                        wrappedX = wrappedX,
                        ty = ty,
                        screenX = floor(tx * TILE_SIZE - topLeftX).toInt(),
                        screenY = floor(ty * TILE_SIZE - topLeftY).toInt()
                    )
                    tilesToDraw.add(coord)
                    if (MapTileLoader.getCachedBitmap(layer, tileZoom, wrappedX, ty) == null) {
                        missingTiles.add(coord)
                    }
                }
            }
        }

        // Fetch any uncached visible tiles in parallel within a short budget so streaming stays responsive
        if (missingTiles.isNotEmpty()) {
            withTimeoutOrNull(1800L) {
                coroutineScope {
                    missingTiles.take(12).map { tc ->
                        async { MapTileLoader.loadBitmap(tc.layer, tc.z, tc.wrappedX, tc.ty) }
                    }.awaitAll()
                }
            }
        }

        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Base background color
        canvas.drawColor(
            if (mapStyle == MapTileStyle.SATELLITE) Color.parseColor("#111B22") else Color.parseColor("#E8ECEF")
        )

        val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        val srcRect = Rect()
        val dstRect = Rect()

        for (tc in tilesToDraw) {
            val bmp = MapTileLoader.getCachedBitmap(tc.layer, tc.z, tc.wrappedX, tc.ty)
            dstRect.set(tc.screenX, tc.screenY, tc.screenX + 257, tc.screenY + 257)
            if (bmp != null) {
                canvas.drawBitmap(bmp, null, dstRect, tilePaint)
            } else if (tc.layer == layers.first() && tileZoom > 3) {
                val parent = MapTileLoader.getCachedBitmap(
                    tc.layer,
                    tileZoom - 1,
                    tc.wrappedX shr 1,
                    tc.ty shr 1
                )
                if (parent != null) {
                    val sx = (tc.wrappedX and 1) * 128
                    val sy = (tc.ty and 1) * 128
                    srcRect.set(sx, sy, sx + 128, sy + 128)
                    canvas.drawBitmap(parent, srcRect, dstRect, tilePaint)
                }
            }
        }

        fun toScreen(pt: LatLngPoint): Pair<Float, Float> {
            val w = latLngToWorldPx(pt.lat, pt.lng, worldScale)
            return (w.first - topLeftX).toFloat() to (w.second - topLeftY).toFloat()
        }

        // Route polyline
        val routePoints = navState.activeRoute?.geometry.orEmpty()
        if (routePoints.size >= 2) {
            val path = Path()
            routePoints.forEachIndexed { idx, pt ->
                val (sx, sy) = toScreen(pt)
                if (idx == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
            }
            val casingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 9f
                color = if (mapStyle == MapTileStyle.SATELLITE) Color.WHITE else Color.parseColor("#0A3D62")
            }
            val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 5.5f
                color = Color.parseColor("#00A8FF")
            }
            canvas.drawPath(path, casingPaint)
            canvas.drawPath(path, innerPaint)

            // Origin & Destination markers
            val (ox, oy) = toScreen(routePoints.first())
            drawDotMarker(canvas, ox, oy, 5.5f, Color.parseColor("#16A34A"), Color.WHITE)
            val (dx, dy) = toScreen(routePoints.last())
            drawDotMarker(canvas, dx, dy, 6.5f, Color.parseColor("#E53935"), Color.WHITE)
        }

        // Speed-limit signs on map
        navState.allSpeedSigns.forEach { sign ->
            val (sx, sy) = toScreen(sign.location)
            if (sx in -20f..(safeW + 20f) && sy in -20f..(safeH + 20f)) {
                drawSpeedSignBadge(canvas, sx, sy, 10.5f, sign.maxSpeedKmh)
            }
        }

        // Enforcement cameras on map
        navState.allCameras.forEach { cam ->
            val (sx, sy) = toScreen(cam.location)
            if (sx in -20f..(safeW + 20f) && sy in -20f..(safeH + 20f)) {
                drawCameraBadge(canvas, sx, sy, 8.5f)
            }
        }

        // Current GPS position dot
        navState.currentLocation?.let { loc ->
            val (gx, gy) = toScreen(loc)
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(80, 0, 168, 255)
            }
            canvas.drawCircle(gx, gy, 15f, haloPaint)
            drawDotMarker(canvas, gx, gy, 7.5f, Color.parseColor("#1565C0"), Color.WHITE)
        }

        // Top Vietnamese maneuver HUD banner
        drawTopBanner(
            canvas = canvas,
            width = safeW,
            bannerHeight = topBannerHeight,
            navState = navState,
            useMetric = useMetric
        )

        // Bottom speed / limit / camera bar
        drawBottomBar(
            canvas = canvas,
            width = safeW,
            height = safeH,
            barHeight = bottomBarHeight,
            navState = navState,
            useMetric = useMetric
        )

        val baos = ByteArrayOutputStream(24_000)
        val quality = jpegQuality.coerceIn(35, 92)
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        return RenderedEsp32Frame(
            bitmap = bitmap,
            jpegBytes = baos.toByteArray()
        )
    }

    private fun latLngToWorldPx(lat: Double, lng: Double, scale: Double): Pair<Double, Double> {
        val x = ((lng + 180.0) / 360.0) * scale
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = ((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0) * scale
        return x to y
    }

    private fun drawDotMarker(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        fillColor: Int,
        strokeColor: Int
    ) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = strokeColor }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        canvas.drawCircle(cx, cy, radius + 2.2f, stroke)
        canvas.drawCircle(cx, cy, radius, fill)
    }

    private fun drawSpeedSignBadge(canvas: Canvas, cx: Float, cy: Float, radius: Float, speed: Int) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.8f
            color = Color.parseColor("#DC2626")
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            textSize = radius * 0.92f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawCircle(cx, cy, radius, bg)
        canvas.drawCircle(cx, cy, radius - 1.2f, ring)
        val yOffset = (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(speed.toString(), cx, cy - yOffset, textPaint)
    }

    private fun drawCameraBadge(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
            color = Color.parseColor("#111827")
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textAlign = Paint.Align.CENTER
            textSize = radius * 1.15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawCircle(cx, cy, radius, bg)
        canvas.drawCircle(cx, cy, radius, border)
        val yOffset = (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText("C", cx, cy - yOffset, textPaint)
    }

    private fun drawTopBanner(
        canvas: Canvas,
        width: Int,
        bannerHeight: Float,
        navState: NavigationUiState,
        useMetric: Boolean
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(232, 11, 18, 32)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), bannerHeight, bgPaint)

        val accentColor = when {
            navState.isRerouting -> Color.parseColor("#F59E0B")
            navState.isOverSpeedLimit -> Color.parseColor("#EF4444")
            navState.isNavigating && navState.distanceToNextTurnMeters in 1..60 -> Color.parseColor("#F59E0B")
            navState.isNavigating -> Color.parseColor("#22C55E")
            else -> Color.parseColor("#38BDF8")
        }
        val accentPaint = Paint().apply { color = accentColor }
        canvas.drawRect(0f, bannerHeight - 3f, width.toFloat(), bannerHeight, accentPaint)

        // Maneuver arrow box
        val boxPad = 8f
        val boxSize = bannerHeight - boxPad * 2f - 2f
        val boxRect = RectF(boxPad, boxPad, boxPad + boxSize, boxPad + boxSize)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") }
        canvas.drawRoundRect(boxRect, 10f, 10f, boxPaint)

        drawManeuverArrow(
            canvas = canvas,
            cx = boxRect.centerX(),
            cy = boxRect.centerY(),
            size = boxSize * 0.62f,
            maneuver = if (navState.isNavigating) navState.currentManeuver else RepiBandProtocol.ManeuverType.STRAIGHT,
            color = accentColor
        )

        val textLeft = boxRect.right + 10f
        val textMaxW = (width - textLeft - 8f).coerceAtLeast(40f)

        val primaryText = when {
            navState.isRerouting -> "Tính lại..."
            navState.isNavigating -> DistanceFormatter.format(navState.distanceToNextTurnMeters, useMetric)
            else -> "RepiNav Live"
        }
        val distPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (bannerHeight > 60f) 22f else 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(primaryText, textLeft, bannerHeight * 0.44f, distPaint)

        val secondaryRaw = when {
            navState.isRerouting -> "Đang cập nhật tuyến mới"
            navState.isNavigating -> navState.currentStreet.ifBlank { navState.currentInstruction }
            else -> navState.gpsStatusText
        }
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textSize = if (bannerHeight > 60f) 13f else 11.5f
        }
        val ellipsized = TextUtils.ellipsize(secondaryRaw, subPaint, textMaxW, TextUtils.TruncateAt.END)
        canvas.drawText(ellipsized.toString(), textLeft, bannerHeight * 0.78f, subPaint)
    }

    private fun drawBottomBar(
        canvas: Canvas,
        width: Int,
        height: Int,
        barHeight: Float,
        navState: NavigationUiState,
        useMetric: Boolean
    ) {
        val barTop = height - barHeight
        val bgPaint = Paint().apply {
            color = if (navState.isOverSpeedLimit) Color.argb(238, 127, 29, 29) else Color.argb(232, 11, 18, 32)
        }
        canvas.drawRect(0f, barTop, width.toFloat(), height.toFloat(), bgPaint)

        val speedUnit = if (useMetric) "km/h" else "mph"
        val speedVal = if (useMetric) navState.currentSpeedKmh else (navState.currentSpeedKmh * 0.621371).toInt()
        val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (navState.isOverSpeedLimit) Color.parseColor("#FCA5A5") else Color.WHITE
            textSize = barHeight * 0.56f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = barHeight * 0.28f
        }
        val speedStr = speedVal.toString()
        val baseline = barTop + barHeight * 0.70f
        canvas.drawText(speedStr, 10f, baseline, speedPaint)
        val numW = speedPaint.measureText(speedStr)
        canvas.drawText(speedUnit, 13f + numW, baseline, unitPaint)

        // Speed limit badge on right-center
        navState.roadSpeedLimitKmh?.let { limit ->
            val signRadius = barHeight * 0.36f
            drawSpeedSignBadge(canvas, width - signRadius - 10f, barTop + barHeight / 2f, signRadius, limit)
        }

        // Camera distance chip or ETA in middle
        val camDist = navState.nearestCameraDistanceMeters
        val centerText = when {
            camDist != null && camDist <= 1500 -> "CAM ${DistanceFormatter.format(camDist, useMetric)}"
            navState.isNavigating && navState.etaMinutes > 0 -> "ETA ${navState.etaMinutes}p"
            else -> ""
        }
        if (centerText.isNotEmpty()) {
            val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (camDist != null && camDist <= 1500) Color.parseColor("#FBBF24") else Color.parseColor("#38BDF8")
                textSize = barHeight * 0.32f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val rightLimit = if (navState.roadSpeedLimitKmh != null) width - barHeight - 8f else width - 10f
            val leftStart = 20f + numW + unitPaint.measureText(speedUnit)
            val cx = (leftStart + rightLimit) / 2f
            canvas.drawText(centerText, cx, barTop + barHeight * 0.62f, midPaint)
        }
    }

    private fun drawManeuverArrow(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        maneuver: RepiBandProtocol.ManeuverType,
        color: Int
    ) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = (size * 0.16f).coerceAtLeast(3.5f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val r = size * 0.44f
        val path = Path()
        when (maneuver) {
            RepiBandProtocol.ManeuverType.TURN_LEFT,
            RepiBandProtocol.ManeuverType.SHARP_LEFT -> {
                path.moveTo(cx + r * 0.25f, cy + r)
                path.lineTo(cx + r * 0.25f, cy - r * 0.15f)
                path.lineTo(cx - r * 0.85f, cy - r * 0.15f)
                canvas.drawPath(path, stroke)
                drawArrowHead(canvas, cx - r * 0.85f, cy - r * 0.15f, -1f, 0f, r * 0.48f, stroke)
            }
            RepiBandProtocol.ManeuverType.TURN_RIGHT,
            RepiBandProtocol.ManeuverType.SHARP_RIGHT -> {
                path.moveTo(cx - r * 0.25f, cy + r)
                path.lineTo(cx - r * 0.25f, cy - r * 0.15f)
                path.lineTo(cx + r * 0.85f, cy - r * 0.15f)
                canvas.drawPath(path, stroke)
                drawArrowHead(canvas, cx + r * 0.85f, cy - r * 0.15f, 1f, 0f, r * 0.48f, stroke)
            }
            RepiBandProtocol.ManeuverType.SLIGHT_LEFT -> {
                path.moveTo(cx + r * 0.3f, cy + r)
                path.lineTo(cx + r * 0.3f, cy + r * 0.1f)
                path.lineTo(cx - r * 0.65f, cy - r * 0.8f)
                canvas.drawPath(path, stroke)
                drawArrowHead(canvas, cx - r * 0.65f, cy - r * 0.8f, -0.7f, -0.7f, r * 0.45f, stroke)
            }
            RepiBandProtocol.ManeuverType.SLIGHT_RIGHT -> {
                path.moveTo(cx - r * 0.3f, cy + r)
                path.lineTo(cx - r * 0.3f, cy + r * 0.1f)
                path.lineTo(cx + r * 0.65f, cy - r * 0.8f)
                canvas.drawPath(path, stroke)
                drawArrowHead(canvas, cx + r * 0.65f, cy - r * 0.8f, 0.7f, -0.7f, r * 0.45f, stroke)
            }
            RepiBandProtocol.ManeuverType.U_TURN -> {
                path.moveTo(cx + r * 0.45f, cy + r)
                path.lineTo(cx + r * 0.45f, cy - r * 0.25f)
                val arcRect = RectF(cx - r * 0.45f, cy - r * 0.85f, cx + r * 0.45f, cy + r * 0.05f)
                path.arcTo(arcRect, 0f, -180f)
                path.lineTo(cx - r * 0.45f, cy + r * 0.75f)
                canvas.drawPath(path, stroke)
                drawArrowHead(canvas, cx - r * 0.45f, cy + r * 0.75f, 0f, 1f, r * 0.42f, stroke)
            }
            RepiBandProtocol.ManeuverType.ROUNDABOUT -> {
                canvas.drawCircle(cx, cy, r * 0.5f, stroke)
                canvas.drawLine(cx, cy + r, cx, cy + r * 0.5f, stroke)
                canvas.drawLine(cx, cy - r * 0.5f, cx, cy - r, stroke)
                drawArrowHead(canvas, cx, cy - r, 0f, -1f, r * 0.38f, stroke)
            }
            RepiBandProtocol.ManeuverType.ARRIVE -> {
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
                canvas.drawCircle(cx, cy - r * 0.15f, r * 0.55f, fill)
                val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.parseColor("#1E293B") }
                canvas.drawCircle(cx, cy - r * 0.15f, r * 0.22f, hole)
            }
            else -> {
                canvas.drawLine(cx, cy + r, cx, cy - r * 0.85f, stroke)
                drawArrowHead(canvas, cx, cy - r * 0.85f, 0f, -1f, r * 0.5f, stroke)
            }
        }
    }

    private fun drawArrowHead(
        canvas: Canvas,
        tipX: Float,
        tipY: Float,
        dirX: Float,
        dirY: Float,
        wing: Float,
        paint: Paint
    ) {
        val len = kotlin.math.hypot(dirX.toDouble(), dirY.toDouble()).toFloat().coerceAtLeast(0.001f)
        val ux = dirX / len
        val uy = dirY / len
        val px = -uy
        val py = ux
        val path = Path().apply {
            moveTo(tipX - ux * wing + px * wing * 0.72f, tipY - uy * wing + py * wing * 0.72f)
            lineTo(tipX, tipY)
            lineTo(tipX - ux * wing - px * wing * 0.72f, tipY - uy * wing - py * wing * 0.72f)
        }
        canvas.drawPath(path, paint)
    }
}
