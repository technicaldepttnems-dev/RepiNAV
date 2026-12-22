package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.VoiceAlertManager
import com.example.audio.WatchAudioStatus
import com.example.ble.AudioProfileControlState
import com.example.ble.BleConnectionState
import com.example.ble.BleDeviceUiModel
import com.example.ble.BleTransmissionLog
import com.example.ble.BluetoothAudioProfileController
import com.example.ble.RepiBandBleManager
import com.example.ble.RepiBandProtocol
import com.example.data.CustomHazardPin
import com.example.data.CustomHazardRepository
import com.example.data.CustomHazardType
import com.example.data.RepiUserPreferences
import com.example.data.UserPreferencesRepository
import com.example.navigation.DistanceFormatter
import com.example.navigation.LatLngPoint
import com.example.navigation.NavigationEngine
import com.example.navigation.NavigationUiState
import com.example.navigation.PlaceSearchResult
import com.example.navigation.RoadHazardRepository
import com.example.navigation.RouteStep
import com.example.navigation.RoutingRepository
import com.example.esp32.Esp32BleConnectionState
import com.example.esp32.Esp32BleDevice
import com.example.esp32.Esp32BleProvisioner
import com.example.esp32.Esp32BleWifiStatus
import com.example.esp32.Esp32DisplayMode
import com.example.esp32.Esp32LiveMapStreamer
import com.example.esp32.Esp32StreamConfig
import com.example.esp32.Esp32StreamState
import com.example.esp32.Esp32WifiProvisionPhase
import com.example.service.ParsedVietmapAlert
import com.example.service.RepiNavigationService
import com.example.service.RepiAppLifecycleBridge
import com.example.service.VietmapBridge
import com.example.service.VietmapRelayState
import com.example.ui.components.MapTileStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class RepiNavViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsRepo = UserPreferencesRepository(application)
    private val customHazardRepo = CustomHazardRepository(application)
    val bleManager = RepiBandBleManager(application)
    val bluetoothAudioController = BluetoothAudioProfileController(application)
    val voiceAlertManager = VoiceAlertManager(application)
    private val routingRepo = RoutingRepository()
    private val roadHazardRepo = RoadHazardRepository()
    val navigationEngine = NavigationEngine(application, bleManager, routingRepo, roadHazardRepo, voiceAlertManager)
    val esp32Streamer = Esp32LiveMapStreamer()
    val esp32BleProvisioner = Esp32BleProvisioner(application)

    val preferences: StateFlow<RepiUserPreferences> = prefsRepo.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, RepiUserPreferences())

    val customHazards: StateFlow<List<CustomHazardPin>> = customHazardRepo.pinsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val bleState: StateFlow<BleConnectionState> = bleManager.connectionState
    val discoveredDevices: StateFlow<List<BleDeviceUiModel>> = bleManager.discoveredDevices
    val transmissionLogs: StateFlow<List<BleTransmissionLog>> = bleManager.transmissionLogs
    val vibrationPulseEvent: StateFlow<Pair<Long, RepiBandProtocol.VibrationPattern>?> =
        bleManager.vibrationPulseEvent
    val watchMirrorEnabled: StateFlow<Boolean> = bleManager.watchMirrorEnabled
    val watchAudioStatus: StateFlow<WatchAudioStatus> = voiceAlertManager.audioStatus
    val audioProfileState: StateFlow<AudioProfileControlState> = bluetoothAudioController.state
    val vietmapRelayState: StateFlow<VietmapRelayState> = VietmapBridge.relayState
    val esp32StreamState: StateFlow<Esp32StreamState> = esp32Streamer.state
    val esp32BleState: StateFlow<Esp32BleConnectionState> = esp32BleProvisioner.connectionState
    val discoveredEsp32Devices: StateFlow<List<Esp32BleDevice>> = esp32BleProvisioner.discoveredDevices
    val esp32BleWifiStatus: StateFlow<Esp32BleWifiStatus> = esp32BleProvisioner.wifiStatus
    val esp32BleNote: StateFlow<String> = esp32BleProvisioner.statusNote
    val navState: StateFlow<NavigationUiState> = navigationEngine.uiState

    private val _shouldCloseApp = MutableStateFlow(false)
    val shouldCloseApp: StateFlow<Boolean> = _shouldCloseApp.asStateFlow()

    private var appStoppedByUser = false

    private val _destinationQuery = MutableStateFlow("")
    val destinationQuery: StateFlow<String> = _destinationQuery.asStateFlow()

    private val _originQuery = MutableStateFlow("")
    val originQuery: StateFlow<String> = _originQuery.asStateFlow()

    private val _selectedOrigin = MutableStateFlow<PlaceSearchResult?>(null)
    val selectedOrigin: StateFlow<PlaceSearchResult?> = _selectedOrigin.asStateFlow()

    private val _selectedDestination = MutableStateFlow<PlaceSearchResult?>(null)
    val selectedDestination: StateFlow<PlaceSearchResult?> = _selectedDestination.asStateFlow()

    private val _destinationResults = MutableStateFlow<List<PlaceSearchResult>>(emptyList())
    val destinationResults: StateFlow<List<PlaceSearchResult>> = _destinationResults.asStateFlow()

    private val _originResults = MutableStateFlow<List<PlaceSearchResult>>(emptyList())
    val originResults: StateFlow<List<PlaceSearchResult>> = _originResults.asStateFlow()

    private val _isSearchingPlaces = MutableStateFlow(false)
    val isSearchingPlaces: StateFlow<Boolean> = _isSearchingPlaces.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _wearablesOnlyFilter = MutableStateFlow(false)
    val wearablesOnlyFilter: StateFlow<Boolean> = _wearablesOnlyFilter.asStateFlow()

    private var destSearchJob: Job? = null
    private var originSearchJob: Job? = null
    private var autoReconnectAttempted = false

    init {
        viewModelScope.launch {
            preferences.collectLatest { prefs ->
                navigationEngine.updatePreferences(
                    metric = prefs.useMetricUnits,
                    preTurnMeters = prefs.preTurnAlertMeters,
                    vibIntensity = prefs.vibrationIntensity,
                    speedZoneReminderSec = prefs.speedZoneReminderSeconds,
                    overSpeedRepeatSec = prefs.overSpeedRepeatSeconds
                )
                voiceAlertManager.updateSettings(
                    voiceEnabled = prefs.voiceAlertsEnabled,
                    audioRouteMode = prefs.watchAudioRouteMode
                )
                VietmapBridge.relayEnabled = prefs.vietmapRelayEnabled
                VietmapBridge.voiceRelayEnabled = prefs.vietmapRelayVoiceEnabled
            }
        }

        // Automatically fill ESP32 IP & Port once ESP32 joins phone Wi-Fi hotspot via BLE
        viewModelScope.launch {
            esp32BleWifiStatus.collectLatest { st ->
                val ip = st.ipAddress
                if (st.phase == Esp32WifiProvisionPhase.CONNECTED && !ip.isNullOrBlank()) {
                    prefsRepo.setEsp32Host(ip)
                    prefsRepo.setEsp32Port(st.port)
                }
            }
        }

        // Keep Foreground Service notification + WakeLock/WifiLock active while navigating or streaming ESP32 Live Map
        viewModelScope.launch {
            combine(
                navState,
                esp32StreamState
            ) { state, stream ->
                Triple(
                    state,
                    stream.isStreaming,
                    stream.framesSent
                )
            }
                .distinctUntilChanged { old, new ->
                    old.first.isNavigating == new.first.isNavigating &&
                        old.first.currentInstruction == new.first.currentInstruction &&
                        old.first.distanceToNextTurnMeters == new.first.distanceToNextTurnMeters &&
                        old.second == new.second
                }
                .collectLatest { (state, isStreaming, _) ->
                    if (appStoppedByUser) return@collectLatest
                    val keepAlive = state.isNavigating || isStreaming
                    when {
                        state.isNavigating -> {
                            val distText = DistanceFormatter.format(
                                state.distanceToNextTurnMeters,
                                preferences.value.useMetricUnits
                            )
                            RepiNavigationService.startOrUpdate(
                                context = getApplication(),
                                instruction = state.currentInstruction,
                                distance = distText,
                                keepAlive = keepAlive,
                                streamingActive = isStreaming
                            )
                        }
                        isStreaming -> {
                            RepiNavigationService.startOrUpdate(
                                context = getApplication(),
                                instruction = "Live Map ESP32 đang phát",
                                distance = "",
                                keepAlive = true,
                                streamingActive = true
                            )
                        }
                        else -> {
                            RepiNavigationService.startOrUpdate(
                                context = getApplication(),
                                instruction = "RepiNav đang chạy",
                                distance = "",
                                keepAlive = false,
                                streamingActive = false
                            )
                        }
                    }
                }
        }

        // Keep custom user-pinned cameras & speed signs synced to NavigationEngine
        viewModelScope.launch {
            customHazards.collectLatest { pins ->
                navigationEngine.updateCustomHazards(pins)
            }
        }

        VietmapBridge.attachHandler { parsed ->
            handleRelayedVietmapAlert(parsed)
        }

        RepiAppLifecycleBridge.onStopAppRequested = {
            stopAppAndAudio()
        }

        if (navigationEngine.hasLocationPermission()) {
            navigationEngine.startLocationTracking()
        }
    }

    private fun handleRelayedVietmapAlert(parsed: ParsedVietmapAlert) {
        val prefs = preferences.value
        val distText = if (parsed.distanceMeters > 0) {
            DistanceFormatter.format(parsed.distanceMeters, prefs.useMetricUnits)
        } else {
            ""
        }
        when {
            parsed.isCameraWarning -> {
                navigationEngine.applyExternalRelayHint(
                    speedLimitKmh = parsed.speedLimitKmh,
                    cameraDistanceMeters = parsed.distanceMeters.takeIf { it > 0 }
                )
                if (prefs.vietmapRelayVoiceEnabled) {
                    voiceAlertManager.speakCameraWarning(
                        distanceMeters = parsed.distanceMeters.coerceAtLeast(50),
                        cameraSpeedLimitKmh = parsed.speedLimitKmh
                    )
                }
            }
            parsed.isSpeedWarning -> {
                val limit = parsed.speedLimitKmh ?: navState.value.roadSpeedLimitKmh ?: 50
                val cur = parsed.currentSpeedKmh ?: navState.value.currentSpeedKmh
                navigationEngine.applyExternalRelayHint(
                    speedLimitKmh = limit,
                    currentSpeedKmh = cur,
                    streetName = parsed.body.ifBlank { null }
                )
                if (cur > limit) {
                    if (prefs.vietmapRelayVoiceEnabled) {
                        voiceAlertManager.speakSpeedWarning(cur, limit)
                    }
                } else if (prefs.vietmapRelayVoiceEnabled) {
                    voiceAlertManager.speakSpeedLimitZone(limit, parsed.body)
                }
            }
            else -> {
                navigationEngine.applyExternalRelayHint(
                    maneuver = parsed.maneuver,
                    instructionText = parsed.title,
                    streetName = parsed.body,
                    distanceMeters = parsed.distanceMeters.takeIf { it > 0 }
                )
                if (prefs.vietmapRelayVoiceEnabled) {
                    voiceAlertManager.speakTurnInstruction(parsed.title, distText)
                }
            }
        }
    }

    fun onLocationPermissionGranted() {
        navigationEngine.startLocationTracking()
    }

    fun updateDestinationQuery(query: String) {
        _destinationQuery.value = query
        _selectedDestination.value = null
        _searchError.value = null
        destSearchJob?.cancel()
        if (query.trim().length < 2) {
            _destinationResults.value = emptyList()
            return
        }
        destSearchJob = viewModelScope.launch {
            delay(400L)
            _isSearchingPlaces.value = true
            routingRepo.searchDestination(query)
                .onSuccess { results ->
                    _destinationResults.value = results
                    if (results.isEmpty()) _searchError.value = "No matching places found."
                }
                .onFailure {
                    _searchError.value = "Place search unavailable. Check network connection."
                }
            _isSearchingPlaces.value = false
        }
    }

    fun selectDestination(place: PlaceSearchResult) {
        _selectedDestination.value = place
        _destinationQuery.value = place.shortName
        _destinationResults.value = emptyList()
        _searchError.value = null
    }

    fun updateOriginQuery(query: String) {
        _originQuery.value = query
        _selectedOrigin.value = null
        originSearchJob?.cancel()
        if (query.trim().length < 2) {
            _originResults.value = emptyList()
            return
        }
        originSearchJob = viewModelScope.launch {
            delay(400L)
            routingRepo.searchDestination(query)
                .onSuccess { _originResults.value = it }
        }
    }

    fun selectOrigin(place: PlaceSearchResult) {
        _selectedOrigin.value = place
        _originQuery.value = place.shortName
        _originResults.value = emptyList()
    }

    fun clearCustomOrigin() {
        _selectedOrigin.value = null
        _originQuery.value = ""
        _originResults.value = emptyList()
    }

    fun setOriginFromMap(place: PlaceSearchResult) {
        selectOrigin(place)
        if (_selectedDestination.value != null) {
            calculateRoute(fallbackToSearchFirst = false)
        }
    }

    fun setDestinationFromMap(place: PlaceSearchResult) {
        selectDestination(place)
        if (_selectedOrigin.value != null || navState.value.currentLocation != null) {
            calculateRoute(fallbackToSearchFirst = false)
        }
    }

    fun swapOriginAndDestination() {
        val currentDest = _selectedDestination.value
        val currentOrigin = _selectedOrigin.value ?: navState.value.currentLocation?.let { loc ->
            PlaceSearchResult("Current GPS", "Current GPS", loc)
        }
        if (currentDest == null && currentOrigin == null) return

        _selectedOrigin.value = currentDest
        _originQuery.value = currentDest?.shortName ?: ""
        _selectedDestination.value = currentOrigin
        _destinationQuery.value = currentOrigin?.shortName ?: ""
        _originResults.value = emptyList()
        _destinationResults.value = emptyList()

        if (_selectedDestination.value != null && (_selectedOrigin.value != null || navState.value.currentLocation != null)) {
            calculateRoute(fallbackToSearchFirst = false)
        }
    }

    suspend fun reverseGeocodePoint(point: LatLngPoint): PlaceSearchResult? {
        return routingRepo.reverseGeocode(point).getOrNull()
    }

    fun calculateRoute(fallbackToSearchFirst: Boolean = true) {
        viewModelScope.launch {
            var dest = _selectedDestination.value
            if (dest == null && fallbackToSearchFirst && _destinationQuery.value.isNotBlank()) {
                _isSearchingPlaces.value = true
                val searchRes = routingRepo.searchDestination(_destinationQuery.value)
                _isSearchingPlaces.value = false
                dest = searchRes.getOrNull()?.firstOrNull()?.also { selectDestination(it) }
            }
            if (dest == null) {
                _searchError.value = "Enter and select a destination first."
                return@launch
            }

            val customOrigin = _selectedOrigin.value
            val gpsLoc = navState.value.currentLocation
            val originPoint: LatLngPoint
            val originLabel: String

            when {
                customOrigin != null -> {
                    originPoint = customOrigin.location
                    originLabel = customOrigin.shortName
                }
                gpsLoc != null -> {
                    originPoint = gpsLoc
                    originLabel = "Current GPS"
                }
                else -> {
                    _searchError.value = "Waiting for GPS fix — or enter a starting address above."
                    return@launch
                }
            }

            navigationEngine.planRoute(
                origin = originPoint,
                originName = originLabel,
                destination = dest.location,
                destinationName = dest.shortName,
                profile = preferences.value.travelProfile
            )
        }
    }

    fun startNavigation(simulate: Boolean) {
        navigationEngine.startNavigation(simulateRoute = simulate)
    }

    fun stopNavigation() {
        navigationEngine.stopNavigation()
    }

    fun resendCurrentInstruction() {
        navigationEngine.resendCurrentInstructionToBand()
    }

    fun sendStepPreviewToBand(step: RouteStep) {
        val dist = step.distanceMeters.roundToInt().coerceAtLeast(10)
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = step.maneuver,
            distanceMeters = dist,
            alertStage = RepiBandProtocol.AlertStage.PREPARE_150M,
            etaMinutes = navState.value.etaMinutes.coerceAtLeast(1),
            speedKmh = navState.value.currentSpeedKmh,
            instructionText = step.instruction,
            streetName = step.streetName
        )
        bleManager.sendTurnAlert(
            packet = packet,
            formattedDistance = DistanceFormatter.format(dist, preferences.value.useMetricUnits),
            vibrationIntensity = preferences.value.vibrationIntensity
        )
    }

    fun sendManualManeuverTest(
        maneuver: RepiBandProtocol.ManeuverType,
        distanceMeters: Int,
        streetName: String
    ) {
        val stage = when {
            maneuver == RepiBandProtocol.ManeuverType.ARRIVE -> RepiBandProtocol.AlertStage.ARRIVED
            distanceMeters <= 40 -> RepiBandProtocol.AlertStage.IMMEDIATE_40M
            distanceMeters <= 200 -> RepiBandProtocol.AlertStage.PREPARE_150M
            else -> RepiBandProtocol.AlertStage.ADVANCE_500M
        }
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = maneuver,
            distanceMeters = distanceMeters,
            alertStage = stage,
            etaMinutes = 6,
            speedKmh = 38,
            instructionText = "${maneuver.shortLabel} vào $streetName",
            streetName = streetName
        )
        bleManager.sendTurnAlert(
            packet = packet,
            formattedDistance = DistanceFormatter.format(distanceMeters, preferences.value.useMetricUnits),
            vibrationIntensity = preferences.value.vibrationIntensity
        )
    }

    fun sendVibrationSignal(pattern: RepiBandProtocol.VibrationPattern) {
        bleManager.sendVibrationSignal(
            pattern = pattern,
            intensity = preferences.value.vibrationIntensity.coerceAtLeast(1)
        )
    }

    fun startBleScan() {
        bleManager.startScan()
    }

    fun stopBleScan() {
        bleManager.stopScan()
    }

    fun connectToBand(device: BleDeviceUiModel) {
        bleManager.connectToDevice(device.address, device.name)
        viewModelScope.launch {
            prefsRepo.savePairedDevice(device.address, device.name)
        }
    }

    fun disconnectBand() {
        bleManager.disconnect()
    }

    fun forgetSavedBand() {
        bleManager.disconnect()
        viewModelScope.launch { prefsRepo.clearPairedDevice() }
    }

    fun selectGattTarget(info: com.example.ble.BleGattCharacteristicInfo) {
        bleManager.selectWritableCharacteristic(info)
    }

    fun onNotificationPermissionGranted() {
        bleManager.refreshConnectedChannels()
    }

    fun setWatchMirrorEnabled(enabled: Boolean) {
        bleManager.setWatchMirrorEnabled(enabled)
    }

    fun sendWatchMirrorTestAlert(): Boolean {
        return bleManager.sendWatchMirrorTestAlert()
    }

    fun refreshNearbyHazards() {
        val target = navState.value.currentLocation
            ?: navState.value.activeRoute?.steps?.firstOrNull()?.maneuverLocation
            ?: return
        navigationEngine.refreshRoadHazards(target, force = true)
        navState.value.activeRoute?.let { route ->
            navigationEngine.refreshRouteHazards(route.geometry)
        }
    }

    fun sendTestSpeedAlert() {
        val limit = navState.value.roadSpeedLimitKmh ?: 50
        val road = navState.value.speedLimitRoadName ?: navState.value.currentStreet.ifBlank { "Võ Văn Kiệt" }
        val overSpeed = limit + 15
        bleManager.sendSpeedLimitAlert(
            currentSpeedKmh = overSpeed,
            speedLimitKmh = limit,
            roadName = road
        )
        voiceAlertManager.speakSpeedWarning(overSpeed, limit)
    }

    fun sendTestCameraAlert() {
        val cam = navState.value.nearestCamera
        val dist = navState.value.nearestCameraDistanceMeters ?: 250
        val camLimit = cam?.maxSpeedKmh ?: navState.value.roadSpeedLimitKmh ?: 50
        bleManager.sendTrafficCameraAlert(
            cameraLabel = cam?.typeLabel ?: "Camera phạt nguội",
            formattedDistance = DistanceFormatter.format(dist, preferences.value.useMetricUnits),
            cameraSpeedLimitKmh = camLimit
        )
        voiceAlertManager.speakCameraWarning(dist, camLimit)
    }

    fun testWatchSpeaker() {
        voiceAlertManager.speakWatchSpeakerTest()
    }

    fun setVoiceAlertsEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setVoiceAlertsEnabled(enabled) }
    }

    fun setWatchAudioRouteMode(mode: String) {
        viewModelScope.launch { prefsRepo.setWatchAudioRouteMode(mode) }
    }

    fun addCustomHazard(
        type: CustomHazardType,
        location: LatLngPoint,
        maxSpeedKmh: Int?,
        note: String,
        rangeStartSpeedKmh: Int? = null,
        direction: com.example.data.TravelDirection = com.example.data.TravelDirection.BOTH,
        headingDeg: Float? = null,
        extraSigns: List<CustomHazardType> = emptyList()
    ) {
        viewModelScope.launch {
            customHazardRepo.addPin(
                type = type,
                location = location,
                maxSpeedKmh = maxSpeedKmh,
                note = note,
                rangeStartSpeedKmh = rangeStartSpeedKmh,
                direction = direction,
                headingDeg = headingDeg,
                extraSigns = extraSigns
            )
        }
    }

    fun deleteCustomHazard(id: Long) {
        viewModelScope.launch {
            customHazardRepo.deletePin(id)
        }
    }

    fun clearAllCustomHazards() {
        viewModelScope.launch {
            customHazardRepo.clearAllPins()
        }
    }

    fun setWearablesOnlyFilter(enabled: Boolean) {
        _wearablesOnlyFilter.value = enabled
    }

    fun setTravelProfile(profile: String) {
        viewModelScope.launch {
            prefsRepo.setTravelProfile(profile)
        }
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoReconnect(enabled) }
    }

    fun setVibrationIntensity(level: Int) {
        viewModelScope.launch { prefsRepo.setVibrationIntensity(level) }
    }

    fun setPreTurnAlertMeters(meters: Int) {
        viewModelScope.launch { prefsRepo.setPreTurnAlertMeters(meters) }
    }

    fun setUseMetricUnits(metric: Boolean) {
        viewModelScope.launch { prefsRepo.setUseMetricUnits(metric) }
    }

    fun setDarkCockpitTheme(dark: Boolean) {
        viewModelScope.launch { prefsRepo.setDarkCockpitTheme(dark) }
    }

    fun setMapTileStyle(style: String) {
        viewModelScope.launch { prefsRepo.setMapTileStyle(style) }
    }

    fun setSpeedZoneReminderSeconds(seconds: Int) {
        viewModelScope.launch { prefsRepo.setSpeedZoneReminderSeconds(seconds) }
    }

    fun setOverSpeedRepeatSeconds(seconds: Int) {
        viewModelScope.launch { prefsRepo.setOverSpeedRepeatSeconds(seconds) }
    }

    fun setVietmapRelayEnabled(enabled: Boolean) {
        VietmapBridge.relayEnabled = enabled
        viewModelScope.launch { prefsRepo.setVietmapRelayEnabled(enabled) }
    }

    fun setVietmapRelayVoiceEnabled(enabled: Boolean) {
        VietmapBridge.voiceRelayEnabled = enabled
        viewModelScope.launch { prefsRepo.setVietmapRelayVoiceEnabled(enabled) }
    }

    fun sendTestVietmapRelay(): Boolean {
        return VietmapBridge.dispatchRelay(
            context = getApplication(),
            sourcePackage = "vn.vietmap.vietmaplive",
            rawTitle = "Phía trước 250m có camera phạt nguội",
            rawBody = "Tốc độ tối đa 60 km/h · Đường Võ Văn Kiệt",
            isTest = true
        )
    }

    fun buildGoogleMapsIntent(): Intent? {
        val dest = _selectedDestination.value ?: return null
        val uri = Uri.parse("google.navigation:q=${dest.location.lat},${dest.location.lng}")
        return Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }
    }

    fun buildVietmapLiveIntents(): List<Intent> {
        val dest = _selectedDestination.value ?: return emptyList()
        val label = Uri.encode(dest.shortName.ifBlank { "Điểm đến" })
        val geoUri = Uri.parse(
            "geo:${dest.location.lat},${dest.location.lng}?q=${dest.location.lat},${dest.location.lng}($label)"
        )
        return listOf(
            Intent(Intent.ACTION_VIEW, geoUri).apply { setPackage("vn.vietmap.vietmaplive") },
            Intent(Intent.ACTION_VIEW, geoUri).apply { setPackage("vn.vietmap.live") },
            Intent(Intent.ACTION_VIEW, geoUri)
        )
    }

    fun buildWynAppIntent(): Intent? {
        return getApplication<Application>().packageManager
            .getLaunchIntentForPackage("com.wynauto.wyn")
    }

    fun requestEnableWatchAudioProfiles() {
        val prefs = preferences.value
        bluetoothAudioController.requestAudioProfiles(
            enabled = true,
            savedAddress = prefs.savedDeviceAddress,
            savedName = prefs.savedDeviceName
        )
    }

    fun openBluetoothSettings(): Intent {
        return bluetoothAudioController.buildBluetoothSettingsIntent()
    }

    fun setEsp32Host(host: String) {
        viewModelScope.launch { prefsRepo.setEsp32Host(host) }
    }

    fun setEsp32Port(port: Int) {
        viewModelScope.launch { prefsRepo.setEsp32Port(port) }
    }

    fun setEsp32Landscape(landscape: Boolean) {
        viewModelScope.launch { prefsRepo.setEsp32Landscape(landscape) }
    }

    fun setEsp32Fps(fps: Int) {
        viewModelScope.launch { prefsRepo.setEsp32Fps(fps) }
    }

    fun setEsp32JpegQuality(quality: Int) {
        viewModelScope.launch { prefsRepo.setEsp32JpegQuality(quality) }
    }

    fun setEsp32MapZoom(zoom: Int) {
        viewModelScope.launch { prefsRepo.setEsp32MapZoom(zoom) }
    }

    fun setEsp32DisplayMode(mode: Esp32DisplayMode) {
        viewModelScope.launch { prefsRepo.setEsp32DisplayMode(mode.id) }
    }

    private fun currentEsp32Config(): Esp32StreamConfig {
        val prefs = preferences.value
        return Esp32StreamConfig(
            host = prefs.esp32Host,
            port = prefs.esp32Port,
            landscape = prefs.esp32Landscape,
            fps = prefs.esp32Fps,
            jpegQuality = prefs.esp32JpegQuality,
            zoom = prefs.esp32MapZoom,
            displayMode = Esp32DisplayMode.fromId(prefs.esp32DisplayMode)
        )
    }

    fun testEsp32Connection(hostOverride: String? = null, portOverride: Int? = null) {
        val base = currentEsp32Config()
        val cfg = base.copy(
            host = hostOverride ?: base.host,
            port = portOverride ?: base.port
        )
        viewModelScope.launch {
            if (hostOverride != null) prefsRepo.setEsp32Host(hostOverride)
            if (portOverride != null) prefsRepo.setEsp32Port(portOverride)
            esp32Streamer.testConnection(cfg)
        }
    }

    private val esp32VehicleBitmap: Bitmap? by lazy {
        runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeResource(
                getApplication<Application>().resources,
                R.drawable.img_honda_ab_rear_1797945323350,
                opts
            )
        }.getOrNull()
    }

    fun startEsp32Streaming(hostOverride: String? = null, portOverride: Int? = null) {
        viewModelScope.launch {
            if (hostOverride != null) prefsRepo.setEsp32Host(hostOverride)
            if (portOverride != null) prefsRepo.setEsp32Port(portOverride)
            val nav = navState.value
            val distText = if (nav.isNavigating) {
                DistanceFormatter.format(nav.distanceToNextTurnMeters, preferences.value.useMetricUnits)
            } else {
                ""
            }
            RepiNavigationService.startOrUpdate(
                context = getApplication(),
                instruction = if (nav.isNavigating) nav.currentInstruction else "Live Map ESP32 đang phát",
                distance = distText,
                keepAlive = true,
                streamingActive = true
            )
            esp32Streamer.startStreaming(
                configProvider = { currentEsp32Config() },
                navStateProvider = { navState.value },
                mapStyleProvider = { MapTileStyle.fromId(preferences.value.mapTileStyle) },
                useMetricProvider = { preferences.value.useMetricUnits },
                vehicleBitmapProvider = { esp32VehicleBitmap }
            )
        }
    }

    fun startEsp32BleScan() {
        esp32BleProvisioner.startScan()
    }

    fun stopEsp32BleScan() {
        esp32BleProvisioner.stopScan()
    }

    fun connectEsp32Ble(device: Esp32BleDevice) {
        esp32BleProvisioner.connect(device)
    }

    fun disconnectEsp32Ble() {
        esp32BleProvisioner.disconnect()
    }

    fun sendWifiConfigToEsp32(ssid: String, password: String) {
        viewModelScope.launch {
            prefsRepo.setEsp32WifiSsid(ssid)
        }
        esp32BleProvisioner.sendWifiConfig(ssid, password)
    }

    fun sendEsp32BleControl(command: String) {
        esp32BleProvisioner.sendControlCommand(command)
    }

    fun stopEsp32Streaming() {
        esp32Streamer.stopStreaming()
    }

    fun stopAppAndAudio() {
        appStoppedByUser = true
        val prefs = preferences.value
        esp32Streamer.stopStreaming()
        esp32BleProvisioner.release()
        navigationEngine.stopNavigation()
        navigationEngine.stopLocationTracking()
        voiceAlertManager.stopAndReleaseSco()
        bleManager.stopScan()
        bleManager.disconnect()
        bluetoothAudioController.requestAudioProfiles(
            enabled = false,
            savedAddress = prefs.savedDeviceAddress,
            savedName = prefs.savedDeviceName
        )
        RepiNavigationService.stop(getApplication())
        _shouldCloseApp.value = true
    }

    override fun onCleared() {
        super.onCleared()
        RepiAppLifecycleBridge.onStopAppRequested = null
        VietmapBridge.attachHandler(null)
        esp32Streamer.shutdown()
        esp32BleProvisioner.release()
        navigationEngine.stopLocationTracking()
        bleManager.stopScan()
        voiceAlertManager.release()
    }
}
