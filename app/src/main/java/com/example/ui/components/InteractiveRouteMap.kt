package com.example.ui.components

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.navigation.ActiveRoute
import com.example.navigation.LatLngPoint
import com.example.navigation.PlaceSearchResult
import com.example.navigation.RouteSpeedSign
import com.example.navigation.TrafficCameraHazard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

enum class MapPickTarget {
    ORIGIN,
    DESTINATION
}

private data class SelectedMapMarker(
    val id: Long,
    val isCamera: Boolean,
    val isCustom: Boolean,
    val title: String,
    val subtitle: String
)


private fun worldScale(zoom: Float): Double = 2.0.pow(zoom.toDouble()) * 256.0

private fun latLngToWorldPx(lat: Double, lng: Double, zoom: Float): Offset {
    val scale = worldScale(zoom)
    val x = ((lng + 180.0) / 360.0) * scale
    val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
    val y = ((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0) * scale
    return Offset(x.toFloat(), y.toFloat())
}

private fun worldPxToLatLng(worldX: Double, worldY: Double, zoom: Float): LatLngPoint {
    val scale = worldScale(zoom)
    val lng = ((worldX / scale) * 360.0 - 180.0).coerceIn(-180.0, 180.0)
    val n = PI - (2.0 * PI * worldY) / scale
    val lat = Math.toDegrees(atan(sinh(n))).coerceIn(-85.0, 85.0)
    return LatLngPoint(lat, lng)
}

fun fitRouteCamera(points: List<LatLngPoint>): Pair<LatLngPoint, Float> {
    if (points.isEmpty()) return LatLngPoint(10.7769, 106.7009) to 14f
    if (points.size == 1) return points.first() to 15f

    var minLat = Double.MAX_VALUE
    var maxLat = -Double.MAX_VALUE
    var minLng = Double.MAX_VALUE
    var maxLng = -Double.MAX_VALUE
    for (p in points) {
        if (p.lat < minLat) minLat = p.lat
        if (p.lat > maxLat) maxLat = p.lat
        if (p.lng < minLng) minLng = p.lng
        if (p.lng > maxLng) maxLng = p.lng
    }
    val center = LatLngPoint((minLat + maxLat) / 2.0, (minLng + maxLng) / 2.0)
    val spanDeg = maxOf(maxLat - minLat, maxLng - minLng).coerceAtLeast(0.002)
    val estimatedZoom = (15.8 - ln(spanDeg / 0.004) / ln(2.0)).toFloat().coerceIn(6f, 16.5f)
    return center to estimatedZoom
}

@Composable
fun InteractiveRouteMap(
    center: LatLngPoint,
    zoom: Float,
    onCenterChanged: (LatLngPoint) -> Unit,
    onZoomChanged: (Float) -> Unit,
    currentGps: LatLngPoint?,
    originPoint: LatLngPoint?,
    destinationPoint: LatLngPoint?,
    activeRoute: ActiveRoute?,
    cameras: List<TrafficCameraHazard>,
    speedSigns: List<RouteSpeedSign> = emptyList(),
    customHazardIds: Set<Long> = emptySet(),
    onAddHazardAtLocation: ((LatLngPoint) -> Unit)? = null,
    onDeleteCustomHazard: ((Long) -> Unit)? = null,
    onMapTapped: ((LatLngPoint) -> Unit)? = null,
    onExpandPicker: (() -> Unit)? = null,
    onFitRoute: (() -> Unit)? = null,
    onRecenterGps: (() -> Unit)? = null,
    mapStyle: MapTileStyle = MapTileStyle.STANDARD,
    onMapStyleChange: ((MapTileStyle) -> Unit)? = null,
    isFollowingGps: Boolean = false,
    showCenterDropPin: Boolean = false,
    pinColor: Color = Color(0xFFE53935),
    showStyleChip: Boolean = true,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var tileTick by remember { mutableIntStateOf(0) }
    val requestedKeys = remember { mutableSetOf<String>() }
    var selectedMarker by remember { mutableStateOf<SelectedMapMarker?>(null) }
    var isAddHazardMode by remember { mutableStateOf(false) }

    // Always keep fresh state inside pointerInput without restarting gesture detector mid-drag
    val currentCenter by rememberUpdatedState(center)
    val currentZoom by rememberUpdatedState(zoom)
    val latestOnCenterChanged by rememberUpdatedState(onCenterChanged)
    val latestOnZoomChanged by rememberUpdatedState(onZoomChanged)
    val latestOnMapTapped by rememberUpdatedState(onMapTapped)
    val latestOnAddHazard by rememberUpdatedState(onAddHazardAtLocation)
    val latestIsAddMode by rememberUpdatedState(isAddHazardMode)
    val latestCustomIds by rememberUpdatedState(customHazardIds)
    val latestCameras by rememberUpdatedState(cameras)
    val latestSigns by rememberUpdatedState(speedSigns)
    val latestCanvasSize by rememberUpdatedState(canvasSize)

    var lastTapTimeMs by remember { mutableStateOf(0L) }
    var lastTapOffset by remember { mutableStateOf(Offset.Zero) }

    val signTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 24f
        }
    }
    val camBadgeTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 20f
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1A232D))
            .onSizeChanged { canvasSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downPos = firstDown.position
                        var pastTouchSlop = false
                        var totalPan = Offset.Zero
                        var prevZoom = currentZoom
                        var prevCenter = currentCenter

                        while (true) {
                            val event = awaitPointerEvent()
                            val anyPressed = event.changes.any { it.pressed }
                            if (!anyPressed) {
                                // Pointer released cleanly
                                if (!pastTouchSlop) {
                                    val tapNow = System.currentTimeMillis()
                                    val isDoubleTap = (tapNow - lastTapTimeMs) < 280L &&
                                        hypot(
                                            (downPos.x - lastTapOffset.x).toDouble(),
                                            (downPos.y - lastTapOffset.y).toDouble()
                                        ) < 60.0

                                    val w = latestCanvasSize.width.toFloat()
                                    val h = latestCanvasSize.height.toFloat()

                                    if (isDoubleTap && w > 0f && h > 0f) {
                                        lastTapTimeMs = 0L
                                        val zOld = currentZoom
                                        val zNew = (zOld + 1.25f).coerceIn(4f, 19f)
                                        val cOld = latLngToWorldPx(currentCenter.lat, currentCenter.lng, zOld)
                                        val tapWorldOld = Offset(cOld.x - w / 2f + downPos.x, cOld.y - h / 2f + downPos.y)
                                        val ratio = 2.0.pow((zNew - zOld).toDouble()).toFloat()
                                        val nextCenterPx = Offset(
                                            tapWorldOld.x * ratio - (downPos.x - w / 2f),
                                            tapWorldOld.y * ratio - (downPos.y - h / 2f)
                                        )
                                        latestOnZoomChanged(zNew)
                                        latestOnCenterChanged(
                                            worldPxToLatLng(nextCenterPx.x.toDouble(), nextCenterPx.y.toDouble(), zNew)
                                        )
                                    } else {
                                        lastTapTimeMs = tapNow
                                        lastTapOffset = downPos
                                        if (w > 0f && h > 0f) {
                                            val z = currentZoom
                                            val centerWorld = latLngToWorldPx(currentCenter.lat, currentCenter.lng, z)
                                            val topLeftX = centerWorld.x - w / 2f
                                            val topLeftY = centerWorld.y - h / 2f

                                            // If Add Hazard mode is active, tapping drops a new custom camera/speed sign pin
                                            if (latestIsAddMode && latestOnAddHazard != null) {
                                                val wx = topLeftX + downPos.x
                                                val wy = topLeftY + downPos.y
                                                isAddHazardMode = false
                                                selectedMarker = null
                                                latestOnAddHazard?.invoke(
                                                    worldPxToLatLng(wx.toDouble(), wy.toDouble(), z)
                                                )
                                            } else {
                                                // Check if user tapped a Camera or Speed Sign marker
                                                var hitMarker: SelectedMapMarker? = null
                                                var bestDist = 44.dp.toPx()

                                                for (cam in latestCameras) {
                                                    val p = latLngToWorldPx(cam.location.lat, cam.location.lng, z)
                                                    val sx = p.x - topLeftX
                                                    val sy = p.y - topLeftY
                                                    val d = hypot((downPos.x - sx).toDouble(), (downPos.y - sy).toDouble()).toFloat()
                                                    if (d < bestDist) {
                                                        bestDist = d
                                                        val isCustom = latestCustomIds.contains(cam.id)
                                                        val camTitle = when {
                                                            cam.typeLabel.contains("đèn đỏ", ignoreCase = true) ||
                                                                cam.typeLabel.contains("Red-Light", ignoreCase = true) ->
                                                                if (isCustom) "Camera đèn đỏ (Tự lưu)" else "Camera đèn đỏ / phạt nguội"
                                                            else ->
                                                                if (isCustom) "Camera phạt nguội (Tự lưu)" else "Camera phạt nguội / tốc độ"
                                                        }
                                                        val sub = cam.maxSpeedKmh?.let { "Giới hạn khu vực: $it km/h" }
                                                            ?: "Theo dõi tốc độ & tín hiệu giao thông"
                                                        hitMarker = SelectedMapMarker(cam.id, true, isCustom, camTitle, sub)
                                                    }
                                                }

                                                for (sign in latestSigns) {
                                                    val p = latLngToWorldPx(sign.location.lat, sign.location.lng, z)
                                                    val sx = p.x - topLeftX
                                                    val sy = p.y - topLeftY
                                                    val d = hypot((downPos.x - sx).toDouble(), (downPos.y - sy).toDouble()).toFloat()
                                                    if (d < bestDist) {
                                                        bestDist = d
                                                        val isCustom = latestCustomIds.contains(sign.id)
                                                        hitMarker = SelectedMapMarker(
                                                            id = sign.id,
                                                            isCamera = false,
                                                            isCustom = isCustom,
                                                            title = "Biển giới hạn ${sign.maxSpeedKmh} km/h" +
                                                                if (isCustom) " (Tự lưu)" else "",
                                                            subtitle = sign.roadName
                                                        )
                                                    }
                                                }

                                                if (hitMarker != null) {
                                                    selectedMarker = hitMarker
                                                } else {
                                                    selectedMarker = null
                                                    latestOnMapTapped?.let { tapCb ->
                                                        val wx = topLeftX + downPos.x
                                                        val wy = topLeftY + downPos.y
                                                        tapCb(worldPxToLatLng(wx.toDouble(), wy.toDouble(), z))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                break
                            }

                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val pointerCount = event.changes.count { it.pressed }

                            if (!pastTouchSlop) {
                                totalPan += panChange
                                val dist = hypot(totalPan.x.toDouble(), totalPan.y.toDouble())
                                if (dist > 6.0 || pointerCount >= 2 || abs(zoomChange - 1f) > 0.01f) {
                                    pastTouchSlop = true
                                    prevZoom = currentZoom
                                    prevCenter = currentCenter
                                }
                            }

                            if (pastTouchSlop) {
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                                val w = latestCanvasSize.width.toFloat()
                                val h = latestCanvasSize.height.toFloat()
                                if (w > 0f && h > 0f) {
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val oldZoom = prevZoom
                                    val newZoom = if (zoomChange != 1f) {
                                        (oldZoom + (ln(zoomChange.toDouble()) / ln(2.0)).toFloat()).coerceIn(4f, 19f)
                                    } else {
                                        oldZoom
                                    }

                                    val oldCenterWorld = latLngToWorldPx(prevCenter.lat, prevCenter.lng, oldZoom)
                                    val nextCenterWorld = if (centroid != Offset.Unspecified && newZoom != oldZoom) {
                                        val centroidWorldOld = Offset(
                                            oldCenterWorld.x - w / 2f + centroid.x,
                                            oldCenterWorld.y - h / 2f + centroid.y
                                        )
                                        val ratio = 2.0.pow((newZoom - oldZoom).toDouble()).toFloat()
                                        Offset(
                                            centroidWorldOld.x * ratio - (centroid.x - w / 2f) - panChange.x,
                                            centroidWorldOld.y * ratio - (centroid.y - h / 2f) - panChange.y
                                        )
                                    } else {
                                        Offset(
                                            oldCenterWorld.x - panChange.x,
                                            oldCenterWorld.y - panChange.y
                                        )
                                    }

                                    val nextCenter = worldPxToLatLng(
                                        nextCenterWorld.x.toDouble(),
                                        nextCenterWorld.y.toDouble(),
                                        newZoom
                                    )
                                    prevZoom = newZoom
                                    prevCenter = nextCenter
                                    latestOnZoomChanged(newZoom)
                                    latestOnCenterChanged(nextCenter)
                                }
                            }
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            @Suppress("UNUSED_VARIABLE")
            val redrawTrigger = tileTick

            val tileZoom = floor(zoom).toInt().coerceIn(3, 18)
            val tileScale = 2.0.pow((zoom - tileZoom).toDouble()).toFloat()
            val scaledTileSize = 256f * tileScale

            val centerWorld = latLngToWorldPx(center.lat, center.lng, zoom)
            val topLeftWorldX = centerWorld.x - w / 2f
            val topLeftWorldY = centerWorld.y - h / 2f

            val numTiles = 1 shl tileZoom
            val startTileX = floor(topLeftWorldX / scaledTileSize).toInt()
            val endTileX = floor((topLeftWorldX + w) / scaledTileSize).toInt()
            val startTileY = floor(topLeftWorldY / scaledTileSize).toInt().coerceAtLeast(0)
            val endTileY = floor((topLeftWorldY + h) / scaledTileSize).toInt().coerceAtMost(numTiles - 1)

            val dstW = ceil(scaledTileSize).toInt() + 1
            val dstH = ceil(scaledTileSize).toInt() + 1

            val activeLayers = if (mapStyle == MapTileStyle.SATELLITE) {
                listOf(TileLayer.ESRI_IMAGERY, TileLayer.ESRI_ROADS, TileLayer.ESRI_LABELS)
            } else {
                listOf(TileLayer.OSM_STANDARD)
            }

            for (layer in activeLayers) {
                val isBaseLayer = layer == activeLayers.first()
                for (tx in startTileX..endTileX) {
                    val wrappedX = ((tx % numTiles) + numTiles) % numTiles
                    for (ty in startTileY..endTileY) {
                        val screenX = floor(tx * scaledTileSize - topLeftWorldX).toInt()
                        val screenY = floor(ty * scaledTileSize - topLeftWorldY).toInt()
                        val cached = MapTileLoader.getCached(layer, tileZoom, wrappedX, ty)
                        if (cached != null) {
                            drawImage(
                                image = cached,
                                dstOffset = IntOffset(screenX, screenY),
                                dstSize = IntSize(dstW, dstH)
                            )
                        } else {
                            // Draw scaled parent tile quadrant immediately while sharp base tile loads
                            if (isBaseLayer && tileZoom > 3) {
                                val px = wrappedX shr 1
                                val py = ty shr 1
                                val parentImg = MapTileLoader.getCached(layer, tileZoom - 1, px, py)
                                if (parentImg != null) {
                                    val srcX = (wrappedX and 1) * 128
                                    val srcY = (ty and 1) * 128
                                    drawImage(
                                        image = parentImg,
                                        srcOffset = IntOffset(srcX, srcY),
                                        srcSize = IntSize(128, 128),
                                        dstOffset = IntOffset(screenX, screenY),
                                        dstSize = IntSize(dstW, dstH)
                                    )
                                }
                            }

                            val key = "${layer.prefix}/$tileZoom/$wrappedX/$ty"
                            if (requestedKeys.add(key)) {
                                scope.launch {
                                    val loaded = MapTileLoader.loadTile(layer, tileZoom, wrappedX, ty)
                                    if (loaded != null) tileTick++
                                }
                            }
                        }
                    }
                }
            }

            fun toScreen(pt: LatLngPoint): Offset {
                val p = latLngToWorldPx(pt.lat, pt.lng, zoom)
                return Offset(p.x - topLeftWorldX, p.y - topLeftWorldY)
            }

            // Route polyline
            val routePts = activeRoute?.geometry.orEmpty()
            if (routePts.size >= 2) {
                val path = Path()
                routePts.forEachIndexed { idx, pt ->
                    val scr = toScreen(pt)
                    if (idx == 0) path.moveTo(scr.x, scr.y) else path.lineTo(scr.x, scr.y)
                }
                drawPath(
                    path = path,
                    color = if (mapStyle == MapTileStyle.SATELLITE) Color.White else Color(0xFF0A3D62),
                    style = Stroke(
                        width = if (mapStyle == MapTileStyle.SATELLITE) 15f else 13f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                drawPath(
                    path = path,
                    color = Color(0xFF29B6F6),
                    style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // Speed limit road-sign badges along the route (white/red circle or range pill, plus end-limit slash)
            val signRadiusPx = 15.dp.toPx()
            speedSigns.forEach { sign ->
                val scr = toScreen(sign.location)
                if (scr.x in -40f..(w + 40f) && scr.y in -40f..(h + 40f)) {
                    val label = sign.displayLabel?.takeIf { it.isNotBlank() } ?: sign.maxSpeedKmh.toString()
                    val isRange = label.contains("-")
                    val isCustom = customHazardIds.contains(sign.id)

                    if (isRange) {
                        val pillW = 46.dp.toPx()
                        val pillH = 24.dp.toPx()
                        if (isCustom) {
                            drawRoundRect(
                                color = Color(0xFF00E5FF),
                                topLeft = Offset(scr.x - pillW / 2f - 2.dp.toPx(), scr.y - pillH / 2f - 2.dp.toPx()),
                                size = Size(pillW + 4.dp.toPx(), pillH + 4.dp.toPx()),
                                cornerRadius = CornerRadius(pillH / 2f + 2.dp.toPx()),
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                        drawRoundRect(
                            color = Color(0xFFDC2626),
                            topLeft = Offset(scr.x - pillW / 2f, scr.y - pillH / 2f),
                            size = Size(pillW, pillH),
                            cornerRadius = CornerRadius(pillH / 2f)
                        )
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(scr.x - pillW / 2f, scr.y - pillH / 2f),
                            size = Size(pillW, pillH),
                            cornerRadius = CornerRadius(pillH / 2f),
                            style = Stroke(width = 2.dp.toPx())
                        )
                        signTextPaint.color = android.graphics.Color.WHITE
                        signTextPaint.textSize = 10.dp.toPx()
                        val textBaseline = scr.y - ((signTextPaint.descent() + signTextPaint.ascent()) / 2f)
                        drawContext.canvas.nativeCanvas.drawText(label, scr.x, textBaseline, signTextPaint)
                    } else if (sign.isEndLimit) {
                        if (isCustom) {
                            drawCircle(
                                color = Color(0xFF22C55E),
                                radius = signRadiusPx + 3.dp.toPx(),
                                center = scr,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                        drawCircle(color = Color.White, radius = signRadiusPx, center = scr)
                        drawCircle(
                            color = Color(0xFF475569),
                            radius = signRadiusPx - 1.5f,
                            center = scr,
                            style = Stroke(width = 2.6.dp.toPx())
                        )
                        drawLine(
                            color = Color(0xFF64748B),
                            start = Offset(scr.x - signRadiusPx * 0.65f, scr.y + signRadiusPx * 0.65f),
                            end = Offset(scr.x + signRadiusPx * 0.65f, scr.y - signRadiusPx * 0.65f),
                            strokeWidth = 2.8.dp.toPx()
                        )
                        signTextPaint.color = android.graphics.Color.parseColor("#1E293B")
                        signTextPaint.textSize = 8.5.dp.toPx()
                        val textBaseline = scr.y - ((signTextPaint.descent() + signTextPaint.ascent()) / 2f)
                        drawContext.canvas.nativeCanvas.drawText("HẾT", scr.x, textBaseline, signTextPaint)
                    } else {
                        if (isCustom) {
                            drawCircle(
                                color = Color(0xFF00E5FF),
                                radius = signRadiusPx + 3.dp.toPx(),
                                center = scr,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                        drawCircle(color = Color(0x40000000), radius = signRadiusPx + 2f, center = Offset(scr.x, scr.y + 2f))
                        drawCircle(
                            color = if (isCustom) Color(0xFFDC2626) else Color.White,
                            radius = signRadiusPx,
                            center = scr
                        )
                        drawCircle(
                            color = if (isCustom) Color.White else Color(0xFFD32F2F),
                            radius = signRadiusPx - 1.5f,
                            center = scr,
                            style = Stroke(width = if (isCustom) 2.2.dp.toPx() else 3.2.dp.toPx())
                        )
                        signTextPaint.color = if (isCustom) android.graphics.Color.WHITE else android.graphics.Color.BLACK
                        signTextPaint.textSize = 11.dp.toPx()
                        val textBaseline = scr.y - ((signTextPaint.descent() + signTextPaint.ascent()) / 2f)
                        drawContext.canvas.nativeCanvas.drawText(label, scr.x, textBaseline, signTextPaint)
                    }
                }
            }

            // Speed & red-light enforcement cameras ("Camera phạt nguội")
            val camRadiusPx = 15.dp.toPx()
            camBadgeTextPaint.textSize = 9.5.dp.toPx()
            cameras.forEach { cam ->
                val scr = toScreen(cam.location)
                if (scr.x in -40f..(w + 40f) && scr.y in -40f..(h + 40f)) {
                    val isRedLight = cam.typeLabel.contains("đèn đỏ", ignoreCase = true) ||
                        cam.typeLabel.contains("Red-Light", ignoreCase = true)
                    val badgeColor = if (isRedLight) Color(0xFFD32F2F) else Color(0xFFE65100)
                    if (customHazardIds.contains(cam.id)) {
                        drawCircle(
                            color = Color(0xFF00E5FF),
                            radius = camRadiusPx + 3.dp.toPx(),
                            center = scr,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                    drawCircle(color = Color(0x44000000), radius = camRadiusPx + 2f, center = Offset(scr.x, scr.y + 2f))
                    drawCircle(color = Color.White, radius = camRadiusPx, center = scr)
                    drawCircle(color = badgeColor, radius = camRadiusPx - 2.2.dp.toPx(), center = scr)

                    // Crisp camera body + lens silhouette inside badge
                    val bodyW = 13.dp.toPx()
                    val bodyH = 9.dp.toPx()
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(scr.x - bodyW / 2f, scr.y - bodyH / 2f + 1.dp.toPx()),
                        size = Size(bodyW, bodyH),
                        cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = badgeColor,
                        radius = 2.6.dp.toPx(),
                        center = Offset(scr.x, scr.y + 1.dp.toPx())
                    )

                    // Optional speed pill underneath camera badge
                    cam.maxSpeedKmh?.let { limit ->
                        val pillW = 24.dp.toPx()
                        val pillH = 13.dp.toPx()
                        val pillTop = scr.y + camRadiusPx - 2.dp.toPx()
                        drawRoundRect(
                            color = Color(0xFF1A1A1A),
                            topLeft = Offset(scr.x - pillW / 2f, pillTop),
                            size = Size(pillW, pillH),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                        val txtY = pillTop + pillH / 2f - ((camBadgeTextPaint.descent() + camBadgeTextPaint.ascent()) / 2f)
                        drawContext.canvas.nativeCanvas.drawText(
                            "$limit",
                            scr.x,
                            txtY,
                            camBadgeTextPaint
                        )
                    }
                }
            }

            // Origin green pin
            originPoint?.let { orig ->
                val scr = toScreen(orig)
                drawCircle(color = Color.White, radius = 12.dp.toPx() / 2f + 2f, center = scr)
                drawCircle(color = Color(0xFF00C853), radius = 12.dp.toPx() / 2f, center = scr)
            }

            // Destination red pin
            destinationPoint?.let { dest ->
                val scr = toScreen(dest)
                drawCircle(color = Color.White, radius = 14.dp.toPx() / 2f + 2f, center = scr)
                drawCircle(color = Color(0xFFE53935), radius = 14.dp.toPx() / 2f, center = scr)
            }

            // Live GPS blue dot
            currentGps?.let { gps ->
                val scr = toScreen(gps)
                drawCircle(color = Color(0x442979FF), radius = 18.dp.toPx(), center = scr)
                drawCircle(color = Color.White, radius = 8.dp.toPx(), center = scr)
                drawCircle(color = Color(0xFF2979FF), radius = 5.5.dp.toPx(), center = scr)
            }
        }

        // Fixed center drop pin when in Google Maps-style Pin-Drop mode
        if (showCenterDropPin) {
            Icon(
                imageVector = Icons.Rounded.LocationOn,
                contentDescription = "Selected map pin",
                tint = pinColor,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = (-18).dp)
                    .size(44.dp)
            )
        }

        // Compact legend badge showing route Speed Signs & Enforcement Cameras count
        if (!showCenterDropPin && (speedSigns.isNotEmpty() || cameras.isNotEmpty())) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = Color(0xFFD32F2F),
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "${speedSigns.size} biển",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        tint = Color(0xFFE65100),
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "${cameras.size} cam",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Prompt banner while in Tap-to-Pin Hazard mode
        if (isAddHazardMode) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddLocationAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Chạm vào bản đồ để ghim camera / biển tốc độ",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        // Tapped Speed Sign or Enforcement Camera tooltip card
        selectedMarker?.let { info ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
                border = BorderStroke(
                    1.dp,
                    when {
                        info.isCustom -> Color(0xFF00ACC1)
                        info.isCamera -> Color(0xFFE65100)
                        else -> Color(0xFFD32F2F)
                    }
                ),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 10.dp, end = 64.dp, bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (info.isCamera) Icons.Rounded.CameraAlt else Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = if (info.isCamera) Color(0xFFE65100) else Color(0xFFD32F2F),
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = info.title,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = info.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (info.isCustom && onDeleteCustomHazard != null) {
                        IconButton(
                            onClick = {
                                onDeleteCustomHazard(info.id)
                                selectedMarker = null
                            },
                            modifier = Modifier.testTag("delete_custom_hazard_marker")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete saved hazard pin",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { selectedMarker = null }
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Close marker details",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Top-right Expand, Add Pin, Fit Route, Zoom +/- & My Location controls
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (onExpandPicker != null) {
                FilledTonalIconButton(
                    onClick = onExpandPicker,
                    modifier = Modifier.testTag("expand_map_picker_button")
                ) {
                    Icon(Icons.Rounded.OpenInFull, contentDescription = "Open full map view")
                }
            }
            if (onMapStyleChange != null) {
                FilledTonalIconButton(
                    onClick = { onMapStyleChange(mapStyle.toggled()) },
                    modifier = Modifier.testTag("map_style_toggle_button")
                ) {
                    Icon(
                        imageVector = if (mapStyle == MapTileStyle.SATELLITE) {
                            Icons.Rounded.Map
                        } else {
                            Icons.Rounded.SatelliteAlt
                        },
                        contentDescription = if (mapStyle == MapTileStyle.SATELLITE) {
                            "Chuyển sang bản đồ thường"
                        } else {
                            "Chuyển sang bản đồ vệ tinh"
                        },
                        tint = if (mapStyle == MapTileStyle.SATELLITE) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            if (onAddHazardAtLocation != null && !showCenterDropPin) {
                FilledTonalIconButton(
                    onClick = { isAddHazardMode = !isAddHazardMode },
                    modifier = Modifier.testTag("add_hazard_pin_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddLocationAlt,
                        contentDescription = "Add speed sign or camera pin on map",
                        tint = if (isAddHazardMode) {
                            Color(0xFF00ACC1)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            if (onFitRoute != null && activeRoute != null) {
                FilledTonalIconButton(
                    onClick = onFitRoute,
                    modifier = Modifier.testTag("map_fit_route_button")
                ) {
                    Icon(Icons.Rounded.CropFree, contentDescription = "Fit entire route on map")
                }
            }
            FilledTonalIconButton(
                onClick = { onZoomChanged((zoom + 1f).coerceAtMost(19f)) },
                modifier = Modifier.testTag("map_zoom_in")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Zoom in")
            }
            FilledTonalIconButton(
                onClick = { onZoomChanged((zoom - 1f).coerceAtLeast(4f)) },
                modifier = Modifier.testTag("map_zoom_out")
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Zoom out")
            }
            if (currentGps != null) {
                FilledTonalIconButton(
                    onClick = {
                        onRecenterGps?.invoke() ?: onCenterChanged(currentGps)
                    },
                    modifier = Modifier.testTag("map_recenter_gps")
                ) {
                    Icon(
                        Icons.Rounded.MyLocation,
                        contentDescription = "Center on my GPS location",
                        tint = if (isFollowingGps) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }

        // Bottom-left quick Satellite / Standard switcher chip (when no tooltip or pin banner is open)
        if (showStyleChip && onMapStyleChange != null && selectedMarker == null && !isAddHazardMode) {
            Surface(
                onClick = { onMapStyleChange(mapStyle.toggled()) },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                border = BorderStroke(
                    1.dp,
                    if (mapStyle == MapTileStyle.SATELLITE) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("map_style_chip_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (mapStyle == MapTileStyle.SATELLITE) {
                            Icons.Rounded.SatelliteAlt
                        } else {
                            Icons.Rounded.Map
                        },
                        contentDescription = null,
                        tint = if (mapStyle == MapTileStyle.SATELLITE) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = mapStyle.labelVi,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (mapStyle == MapTileStyle.SATELLITE) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        }

        // Subtle tile attribution badge
        if (!showCenterDropPin) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0x99000000),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
            ) {
                Text(
                    text = if (mapStyle == MapTileStyle.SATELLITE) "© Esri" else "© OSM",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
fun MapLocationPickerDialog(
    target: MapPickTarget,
    initialCenter: LatLngPoint,
    currentGps: LatLngPoint?,
    activeRoute: ActiveRoute? = null,
    cameras: List<TrafficCameraHazard>,
    speedSigns: List<RouteSpeedSign> = emptyList(),
    searchQuery: String,
    searchResults: List<PlaceSearchResult>,
    isSearching: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onReverseGeocode: suspend (LatLngPoint) -> PlaceSearchResult?,
    onConfirmLocation: (PlaceSearchResult) -> Unit,
    onUseGps: (() -> Unit)?,
    mapStyle: MapTileStyle = MapTileStyle.STANDARD,
    onMapStyleChange: ((MapTileStyle) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var center by remember { mutableStateOf(initialCenter) }
    var zoom by remember { mutableFloatStateOf(15f) }
    var resolvedPlace by remember { mutableStateOf<PlaceSearchResult?>(null) }
    var isResolving by remember { mutableStateOf(false) }

    LaunchedEffect(center) {
        isResolving = true
        delay(380L)
        resolvedPlace = onReverseGeocode(center) ?: PlaceSearchResult(
            displayName = String.format("%.5f, %.5f", center.lat, center.lng),
            shortName = String.format("%.5f, %.5f", center.lat, center.lng),
            location = center
        )
        isResolving = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                InteractiveRouteMap(
                    center = center,
                    zoom = zoom,
                    onCenterChanged = { center = it },
                    onZoomChanged = { zoom = it },
                    currentGps = currentGps,
                    originPoint = null,
                    destinationPoint = null,
                    activeRoute = activeRoute,
                    cameras = cameras,
                    speedSigns = speedSigns,
                    onMapTapped = { center = it },
                    mapStyle = mapStyle,
                    onMapStyleChange = null,
                    showStyleChip = false,
                    showCenterDropPin = true,
                    pinColor = if (target == MapPickTarget.ORIGIN) Color(0xFF00C853) else Color(0xFFE53935),
                    modifier = Modifier.fillMaxSize()
                )

                // Top Google Maps-style search bar & close button
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("close_map_picker_button")
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Close map picker")
                            }
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = onSearchQueryChange,
                                placeholder = {
                                    Text(
                                        if (target == MapPickTarget.ORIGIN) "Search start location…"
                                        else "Search destination…"
                                    )
                                },
                                singleLine = true,
                                trailingIcon = {
                                    if (isSearching) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.Search, contentDescription = null)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (onMapStyleChange != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            MapTileStyle.entries.forEach { styleOption ->
                                FilterChip(
                                    selected = mapStyle == styleOption,
                                    onClick = { onMapStyleChange(styleOption) },
                                    label = { Text(styleOption.labelVi) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (styleOption == MapTileStyle.SATELLITE) {
                                                Icons.Rounded.SatelliteAlt
                                            } else {
                                                Icons.Rounded.Map
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    modifier = Modifier.testTag("picker_map_style_${styleOption.id}")
                                )
                            }
                        }
                    }

                    if (searchResults.isNotEmpty()) {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(modifier = Modifier.padding(6.dp)) {
                                searchResults.take(4).forEach { result ->
                                    Surface(
                                        onClick = {
                                            center = result.location
                                            resolvedPlace = result
                                            onSearchQueryChange("")
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = result.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom confirmation sheet
                Card(
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (target == MapPickTarget.ORIGIN) Color(0xFF00C853)
                                        else Color(0xFFE53935)
                                    )
                            )
                            Text(
                                text = if (target == MapPickTarget.ORIGIN) "Pick Start Location on Map" else "Pick Destination on Map",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Text(
                            text = if (isResolving) {
                                "Finding street address…"
                            } else {
                                resolvedPlace?.displayName ?: String.format("%.5f, %.5f", center.lat, center.lng)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Pinch with 2 fingers to zoom · Drag or tap to move pin",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (target == MapPickTarget.ORIGIN && onUseGps != null) {
                                OutlinedButton(
                                    onClick = {
                                        onUseGps()
                                        onDismiss()
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("map_picker_use_gps")
                                ) {
                                    Icon(Icons.Rounded.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Use GPS")
                                }
                            }
                            Button(
                                onClick = {
                                    val chosen = resolvedPlace ?: PlaceSearchResult(
                                        displayName = String.format("%.5f, %.5f", center.lat, center.lng),
                                        shortName = String.format("%.5f, %.5f", center.lat, center.lng),
                                        location = center
                                    )
                                    onConfirmLocation(chosen)
                                    onDismiss()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("confirm_map_pick_button")
                            ) {
                                Text(
                                    if (target == MapPickTarget.ORIGIN) "Set Start Here" else "Set Destination Here",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FullRouteMapDialog(
    initialCenter: LatLngPoint,
    initialZoom: Float,
    currentGps: LatLngPoint?,
    isNavigating: Boolean = false,
    originPoint: LatLngPoint?,
    destinationPoint: LatLngPoint?,
    activeRoute: ActiveRoute?,
    cameras: List<TrafficCameraHazard>,
    speedSigns: List<RouteSpeedSign>,
    customHazardIds: Set<Long> = emptySet(),
    onAddHazardAtLocation: ((LatLngPoint) -> Unit)? = null,
    onDeleteCustomHazard: ((Long) -> Unit)? = null,
    mapStyle: MapTileStyle = MapTileStyle.STANDARD,
    onMapStyleChange: ((MapTileStyle) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var center by remember { mutableStateOf(initialCenter) }
    var zoom by remember { mutableFloatStateOf(initialZoom) }
    var followGps by remember { mutableStateOf(isNavigating) }

    LaunchedEffect(currentGps, followGps) {
        if (followGps && currentGps != null) {
            center = currentGps
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                InteractiveRouteMap(
                    center = center,
                    zoom = zoom,
                    onCenterChanged = {
                        followGps = false
                        center = it
                    },
                    onZoomChanged = { zoom = it },
                    currentGps = currentGps,
                    originPoint = originPoint,
                    destinationPoint = destinationPoint,
                    activeRoute = activeRoute,
                    cameras = cameras,
                    speedSigns = speedSigns,
                    customHazardIds = customHazardIds,
                    onAddHazardAtLocation = onAddHazardAtLocation,
                    onDeleteCustomHazard = onDeleteCustomHazard,
                    mapStyle = mapStyle,
                    onMapStyleChange = onMapStyleChange,
                    isFollowingGps = followGps,
                    onRecenterGps = {
                        followGps = true
                        currentGps?.let { center = it }
                        if (zoom < 15.5f) zoom = 16f
                    },
                    onFitRoute = activeRoute?.let { route ->
                        {
                            followGps = false
                            val (c, z) = fitRouteCamera(route.geometry)
                            center = c
                            zoom = z
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                FilledTonalIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .testTag("close_full_route_map_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close full map")
                }
            }
        }
    }
}
