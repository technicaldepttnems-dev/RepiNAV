package com.example.ui.components

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
import com.example.navigation.TrafficCameraHazard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

enum class MapPickTarget {
    ORIGIN,
    DESTINATION
}

private object OsmTileLoader {
    private val cache = LruCache<String, ImageBitmap>(180)
    private val inFlight = mutableSetOf<String>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun getCached(z: Int, x: Int, y: Int): ImageBitmap? = cache.get("$z/$x/$y")

    suspend fun loadTile(z: Int, x: Int, y: Int): ImageBitmap? {
        val key = "$z/$x/$y"
        cache.get(key)?.let { return it }
        synchronized(inFlight) {
            if (!inFlight.add(key)) return null
        }
        return withContext(Dispatchers.IO) {
            try {
                val url = "https://tile.openstreetmap.org/$z/$x/$y.png"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "RepiNav-Android/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val bytes = resp.body?.bytes() ?: return@withContext null
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
                    val img = bmp.asImageBitmap()
                    cache.put(key, img)
                    img
                }
            } catch (_: Throwable) {
                null
            } finally {
                synchronized(inFlight) { inFlight.remove(key) }
            }
        }
    }
}

private fun latLngToWorldPx(lat: Double, lng: Double, zoom: Int): Offset {
    val tileSize = 256.0
    val scale = (1 shl zoom) * tileSize
    val x = ((lng + 180.0) / 360.0) * scale
    val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
    val y = ((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0) * scale
    return Offset(x.toFloat(), y.toFloat())
}

private fun worldPxToLatLng(worldX: Double, worldY: Double, zoom: Int): LatLngPoint {
    val tileSize = 256.0
    val scale = (1 shl zoom) * tileSize
    val lng = (worldX / scale) * 360.0 - 180.0
    val n = PI - (2.0 * PI * worldY) / scale
    val lat = Math.toDegrees(atan(sinh(n)))
    return LatLngPoint(lat.coerceIn(-85.0, 85.0), lng.coerceIn(-180.0, 180.0))
}

@Composable
fun InteractiveRouteMap(
    center: LatLngPoint,
    zoom: Int,
    onCenterChanged: (LatLngPoint) -> Unit,
    onZoomChanged: (Int) -> Unit,
    currentGps: LatLngPoint?,
    originPoint: LatLngPoint?,
    destinationPoint: LatLngPoint?,
    activeRoute: ActiveRoute?,
    cameras: List<TrafficCameraHazard>,
    onMapTapped: ((LatLngPoint) -> Unit)? = null,
    onExpandPicker: (() -> Unit)? = null,
    showCenterDropPin: Boolean = false,
    pinColor: Color = Color(0xFFE53935),
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var tileTick by remember { mutableIntStateOf(0) }
    val requestedKeys = remember { mutableSetOf<String>() }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1A232D))
            .onSizeChanged { canvasSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(zoom, canvasSize) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val centerPx = latLngToWorldPx(center.lat, center.lng, zoom)
                        val nextPxX = centerPx.x - dragAmount.x
                        val nextPxY = centerPx.y - dragAmount.y
                        onCenterChanged(worldPxToLatLng(nextPxX.toDouble(), nextPxY.toDouble(), zoom))
                    }
                }
                .pointerInput(zoom, canvasSize, onMapTapped) {
                    if (onMapTapped != null) {
                        detectTapGestures { tapOffset ->
                            val centerPx = latLngToWorldPx(center.lat, center.lng, zoom)
                            val worldX = centerPx.x - (size.width / 2f) + tapOffset.x
                            val worldY = centerPx.y - (size.height / 2f) + tapOffset.y
                            onMapTapped(worldPxToLatLng(worldX.toDouble(), worldY.toDouble(), zoom))
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            // Read tick so loaded tiles trigger redraw
            @Suppress("UNUSED_VARIABLE")
            val redrawTrigger = tileTick

            val centerWorld = latLngToWorldPx(center.lat, center.lng, zoom)
            val topLeftWorldX = centerWorld.x - w / 2f
            val topLeftWorldY = centerWorld.y - h / 2f

            val tileSize = 256
            val maxTileIdx = (1 shl zoom) - 1
            val startTileX = floor(topLeftWorldX / tileSize).toInt()
            val endTileX = floor((topLeftWorldX + w) / tileSize).toInt()
            val startTileY = floor(topLeftWorldY / tileSize).toInt().coerceAtLeast(0)
            val endTileY = floor((topLeftWorldY + h) / tileSize).toInt().coerceAtMost(maxTileIdx)

            for (tx in startTileX..endTileX) {
                val wrappedX = ((tx % (maxTileIdx + 1)) + (maxTileIdx + 1)) % (maxTileIdx + 1)
                for (ty in startTileY..endTileY) {
                    val screenX = (tx * tileSize - topLeftWorldX).toInt()
                    val screenY = (ty * tileSize - topLeftWorldY).toInt()
                    val cached = OsmTileLoader.getCached(zoom, wrappedX, ty)
                    if (cached != null) {
                        drawImage(
                            image = cached,
                            dstOffset = IntOffset(screenX, screenY),
                            dstSize = IntSize(tileSize + 1, tileSize + 1)
                        )
                    } else {
                        val key = "$zoom/$wrappedX/$ty"
                        if (requestedKeys.add(key)) {
                            scope.launch {
                                val loaded = OsmTileLoader.loadTile(zoom, wrappedX, ty)
                                if (loaded != null) tileTick++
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
                    color = Color(0xFF0A3D62),
                    style = Stroke(width = 11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = path,
                    color = Color(0xFF29B6F6),
                    style = Stroke(width = 6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // Speed & red-light cameras
            cameras.forEach { cam ->
                val scr = toScreen(cam.location)
                if (scr.x in -24f..(w + 24f) && scr.y in -24f..(h + 24f)) {
                    drawCircle(color = Color.White, radius = 11f, center = scr)
                    drawCircle(color = Color(0xFFFF8F00), radius = 8f, center = scr)
                }
            }

            // Origin green pin
            originPoint?.let { orig ->
                val scr = toScreen(orig)
                drawCircle(color = Color.White, radius = 13f, center = scr)
                drawCircle(color = Color(0xFF00C853), radius = 9f, center = scr)
            }

            // Destination red pin
            destinationPoint?.let { dest ->
                val scr = toScreen(dest)
                drawCircle(color = Color.White, radius = 14f, center = scr)
                drawCircle(color = Color(0xFFE53935), radius = 10f, center = scr)
            }

            // Live GPS blue dot
            currentGps?.let { gps ->
                val scr = toScreen(gps)
                drawCircle(color = Color(0x442979FF), radius = 20f, center = scr)
                drawCircle(color = Color.White, radius = 10f, center = scr)
                drawCircle(color = Color(0xFF2979FF), radius = 7f, center = scr)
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

        // Top-right expand button (if embedded) & Zoom + My Location controls
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (onExpandPicker != null) {
                FilledTonalIconButton(
                    onClick = onExpandPicker,
                    modifier = Modifier.testTag("expand_map_picker_button")
                ) {
                    Icon(Icons.Rounded.OpenInFull, contentDescription = "Open full map picker")
                }
            }
            FilledTonalIconButton(
                onClick = { onZoomChanged((zoom + 1).coerceAtMost(18)) },
                modifier = Modifier.testTag("map_zoom_in")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Zoom in")
            }
            FilledTonalIconButton(
                onClick = { onZoomChanged((zoom - 1).coerceAtLeast(4)) },
                modifier = Modifier.testTag("map_zoom_out")
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Zoom out")
            }
            if (currentGps != null) {
                FilledTonalIconButton(
                    onClick = { onCenterChanged(currentGps) },
                    modifier = Modifier.testTag("map_recenter_gps")
                ) {
                    Icon(Icons.Rounded.MyLocation, contentDescription = "Center on my GPS location")
                }
            }
        }
    }
}

@Composable
fun MapLocationPickerDialog(
    target: MapPickTarget,
    initialCenter: LatLngPoint,
    currentGps: LatLngPoint?,
    cameras: List<TrafficCameraHazard>,
    searchQuery: String,
    searchResults: List<PlaceSearchResult>,
    isSearching: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onReverseGeocode: suspend (LatLngPoint) -> PlaceSearchResult?,
    onConfirmLocation: (PlaceSearchResult) -> Unit,
    onUseGps: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var center by remember { mutableStateOf(initialCenter) }
    var zoom by remember { mutableIntStateOf(15) }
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
                    activeRoute = null,
                    cameras = cameras,
                    onMapTapped = { center = it },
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

                // Bottom confirmation sheet (exact Google Maps "Choose on map" confirmation)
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
                            text = "Drag map or tap anywhere to move pin",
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
