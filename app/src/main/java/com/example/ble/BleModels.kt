package com.example.ble

data class BleDeviceUiModel(
    val address: String,
    val name: String,
    val rssi: Int,
    val isRepiCandidate: Boolean,
    val advertisedServices: List<String> = emptyList(),
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class BleGattCharacteristicInfo(
    val serviceUuid: String,
    val characteristicUuid: String,
    val shortUuid: String,
    val isWritable: Boolean,
    val isReadable: Boolean,
    val isNotifiable: Boolean,
    val propertiesLabel: String
)

sealed class BleConnectionState {
    data object Disconnected : BleConnectionState()
    data object Scanning : BleConnectionState()
    data class Connecting(val deviceName: String, val address: String) : BleConnectionState()
    data class DiscoveringServices(val deviceName: String, val address: String) : BleConnectionState()
    data class Connected(
        val deviceName: String,
        val address: String,
        val mtu: Int,
        val batteryPercent: Int?,
        val rssi: Int?,
        val supportedChannels: List<String>,
        val discoveredCharacteristics: List<BleGattCharacteristicInfo> = emptyList(),
        val selectedCustomTarget: BleGattCharacteristicInfo? = null
    ) : BleConnectionState()
    data class Error(val message: String) : BleConnectionState()
}

enum class DeliveryStatus {
    SENT,
    QUEUED,
    FAILED,
    PREVIEW_ONLY
}

data class BleTransmissionLog(
    val id: Long,
    val timestampMs: Long,
    val channelName: String,
    val characteristicUuid: String,
    val payloadHex: String,
    val summary: String,
    val status: DeliveryStatus
)
