package com.example.navigation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.audio.VoiceAlertManager
import com.example.ble.RepiBandBleManager
import com.example.ble.RepiBandProtocol
import com.example.data.CustomHazardPin
import com.example.data.CustomHazardType
import com.example.data.TravelDirection
import com.example.data.TravelDirectionMatcher
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Turn-by-turn navigation engine that tracks live GPS progress (or steps through a real
 * OSRM route in simulation preview mode), evaluates distance thresholds, and pushes
 * maneuver instructions + vibration alerts to the paired Repi Band via BLE.
 */
class NavigationEngine(
    private val context: Context,
    private val bleManager: RepiBandBleManager,
    private val routingRepository: RoutingRepository,
    private val roadHazardRepository: RoadHazardRepository = RoadHazardRepository(),
    private val voiceAlertManager: VoiceAlertManager? = null
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)

    private val _uiState = MutableStateFlow(NavigationUiState())
    val uiState: StateFlow<NavigationUiState> = _uiState.asStateFlow()

    private var simulationJob: Job? = null
    private var speedAlertTickerJob: Job? = null
    private var hazardFetchJob: Job? = null
    private var routeHazardFetchJob: Job? = null
    private var rerouteJob: Job? = null
    private var locationUpdatesActive = false

    // Alert deduplication keys: "stepIndex:AlertStage"
    private val triggeredAlerts = mutableSetOf<String>()
    private val alertedCameraIds = mutableSetOf<Long>()
    private var lastTelemetryPushMs: Long = 0L
    private var lastHazardFetchLocation: LatLngPoint? = null
    private var lastHazardFetchTimeMs: Long = 0L
    private var lastSpeedAlertTimeMs: Long = 0L
    private var lastZoneReminderTimeMs: Long = 0L
    private var lastAnnouncedSpeedLimitKmh: Int? = null
    private var wasOverSpeed: Boolean = false

    // Custom speed zone & direction-aware sign state
    private var activeCustomZonePin: CustomHazardPin? = null
    private var activeCustomZonePinId: Long? = null
    private var lastEndedPinId: Long? = null
    private var recentlyEndedBannerUntilMs: Long = 0L
    private var lastBearingPoint: LatLngPoint? = null
    private var lastHeadingDeg: Float? = null

    // Off-route auto-rerouting state
    private var offRouteFixCount: Int = 0
    private var isRerouting: Boolean = false
    private var lastRerouteTimeMs: Long = 0L

    private companion object {
        const val OFF_ROUTE_THRESHOLD_METERS = 45.0
        const val OFF_ROUTE_CONFIRM_FIXES = 2
        const val REROUTE_COOLDOWN_MS = 12_000L
        const val CUSTOM_SIGN_TRIGGER_METERS = 150.0
        const val CUSTOM_ZONE_MAX_FALLBACK_METERS = 5000.0
    }

    private var useMetricUnits: Boolean = true
    private var preTurnThresholdMeters: Int = 150
    private var vibrationIntensity: Int = 2
    private var speedZoneReminderSeconds: Int = 15
    private var overSpeedRepeatSeconds: Int = 5

    fun updatePreferences(
        metric: Boolean,
        preTurnMeters: Int,
        vibIntensity: Int,
        speedZoneReminderSec: Int = 15,
        overSpeedRepeatSec: Int = 5
    ) {
        useMetricUnits = metric
        preTurnThresholdMeters = preTurnMeters
        vibrationIntensity = vibIntensity
        speedZoneReminderSeconds = speedZoneReminderSec.coerceAtLeast(0)
        overSpeedRepeatSeconds = overSpeedRepeatSec.coerceIn(3, 60)
    }

    fun updateCustomHazards(pins: List<CustomHazardPin>) {
        val activeId = activeCustomZonePinId
        if (activeId != null && pins.none { it.id == activeId }) {
            activeCustomZonePin = null
            activeCustomZonePinId = null
        }
        _uiState.update { state ->
            val updated = state.copy(customHazards = pins)
            val refLoc = updated.currentLocation
                ?: updated.activeRoute?.geometry?.firstOrNull()
            if (refLoc != null) {
                val nearest = updated.allCameras.minByOrNull { it.location.distanceMetersTo(refLoc) }
                val nearestDist = nearest?.location?.distanceMetersTo(refLoc)?.roundToInt()
                val zoneStillValid = activeCustomZonePinId != null && pins.any { it.id == activeCustomZonePinId }
                updated.copy(
                    nearestCamera = nearest,
                    nearestCameraDistanceMeters = nearestDist,
                    isCustomSpeedZoneActive = zoneStillValid && updated.isCustomSpeedZoneActive,
                    activeSpeedRangeLabel = if (zoneStillValid) updated.activeSpeedRangeLabel else null,
                    activeZoneDirectionLabel = if (zoneStillValid) updated.activeZoneDirectionLabel else null,
                    activeZoneSigns = if (zoneStillValid) updated.activeZoneSigns else emptyList()
                )
            } else {
                updated
            }
        }
    }

    fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun startLocationTracking() {
        if (!hasLocationPermission()) {
            _uiState.update { it.copy(gpsStatusText = "Location permission needed for live GPS") }
            return
        }
        if (locationUpdatesActive) return
        locationUpdatesActive = true

        fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) {
                val pt = LatLngPoint(loc.latitude, loc.longitude)
                _uiState.update {
                    it.copy(
                        currentLocation = pt,
                        gpsStatusText = "GPS ready (${String.format("%.4f, %.4f", pt.lat, pt.lng)})"
                    )
                }
            }
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
            .setMinUpdateDistanceMeters(3f)
            .build()

        fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
    }

    fun stopLocationTracking() {
        if (!locationUpdatesActive) return
        locationUpdatesActive = false
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            val point = LatLngPoint(loc.latitude, loc.longitude)
            val speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).roundToInt() else 0
            val heading = when {
                loc.hasBearing() && speedKmh >= 5 -> TravelDirectionMatcher.normalizeHeading(loc.bearing)
                else -> updateHeadingFromPoints(point)
            }
            if (heading != null) {
                lastHeadingDeg = heading
            }

            _uiState.update {
                val limit = it.roadSpeedLimitKmh
                val over = if (limit != null && !it.isSimulating) {
                    if (it.isCustomSpeedZoneActive) speedKmh > limit else speedKmh > limit + 3
                } else {
                    false
                }
                it.copy(
                    currentLocation = point,
                    currentSpeedKmh = if (it.isSimulating) it.currentSpeedKmh else speedKmh,
                    currentBearingDeg = heading ?: it.currentBearingDeg,
                    isOverSpeedLimit = over,
                    gpsStatusText = "Live GPS (${String.format("%.4f, %.4f", point.lat, point.lng)})"
                )
            }

            refreshRoadHazards(point, force = false)

            if (_uiState.value.isNavigating && !_uiState.value.isSimulating) {
                processGpsProgress(point, speedKmh)
                evaluateSpeedAndCameras(point, speedKmh)
            } else if (!_uiState.value.isSimulating) {
                evaluateSpeedAndCameras(point, speedKmh)
            }
        }
    }

    private fun updateHeadingFromPoints(nextPoint: LatLngPoint): Float? {
        val prev = lastBearingPoint
        if (prev == null) {
            lastBearingPoint = nextPoint
            return lastHeadingDeg
        }
        val dist = prev.distanceMetersTo(nextPoint)
        if (dist < 6.0) return lastHeadingDeg
        lastBearingPoint = nextPoint
        val lat1 = Math.toRadians(prev.lat)
        val lat2 = Math.toRadians(nextPoint.lat)
        val dLng = Math.toRadians(nextPoint.lng - prev.lng)
        val y = kotlin.math.sin(dLng) * kotlin.math.cos(lat2)
        val x = kotlin.math.cos(lat1) * kotlin.math.sin(lat2) -
            kotlin.math.sin(lat1) * kotlin.math.cos(lat2) * kotlin.math.cos(dLng)
        val deg = Math.toDegrees(kotlin.math.atan2(y, x)).toFloat()
        return TravelDirectionMatcher.normalizeHeading(deg)
    }

    suspend fun planRoute(
        origin: LatLngPoint,
        originName: String,
        destination: LatLngPoint,
        destinationName: String,
        profile: String
    ): Result<ActiveRoute> {
        _uiState.update {
            it.copy(
                isLoadingRoute = true,
                errorMessage = null,
                routeCameras = emptyList(),
                routeSpeedSigns = emptyList()
            )
        }
        val result = routingRepository.fetchRoute(origin, originName, destination, destinationName, profile)
        result.onSuccess { route ->
            val firstStep = route.steps.firstOrNull()
            val secondStep = route.steps.getOrNull(1)
            val nextTarget = secondStep ?: firstStep
            _uiState.update {
                it.copy(
                    activeRoute = route,
                    currentStepIndex = 0,
                    currentManeuver = nextTarget?.maneuver ?: RepiBandProtocol.ManeuverType.STRAIGHT,
                    currentInstruction = nextTarget?.instruction ?: "Tuyến đường đã sẵn sàng",
                    currentStreet = nextTarget?.streetName ?: destinationName,
                    distanceToNextTurnMeters = (firstStep?.distanceMeters ?: route.totalDistanceMeters).roundToInt(),
                    remainingDistanceMeters = route.totalDistanceMeters.roundToInt(),
                    etaMinutes = (route.totalDurationSeconds / 60.0).roundToInt().coerceAtLeast(1),
                    nextStepPreview = route.steps.getOrNull(2),
                    alertStage = RepiBandProtocol.AlertStage.CRUISE,
                    isLoadingRoute = false,
                    errorMessage = null
                )
            }
            refreshRoadHazards(origin, force = true)
            refreshRouteHazards(route.geometry)
        }.onFailure { err ->
            _uiState.update {
                it.copy(
                    isLoadingRoute = false,
                    errorMessage = err.message ?: "Failed to fetch turn-by-turn route."
                )
            }
        }
        return result
    }

    fun startNavigation(simulateRoute: Boolean) {
        val route = _uiState.value.activeRoute ?: return
        simulationJob?.cancel()
        speedAlertTickerJob?.cancel()
        rerouteJob?.cancel()
        rerouteJob = null
        triggeredAlerts.clear()
        alertedCameraIds.clear()
        lastSpeedAlertTimeMs = 0L
        lastZoneReminderTimeMs = 0L
        lastAnnouncedSpeedLimitKmh = null
        wasOverSpeed = false
        activeCustomZonePin = null
        activeCustomZonePinId = null
        lastEndedPinId = null
        recentlyEndedBannerUntilMs = 0L
        offRouteFixCount = 0
        isRerouting = false
        lastRerouteTimeMs = 0L

        if (route.steps.isEmpty()) return

        _uiState.update {
            it.copy(
                isNavigating = true,
                isSimulating = simulateRoute,
                isRerouting = false,
                offRouteDistanceMeters = 0,
                currentStepIndex = 0,
                currentLocation = if (simulateRoute) route.steps.first().maneuverLocation else it.currentLocation,
                errorMessage = null
            )
        }

        // Push initial departure instruction to Repi Band
        val firstDisplayStep = route.steps.getOrNull(1) ?: route.steps.first()
        val initialDist = route.steps.first().distanceMeters.roundToInt().coerceAtLeast(10)
        val initialEta = (route.totalDurationSeconds / 60.0).roundToInt().coerceAtLeast(1)

        val startPacket = RepiBandProtocol.NavigationPacket(
            maneuver = firstDisplayStep.maneuver,
            distanceMeters = initialDist,
            alertStage = RepiBandProtocol.AlertStage.CRUISE,
            etaMinutes = initialEta,
            speedKmh = if (simulateRoute) 42 else _uiState.value.currentSpeedKmh,
            instructionText = firstDisplayStep.instruction,
            streetName = firstDisplayStep.streetName
        )
        bleManager.sendTurnAlert(
            packet = startPacket,
            formattedDistance = DistanceFormatter.format(initialDist, useMetricUnits),
            vibrationIntensity = vibrationIntensity
        )

        startSpeedReminderTicker()
        if (simulateRoute) {
            runRouteSimulation(route)
        } else {
            startLocationTracking()
        }
    }

    fun stopNavigation() {
        simulationJob?.cancel()
        simulationJob = null
        speedAlertTickerJob?.cancel()
        speedAlertTickerJob = null
        rerouteJob?.cancel()
        rerouteJob = null
        triggeredAlerts.clear()
        lastSpeedAlertTimeMs = 0L
        lastZoneReminderTimeMs = 0L
        lastAnnouncedSpeedLimitKmh = null
        wasOverSpeed = false
        offRouteFixCount = 0
        isRerouting = false
        _uiState.update {
            it.copy(
                isNavigating = false,
                isSimulating = false,
                isRerouting = false,
                offRouteDistanceMeters = 0,
                alertStage = RepiBandProtocol.AlertStage.CRUISE,
                currentSpeedKmh = 0
            )
        }
    }

    /**
     * Reflects external speed/turn/camera alerts relayed from Vietmap Live or WYN
     * directly inside NavigationUiState so the ESP32 Live Map HUD displays them immediately.
     */
    fun applyExternalRelayHint(
        maneuver: RepiBandProtocol.ManeuverType? = null,
        instructionText: String? = null,
        streetName: String? = null,
        distanceMeters: Int? = null,
        speedLimitKmh: Int? = null,
        currentSpeedKmh: Int? = null,
        cameraDistanceMeters: Int? = null
    ) {
        _uiState.update { state ->
            val newLimit = speedLimitKmh ?: state.roadSpeedLimitKmh
            val newSpeed = currentSpeedKmh ?: state.currentSpeedKmh
            state.copy(
                currentManeuver = maneuver ?: state.currentManeuver,
                currentInstruction = instructionText?.takeIf { it.isNotBlank() } ?: state.currentInstruction,
                currentStreet = streetName?.takeIf { it.isNotBlank() } ?: state.currentStreet,
                distanceToNextTurnMeters = distanceMeters?.takeIf { it > 0 } ?: state.distanceToNextTurnMeters,
                roadSpeedLimitKmh = newLimit,
                isOverSpeedLimit = newLimit != null && newSpeed > newLimit + 3,
                nearestCameraDistanceMeters = cameraDistanceMeters?.takeIf { it > 0 } ?: state.nearestCameraDistanceMeters
            )
        }
    }

    fun resendCurrentInstructionToBand() {
        val state = _uiState.value
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = state.currentManeuver,
            distanceMeters = state.distanceToNextTurnMeters,
            alertStage = state.alertStage,
            etaMinutes = state.etaMinutes,
            speedKmh = state.currentSpeedKmh,
            instructionText = state.currentInstruction,
            streetName = state.currentStreet
        )
        bleManager.sendTurnAlert(
            packet = packet,
            formattedDistance = DistanceFormatter.format(state.distanceToNextTurnMeters, useMetricUnits),
            vibrationIntensity = vibrationIntensity
        )
    }

    private fun processGpsProgress(userPoint: LatLngPoint, speedKmh: Int) {
        val route = _uiState.value.activeRoute ?: return
        var stepIdx = _uiState.value.currentStepIndex
        if (stepIdx >= route.steps.size) return

        // Evaluate distance from active route polyline for Google Maps-style auto-rerouting
        val distFromRoute = RouteGeometryUtils.distancePointToPolylineMeters(userPoint, route.geometry)
        val distFromRouteInt = distFromRoute.roundToInt()
        if (distFromRoute > OFF_ROUTE_THRESHOLD_METERS) {
            offRouteFixCount++
            val now = System.currentTimeMillis()
            if (offRouteFixCount >= OFF_ROUTE_CONFIRM_FIXES &&
                !isRerouting &&
                (now - lastRerouteTimeMs) >= REROUTE_COOLDOWN_MS
            ) {
                triggerAutoReroute(userPoint, route, speedKmh)
                return
            }
        } else {
            offRouteFixCount = 0
        }

        if (isRerouting) {
            _uiState.update {
                it.copy(
                    currentSpeedKmh = speedKmh,
                    offRouteDistanceMeters = distFromRouteInt,
                    isRerouting = true
                )
            }
            return
        }

        // The upcoming maneuver is at stepIdx + 1 (or stepIdx if last step)
        val upcomingStep = route.steps.getOrNull(stepIdx + 1) ?: route.steps[stepIdx]
        var distToTurn = userPoint.distanceMetersTo(upcomingStep.maneuverLocation).roundToInt()

        // Advance step when within 25m of upcoming maneuver point
        if (distToTurn <= 25 && stepIdx < route.steps.lastIndex) {
            stepIdx++
            if (stepIdx >= route.steps.lastIndex) {
                triggerArrival(route, speedKmh)
                return
            }
        }

        val activeUpcoming = route.steps.getOrNull(stepIdx + 1) ?: route.steps[stepIdx]
        distToTurn = userPoint.distanceMetersTo(activeUpcoming.maneuverLocation).roundToInt()

        val remainingDist = distToTurn + route.steps.drop(stepIdx + 1).sumOf { it.distanceMeters }.roundToInt()
        val remainingSec = route.steps.drop(stepIdx).sumOf { it.durationSeconds }
        val etaMin = (remainingSec / 60.0).roundToInt().coerceAtLeast(1)

        val stage = resolveAlertStage(distToTurn)

        _uiState.update {
            it.copy(
                currentStepIndex = stepIdx,
                currentManeuver = activeUpcoming.maneuver,
                currentInstruction = activeUpcoming.instruction,
                currentStreet = activeUpcoming.streetName,
                distanceToNextTurnMeters = distToTurn,
                remainingDistanceMeters = remainingDist,
                etaMinutes = etaMin,
                currentSpeedKmh = speedKmh,
                alertStage = stage,
                offRouteDistanceMeters = distFromRouteInt,
                isRerouting = false,
                nextStepPreview = route.steps.getOrNull(stepIdx + 2)
            )
        }

        dispatchStepAlertsIfNeeded(
            stepIdx = stepIdx,
            step = activeUpcoming,
            distToTurn = distToTurn,
            etaMin = etaMin,
            speedKmh = speedKmh,
            stage = stage
        )
    }

    private fun triggerAutoReroute(
        userPoint: LatLngPoint,
        oldRoute: ActiveRoute,
        speedKmh: Int
    ) {
        val destination = oldRoute.geometry.lastOrNull() ?: return
        isRerouting = true
        lastRerouteTimeMs = System.currentTimeMillis()
        offRouteFixCount = 0

        _uiState.update {
            it.copy(
                isRerouting = true,
                currentManeuver = RepiBandProtocol.ManeuverType.OFF_ROUTE,
                currentInstruction = "Đang tính lại tuyến đường...",
                currentStreet = oldRoute.destinationName,
                currentSpeedKmh = speedKmh,
                errorMessage = null
            )
        }
        voiceAlertManager?.speakRerouting()

        rerouteJob?.cancel()
        rerouteJob = scope.launch {
            val result = routingRepository.fetchRoute(
                origin = userPoint,
                originName = "Vị trí hiện tại",
                destination = destination,
                destinationName = oldRoute.destinationName,
                profile = oldRoute.profile
            )
            result.onSuccess { newRoute ->
                if (!_uiState.value.isNavigating) {
                    isRerouting = false
                    return@onSuccess
                }
                triggeredAlerts.clear()
                alertedCameraIds.clear()
                offRouteFixCount = 0
                isRerouting = false

                val firstStep = newRoute.steps.firstOrNull()
                val nextTarget = newRoute.steps.getOrNull(1) ?: firstStep
                val distFirst = (firstStep?.distanceMeters ?: newRoute.totalDistanceMeters).roundToInt()
                val etaMin = (newRoute.totalDurationSeconds / 60.0).roundToInt().coerceAtLeast(1)

                _uiState.update {
                    it.copy(
                        activeRoute = newRoute,
                        currentStepIndex = 0,
                        currentManeuver = nextTarget?.maneuver ?: RepiBandProtocol.ManeuverType.STRAIGHT,
                        currentInstruction = nextTarget?.instruction ?: "Đã cập nhật tuyến đường mới",
                        currentStreet = nextTarget?.streetName ?: oldRoute.destinationName,
                        distanceToNextTurnMeters = distFirst,
                        remainingDistanceMeters = newRoute.totalDistanceMeters.roundToInt(),
                        etaMinutes = etaMin,
                        nextStepPreview = newRoute.steps.getOrNull(2),
                        alertStage = resolveAlertStage(distFirst),
                        isRerouting = false,
                        offRouteDistanceMeters = 0,
                        errorMessage = null
                    )
                }

                voiceAlertManager?.speakRouteUpdated()
                refreshRouteHazards(newRoute.geometry)
                refreshRoadHazards(userPoint, force = true)
            }.onFailure {
                isRerouting = false
                _uiState.update {
                    it.copy(
                        isRerouting = false,
                        errorMessage = "Không tính lại được tuyến đường, sẽ tự thử lại khi có mạng."
                    )
                }
            }
        }
    }

    private fun runRouteSimulation(route: ActiveRoute) {
        simulationJob = scope.launch {
            val steps = route.steps
            var remainingTotal = route.totalDistanceMeters.roundToInt()
            var remainingSec = route.totalDurationSeconds

            for (idx in 0 until steps.lastIndex) {
                val legDistance = steps[idx].distanceMeters.roundToInt().coerceAtLeast(60)
                val upcoming = steps[idx + 1]
                val nextAfter = steps.getOrNull(idx + 2)

                // Step countdown milestones along the real OSRM step
                val checkpoints = buildList {
                    add(legDistance)
                    if (legDistance > 480) add(450)
                    if (legDistance > preTurnThresholdMeters + 30) add(preTurnThresholdMeters)
                    if (legDistance > 60) add(35)
                }.distinct().sortedDescending()

                var prevCheckpoint = legDistance
                for (dist in checkpoints) {
                    val delta = (prevCheckpoint - dist).coerceAtLeast(0)
                    remainingTotal = (remainingTotal - delta).coerceAtLeast(0)
                    remainingSec = (remainingSec - (delta / 11.5)).coerceAtLeast(15.0)
                    prevCheckpoint = dist

                    val etaMin = (remainingSec / 60.0).roundToInt().coerceAtLeast(1)
                    val stage = resolveAlertStage(dist)
                    val simSpeed = when (route.profile) {
                        "foot" -> 5
                        "bike" -> 19
                        else -> if (dist <= 40) 24 else 44
                    }

                    val simProgress = if (checkpoints.size > 1) {
                        checkpoints.indexOf(dist).toDouble() / (checkpoints.size - 1).toDouble()
                    } else 0.0
                    val pStart = steps[idx].maneuverLocation
                    val pEnd = upcoming.maneuverLocation
                    val simPoint = LatLngPoint(
                        lat = pStart.lat + (pEnd.lat - pStart.lat) * simProgress,
                        lng = pStart.lng + (pEnd.lng - pStart.lng) * simProgress
                    )
                    val simHeading = updateHeadingFromPoints(simPoint)
                    if (simHeading != null) lastHeadingDeg = simHeading

                    _uiState.update {
                        it.copy(
                            currentStepIndex = idx,
                            currentManeuver = upcoming.maneuver,
                            currentInstruction = upcoming.instruction,
                            currentStreet = upcoming.streetName,
                            distanceToNextTurnMeters = dist,
                            remainingDistanceMeters = remainingTotal,
                            etaMinutes = etaMin,
                            currentSpeedKmh = simSpeed,
                            currentBearingDeg = simHeading ?: it.currentBearingDeg,
                            alertStage = stage,
                            nextStepPreview = nextAfter,
                            currentLocation = simPoint
                        )
                    }

                    dispatchStepAlertsIfNeeded(
                        stepIdx = idx,
                        step = upcoming,
                        distToTurn = dist,
                        etaMin = etaMin,
                        speedKmh = simSpeed,
                        stage = stage
                    )
                    refreshRoadHazards(simPoint, force = false)
                    evaluateSpeedAndCameras(simPoint, simSpeed)
                    delay(1700L)
                }
            }

            triggerArrival(route, 0)
        }
    }

    private fun triggerArrival(route: ActiveRoute, speedKmh: Int) {
        speedAlertTickerJob?.cancel()
        speedAlertTickerJob = null
        wasOverSpeed = false
        val arriveStep = route.steps.lastOrNull()
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = RepiBandProtocol.ManeuverType.ARRIVE,
            distanceMeters = 0,
            alertStage = RepiBandProtocol.AlertStage.ARRIVED,
            etaMinutes = 0,
            speedKmh = speedKmh,
            instructionText = arriveStep?.instruction ?: "Đã đến ${route.destinationName}",
            streetName = route.destinationName
        )

        _uiState.update {
            it.copy(
                currentManeuver = RepiBandProtocol.ManeuverType.ARRIVE,
                currentInstruction = "Đã đến ${route.destinationName}",
                currentStreet = route.destinationName,
                distanceToNextTurnMeters = 0,
                remainingDistanceMeters = 0,
                etaMinutes = 0,
                alertStage = RepiBandProtocol.AlertStage.ARRIVED,
                nextStepPreview = null,
                isNavigating = false,
                isSimulating = false
            )
        }

        bleManager.sendTurnAlert(
            packet = packet,
            formattedDistance = DistanceFormatter.format(0, useMetricUnits),
            vibrationIntensity = vibrationIntensity
        )
    }

    private fun resolveAlertStage(distMeters: Int): RepiBandProtocol.AlertStage {
        return when {
            distMeters <= 40 -> RepiBandProtocol.AlertStage.IMMEDIATE_40M
            distMeters <= preTurnThresholdMeters -> RepiBandProtocol.AlertStage.PREPARE_150M
            distMeters <= 500 -> RepiBandProtocol.AlertStage.ADVANCE_500M
            else -> RepiBandProtocol.AlertStage.CRUISE
        }
    }

    private fun dispatchStepAlertsIfNeeded(
        stepIdx: Int,
        step: RouteStep,
        distToTurn: Int,
        etaMin: Int,
        speedKmh: Int,
        stage: RepiBandProtocol.AlertStage
    ) {
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = step.maneuver,
            distanceMeters = distToTurn,
            alertStage = stage,
            etaMinutes = etaMin,
            speedKmh = speedKmh,
            instructionText = step.instruction,
            streetName = step.streetName
        )
        val formattedDist = DistanceFormatter.format(distToTurn, useMetricUnits)
        val key = "$stepIdx:${stage.name}"

        if (stage != RepiBandProtocol.AlertStage.CRUISE && triggeredAlerts.add(key)) {
            bleManager.sendTurnAlert(packet, formattedDist, vibrationIntensity)
            if (stage == RepiBandProtocol.AlertStage.PREPARE_150M ||
                stage == RepiBandProtocol.AlertStage.IMMEDIATE_40M ||
                stage == RepiBandProtocol.AlertStage.ARRIVED
            ) {
                voiceAlertManager?.speakTurnInstruction(step.instruction, formattedDist)
            }
            lastTelemetryPushMs = System.currentTimeMillis()
        } else {
            val now = System.currentTimeMillis()
            if (now - lastTelemetryPushMs >= 1500L) {
                bleManager.sendNavigationInstruction(packet, formattedDist)
                lastTelemetryPushMs = now
            }
        }
    }

    fun refreshRouteHazards(routeGeometry: List<LatLngPoint>) {
        if (routeGeometry.isEmpty()) return
        routeHazardFetchJob?.cancel()
        routeHazardFetchJob = scope.launch {
            _uiState.update { it.copy(isFetchingHazards = true) }
            roadHazardRepository.fetchRouteHazards(routeGeometry)
                .onSuccess { pack ->
                    val refLoc = _uiState.value.currentLocation ?: routeGeometry.first()
                    _uiState.update { state ->
                        val combined = (
                            state.customHazards.mapNotNull { it.toTrafficCameraHazard() } +
                                pack.cameras +
                                state.nearbyCameras
                            ).distinctBy { it.id }
                        val nearest = combined.minByOrNull { it.location.distanceMetersTo(refLoc) }
                        val nearestDist = nearest?.location?.distanceMetersTo(refLoc)?.roundToInt()
                        val initialLimit = state.roadSpeedLimitKmh ?: pack.speedSigns.firstOrNull()?.maxSpeedKmh
                        val initialRoad = state.speedLimitRoadName ?: pack.speedSigns.firstOrNull()?.roadName
                        state.copy(
                            routeSpeedSigns = pack.speedSigns,
                            routeCameras = pack.cameras,
                            roadSpeedLimitKmh = initialLimit,
                            speedLimitRoadName = initialRoad,
                            nearestCamera = nearest,
                            nearestCameraDistanceMeters = nearestDist,
                            isFetchingHazards = false
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isFetchingHazards = false) }
                }
        }
    }

    fun refreshRoadHazards(location: LatLngPoint, force: Boolean = true) {
        val now = System.currentTimeMillis()
        val prevLoc = lastHazardFetchLocation
        if (!force && prevLoc != null) {
            val movedMeters = prevLoc.distanceMetersTo(location)
            if (movedMeters < 250.0 || (now - lastHazardFetchTimeMs) < 15_000L) {
                return
            }
        }
        lastHazardFetchLocation = location
        lastHazardFetchTimeMs = now

        hazardFetchJob?.cancel()
        hazardFetchJob = scope.launch {
            _uiState.update { it.copy(isFetchingHazards = true) }
            roadHazardRepository.fetchNearbyHazards(location)
                .onSuccess { snapshot ->
                    _uiState.update { state ->
                        val combined = (
                            state.customHazards.mapNotNull { it.toTrafficCameraHazard() } +
                                state.routeCameras +
                                snapshot.cameras
                            ).distinctBy { it.id }
                        val nearest = combined.minByOrNull { it.location.distanceMetersTo(location) }
                        val nearestDist = nearest?.location?.distanceMetersTo(location)?.roundToInt()
                        val zonePin = activeCustomZonePin
                        val effectiveLimit = zonePin?.effectiveLimitKmh ?: snapshot.speedLimitKmh ?: state.roadSpeedLimitKmh
                        val effectiveRoad = zonePin?.note?.takeIf { it.isNotBlank() }
                            ?: snapshot.speedLimitRoadName
                            ?: state.speedLimitRoadName
                        val over = if (effectiveLimit != null) {
                            if (zonePin != null) state.currentSpeedKmh > effectiveLimit else state.currentSpeedKmh > effectiveLimit + 3
                        } else {
                            false
                        }
                        state.copy(
                            roadSpeedLimitKmh = effectiveLimit,
                            speedLimitRoadName = effectiveRoad,
                            isOverSpeedLimit = over,
                            nearbyCameras = snapshot.cameras,
                            nearestCamera = nearest,
                            nearestCameraDistanceMeters = nearestDist,
                            isFetchingHazards = false
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isFetchingHazards = false) }
                }
        }
    }

    private fun evaluateNearestCameraOnly(point: LatLngPoint) {
        val cameras = _uiState.value.allCameras
        if (cameras.isEmpty()) return
        val nearest = cameras.minByOrNull { it.location.distanceMetersTo(point) } ?: return
        val dist = nearest.location.distanceMetersTo(point).roundToInt()
        _uiState.update {
            it.copy(
                nearestCamera = nearest,
                nearestCameraDistanceMeters = dist
            )
        }
    }

    private fun evaluateSpeedAndCameras(point: LatLngPoint, speedKmh: Int) {
        val now = System.currentTimeMillis()
        val state = _uiState.value
        val cameras = state.allCameras
        val nearest = cameras.minByOrNull { it.location.distanceMetersTo(point) }
        val nearestDist = nearest?.location?.distanceMetersTo(point)?.roundToInt()
        val userHeading = state.currentBearingDeg ?: lastHeadingDeg

        // 1. Check nearby custom end-of-speed-limit signs matching direction
        val nearbyEndSign = state.customHazards
            .filter { it.hasEndSpeedLimit && !it.hasSpeedLimit }
            .filter { TravelDirectionMatcher.matches(it.direction, it.headingDeg, userHeading) }
            .filter { it.location.distanceMetersTo(point) <= CUSTOM_SIGN_TRIGGER_METERS }
            .minByOrNull { it.location.distanceMetersTo(point) }

        if (nearbyEndSign != null && lastEndedPinId != nearbyEndSign.id) {
            lastEndedPinId = nearbyEndSign.id
            activeCustomZonePin = null
            activeCustomZonePinId = null
            lastAnnouncedSpeedLimitKmh = null
            wasOverSpeed = false
            recentlyEndedBannerUntilMs = now + 10_000L
            voiceAlertManager?.speakEndSpeedLimit(
                isUrbanEnd = nearbyEndSign.allSignTypes.contains(CustomHazardType.END_URBAN_AREA)
            )
            _uiState.update {
                it.copy(
                    roadSpeedLimitKmh = null,
                    speedLimitRoadName = nearbyEndSign.note.takeIf { n -> n.isNotBlank() } ?: it.speedLimitRoadName,
                    activeSpeedRangeLabel = null,
                    activeZoneDirectionLabel = null,
                    activeZoneSigns = emptyList(),
                    isCustomSpeedZoneActive = false,
                    recentlyEndedLimitText = nearbyEndSign.type.labelVi,
                    isOverSpeedLimit = false,
                    nearestCamera = nearest,
                    nearestCameraDistanceMeters = nearestDist
                )
            }
            return
        }

        // 2. Check nearby custom speed-limit / urban-area signs matching direction
        val nearbyCustomSign = state.customHazards
            .filter { it.hasSpeedLimit && it.effectiveLimitKmh != null }
            .filter { TravelDirectionMatcher.matches(it.direction, it.headingDeg, userHeading) }
            .filter { it.location.distanceMetersTo(point) <= CUSTOM_SIGN_TRIGGER_METERS }
            .minByOrNull { it.location.distanceMetersTo(point) }

        var newlyEnteredZone = false
        if (nearbyCustomSign != null && nearbyCustomSign.id != activeCustomZonePinId) {
            activeCustomZonePin = nearbyCustomSign
            activeCustomZonePinId = nearbyCustomSign.id
            lastEndedPinId = null
            recentlyEndedBannerUntilMs = 0L
            newlyEnteredZone = true
        }

        // Expire latched custom zone only if user drove far past it without hitting an end sign
        val currentZone = activeCustomZonePin
        if (currentZone != null && currentZone.location.distanceMetersTo(point) > CUSTOM_ZONE_MAX_FALLBACK_METERS) {
            activeCustomZonePin = null
            activeCustomZonePinId = null
        }

        val effectiveZone = activeCustomZonePin
        val nearestOsmSignLimit = state.routeSpeedSigns
            .filter { !it.isEndLimit && it.maxSpeedKmh > 0 }
            .filter { it.location.distanceMetersTo(point) <= 150.0 }
            .minByOrNull { it.location.distanceMetersTo(point) }
            ?.maxSpeedKmh

        val limit = effectiveZone?.effectiveLimitKmh ?: state.roadSpeedLimitKmh ?: nearestOsmSignLimit
        val roadName = effectiveZone?.note?.takeIf { it.isNotBlank() }
            ?: state.speedLimitRoadName
            ?: state.currentStreet
        val isCustomActive = effectiveZone != null
        // Strict overspeed check on user-pinned zones ("40-40 quá 40 là nháy đỏ")
        val overSpeed = if (limit != null) {
            if (isCustomActive) speedKmh > limit else speedKmh > limit + 3
        } else {
            false
        }
        val endedBanner = if (now < recentlyEndedBannerUntilMs) state.recentlyEndedLimitText else null

        _uiState.update {
            it.copy(
                roadSpeedLimitKmh = limit,
                speedLimitRoadName = if (effectiveZone != null) roadName else it.speedLimitRoadName,
                activeSpeedRangeLabel = effectiveZone?.speedDisplayLabel,
                activeZoneDirectionLabel = effectiveZone?.direction?.takeIf { d -> d != TravelDirection.BOTH }?.shortLabel,
                activeZoneSigns = effectiveZone?.allSignTypes?.map { s -> s.shortLabel }.orEmpty(),
                isCustomSpeedZoneActive = isCustomActive,
                recentlyEndedLimitText = endedBanner,
                nearestCamera = nearest,
                nearestCameraDistanceMeters = nearestDist,
                isOverSpeedLimit = overSpeed
            )
        }

        if (newlyEnteredZone && effectiveZone != null && limit != null) {
            lastAnnouncedSpeedLimitKmh = limit
            lastZoneReminderTimeMs = now
            val extraLabels = effectiveZone.allSignTypes
                .filter { it != CustomHazardType.SPEED_LIMIT_SIGN }
                .map { it.labelVi }
            voiceAlertManager?.speakCustomSpeedZone(
                rangeLabel = effectiveZone.speedDisplayLabel,
                limitKmh = limit,
                roadName = effectiveZone.note.takeIf { it.isNotBlank() },
                extraLabels = extraLabels
            )
        }

        dispatchContinuousSpeedReminders(
            now = now,
            speedKmh = speedKmh,
            limit = limit,
            roadName = roadName,
            overSpeed = overSpeed
        )

        if (nearest != null && nearestDist != null && nearestDist <= 400 && alertedCameraIds.add(nearest.id)) {
            bleManager.sendTrafficCameraAlert(
                cameraLabel = nearest.typeLabel,
                formattedDistance = DistanceFormatter.format(nearestDist, useMetricUnits),
                cameraSpeedLimitKmh = nearest.maxSpeedKmh
            )
            voiceAlertManager?.speakCameraWarning(nearestDist, nearest.maxSpeedKmh)
        }
    }

    private fun startSpeedReminderTicker() {
        speedAlertTickerJob?.cancel()
        speedAlertTickerJob = scope.launch {
            while (true) {
                delay(2000L)
                val state = _uiState.value
                if (!state.isNavigating) break
                val limit = state.roadSpeedLimitKmh ?: continue
                val roadName = state.speedLimitRoadName ?: state.currentStreet
                dispatchContinuousSpeedReminders(
                    now = System.currentTimeMillis(),
                    speedKmh = state.currentSpeedKmh,
                    limit = limit,
                    roadName = roadName,
                    overSpeed = state.isOverSpeedLimit
                )
            }
        }
    }

    private fun dispatchContinuousSpeedReminders(
        now: Long,
        speedKmh: Int,
        limit: Int?,
        roadName: String,
        overSpeed: Boolean
    ) {
        if (limit == null) {
            wasOverSpeed = false
            return
        }

        if (overSpeed) {
            val repeatMs = overSpeedRepeatSeconds * 1000L
            if (!wasOverSpeed || (now - lastSpeedAlertTimeMs) >= repeatMs) {
                wasOverSpeed = true
                lastSpeedAlertTimeMs = now
                lastAnnouncedSpeedLimitKmh = limit
                lastZoneReminderTimeMs = now
                bleManager.sendSpeedLimitAlert(
                    currentSpeedKmh = speedKmh,
                    speedLimitKmh = limit,
                    roadName = roadName
                )
                voiceAlertManager?.speakSpeedWarning(speedKmh, limit)
            }
            return
        }

        // Reset overspeed cooldown as soon as driver slows back under the limit
        if (wasOverSpeed) {
            wasOverSpeed = false
            lastSpeedAlertTimeMs = 0L
        }

        // Announce immediately when entering a speed-limit segment, then repeat while moving
        if (limit != lastAnnouncedSpeedLimitKmh) {
            lastAnnouncedSpeedLimitKmh = limit
            lastZoneReminderTimeMs = now
            voiceAlertManager?.speakSpeedLimitZone(limit, roadName)
        } else if (speedZoneReminderSeconds > 0 && speedKmh >= 5) {
            val intervalMs = speedZoneReminderSeconds * 1000L
            if ((now - lastZoneReminderTimeMs) >= intervalMs) {
                lastZoneReminderTimeMs = now
                voiceAlertManager?.speakSpeedLimitZone(limit, roadName)
            }
        }
    }
}
