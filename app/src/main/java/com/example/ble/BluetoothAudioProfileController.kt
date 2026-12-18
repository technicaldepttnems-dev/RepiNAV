package com.example.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.reflect.InvocationTargetException

data class AudioProfileControlState(
    val a2dpConnected: Boolean = false,
    val hfpConnected: Boolean = false,
    val targetDeviceName: String? = null,
    val blockedBySystemPolicy: Boolean = false,
    val statusMessageVi: String = "Đang kiểm tra trạng thái âm thanh Bluetooth"
)

/**
 * Attempts to read and connect/disconnect classic Bluetooth audio profiles
 * (A2DP = Media audio / "Âm thanh nội dung nghe nhìn",
 *  HEADSET = Phone calls / "Cuộc gọi điện thoại") for the paired REPIBAND.
 *
 * Note: On modern Android (10–16+), silent connect/disconnect requires the
 * system-only BLUETOOTH_PRIVILEGED permission. When denied, this controller
 * gracefully records [AudioProfileControlState.blockedBySystemPolicy] = true
 * without crashing and exposes a direct shortcut to Bluetooth Settings.
 */
class BluetoothAudioProfileController(private val context: Context) {

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val _state = MutableStateFlow(AudioProfileControlState())
    val state: StateFlow<AudioProfileControlState> = _state.asStateFlow()

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun findTargetWatch(savedAddress: String?, savedName: String?): BluetoothDevice? {
        val adapter = bluetoothAdapter ?: return null
        if (!hasBluetoothConnectPermission() || !adapter.isEnabled) return null
        val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
        if (!savedAddress.isNullOrBlank()) {
            bonded.firstOrNull { it.address.equals(savedAddress, ignoreCase = true) }?.let { return it }
        }
        if (!savedName.isNullOrBlank()) {
            bonded.firstOrNull { it.name?.equals(savedName, ignoreCase = true) == true }?.let { return it }
        }
        return bonded.firstOrNull { dev ->
            val n = dev.name.orEmpty().lowercase()
            n.contains("repiband") || n.contains("repi") || n.contains("band") || n.contains("watch")
        }
    }

    fun requestAudioProfiles(
        enabled: Boolean,
        savedAddress: String?,
        savedName: String?
    ) {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = AudioProfileControlState(
                statusMessageVi = "Bluetooth đang tắt"
            )
            return
        }
        if (!hasBluetoothConnectPermission()) {
            _state.value = AudioProfileControlState(
                statusMessageVi = "Cần cấp quyền Thiết bị ở gần (Bluetooth) để kiểm tra âm thanh đồng hồ"
            )
            return
        }
        val device = findTargetWatch(savedAddress, savedName)
        if (device == null) {
            _state.value = AudioProfileControlState(
                statusMessageVi = "Chưa tìm thấy đồng hồ REPIBAND trong danh sách đã ghép nối"
            )
            return
        }

        val deviceName = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "REPIBAND"
        _state.update { it.copy(targetDeviceName = deviceName) }

        applyProfile(adapter, BluetoothProfile.HEADSET, device, deviceName, enabled)
        applyProfile(adapter, BluetoothProfile.A2DP, device, deviceName, enabled)
    }

    @SuppressLint("MissingPermission")
    private fun applyProfile(
        adapter: BluetoothAdapter,
        profileType: Int,
        device: BluetoothDevice,
        deviceName: String,
        shouldConnect: Boolean
    ) {
        adapter.getProfileProxy(
            context,
            object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    var blocked = false
                    var connectedNow = false
                    try {
                        connectedNow = proxy.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED
                        if (connectedNow != shouldConnect) {
                            val methodName = if (shouldConnect) "connect" else "disconnect"
                            val method = proxy.javaClass.getMethod(methodName, BluetoothDevice::class.java)
                            val ok = method.invoke(proxy, device) as? Boolean ?: false
                            if (!ok) {
                                blocked = true
                            }
                        }
                    } catch (_: SecurityException) {
                        blocked = true
                    } catch (_: InvocationTargetException) {
                        blocked = true
                    } catch (_: Throwable) {
                        blocked = true
                    } finally {
                        runCatching { adapter.closeProfileProxy(profile, proxy) }
                    }

                    _state.update { prev ->
                        val nextHfp = if (profileType == BluetoothProfile.HEADSET) {
                            if (blocked) connectedNow else shouldConnect
                        } else prev.hfpConnected
                        val nextA2dp = if (profileType == BluetoothProfile.A2DP) {
                            if (blocked) connectedNow else shouldConnect
                        } else prev.a2dpConnected
                        val anyBlocked = prev.blockedBySystemPolicy || blocked
                        val msg = when {
                            anyBlocked ->
                                "Android chặn app thường tự bật/tắt công tắc Cuộc gọi & Âm thanh nghe nhìn — bấm \"Mở cài đặt Bluetooth\" để gạt cho $deviceName."
                            nextHfp && nextA2dp ->
                                "Đã bật Cuộc gọi điện thoại & Âm thanh nghe nhìn cho $deviceName"
                            !nextHfp && !nextA2dp ->
                                "Đã tắt Cuộc gọi điện thoại & Âm thanh nghe nhìn của $deviceName"
                            nextHfp ->
                                "Cuộc gọi điện thoại đang bật · Âm thanh nghe nhìn đang tắt ($deviceName)"
                            else ->
                                "Âm thanh nghe nhìn đang bật · Cuộc gọi điện thoại đang tắt ($deviceName)"
                        }
                        prev.copy(
                            hfpConnected = nextHfp,
                            a2dpConnected = nextA2dp,
                            targetDeviceName = deviceName,
                            blockedBySystemPolicy = anyBlocked,
                            statusMessageVi = msg
                        )
                    }
                }

                override fun onServiceDisconnected(profile: Int) {}
            },
            profileType
        )
    }

    fun buildBluetoothSettingsIntent(): Intent {
        return Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
