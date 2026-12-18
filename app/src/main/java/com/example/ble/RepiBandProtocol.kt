package com.example.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * GATT service/characteristic definitions and binary packet encoders for Repi Band
 * and compatible BLE smartbands (Huami/Mi Band Alert Notification, Immediate Alert, Nordic UART).
 */
object RepiBandProtocol {

    // Primary Repi Band / Huami Wearable Navigation Service
    val REPI_NAV_SERVICE_UUID: UUID = UUID.fromString("0000fee0-0000-1000-8000-00805f9b34fb")
    val REPI_NAV_CHAR_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
    val REPI_HAPTIC_CHAR_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")

    // Standard Bluetooth SIG Alert Notification Service (used by Mi Band / Repi Band text push)
    val ALERT_NOTIFICATION_SERVICE_UUID: UUID = UUID.fromString("00001811-0000-1000-8000-00805f9b34fb")
    val NEW_ALERT_CHAR_UUID: UUID = UUID.fromString("00002a46-0000-1000-8000-00805f9b34fb")

    // Standard Bluetooth SIG Immediate Alert Service (used for direct wrist haptic buzz)
    val IMMEDIATE_ALERT_SERVICE_UUID: UUID = UUID.fromString("00001802-0000-1000-8000-00805f9b34fb")
    val ALERT_LEVEL_CHAR_UUID: UUID = UUID.fromString("00002a06-0000-1000-8000-00805f9b34fb")

    // Nordic UART Service fallback (common on ESP32 / nRF52 custom Repi Band firmware)
    val NORDIC_UART_SERVICE_UUID: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    val NORDIC_UART_RX_CHAR_UUID: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")

    // Veepoo / H Band & common white-label smartband vendor UUIDs
    val VEEPOO_SERVICE_UUID: UUID = UUID.fromString("f0080001-0451-4000-b000-000000000000")
    val VEEPOO_WRITE_CHAR_UUID: UUID = UUID.fromString("f0080003-0451-4000-b000-000000000000")
    val VEEPOO_ALT_CHAR_UUID: UUID = UUID.fromString("f0080002-0451-4000-b000-000000000000")
    val HM10_SERIAL_CHAR_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    val VENDOR_FFF1_CHAR_UUID: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
    val VENDOR_FFF2_CHAR_UUID: UUID = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb")
    val VENDOR_FEE1_CHAR_UUID: UUID = UUID.fromString("0000fee1-0000-1000-8000-00805f9b34fb")

