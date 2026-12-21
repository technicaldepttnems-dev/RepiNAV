package com.example.esp32

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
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
import java.util.UUID

data class Esp32BleDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val matchesRepiNav: Boolean
)

enum class Esp32WifiProvisionPhase(val labelVi: String) {
    IDLE("Chưa cấu hình"),
    CONNECTING("Đang kết nối Wi-Fi…"),
    CONNECTED("Đã vào Wi-Fi Hotspot"),
    FAILED("Không kết nối được Wi-Fi")
}

data class Esp32BleWifiStatus(
    val phase: Esp32WifiProvisionPhase = Esp32WifiProvisionPhase.IDLE,
    val detail: String = "",
    val ipAddress: String? = null,
    val port: Int = 8080
)

sealed interface Esp32BleConnectionState {
    data object Disconnected : Esp32BleConnectionState
    data object Scanning : Esp32BleConnectionState
    data class Connecting(val deviceName: String, val address: String) : Esp32BleConnectionState
    data class Connected(val deviceName: String, val address: String) : Esp32BleConnectionState
    data class Error(val message: String) : Esp32BleConnectionState
}

/**
 * BLE GATT client that pairs with RepiNav-ESP32 firmware (esp32_cyd_repinav.ino),
 * sends the phone's Wi-Fi hotspot SSID/password over Bluetooth, and receives the
 * ESP32's assigned IP address automatically via GATT notifications.
 */
class Esp32BleProvisioner(private val context: Context) {

