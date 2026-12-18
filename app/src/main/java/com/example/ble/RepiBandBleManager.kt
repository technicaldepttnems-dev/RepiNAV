package com.example.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.service.RepiNavigationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Real Android Bluetooth Low Energy (BLE) connection & GATT transmission manager
 * for Repi Band and compatible wearable devices.
 */
class RepiBandBleManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _connectionState = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected)
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<BleDeviceUiModel>>(emptyList())
    val discoveredDevices: StateFlow<List<BleDeviceUiModel>> = _discoveredDevices.asStateFlow()

    private val _transmissionLogs = MutableStateFlow<List<BleTransmissionLog>>(emptyList())
    val transmissionLogs: StateFlow<List<BleTransmissionLog>> = _transmissionLogs.asStateFlow()

    private val _vibrationPulseEvent = MutableStateFlow<Pair<Long, RepiBandProtocol.VibrationPattern>?>(null)
    val vibrationPulseEvent: StateFlow<Pair<Long, RepiBandProtocol.VibrationPattern>?> = _vibrationPulseEvent.asStateFlow()

    private val _watchMirrorEnabled = MutableStateFlow(true)
    val watchMirrorEnabled: StateFlow<Boolean> = _watchMirrorEnabled.asStateFlow()

    private val logIdGen = AtomicLong(1L)
    private var scanTimeoutJob: Job? = null
    private var isScanningInternal = false
    private var activeGatt: BluetoothGatt? = null
    private var activeDeviceName: String = "Repi Band"
    private var activeDeviceAddress: String = ""
    private var negotiatedMtu: Int = 23
    private var batteryLevel: Int? = null
    private var lastRssi: Int? = null

    // Discovered GATT characteristics
    private var repiNavChar: BluetoothGattCharacteristic? = null
    private var repiHapticChar: BluetoothGattCharacteristic? = null
    private var newAlertChar: BluetoothGattCharacteristic? = null
    private var immediateAlertChar: BluetoothGattCharacteristic? = null
    private var nordicUartRxChar: BluetoothGattCharacteristic? = null
    private var customWritableChar: BluetoothGattCharacteristic? = null
    private var customWritableInfo: BleGattCharacteristicInfo? = null
    private var discoveredCharsInfo: List<BleGattCharacteristicInfo> = emptyList()
    private var batteryChar: BluetoothGattCharacteristic? = null

    private data class GattWriteRequest(
        val characteristic: BluetoothGattCharacteristic,
        val payload: ByteArray,
        val channelName: String,
        val summary: String
    )

    private val writeQueue = Channel<GattWriteRequest>(capacity = Channel.UNLIMITED)
    private var writeCompletionSignal: CompletableSignal? = null

    private class CompletableSignal {
        @Volatile
        var completed = false
        @Volatile
        var gattStatus: Int = -1

        fun complete(status: Int) {
            gattStatus = status
            completed = true
        }

        suspend fun await(timeoutMs: Long = 1500L): Int {
            val start = System.currentTimeMillis()
            while (!completed && (System.currentTimeMillis() - start) < timeoutMs) {
                delay(25L)
            }
            return if (completed) gattStatus else -1
        }
    }

    init {
        // Sequential GATT write dispatcher prevents GATT_BUSY (status 132) collisions
        scope.launch(Dispatchers.IO) {
            for (request in writeQueue) {
                val gatt = activeGatt ?: continue
                if (!hasConnectPermission()) continue
                val signal = CompletableSignal()
                writeCompletionSignal = signal
                val dispatched = writeCharacteristicCompat(gatt, request.characteristic, request.payload)
                if (dispatched) {
                    val status = signal.await()
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        appendLog(
                            channelName = request.channelName,
                            uuid = request.characteristic.uuid.toString(),
                            payload = request.payload,
                            summary = request.summary,
                            status = DeliveryStatus.SENT
                        )
                    } else {
                        val reason = if (status == -1) "write timeout" else "GATT status $status"
                        appendLog(
                            channelName = request.channelName,
                            uuid = request.characteristic.uuid.toString(),
                            payload = request.payload,
                            summary = "${request.summary} ($reason)",
                            status = DeliveryStatus.FAILED
                        )
                    }
                } else {
                    appendLog(
                        channelName = request.channelName,
                        uuid = request.characteristic.uuid.toString(),
                        payload = request.payload,
                        summary = "${request.summary} (write rejected by Android BLE stack)",
                        status = DeliveryStatus.FAILED
                    )
                }
                writeCompletionSignal = null
            }
        }
    }

    fun isBluetoothAvailable(): Boolean = bluetoothAdapter != null

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan(timeoutMs: Long = 15_000L) {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _connectionState.value = BleConnectionState.Error("Bluetooth LE hardware is not available on this device.")
            return
        }
        if (!adapter.isEnabled) {
            _connectionState.value = BleConnectionState.Error("Please enable Bluetooth to scan for your Repi Band.")
            return
        }
        if (!hasScanPermission() || !hasConnectPermission()) {
            _connectionState.value = BleConnectionState.Error("Bluetooth scan & connect permissions are required.")
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            _connectionState.value = BleConnectionState.Error("BLE scanner unavailable.")
            return
        }

        stopScan()
        _discoveredDevices.value = emptyList()
        _connectionState.value = BleConnectionState.Scanning
        isScanningInternal = true

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(null, settings, scanCallback)

        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(timeoutMs)
            stopScan()
            if (_connectionState.value is BleConnectionState.Scanning) {
                _connectionState.value = BleConnectionState.Disconnected
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        if (!isScanningInternal) return
        isScanningInternal = false
        if (hasScanPermission()) {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        }
        if (_connectionState.value is BleConnectionState.Scanning) {
            _connectionState.value = BleConnectionState.Disconnected
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(address: String, displayName: String? = null) {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = BleConnectionState.Error("Enable Bluetooth before connecting.")
            return
        }
        if (!hasConnectPermission()) {
            _connectionState.value = BleConnectionState.Error("Bluetooth Connect permission is required.")
            return
        }

        stopScan()
        disconnectInternal(emitDisconnected = false)

        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            _connectionState.value = BleConnectionState.Error("Invalid BLE address: $address")
            return
        }

        val resolvedName = displayName ?: device.name ?: "Repi Band"
        activeDeviceName = resolvedName
        activeDeviceAddress = address
        _connectionState.value = BleConnectionState.Connecting(resolvedName, address)

        activeGatt = device.connectGatt(
            context,
            false,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE
        )
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        disconnectInternal(emitDisconnected = true)
    }

    @SuppressLint("MissingPermission")
    private fun disconnectInternal(emitDisconnected: Boolean) {
        repiNavChar = null
        repiHapticChar = null
        newAlertChar = null
        immediateAlertChar = null
        nordicUartRxChar = null
        customWritableChar = null
        customWritableInfo = null
        discoveredCharsInfo = emptyList()
        batteryChar = null
        batteryLevel = null
        lastRssi = null
        negotiatedMtu = 23

        activeGatt?.let { gatt ->
            if (hasConnectPermission()) {
                gatt.disconnect()
                gatt.close()
            }
        }
        activeGatt = null
        if (emitDisconnected) {
            _connectionState.value = BleConnectionState.Disconnected
        }
    }

    /**
     * Allows the user to bind any discovered writable GATT characteristic as the active command target.
     */
    fun selectWritableCharacteristic(info: BleGattCharacteristicInfo) {
        val gatt = activeGatt ?: return
        if (!info.isWritable) return
        val serviceUuid = runCatching { UUID.fromString(info.serviceUuid) }.getOrNull() ?: return
        val charUuid = runCatching { UUID.fromString(info.characteristicUuid) }.getOrNull() ?: return
        val found = gatt.getService(serviceUuid)?.getCharacteristic(charUuid) ?: return
        if (!isCharacteristicWritable(found)) return

        customWritableChar = found
        customWritableInfo = info
        publishConnectedState()
    }

    fun setWatchMirrorEnabled(enabled: Boolean) {
        _watchMirrorEnabled.value = enabled
        refreshConnectedChannels()
    }

    fun sendWatchMirrorTestAlert(): Boolean {
        val posted = RepiNavigationService.postTurnAlertNotification(
            context = context,
            title = "→ 40m • Rẽ phải",
            body = "Đường Nguyễn Huệ • Cảnh báo RepiNav"
        )
        appendLog(
            channelName = "Watch Mirror (H Band)",
            uuid = "NOTIFY",
            payload = "TEST_MIRROR".toByteArray(Charsets.UTF_8),
            summary = if (posted) {
                "Đã gửi thử cảnh báo biểu tượng (→ 40m • Rẽ phải)"
            } else {
                "Chưa có quyền Thông báo — hãy bấm Cho phép thông báo trước"
            },
            status = if (posted) DeliveryStatus.SENT else DeliveryStatus.FAILED
        )
        return posted
    }

    fun sendSpeedLimitAlert(
        currentSpeedKmh: Int,
        speedLimitKmh: Int,
        roadName: String
    ) {
        val title = "⚠ ${currentSpeedKmh}/${speedLimitKmh} km/h • QUÁ TỐC ĐỘ"
        val body = "Giới hạn ${speedLimitKmh} km/h trên ${roadName.ifBlank { "đoạn đường này" }}"
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = RepiBandProtocol.ManeuverType.OFF_ROUTE,
            distanceMeters = 0,
            alertStage = RepiBandProtocol.AlertStage.IMMEDIATE_40M,
            etaMinutes = 0,
            speedKmh = currentSpeedKmh,
            instructionText = title,
            streetName = body
        )
        val newAlertFrame = RepiBandProtocol.encodeNewAlertPayload(packet, "${speedLimitKmh}km/h")

        if (_connectionState.value is BleConnectionState.Connected && activeGatt != null) {
            newAlertChar?.let { char ->
                writeQueue.trySend(
                    GattWriteRequest(
                        characteristic = char,
                        payload = newAlertFrame,
                        channelName = "SIG Speed Alert (0x2A46)",
                        summary = title
                    )
                )
            }
        }
        sendVibrationSignal(
            pattern = RepiBandProtocol.VibrationPattern.LONG_BUZZ,
            intensity = 2,
            allowMirrorNotification = false
        )
        if (_watchMirrorEnabled.value) {
            val posted = RepiNavigationService.postTurnAlertNotification(
                context = context,
                title = title,
                body = body
            )
            appendLog(
                channelName = "Speed Alert Mirror",
                uuid = "SPEED",
                payload = newAlertFrame,
                summary = if (posted) "$title • $body" else "Đã kích hoạt cảnh báo tốc độ (cấp quyền Thông báo để đẩy qua đồng hồ)",
                status = if (posted) DeliveryStatus.SENT else DeliveryStatus.PREVIEW_ONLY
            )
        }
    }

    fun sendTrafficCameraAlert(
        cameraLabel: String,
        formattedDistance: String,
        cameraSpeedLimitKmh: Int?
    ) {
        val limitSuffix = cameraSpeedLimitKmh?.let { " • Tối đa ${it} km/h" } ?: ""
        val title = "◉ CAM $formattedDistance$limitSuffix"
        val body = "Phía trước có $cameraLabel — chú ý tốc độ"
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = RepiBandProtocol.ManeuverType.OFF_ROUTE,
            distanceMeters = 0,
            alertStage = RepiBandProtocol.AlertStage.IMMEDIATE_40M,
            etaMinutes = 0,
            speedKmh = cameraSpeedLimitKmh ?: 0,
            instructionText = title,
            streetName = body
        )
        val newAlertFrame = RepiBandProtocol.encodeNewAlertPayload(packet, formattedDistance)

        if (_connectionState.value is BleConnectionState.Connected && activeGatt != null) {
            newAlertChar?.let { char ->
                writeQueue.trySend(
                    GattWriteRequest(
                        characteristic = char,
                        payload = newAlertFrame,
                        channelName = "SIG Camera Alert (0x2A46)",
                        summary = title
                    )
                )
            }
        }
        sendVibrationSignal(
            pattern = RepiBandProtocol.VibrationPattern.URGENT_ALERT,
            intensity = 2,
            allowMirrorNotification = false
        )
        if (_watchMirrorEnabled.value) {
            val posted = RepiNavigationService.postTurnAlertNotification(
                context = context,
                title = title,
                body = body
            )
            appendLog(
                channelName = "Camera Alert Mirror",
                uuid = "CAMERA",
                payload = newAlertFrame,
                summary = if (posted) "$title • $body" else "Đã kích hoạt cảnh báo camera (cấp quyền Thông báo để đẩy qua đồng hồ)",
                status = if (posted) DeliveryStatus.SENT else DeliveryStatus.PREVIEW_ONLY
            )
        }
    }

    /**
     * Sends a structured turn-by-turn navigation instruction to the paired Repi Band.
     * Supports direct BLE GATT channels AND Watch Notification Mirroring (via H Band)
     * so alerts reach commercial REPI Bands even when direct GATT is disconnected.
     */
    fun sendNavigationInstruction(
        packet: RepiBandProtocol.NavigationPacket,
        formattedDistance: String
    ) {
        val binaryFrame = RepiBandProtocol.encodeNavigationPacket(packet)
        val newAlertFrame = RepiBandProtocol.encodeNewAlertPayload(packet, formattedDistance)
        val uartFrame = RepiBandProtocol.encodeUartNavFrame(packet, formattedDistance)

        val isConnected = _connectionState.value is BleConnectionState.Connected && activeGatt != null
        val street = packet.streetName.ifBlank { packet.instructionText }
        val symbol = packet.maneuver.watchSymbol
        val mirrorTitle = if (formattedDistance.isNotBlank()) {
            "$symbol $formattedDistance • ${packet.maneuver.shortLabel}"
        } else {
            "$symbol ${packet.maneuver.shortLabel}"
        }

        if (!isConnected) {
            if (_watchMirrorEnabled.value) {
                val posted = RepiNavigationService.postTurnAlertNotification(
                    context = context,
                    title = mirrorTitle,
                    body = street
                )
                if (posted) {
                    appendLog(
                        channelName = "Watch Mirror (H Band)",
                        uuid = "NOTIFY",
                        payload = newAlertFrame,
                        summary = "$mirrorTitle • $street",
                        status = DeliveryStatus.SENT
                    )
                    return
                }
            }
            appendLog(
                channelName = "OLED Preview",
                uuid = RepiBandProtocol.REPI_NAV_CHAR_UUID.toString(),
                payload = binaryFrame,
                summary = "${packet.maneuver.shortLabel} ($formattedDistance) • ${packet.streetName}",
                status = DeliveryStatus.PREVIEW_ONLY
            )
            return
        }

        var dispatchedGatt = false

        repiNavChar?.let { char ->
            writeQueue.trySend(
                GattWriteRequest(
                    characteristic = char,
                    payload = binaryFrame,
                    channelName = "RepiNav Binary (0xFF01)",
                    summary = "${packet.maneuver.shortLabel} ($formattedDistance) • ${packet.streetName}"
                )
            )
            dispatchedGatt = true
        }

        newAlertChar?.let { char ->
            writeQueue.trySend(
                GattWriteRequest(
                    characteristic = char,
                    payload = newAlertFrame,
                    channelName = "SIG New Alert (0x2A46)",
                    summary = "$formattedDistance ${packet.maneuver.shortLabel}"
                )
            )
            dispatchedGatt = true
        }

        nordicUartRxChar?.let { char ->
            writeQueue.trySend(
                GattWriteRequest(
                    characteristic = char,
                    payload = uartFrame,
                    channelName = "Nordic UART (NUS)",
                    summary = "UART frame: ${packet.maneuver.shortLabel} $formattedDistance"
                )
            )
            dispatchedGatt = true
        }

        if (!dispatchedGatt) {
            customWritableChar?.let { char ->
                val shortId = customWritableInfo?.shortUuid ?: shortUuid(char.uuid)
                writeQueue.trySend(
                    GattWriteRequest(
                        characteristic = char,
                        payload = uartFrame,
                        channelName = "Vendor GATT ($shortId)",
                        summary = "${packet.maneuver.shortLabel} ($formattedDistance) • ${packet.streetName}"
                    )
                )
                dispatchedGatt = true
            }
        }

        if (_watchMirrorEnabled.value) {
            val posted = RepiNavigationService.postTurnAlertNotification(
                context = context,
                title = mirrorTitle,
                body = street
            )
            if (posted && !dispatchedGatt) {
                appendLog(
                    channelName = "Watch Mirror (H Band)",
                    uuid = "NOTIFY",
                    payload = newAlertFrame,
                    summary = "$mirrorTitle • $street",
                    status = DeliveryStatus.SENT
                )
            } else if (!posted && !dispatchedGatt) {
                appendLog(
                    channelName = "GATT / Notification",
                    uuid = RepiBandProtocol.REPI_NAV_CHAR_UUID.toString(),
                    payload = binaryFrame,
                    summary = "No writable nav GATT char & Notifications disabled — grant Notifications or pick a GATT target",
                    status = DeliveryStatus.FAILED
                )
            }
        } else if (!dispatchedGatt) {
            appendLog(
                channelName = "GATT Fallback",
                uuid = RepiBandProtocol.REPI_NAV_CHAR_UUID.toString(),
                payload = binaryFrame,
                summary = "Band has no writable nav characteristic & Watch Mirror is off",
                status = DeliveryStatus.FAILED
            )
        }
    }

    /**
     * Sends a turn-by-turn alert (navigation packet + synchronized wrist vibration signal).
     */
    fun sendTurnAlert(
        packet: RepiBandProtocol.NavigationPacket,
        formattedDistance: String,
        vibrationIntensity: Int
    ) {
        sendNavigationInstruction(packet, formattedDistance)

        val pattern = when (packet.alertStage) {
            RepiBandProtocol.AlertStage.ARRIVED -> RepiBandProtocol.VibrationPattern.ARRIVAL_FANFARE
            RepiBandProtocol.AlertStage.IMMEDIATE_40M -> RepiBandProtocol.VibrationPattern.URGENT_ALERT
            else -> packet.maneuver.defaultPattern
        }
        if (vibrationIntensity > 0) {
            sendVibrationSignal(
                pattern = pattern,
                intensity = vibrationIntensity,
                allowMirrorNotification = false
            )
        }
    }

    /**
     * Sends an explicit haptic vibration signal to the Repi Band via 0xFF02, SIG 0x2A06,
     * selected vendor writable characteristic, or Watch Notification Mirror fallback.
     */
    fun sendVibrationSignal(
        pattern: RepiBandProtocol.VibrationPattern,
        intensity: Int = 2,
        allowMirrorNotification: Boolean = true
    ) {
        _vibrationPulseEvent.value = System.currentTimeMillis() to pattern

        val hapticPayload = RepiBandProtocol.encodeRepiHapticCommand(pattern, intensity)
        val sigPayload = RepiBandProtocol.encodeSigAlertLevel(pattern, intensity)

        val isConnected = _connectionState.value is BleConnectionState.Connected && activeGatt != null
        if (!isConnected) {
            if (allowMirrorNotification && _watchMirrorEnabled.value) {
                val posted = RepiNavigationService.postTurnAlertNotification(
                    context = context,
                    title = "RepiNav • ${pattern.displayName}",
                    body = pattern.description
                )
                if (posted) {
                    appendLog(
                        channelName = "Watch Mirror (H Band)",
                        uuid = "VIBRATE",
                        payload = hapticPayload,
                        summary = "${pattern.displayName} (pushed via Watch Notification)",
                        status = DeliveryStatus.SENT
                    )
                    return
                }
            }
            appendLog(
                channelName = "Haptic Preview",
                uuid = RepiBandProtocol.REPI_HAPTIC_CHAR_UUID.toString(),
                payload = hapticPayload,
                summary = "${pattern.displayName} (Intensity $intensity)",
                status = DeliveryStatus.PREVIEW_ONLY
            )
            return
        }

        var dispatched = false
        repiHapticChar?.let { char ->
            writeQueue.trySend(
                GattWriteRequest(
                    characteristic = char,
                    payload = hapticPayload,
                    channelName = "Repi Haptic (0xFF02)",
                    summary = "${pattern.displayName} • ${pattern.repeatCount}x ${pattern.onDurationMs}ms"
                )
            )
            dispatched = true
        }

        immediateAlertChar?.let { char ->
            writeQueue.trySend(
                GattWriteRequest(
                    characteristic = char,
                    payload = sigPayload,
                    channelName = "Immediate Alert (0x2A06)",
                    summary = "SIG Alert Level ${sigPayload.first().toInt()} (${pattern.displayName})"
                )
            )
            dispatched = true
        }

        if (!dispatched) {
            customWritableChar?.let { char ->
                val shortId = customWritableInfo?.shortUuid ?: shortUuid(char.uuid)
                writeQueue.trySend(
                    GattWriteRequest(
                        characteristic = char,
                        payload = hapticPayload,
                        channelName = "Vendor Haptic ($shortId)",
                        summary = "${pattern.displayName} • ${pattern.repeatCount}x ${pattern.onDurationMs}ms"
                    )
                )
                dispatched = true
            }
        }

        val hasDedicatedHaptic = repiHapticChar != null || immediateAlertChar != null
        if (allowMirrorNotification && _watchMirrorEnabled.value && !hasDedicatedHaptic) {
            val posted = RepiNavigationService.postTurnAlertNotification(
                context = context,
                title = "RepiNav • ${pattern.displayName}",
                body = pattern.description
            )
            if (!dispatched) {
                if (posted) {
                    appendLog(
                        channelName = "Watch Mirror (H Band)",
                        uuid = "VIBRATE",
                        payload = hapticPayload,
                        summary = "${pattern.displayName} (sent via Watch Notification Alert)",
                        status = DeliveryStatus.SENT
                    )
                } else {
                    appendLog(
                        channelName = "Haptic Command",
                        uuid = RepiBandProtocol.ALERT_LEVEL_CHAR_UUID.toString(),
                        payload = hapticPayload,
                        summary = "${pattern.displayName} (no writable haptic GATT char; allow Notifications to vibrate band)",
                        status = DeliveryStatus.FAILED
                    )
                }
            }
        } else if (!dispatched) {
            appendLog(
                channelName = "Haptic Command",
                uuid = RepiBandProtocol.ALERT_LEVEL_CHAR_UUID.toString(),
                payload = hapticPayload,
                summary = "${pattern.displayName} (no writable haptic service on band)",
                status = DeliveryStatus.FAILED
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshSignalAndBattery() {
        val gatt = activeGatt ?: return
        if (!hasConnectPermission()) return
        gatt.readRemoteRssi()
        batteryChar?.let { char ->
            if (isCharacteristicReadable(char)) {
                gatt.readCharacteristic(char)
            }
        }
    }

    fun refreshConnectedChannels() {
        if (_connectionState.value is BleConnectionState.Connected) {
            publishConnectedState()
        }
    }

    fun clearLogs() {
        _transmissionLogs.value = emptyList()
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val rawName = if (hasConnectPermission()) {
                result.scanRecord?.deviceName ?: device.name
            } else {
                result.scanRecord?.deviceName
            }
            val displayName = rawName?.takeIf { it.isNotBlank() } ?: "Unknown BLE Device"
            val serviceUuids = result.scanRecord?.serviceUuids?.map { shortUuid(it.uuid) }.orEmpty()

            val lowerName = displayName.lowercase()
            val hasRepiService = result.scanRecord?.serviceUuids?.any {
                it.uuid == RepiBandProtocol.REPI_NAV_SERVICE_UUID ||
                    it.uuid == RepiBandProtocol.ALERT_NOTIFICATION_SERVICE_UUID ||
                    it.uuid == RepiBandProtocol.IMMEDIATE_ALERT_SERVICE_UUID ||
                    it.uuid == RepiBandProtocol.NORDIC_UART_SERVICE_UUID ||
                    it.uuid == RepiBandProtocol.VEEPOO_SERVICE_UUID
            } == true
            val isCandidate = hasRepiService || RepiBandProtocol.CANDIDATE_NAME_PREFIXES.any { lowerName.contains(it) }

            val item = BleDeviceUiModel(
                address = address,
                name = displayName,
                rssi = result.rssi,
                isRepiCandidate = isCandidate,
                advertisedServices = serviceUuids
            )

            _discoveredDevices.update { current ->
                val filtered = current.filterNot { it.address == address }
                (filtered + item).sortedWith(
                    compareByDescending<BleDeviceUiModel> { it.isRepiCandidate }
                        .thenByDescending { it.rssi }
                )
            }
        }

        override fun onScanFailed(errorCode: Int) {
            isScanningInternal = false
            _connectionState.value = BleConnectionState.Error("BLE scan failed (code $errorCode).")
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                disconnectInternal(emitDisconnected = false)
                _connectionState.value = BleConnectionState.Error("Disconnected from $activeDeviceName (GATT status $status).")
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _connectionState.value = BleConnectionState.DiscoveringServices(activeDeviceName, activeDeviceAddress)
                    if (hasConnectPermission()) {
                        gatt.discoverServices()
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    disconnectInternal(emitDisconnected = true)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                negotiatedMtu = mtu
                publishConnectedState()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = BleConnectionState.Error("GATT service discovery failed ($status).")
                return
            }

            val allInfos = mutableListOf<BleGattCharacteristicInfo>()
            var foundRepiNav: BluetoothGattCharacteristic? = null
            var foundRepiHaptic: BluetoothGattCharacteristic? = null
            var foundNewAlert: BluetoothGattCharacteristic? = null
            var foundImmediateAlert: BluetoothGattCharacteristic? = null
            var foundNordicRx: BluetoothGattCharacteristic? = null
            var foundBattery: BluetoothGattCharacteristic? = null
            var preferredVendorChar: Pair<BluetoothGattCharacteristic, BleGattCharacteristicInfo>? = null
            var anyVendorWritable: Pair<BluetoothGattCharacteristic, BleGattCharacteristicInfo>? = null

            val preferredVendorUuids = setOf(
                RepiBandProtocol.VEEPOO_WRITE_CHAR_UUID,
                RepiBandProtocol.VEEPOO_ALT_CHAR_UUID,
                RepiBandProtocol.HM10_SERIAL_CHAR_UUID,
                RepiBandProtocol.VENDOR_FFF1_CHAR_UUID,
                RepiBandProtocol.VENDOR_FFF2_CHAR_UUID,
                RepiBandProtocol.VENDOR_FEE1_CHAR_UUID
            )

            for (service in gatt.services) {
                for (char in service.characteristics) {
                    val writable = isCharacteristicWritable(char)
                    val readable = isCharacteristicReadable(char)
                    val notifiable = isCharacteristicNotifiable(char)
                    val propsLabel = buildList {
                        if (readable) add("READ")
                        if ((char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) add("WRITE")
                        if ((char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) add("WRITE_NR")
                        if (notifiable) add("NOTIFY")
                    }.joinToString("/").ifEmpty { "NONE" }

                    val info = BleGattCharacteristicInfo(
                        serviceUuid = service.uuid.toString(),
                        characteristicUuid = char.uuid.toString(),
                        shortUuid = shortUuid(char.uuid),
                        isWritable = writable,
                        isReadable = readable,
                        isNotifiable = notifiable,
                        propertiesLabel = propsLabel
                    )
                    allInfos.add(info)

                    when (char.uuid) {
                        RepiBandProtocol.REPI_NAV_CHAR_UUID -> if (writable && foundRepiNav == null) foundRepiNav = char
                        RepiBandProtocol.REPI_HAPTIC_CHAR_UUID -> if (writable && foundRepiHaptic == null) foundRepiHaptic = char
                        RepiBandProtocol.NEW_ALERT_CHAR_UUID -> if (writable && foundNewAlert == null) foundNewAlert = char
                        RepiBandProtocol.ALERT_LEVEL_CHAR_UUID -> if (writable && foundImmediateAlert == null) foundImmediateAlert = char
                        RepiBandProtocol.NORDIC_UART_RX_CHAR_UUID -> if (writable && foundNordicRx == null) foundNordicRx = char
                        RepiBandProtocol.BATTERY_LEVEL_CHAR_UUID -> if (readable && foundBattery == null) foundBattery = char
                    }

                    if (writable) {
                        if (char.uuid in preferredVendorUuids && preferredVendorChar == null) {
                            preferredVendorChar = char to info
                        } else if (service.uuid !in RepiBandProtocol.CORE_NON_COMMAND_SERVICE_UUIDS && anyVendorWritable == null) {
                            anyVendorWritable = char to info
                        }
                    }
                }
            }

            repiNavChar = foundRepiNav
            repiHapticChar = foundRepiHaptic
            newAlertChar = foundNewAlert
            immediateAlertChar = foundImmediateAlert
            nordicUartRxChar = foundNordicRx
            batteryChar = foundBattery
            discoveredCharsInfo = allInfos

            val chosenFallback = preferredVendorChar ?: anyVendorWritable
            customWritableChar = chosenFallback?.first
            customWritableInfo = chosenFallback?.second

            if (hasConnectPermission()) {
                foundBattery?.let { gatt.readCharacteristic(it) }
                gatt.readRemoteRssi()
                gatt.requestMtu(247)
            }

            publishConnectedState()
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == RepiBandProtocol.BATTERY_LEVEL_CHAR_UUID) {
                @Suppress("DEPRECATION")
                val value = characteristic.value
                if (value != null && value.isNotEmpty()) {
                    batteryLevel = value[0].toInt() and 0xFF
                    publishConnectedState()
                }
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == RepiBandProtocol.BATTERY_LEVEL_CHAR_UUID) {
                if (value.isNotEmpty()) {
                    batteryLevel = value[0].toInt() and 0xFF
                    publishConnectedState()
                }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            writeCompletionSignal?.complete(status)
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                lastRssi = rssi
                publishConnectedState()
            }
        }
    }

    private fun publishConnectedState() {
        val channels = buildList {
            if (repiNavChar != null) add("RepiNav 0xFF01")
            if (repiHapticChar != null) add("RepiHaptic 0xFF02")
            if (newAlertChar != null) add("AlertNotif 0x2A46")
            if (immediateAlertChar != null) add("ImmediateAlert 0x2A06")
            if (nordicUartRxChar != null) add("Nordic UART")
            customWritableInfo?.let { info ->
                if (repiNavChar == null && newAlertChar == null && nordicUartRxChar == null) {
                    add("Vendor ${info.shortUuid}")
                }
            }
            if (RepiNavigationService.hasNotificationPermission(context)) {
                add("Watch Mirror")
            }
        }.ifEmpty { listOf("Generic GATT (Read-Only)") }

        _connectionState.value = BleConnectionState.Connected(
            deviceName = activeDeviceName,
            address = activeDeviceAddress,
            mtu = negotiatedMtu,
            batteryPercent = batteryLevel,
            rssi = lastRssi,
            supportedChannels = channels,
            discoveredCharacteristics = discoveredCharsInfo,
            selectedCustomTarget = customWritableInfo
        )
    }

    private fun isCharacteristicWritable(char: BluetoothGattCharacteristic): Boolean {
        return (char.properties and (
            BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            )) != 0
    }

    private fun isCharacteristicReadable(char: BluetoothGattCharacteristic): Boolean {
        return (char.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0
    }

    private fun isCharacteristicNotifiable(char: BluetoothGattCharacteristic): Boolean {
        return (char.properties and (
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                BluetoothGattCharacteristic.PROPERTY_INDICATE
            )) != 0
    }

    private fun shortUuid(uuid: UUID): String {
        val str = uuid.toString().uppercase()
        return if (str.endsWith("-0000-1000-8000-00805F9B34FB") && str.startsWith("0000")) {
            "0x${str.substring(4, 8)}"
        } else {
            str.substring(0, 8)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray
    ): Boolean {
        val writeType = if ((characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, payload, writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = writeType
            @Suppress("DEPRECATION")
            characteristic.value = payload
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    private fun appendLog(
        channelName: String,
        uuid: String,
        payload: ByteArray,
        summary: String,
        status: DeliveryStatus
    ) {
        val entry = BleTransmissionLog(
            id = logIdGen.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            channelName = channelName,
            characteristicUuid = uuid.take(8).uppercase(),
            payloadHex = RepiBandProtocol.toHexString(payload),
            summary = summary,
            status = status
        )
        _transmissionLogs.update { current ->
            (listOf(entry) + current).take(50)
        }
    }
}
