package com.example.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.PinDrop
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ble.BleConnectionState
import com.example.ble.RepiBandProtocol
import com.example.navigation.DistanceFormatter
import com.example.navigation.LatLngPoint
import com.example.ui.RepiNavViewModel
import com.example.ui.components.AddCustomHazardDialog
import com.example.ui.components.BandOledPreview
import com.example.ui.components.FullRouteMapDialog
import com.example.ui.components.InteractiveRouteMap
import com.example.ui.components.ManeuverGlyph
import com.example.ui.components.MapLocationPickerDialog
import com.example.ui.components.MapPickTarget
import com.example.ui.components.fitRouteCamera
import kotlin.math.roundToInt

@Composable
fun CockpitScreen(
    viewModel: RepiNavViewModel,
    onNavigateToDevices: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    val bleState by viewModel.bleState.collectAsStateWithLifecycle()
    val navState by viewModel.navState.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val pulseEvent by viewModel.vibrationPulseEvent.collectAsStateWithLifecycle()

    val destQuery by viewModel.destinationQuery.collectAsStateWithLifecycle()
    val originQuery by viewModel.originQuery.collectAsStateWithLifecycle()
    val destResults by viewModel.destinationResults.collectAsStateWithLifecycle()
    val originResults by viewModel.originResults.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearchingPlaces.collectAsStateWithLifecycle()
    val searchError by viewModel.searchError.collectAsStateWithLifecycle()
    val selectedOrigin by viewModel.selectedOrigin.collectAsStateWithLifecycle()
    val selectedDestination by viewModel.selectedDestination.collectAsStateWithLifecycle()
    val watchAudioStatus by viewModel.watchAudioStatus.collectAsStateWithLifecycle()

    var activeMapPickerTarget by remember { mutableStateOf<MapPickTarget?>(null) }
    var showFullRouteMap by remember { mutableStateOf(false) }
    var pendingHazardLocation by remember { mutableStateOf<LatLngPoint?>(null) }
    var pendingStartGpsAfterPermission by remember { mutableStateOf(false) }
    var mapCenter by remember { mutableStateOf(LatLngPoint(10.7769, 106.7009)) }
    var mapZoom by remember { mutableFloatStateOf(14f) }
    var hasInitializedMapCenter by remember { mutableStateOf(false) }
    var followGpsWhileNavigating by remember { mutableStateOf(true) }

    LaunchedEffect(navState.isNavigating) {
        if (navState.isNavigating) {
            followGpsWhileNavigating = true
            navState.currentLocation?.let { mapCenter = it }
            if (mapZoom < 15.5f) mapZoom = 16f
        }
    }

    LaunchedEffect(navState.currentLocation, navState.isNavigating, followGpsWhileNavigating) {
        val gps = navState.currentLocation ?: return@LaunchedEffect
        if (!hasInitializedMapCenter) {
            mapCenter = gps
            hasInitializedMapCenter = true
        } else if (navState.isNavigating && followGpsWhileNavigating) {
            mapCenter = gps
        }
    }

    LaunchedEffect(navState.activeRoute) {
        val route = navState.activeRoute ?: return@LaunchedEffect
        if (route.geometry.isNotEmpty()) {
            val (fitCenter, fitZoom) = fitRouteCamera(route.geometry)
            mapCenter = fitCenter
            mapZoom = fitZoom
        }
    }

    LaunchedEffect(selectedOrigin, selectedDestination) {
        if (navState.activeRoute == null) {
            val focusPt = selectedDestination?.location ?: selectedOrigin?.location
            if (focusPt != null) {
                mapCenter = focusPt
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            viewModel.onLocationPermissionGranted()
            if (pendingStartGpsAfterPermission) {
                pendingStartGpsAfterPermission = false
                viewModel.startNavigation(simulate = false)
            }
        } else {
            pendingStartGpsAfterPermission = false
            Toast.makeText(
                context,
                "Location permission denied. You can still enter a start address and simulate.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Top Header + BLE Status Pill
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "RepiNav Cockpit",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = navState.gpsStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val connected = bleState as? BleConnectionState.Connected
                    Surface(
                        onClick = onNavigateToDevices,
                        shape = RoundedCornerShape(24.dp),
                        color = if (connected != null) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = BorderStroke(
                            1.dp,
                            if (connected != null) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        ),
                        modifier = Modifier.testTag("ble_status_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (connected != null) {
                                    Icons.Rounded.BluetoothConnected
                                } else {
                                    Icons.Rounded.BluetoothSearching
                                },
                                contentDescription = "BLE link",
                                tint = if (connected != null) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (connected != null) {
                                    connected.batteryPercent?.let { "${connected.deviceName} · $it%" }
                                        ?: connected.deviceName
                                } else {
                                    "Pair Band"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = if (connected != null) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 2. Live Repi Band AMOLED Wrist Preview
            item {
                BandOledPreview(
                    navState = navState,
                    bleState = bleState,
                    vibrationPulseEvent = pulseEvent,
                    useMetricUnits = prefs.useMetricUnits
                )
            }

            // 2b. Live Road Speed Limit & Enforcement Camera Radar (OSM Overpass)
            item {
                val limit = navState.roadSpeedLimitKmh
                val nearestCam = navState.nearestCamera
                val camDist = navState.nearestCameraDistanceMeters
                val borderColor = when {
                    navState.isOverSpeedLimit -> MaterialTheme.colorScheme.error
                    camDist != null && camDist <= 400 -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.outlineVariant
                }

                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(
                        containerColor = if (navState.isOverSpeedLimit) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    border = BorderStroke(1.dp, borderColor)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Road speed sign badge
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                3.dp,
                                if (navState.isOverSpeedLimit) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            ),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = limit?.toString() ?: "--",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (navState.isOverSpeedLimit) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Speed,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (navState.isOverSpeedLimit) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                                Text(
                                    text = if (limit != null) {
                                        "${navState.currentSpeedKmh} / $limit km/h" +
                                            if (navState.isOverSpeedLimit) " • QUÁ TỐC ĐỘ" else ""
                                    } else {
                                        "${navState.currentSpeedKmh} km/h • Chưa rõ giới hạn"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (navState.isOverSpeedLimit) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.CameraAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = if (camDist != null && camDist <= 500) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                val totalCams = navState.allCameras
                                val signsCount = navState.allSpeedSigns.size
                                Text(
                                    text = when {
                                        nearestCam != null && camDist != null -> {
                                            val dStr = DistanceFormatter.format(camDist, prefs.useMetricUnits)
                                            val extra = if (signsCount > 0) " • $signsCount biển tốc độ" else ""
                                            "${nearestCam.typeLabel} $dStr (${totalCams.size} cam)$extra"
                                        }
                                        navState.isFetchingHazards -> "Đang tải biển tốc độ & camera trên tuyến…"
                                        signsCount > 0 -> "$signsCount biển tốc độ · ${totalCams.size} camera trên tuyến"
                                        else -> "Chưa có camera phạt nguội quanh đây (OSM)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = { viewModel.refreshNearbyHazards() },
                            modifier = Modifier.testTag("refresh_hazards_button")
                        ) {
                            if (navState.isFetchingHazards) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = "Refresh road speed limit and cameras"
                                )
                            }
                        }
                    }
                }
            }

            // 3. Google Maps-Style Route Planner & Interactive Map Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Route & Map Picker",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VolumeUp,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (prefs.voiceAlertsEnabled && watchAudioStatus.isBluetoothAudioConnected) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    Text(
                                        text = if (!prefs.voiceAlertsEnabled) {
                                            "Voice alerts off"
                                        } else if (watchAudioStatus.isBluetoothAudioConnected) {
                                            "Voice: ${watchAudioStatus.deviceName ?: "Watch Speaker"}"
                                        } else {
                                            "Voice: Phone Speaker (pair watch Audio for speaker)"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (!viewModel.navigationEngine.hasLocationPermission()) {
                                TextButton(
                                    onClick = {
                                        locationPermissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION
                                            )
                                        )
                                    },
                                    modifier = Modifier.testTag("grant_gps_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GpsFixed,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Enable GPS")
                                }
                            }
                        }

                        // Always-visible Google Maps-style Start + Destination fields with Swap button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = originQuery,
                                    onValueChange = { viewModel.updateOriginQuery(it) },
                                    label = {
                                        Text(
                                            if (selectedOrigin == null && originQuery.isEmpty()) {
                                                "Start: Your GPS Location"
                                            } else {
                                                "Start Location"
                                            }
                                        )
                                    },
                                    placeholder = { Text("Search start or tap pin icon") },
                                    singleLine = true,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.MyLocation,
                                            contentDescription = null,
                                            tint = Color(0xFF00C853)
                                        )
                                    },
                                    trailingIcon = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (originQuery.isNotEmpty() || selectedOrigin != null) {
                                                IconButton(
                                                    onClick = { viewModel.clearCustomOrigin() },
                                                    modifier = Modifier.testTag("clear_origin_button")
                                                ) {
                                                    Icon(Icons.Rounded.Clear, contentDescription = "Use GPS as start")
                                                }
                                            }
                                            IconButton(
                                                onClick = { activeMapPickerTarget = MapPickTarget.ORIGIN },
                                                modifier = Modifier.testTag("pick_origin_map_icon")
                                            ) {
                                                Icon(
                                                    Icons.Rounded.PinDrop,
                                                    contentDescription = "Choose start on map",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("origin_input")
                                )

                                originResults.forEach { place ->
                                    Surface(
                                        onClick = {
                                            viewModel.selectOrigin(place)
                                            focusManager.clearFocus()
                                        },
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = place.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(12.dp)
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = destQuery,
                                    onValueChange = { viewModel.updateDestinationQuery(it) },
                                    label = { Text("Destination") },
                                    placeholder = { Text("Search or choose on map") },
                                    singleLine = true,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.LocationOn,
                                            contentDescription = null,
                                            tint = Color(0xFFE53935)
                                        )
                                    },
                                    trailingIcon = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (isSearching) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(20.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            } else if (destQuery.isNotEmpty()) {
                                                IconButton(
                                                    onClick = { viewModel.updateDestinationQuery("") },
                                                    modifier = Modifier.testTag("clear_dest_button")
                                                ) {
                                                    Icon(Icons.Rounded.Clear, contentDescription = "Clear destination")
                                                }
                                            }
                                            IconButton(
                                                onClick = { activeMapPickerTarget = MapPickTarget.DESTINATION },
                                                modifier = Modifier.testTag("pick_dest_map_icon")
                                            ) {
                                                Icon(
                                                    Icons.Rounded.PinDrop,
                                                    contentDescription = "Choose destination on map",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(
                                        onSearch = {
                                            focusManager.clearFocus()
                                            viewModel.calculateRoute()
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("destination_input")
                                )

                                if (destResults.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        destResults.forEachIndexed { idx, place ->
                                            Surface(
                                                onClick = {
                                                    viewModel.selectDestination(place)
                                                    focusManager.clearFocus()
                                                    viewModel.calculateRoute(fallbackToSearchFirst = false)
                                                },
                                                shape = MaterialTheme.shapes.small,
                                                color = MaterialTheme.colorScheme.surfaceVariant,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("dest_result_$idx")
                                            ) {
                                                Text(
                                                    text = place.displayName,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            IconButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    viewModel.swapOriginAndDestination()
                                },
                                modifier = Modifier.testTag("swap_origin_dest_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapVert,
                                    contentDescription = "Swap start and destination",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        // Embedded Interactive OpenStreetMap with route, speed limit signs, cameras, pinch-zoom & pan
                        InteractiveRouteMap(
                            center = mapCenter,
                            zoom = mapZoom,
                            onCenterChanged = {
                                if (navState.isNavigating) followGpsWhileNavigating = false
                                mapCenter = it
                            },
                            onZoomChanged = { mapZoom = it },
                            currentGps = navState.currentLocation,
                            originPoint = selectedOrigin?.location ?: navState.currentLocation,
                            destinationPoint = selectedDestination?.location,
                            activeRoute = navState.activeRoute,
                            cameras = navState.allCameras,
                            speedSigns = navState.allSpeedSigns,
                            customHazardIds = navState.customHazardIds,
                            onAddHazardAtLocation = { loc -> pendingHazardLocation = loc },
                            onDeleteCustomHazard = { id ->
                                viewModel.deleteCustomHazard(id)
                                Toast.makeText(context, "Đã xóa điểm cảnh báo tự lưu", Toast.LENGTH_SHORT).show()
                            },
                            isFollowingGps = navState.isNavigating && followGpsWhileNavigating,
                            mapStyle = com.example.ui.components.MapTileStyle.fromId(prefs.mapTileStyle),
                            onMapStyleChange = { viewModel.setMapTileStyle(it.id) },
                            onRecenterGps = {
                                followGpsWhileNavigating = true
                                navState.currentLocation?.let { mapCenter = it }
                                if (mapZoom < 15.5f) mapZoom = 16f
                            },
                            onExpandPicker = { showFullRouteMap = true },
                            onFitRoute = navState.activeRoute?.let { route ->
                                {
                                    followGpsWhileNavigating = false
                                    val (fitCenter, fitZoom) = fitRouteCamera(route.geometry)
                                    mapCenter = fitCenter
                                    mapZoom = fitZoom
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(280.dp)
                                .testTag("embedded_route_map")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { activeMapPickerTarget = MapPickTarget.ORIGIN },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("pick_origin_map_button")
                            ) {
                                Icon(
                                    Icons.Rounded.MyLocation,
                                    contentDescription = null,
                                    tint = Color(0xFF00C853),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Pin Start", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { activeMapPickerTarget = MapPickTarget.DESTINATION },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("pick_dest_map_button")
                            ) {
                                Icon(
                                    Icons.Rounded.PinDrop,
                                    contentDescription = null,
                                    tint = Color(0xFFE53935),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Pin Destination", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        // Travel mode chips
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val profiles = listOf(
                                Triple("driving", "Drive", Icons.Rounded.DirectionsCar),
                                Triple("cycling", "Cycle", Icons.AutoMirrored.Rounded.DirectionsBike),
                                Triple("walking", "Walk", Icons.AutoMirrored.Rounded.DirectionsWalk)
                            )
                            profiles.forEach { (id, label, icon) ->
                                FilterChip(
                                    selected = prefs.travelProfile == id,
                                    onClick = { viewModel.setTravelProfile(id) },
                                    label = { Text(label) },
                                    leadingIcon = {
                                        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                    modifier = Modifier.testTag("profile_chip_$id")
                                )
                            }
                        }

                        searchError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        navState.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        // Route Calculation & Launch Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    viewModel.calculateRoute()
                                },
                                enabled = !navState.isLoadingRoute,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("find_route_button")
                            ) {
                                if (navState.isLoadingRoute) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Compute Route")
                                }
                            }
                        }

                        if (selectedDestination != null || navState.activeRoute != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = viewModel.buildGoogleMapsIntent()
                                        if (intent != null) {
                                            try {
                                                context.startActivity(intent)
                                            } catch (_: ActivityNotFoundException) {
                                                Toast.makeText(
                                                    context,
                                                    "Chưa cài ứng dụng Google Maps",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("open_maps_button")
                                ) {
                                    Icon(Icons.Rounded.Map, contentDescription = "Mở bằng Google Maps", modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Google Maps", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                OutlinedButton(
                                    onClick = {
                                        val intents = viewModel.buildVietmapLiveIntents()
                                        val launched = intents.any { candidate ->
                                            try {
                                                context.startActivity(candidate)
                                                true
                                            } catch (_: ActivityNotFoundException) {
                                                false
                                            }
                                        }
                                        if (!launched) {
                                            Toast.makeText(
                                                context,
                                                "Chưa cài ứng dụng Vietmap Live",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("open_vietmap_live_button")
                                ) {
                                    Icon(Icons.Rounded.Navigation, contentDescription = "Mở bằng Vietmap Live", modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Vietmap", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                OutlinedButton(
                                    onClick = {
                                        val intent = viewModel.buildWynAppIntent()
                                        if (intent != null) {
                                            try {
                                                context.startActivity(intent)
                                            } catch (_: ActivityNotFoundException) {
                                                Toast.makeText(
                                                    context,
                                                    "Không mở được ứng dụng WYN",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        } else {
                                            Toast.makeText(
                                                context,
                                                "Chưa cài ứng dụng WYN",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("open_wyn_button")
                                ) {
                                    Text("WYN", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Active Route & Turn-by-Turn Sync HUD
            navState.activeRoute?.let { route ->
                item {
                    val stageBorder = when (navState.alertStage) {
                        RepiBandProtocol.AlertStage.IMMEDIATE_40M -> MaterialTheme.colorScheme.tertiary
                        RepiBandProtocol.AlertStage.ARRIVED -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.primary
                    }

                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        border = BorderStroke(1.5.dp, stageBorder.copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${route.originName} → ${route.destinationName}",
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val remText = DistanceFormatter.format(
                                        navState.remainingDistanceMeters,
                                        prefs.useMetricUnits
                                    )
                                    Text(
                                        text = "Còn $remText · ${navState.etaMinutes} phút · ${navState.currentSpeedKmh} km/h",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (navState.isSimulating) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.tertiaryContainer
                                    ) {
                                        Text(
                                            text = "MÔ PHỎNG",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            // Current maneuver spotlight
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = stageBorder.copy(alpha = 0.16f),
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        ManeuverGlyph(
                                            maneuver = navState.currentManeuver,
                                            tint = stageBorder,
                                            modifier = Modifier.size(38.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = DistanceFormatter.format(
                                            navState.distanceToNextTurnMeters,
                                            prefs.useMetricUnits
                                        ),
                                        style = MaterialTheme.typography.displayMedium,
                                        color = stageBorder,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = navState.currentInstruction,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    navState.nextStepPreview?.let { thenStep ->
                                        Text(
                                            text = "Tiếp: ${thenStep.maneuver.shortLabel} (${thenStep.streetName})",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // Navigation & Band Push Controls
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!navState.isNavigating) {
                                    Button(
                                        onClick = {
                                            if (!viewModel.navigationEngine.hasLocationPermission()) {
                                                pendingStartGpsAfterPermission = true
                                                locationPermissionLauncher.launch(
                                                    arrayOf(
                                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                                    )
                                                )
                                            } else {
                                                viewModel.startNavigation(simulate = false)
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("start_gps_nav_button")
                                    ) {
                                        Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Start GPS")
                                    }
                                    FilledTonalButton(
                                        onClick = { viewModel.startNavigation(simulate = true) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("simulate_nav_button")
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Simulate")
                                    }
                                } else {
                                    Button(
                                        onClick = { viewModel.stopNavigation() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("stop_nav_button")
                                    ) {
                                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("End Route")
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.resendCurrentInstruction() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("push_to_band_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Push to Band")
                                }
                                OutlinedButton(
                                    onClick = {
                                        viewModel.sendVibrationSignal(
                                            navState.currentManeuver.defaultPattern
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("buzz_band_button")
                                ) {
                                    Icon(Icons.Rounded.Vibration, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Buzz Band")
                                }
                            }
                        }
                    }
                }

                // Upcoming Steps List (Tap any step to push directly to Repi Band)
                item {
                    Text(
                        text = "Turn-by-Turn Steps (Tap to Push to Band)",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                itemsIndexed(route.steps, key = { idx, step -> "${idx}_${step.streetName}" }) { idx, step ->
                    val isCurrent = idx == navState.currentStepIndex
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.sendStepPreviewToBand(step) }
                            .testTag("route_step_$idx")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ManeuverGlyph(
                                maneuver = step.maneuver,
                                tint = if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = step.instruction,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = DistanceFormatter.format(
                                        step.distanceMeters.roundToInt(),
                                        prefs.useMetricUnits
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send step to Repi Band",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        activeMapPickerTarget?.let { target ->
            val initialCenter = when (target) {
                MapPickTarget.ORIGIN ->
                    selectedOrigin?.location ?: navState.currentLocation ?: mapCenter
                MapPickTarget.DESTINATION ->
                    selectedDestination?.location ?: selectedOrigin?.location ?: navState.currentLocation ?: mapCenter
            }
            MapLocationPickerDialog(
                target = target,
                initialCenter = initialCenter,
                currentGps = navState.currentLocation,
                activeRoute = navState.activeRoute,
                cameras = navState.allCameras,
                speedSigns = navState.allSpeedSigns,
                searchQuery = if (target == MapPickTarget.ORIGIN) originQuery else destQuery,
                searchResults = if (target == MapPickTarget.ORIGIN) originResults else destResults,
                isSearching = isSearching,
                onSearchQueryChange = { q ->
                    if (target == MapPickTarget.ORIGIN) viewModel.updateOriginQuery(q)
                    else viewModel.updateDestinationQuery(q)
                },
                onReverseGeocode = { pt -> viewModel.reverseGeocodePoint(pt) },
                onConfirmLocation = { chosen ->
                    if (target == MapPickTarget.ORIGIN) {
                        viewModel.setOriginFromMap(chosen)
                    } else {
                        viewModel.setDestinationFromMap(chosen)
                    }
                    mapCenter = chosen.location
                },
                onUseGps = if (target == MapPickTarget.ORIGIN) {
                    { viewModel.clearCustomOrigin() }
                } else {
                    null
                },
                mapStyle = com.example.ui.components.MapTileStyle.fromId(prefs.mapTileStyle),
                onMapStyleChange = { viewModel.setMapTileStyle(it.id) },
                onDismiss = { activeMapPickerTarget = null }
            )
        }

        if (showFullRouteMap) {
            FullRouteMapDialog(
                initialCenter = mapCenter,
                initialZoom = mapZoom,
                currentGps = navState.currentLocation,
                isNavigating = navState.isNavigating,
                originPoint = selectedOrigin?.location ?: navState.currentLocation,
                destinationPoint = selectedDestination?.location,
                activeRoute = navState.activeRoute,
                cameras = navState.allCameras,
                speedSigns = navState.allSpeedSigns,
                customHazardIds = navState.customHazardIds,
                onAddHazardAtLocation = { loc -> pendingHazardLocation = loc },
                onDeleteCustomHazard = { id ->
                    viewModel.deleteCustomHazard(id)
                    Toast.makeText(context, "Đã xóa điểm cảnh báo tự lưu", Toast.LENGTH_SHORT).show()
                },
                mapStyle = com.example.ui.components.MapTileStyle.fromId(prefs.mapTileStyle),
                onMapStyleChange = { viewModel.setMapTileStyle(it.id) },
                onDismiss = { showFullRouteMap = false }
            )
        }

        pendingHazardLocation?.let { loc ->
            AddCustomHazardDialog(
                location = loc,
                onReverseGeocode = { pt -> viewModel.reverseGeocodePoint(pt) },
                onSave = { type, maxSpeedKmh, note ->
                    viewModel.addCustomHazard(type, loc, maxSpeedKmh, note)
                    pendingHazardLocation = null
                    Toast.makeText(
                        context,
                        "Đã lưu ${type.labelVi}" + (maxSpeedKmh?.let { " ($it km/h)" } ?: ""),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onDismiss = { pendingHazardLocation = null }
            )
        }
    }
}