    companion object {
        const val DEVICE_NAME_PREFIX = "RepiNav-ESP32"
        val SERVICE_UUID: UUID = UUID.fromString("7b9a0001-3f2a-4c1b-9e8d-1a2b3c4d5e6f")
        val CHAR_WIFI_CFG_UUID: UUID = UUID.fromString("7b9a0002-3f2a-4c1b-9e8d-1a2b3c4d5e6f")
        val CHAR_STATUS_IP_UUID: UUID = UUID.fromString("7b9a0003-3f2a-4c1b-9e8d-1a2b3c4d5e6f")
        val CHAR_CTRL_UUID: UUID = UUID.fromString("7b9a0004-3f2a-4c1b-9e8d-1a2b3c4d5e6f")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /**
         * Parses ESP32 STATUS_IP payload formatted as "STATE|DETAIL|PORT", e.g.:
         *   "CONNECTED|192.168.43.123|8080"
         *   "CONNECTING|MyHotspot|8080"
         *   "FAILED|MyHotspot|8080"
         *   "IDLE||8080"
         */
        fun parseStatusPayload(raw: String): Esp32BleWifiStatus {
            val clean = raw.trim()
            if (clean.isEmpty()) return Esp32BleWifiStatus()
            val parts = clean.split("|")
            val phaseToken = parts.getOrNull(0).orEmpty().uppercase()
            val detail = parts.getOrNull(1).orEmpty().trim()
            val port = parts.getOrNull(2)?.trim()?.toIntOrNull()?.coerceIn(1, 65535) ?: 8080
            val phase = when (phaseToken) {
                "CONNECTED" -> Esp32WifiProvisionPhase.CONNECTED
                "CONNECTING" -> Esp32WifiProvisionPhase.CONNECTING
                "FAILED" -> Esp32WifiProvisionPhase.FAILED
                else -> Esp32WifiProvisionPhase.IDLE
            }
            val ip = if (phase == Esp32WifiProvisionPhase.CONNECTED && detail.matches(Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$"))) {
                detail
            } else {
                null
            }
            return Esp32BleWifiStatus(
                phase = phase,
                detail = detail,
                ipAddress = ip,
                port = port
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _connectionState = MutableStateFlow<Esp32BleConnectionState>(Esp32BleConnectionState.Disconnected)
    val connectionState: StateFlow<Esp32BleConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<Esp32BleDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<Esp32BleDevice>> = _discoveredDevices.asStateFlow()

    private val _wifiStatus = MutableStateFlow(Esp32BleWifiStatus())
    val wifiStatus: StateFlow<Esp32BleWifiStatus> = _wifiStatus.asStateFlow()

    private val _statusNote = MutableStateFlow("Bật Bluetooth & điểm phát Wi-Fi rồi bấm Quét ESP32")
    val statusNote: StateFlow<String> = _statusNote.asStateFlow()

    private var activeGatt: BluetoothGatt? = null
    private var wifiCfgChar: BluetoothGattCharacteristic? = null
    private var statusChar: BluetoothGattCharacteristic? = null
    private var ctrlChar: BluetoothGattCharacteristic? = null
    private var scanJob: Job? = null
    private var isScanning = false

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
    fun startScan() {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _connectionState.value = Esp32BleConnectionState.Error("Thiết bị không hỗ trợ Bluetooth LE")
            return
        }
        if (!adapter.isEnabled) {
            _connectionState.value = Esp32BleConnectionState.Error("Vui lòng bật Bluetooth trước khi quét")
            return
        }
        if (!hasScanPermission()) {
            _connectionState.value = Esp32BleConnectionState.Error("Cần cấp quyền Bluetooth để tìm RepiNav-ESP32")
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: run {
            _connectionState.value = Esp32BleConnectionState.Error("Không khởi tạo được bộ quét BLE")
            return
        }

        stopScan()
        _discoveredDevices.value = emptyList()
        _connectionState.value = Esp32BleConnectionState.Scanning
        _statusNote.value = "Đang tìm bo ESP32 phát tên RepiNav-ESP32…"
        isScanning = true

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        runCatching {
            scanner.startScan(null, settings, scanCallback)
        }.onFailure { err ->
            isScanning = false
            _connectionState.value = Esp32BleConnectionState.Error(err.localizedMessage ?: "Không bắt đầu được quét BLE")
            return
        }

        scanJob = scope.launch {
            delay(12_000L)
            stopScan()
            if (_connectionState.value is Esp32BleConnectionState.Scanning) {
                _connectionState.value = Esp32BleConnectionState.Disconnected
                _statusNote.value = if (_discoveredDevices.value.isEmpty()) {
                    "Chưa thấy RepiNav-ESP32. Kiểm tra nguồn ESP32 và thử quét lại."
                } else {
                    "Chọn RepiNav-ESP32 trong danh sách để gửi Wi-Fi Hotspot."
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        if (!isScanning) return
        isScanning = false
        if (hasScanPermission()) {
            runCatching { bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        }
        if (_connectionState.value is Esp32BleConnectionState.Scanning) {
            _connectionState.value = Esp32BleConnectionState.Disconnected
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val advName = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
            val devName = if (hasConnectPermission()) {
                runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            } else null
            val displayName = advName ?: devName ?: return
            val hasService = result.scanRecord?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true
            val isMatch = hasService || displayName.contains("RepiNav", ignoreCase = true) ||
                displayName.contains("ESP32", ignoreCase = true)

            if (!isMatch && displayName.length < 2) return

            val entry = Esp32BleDevice(
                address = device.address,
                name = displayName,
                rssi = result.rssi,
                matchesRepiNav = isMatch
            )
            _discoveredDevices.update { list ->
                val others = list.filterNot { it.address == entry.address }
                (others + entry).sortedWith(
                    compareByDescending<Esp32BleDevice> { it.matchesRepiNav }
                        .thenByDescending { it.rssi }
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: Esp32BleDevice) {
        if (!hasConnectPermission()) {
            _connectionState.value = Esp32BleConnectionState.Error("Cần quyền kết nối Bluetooth")
            return
        }
        stopScan()
        disconnect()

        val remote = runCatching { bluetoothAdapter?.getRemoteDevice(device.address) }.getOrNull()
        if (remote == null) {
            _connectionState.value = Esp32BleConnectionState.Error("Địa chỉ thiết bị không hợp lệ")
            return
        }

        _connectionState.value = Esp32BleConnectionState.Connecting(device.name, device.address)
        _statusNote.value = "Đang kết nối Bluetooth tới ${device.name}…"
        activeGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            remote.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            remote.connectGatt(context, false, gattCallback)
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        val gatt = activeGatt
        activeGatt = null
        wifiCfgChar = null
        statusChar = null
        ctrlChar = null
        if (gatt != null && hasConnectPermission()) {
            runCatching {
                gatt.disconnect()
                gatt.close()
            }
        }
        if (_connectionState.value !is Esp32BleConnectionState.Error) {
            _connectionState.value = Esp32BleConnectionState.Disconnected
        }
    }

    @SuppressLint("MissingPermission")
    fun sendWifiConfig(ssid: String, password: String): Boolean {
        val cleanSsid = ssid.trim()
        if (cleanSsid.isEmpty()) {
            _statusNote.value = "Nhập tên Wi-Fi Hotspot trước khi gửi"
            return false
        }
        val gatt = activeGatt
        val ch = wifiCfgChar
        if (gatt == null || ch == null || !hasConnectPermission()) {
            _statusNote.value = "Chưa kết nối Bluetooth tới RepiNav-ESP32"
            return false
        }
        val payload = "$cleanSsid\n$password".toByteArray(Charsets.UTF_8)
        _wifiStatus.value = Esp32BleWifiStatus(
            phase = Esp32WifiProvisionPhase.CONNECTING,
            detail = cleanSsid,
            port = 8080
        )
        _statusNote.value = "Đã gửi thông tin Wi-Fi \"$cleanSsid\", chờ ESP32 lấy IP…"
        return writeCharacteristic(gatt, ch, payload)
    }

    @SuppressLint("MissingPermission")
    fun sendControlCommand(command: String): Boolean {
        val gatt = activeGatt
        val ch = ctrlChar
        if (gatt == null || ch == null || !hasConnectPermission()) return false
        return writeCharacteristic(gatt, ch, command.toByteArray(Charsets.UTF_8))
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristic(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val res = gatt.writeCharacteristic(
                    characteristic,
                    value,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                )
                res == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = value
                @Suppress("DEPRECATION")
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
        }.getOrDefault(false)
    }

    private fun handleStatusBytes(bytes: ByteArray?) {
        if (bytes == null || bytes.isEmpty()) return
        val raw = String(bytes, Charsets.UTF_8)
        val parsed = parseStatusPayload(raw)
        _wifiStatus.value = parsed
        _statusNote.value = when (parsed.phase) {
            Esp32WifiProvisionPhase.CONNECTED ->
                "ESP32 đã vào Wi-Fi · IP ${parsed.ipAddress ?: parsed.detail}:${parsed.port}"
            Esp32WifiProvisionPhase.CONNECTING ->
                "ESP32 đang kết nối tới Hotspot \"${parsed.detail}\"…"
            Esp32WifiProvisionPhase.FAILED ->
                "ESP32 không kết nối được \"${parsed.detail}\". Kiểm tra lại mật khẩu Hotspot."
            Esp32WifiProvisionPhase.IDLE ->
                "ESP32 đã sẵn sàng nhận tên & mật khẩu Wi-Fi Hotspot."
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                runCatching { gatt.requestMtu(185) }
                scope.launch {
                    delay(200L)
                    if (hasConnectPermission()) {
                        runCatching { gatt.discoverServices() }
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                activeGatt = null
                wifiCfgChar = null
                statusChar = null
                ctrlChar = null
                runCatching { gatt.close() }
                _connectionState.value = Esp32BleConnectionState.Disconnected
                _statusNote.value = "Đã ngắt kết nối Bluetooth ESP32"
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = Esp32BleConnectionState.Error("Không đọc được dịch vụ BLE từ ESP32")
                return
            }
            val service = gatt.getService(SERVICE_UUID)
            if (service == null) {
                _connectionState.value = Esp32BleConnectionState.Error("Thiết bị này chưa nạp firmware RepiNav-ESP32")
                return
            }
            wifiCfgChar = service.getCharacteristic(CHAR_WIFI_CFG_UUID)
            statusChar = service.getCharacteristic(CHAR_STATUS_IP_UUID)
            ctrlChar = service.getCharacteristic(CHAR_CTRL_UUID)

            val devName = runCatching { gatt.device?.name }.getOrNull().orEmpty().ifBlank { DEVICE_NAME_PREFIX }
            val devAddr = gatt.device?.address.orEmpty()
            _connectionState.value = Esp32BleConnectionState.Connected(devName, devAddr)
            _statusNote.value = "Đã kết nối BLE $devName — nhập tên & mật khẩu Hotspot rồi bấm Gửi."

            // Enable notifications on STATUS_IP so we receive IP automatically
            statusChar?.let { ch ->
                runCatching {
                    gatt.setCharacteristicNotification(ch, true)
                    val desc = ch.getDescriptor(CCCD_UUID)
                    if (desc != null) {
                        val enableVal = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeDescriptor(desc, enableVal)
                        } else {
                            @Suppress("DEPRECATION")
                            desc.value = enableVal
                            @Suppress("DEPRECATION")
                            gatt.writeDescriptor(desc)
                        }
                    }
                }
                scope.launch {
                    delay(350L)
                    if (hasConnectPermission()) {
                        runCatching { gatt.readCharacteristic(ch) }
                    }
                }
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == CHAR_STATUS_IP_UUID) {
                @Suppress("DEPRECATION")
                handleStatusBytes(characteristic.value)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == CHAR_STATUS_IP_UUID) {
                handleStatusBytes(value)
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid == CHAR_STATUS_IP_UUID) {
                @Suppress("DEPRECATION")
                handleStatusBytes(characteristic.value)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == CHAR_STATUS_IP_UUID) {
                handleStatusBytes(value)
            }
        }
    }

    fun release() {
        stopScan()
        disconnect()
    }
}