    // Standard GAP/GATT/DeviceInfo/Battery services that should not be auto-selected as command channels
    val CORE_NON_COMMAND_SERVICE_UUIDS: Set<UUID> = setOf(
        UUID.fromString("00001800-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("00001801-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    )

    // Battery Service
    val BATTERY_SERVICE_UUID: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL_CHAR_UUID: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    val CANDIDATE_NAME_PREFIXES = listOf("repi", "mi band", "smart band", "zepp", "amazfit", "band", "watch", "h band", "veepoo")

    enum class ManeuverType(
        val opcode: Byte,
        val shortLabel: String,
        val watchSymbol: String,
        val defaultPattern: VibrationPattern
    ) {
        STRAIGHT(0x01, "Continue straight", "↑", VibrationPattern.SINGLE_PULSE),
        SLIGHT_LEFT(0x02, "Bear left", "↖", VibrationPattern.DOUBLE_PULSE),
        TURN_LEFT(0x03, "Turn left", "←", VibrationPattern.DOUBLE_PULSE),
        SHARP_LEFT(0x04, "Sharp left", "⇐", VibrationPattern.LONG_BUZZ),
        SLIGHT_RIGHT(0x05, "Bear right", "↗", VibrationPattern.TRIPLE_PULSE),
        TURN_RIGHT(0x06, "Turn right", "→", VibrationPattern.TRIPLE_PULSE),
        SHARP_RIGHT(0x07, "Sharp right", "⇒", VibrationPattern.LONG_BUZZ),
        U_TURN(0x08, "Make a U-turn", "↩", VibrationPattern.URGENT_ALERT),
        ROUNDABOUT(0x09, "Enter roundabout", "↻", VibrationPattern.DOUBLE_PULSE),
        MERGE(0x0A, "Merge", "⇄", VibrationPattern.SINGLE_PULSE),
        ARRIVE(0x0B, "Arrive at destination", "★", VibrationPattern.ARRIVAL_FANFARE),
        OFF_ROUTE(0x0C, "Rerouting", "⚠", VibrationPattern.URGENT_ALERT)
    }

    enum class AlertStage(val code: Byte, val label: String) {
        CRUISE(0x00, "Cruise"),
        ADVANCE_500M(0x01, "500m Pre-Warn"),
        PREPARE_150M(0x02, "Prepare Turn"),
        IMMEDIATE_40M(0x03, "Turn Now"),
        ARRIVED(0x04, "Arrived")
    }

    enum class VibrationPattern(
        val patternId: Byte,
        val repeatCount: Byte,
        val onDurationMs: Short,
        val offDurationMs: Short,
        val sigAlertLevel: Byte,
        val displayName: String,
        val description: String
    ) {
        SINGLE_PULSE(0x01, 1, 120, 0, 0x01, "Single Pulse", "1x short confirmation buzz"),
        DOUBLE_PULSE(0x02, 2, 130, 90, 0x01, "Double Left", "2x crisp pulses for left turns"),
        TRIPLE_PULSE(0x03, 3, 110, 80, 0x02, "Triple Right", "3x crisp pulses for right turns"),
        LONG_BUZZ(0x04, 1, 450, 0, 0x02, "Long Warning", "Sustained 450ms alert for sharp/U-turns"),
        ARRIVAL_FANFARE(0x05, 4, 150, 100, 0x02, "Arrival Pattern", "4-beat destination reached pulse"),
        URGENT_ALERT(0x06, 3, 240, 80, 0x02, "Urgent Alert", "High-intensity immediate maneuver warning")
    }

    data class NavigationPacket(
        val maneuver: ManeuverType,
        val distanceMeters: Int,
        val alertStage: AlertStage,
        val etaMinutes: Int,
        val speedKmh: Int,
        val instructionText: String,
        val streetName: String
    )

    /**
     * Encodes binary RepiNav protocol packet:
     * [0..1] Magic "RN" (0x52, 0x4E)
     * [2]    Protocol Version (0x01)
     * [3]    Maneuver Opcode
     * [4]    Alert Stage
     * [5..8] Distance in meters (uint32 LE)
     * [9..10] ETA minutes (uint16 LE)
     * [11]   Speed km/h (uint8)
     * [12]   Payload text length
     * [13..] UTF-8 truncated street/instruction (max 48 bytes for safe BLE MTU)
     * [last] XOR checksum of all preceding bytes
     */
    fun encodeNavigationPacket(packet: NavigationPacket): ByteArray {
        val labelSource = if (packet.streetName.isNotBlank()) {
            "${packet.maneuver.shortLabel} • ${packet.streetName}"
        } else {
            packet.instructionText
        }
        val textBytes = truncateUtf8(labelSource, 48)
        val buffer = ByteBuffer.allocate(14 + textBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(0x52.toByte()) // 'R'
        buffer.put(0x4E.toByte()) // 'N'
        buffer.put(0x01.toByte()) // v1
        buffer.put(packet.maneuver.opcode)
        buffer.put(packet.alertStage.code)
        buffer.putInt(packet.distanceMeters.coerceAtLeast(0))
        buffer.putShort(packet.etaMinutes.coerceIn(0, 65535).toShort())
        buffer.put(packet.speedKmh.coerceIn(0, 255).toByte())
        buffer.put(textBytes.size.toByte())
        buffer.put(textBytes)

        val raw = buffer.array()
        var xor: Byte = 0
        for (i in 0 until raw.size - 1) {
            xor = (xor.toInt() xor raw[i].toInt()).toByte()
        }
        raw[raw.size - 1] = xor
        return raw
    }

    /**
     * Encodes Bluetooth SIG Alert Notification Service New Alert (0x2A46):
     * [0] Category ID: 0x05 (Schedule / Navigation)
     * [1] Number of New Alerts: 0x01
     * [2..] UTF-8 formatted display line for smartband OLED screen
     */
    fun encodeNewAlertPayload(packet: NavigationPacket, distanceText: String): ByteArray {
        val street = packet.streetName.ifBlank { packet.instructionText }
        val message = "$distanceText ${packet.maneuver.shortLabel}: $street"
        val textBytes = truncateUtf8(message, 60)
        return ByteArray(2 + textBytes.size).apply {
            this[0] = 0x05.toByte()
            this[1] = 0x01.toByte()
            System.arraycopy(textBytes, 0, this, 2, textBytes.size)
        }
    }

    /**
     * Encodes custom Repi Haptic command packet (0xFF02):
     * [0..1] Magic "RH" (0x52, 0x48)
     * [2]    Pattern ID
     * [3]    Repeat count
     * [4..5] On duration ms (uint16 LE)
     * [6..7] Off duration ms (uint16 LE)
     * [8]    Intensity (0..2)
     */
    fun encodeRepiHapticCommand(pattern: VibrationPattern, intensity: Int): ByteArray {
        val clampedIntensity = intensity.coerceIn(0, 2)
        val buffer = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(0x52.toByte()) // 'R'
        buffer.put(0x48.toByte()) // 'H'
        buffer.put(pattern.patternId)
        buffer.put(if (clampedIntensity == 0) 0 else pattern.repeatCount)
        buffer.putShort(pattern.onDurationMs)
        buffer.putShort(pattern.offDurationMs)
        buffer.put(clampedIntensity.toByte())
        return buffer.array()
    }

    /**
     * Encodes Standard Immediate Alert Level (0x2A06): 0x00=None, 0x01=Mild, 0x02=High.
     */
    fun encodeSigAlertLevel(pattern: VibrationPattern, intensity: Int): ByteArray {
        val level = when (intensity.coerceIn(0, 2)) {
            0 -> 0x00.toByte()
            1 -> 0x01.toByte()
            else -> pattern.sigAlertLevel
        }
        return byteArrayOf(level)
    }

    /**
     * Encodes compact JSON-like text frame for Nordic UART RX (6e400002) wearable firmware.
     */
    fun encodeUartNavFrame(packet: NavigationPacket, distanceText: String): ByteArray {
        val line = "NAV|${packet.maneuver.opcode.toInt()}|$distanceText|${packet.streetName.take(24)}|${packet.etaMinutes}m\n"
        return line.toByteArray(Charsets.UTF_8)
    }

    fun toHexString(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }

    private fun truncateUtf8(input: String, maxBytes: Int): ByteArray {
        val raw = input.trim().toByteArray(Charsets.UTF_8)
        if (raw.size <= maxBytes) return raw
        var end = maxBytes
        // Avoid slicing mid-UTF-8 multi-byte character
        while (end > 0 && (raw[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return raw.copyOf(end)
    }
}
