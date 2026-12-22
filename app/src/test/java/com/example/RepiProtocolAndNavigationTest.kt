package com.example

import com.example.ble.RepiBandProtocol
import com.example.navigation.DistanceFormatter
import com.example.navigation.LatLngPoint
import com.example.navigation.RoutingRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepiProtocolAndNavigationTest {

    @Test
    fun encodeNavigationPacket_includesValidHeaderAndXorChecksum() {
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = RepiBandProtocol.ManeuverType.TURN_RIGHT,
            distanceMeters = 120,
            alertStage = RepiBandProtocol.AlertStage.PREPARE_150M,
            etaMinutes = 8,
            speedKmh = 40,
            instructionText = "Turn right onto Nguyen Hue",
            streetName = "Nguyen Hue"
        )

        val encoded = RepiBandProtocol.encodeNavigationPacket(packet)
        assertEquals(0x52.toByte(), encoded[0])
        assertEquals(0x4E.toByte(), encoded[1])
        assertEquals(0x01.toByte(), encoded[2])
        assertEquals(RepiBandProtocol.ManeuverType.TURN_RIGHT.opcode, encoded[3])
        assertEquals(RepiBandProtocol.AlertStage.PREPARE_150M.code, encoded[4])
        assertEquals(120.toByte(), encoded[5]) // little-endian low byte

        // Verify XOR checksum matches
        var xor: Byte = 0
        for (i in 0 until encoded.size - 1) {
            xor = (xor.toInt() xor encoded[i].toInt()).toByte()
        }
        assertEquals(xor, encoded.last())
    }

    @Test
    fun encodeNewAlertPayload_usesNavCategoryAndPrefix() {
        val packet = RepiBandProtocol.NavigationPacket(
            maneuver = RepiBandProtocol.ManeuverType.TURN_LEFT,
            distanceMeters = 85,
            alertStage = RepiBandProtocol.AlertStage.PREPARE_150M,
            etaMinutes = 5,
            speedKmh = 30,
            instructionText = "Turn left",
            streetName = "Le Loi"
        )

        val payload = RepiBandProtocol.encodeNewAlertPayload(packet, "85m")
        assertEquals(0x05.toByte(), payload[0])
        assertEquals(0x01.toByte(), payload[1])
        val text = String(payload.copyOfRange(2, payload.size), Charsets.UTF_8)
        assertTrue(text.contains("85m"))
        assertTrue(text.contains("Le Loi"))
    }

    @Test
    fun encodeHapticAndSigLevels_respectIntensity() {
        val hapticOff = RepiBandProtocol.encodeRepiHapticCommand(
            RepiBandProtocol.VibrationPattern.DOUBLE_PULSE,
            intensity = 0
        )
        assertEquals(0x52.toByte(), hapticOff[0])
        assertEquals(0x48.toByte(), hapticOff[1])
        assertEquals(0.toByte(), hapticOff[3]) // repeatCount = 0 when intensity = 0

        val sigHigh = RepiBandProtocol.encodeSigAlertLevel(
            RepiBandProtocol.VibrationPattern.TRIPLE_PULSE,
            intensity = 2
        )
        assertEquals(0x02.toByte(), sigHigh[0])
    }

    @Test
    fun osrmManeuverMapping_andDistanceFormatting_areAccurate() {
        assertEquals(
            RepiBandProtocol.ManeuverType.SHARP_LEFT,
            RoutingRepository.mapOsrmManeuver("turn", "sharp left")
        )
        assertEquals(
            RepiBandProtocol.ManeuverType.ROUNDABOUT,
            RoutingRepository.mapOsrmManeuver("roundabout", "right")
        )
        assertEquals(
            RepiBandProtocol.ManeuverType.ARRIVE,
            RoutingRepository.mapOsrmManeuver("arrive", null)
        )

        assertEquals("150m", DistanceFormatter.format(150, metric = true))
        assertEquals("1.5 km", DistanceFormatter.format(1500, metric = true))

        val p1 = LatLngPoint(10.7769, 106.7009)
        val p2 = LatLngPoint(10.7779, 106.7009)
        val dist = p1.distanceMetersTo(p2)
        assertTrue(dist in 105.0..118.0)
    }

    @Test
    fun parseMaxSpeedAndWatchSymbols_areValid() {
        assertEquals(50, com.example.navigation.RoadHazardRepository.parseMaxSpeedKmh("50"))
        assertEquals(60, com.example.navigation.RoadHazardRepository.parseMaxSpeedKmh("60 km/h"))
        assertEquals(48, com.example.navigation.RoadHazardRepository.parseMaxSpeedKmh("30 mph"))
        assertEquals(50, com.example.navigation.RoadHazardRepository.parseMaxSpeedKmh("VN:urban"))
        assertEquals("←", RepiBandProtocol.ManeuverType.TURN_LEFT.watchSymbol)
        assertEquals("→", RepiBandProtocol.ManeuverType.TURN_RIGHT.watchSymbol)
        assertEquals("Rẽ trái", RepiBandProtocol.ManeuverType.TURN_LEFT.shortLabel)
        assertEquals("Rẽ phải", RepiBandProtocol.ManeuverType.TURN_RIGHT.shortLabel)
        assertEquals("Quay đầu", RepiBandProtocol.ManeuverType.U_TURN.shortLabel)
        assertEquals("Vào vòng xuyến", RepiBandProtocol.ManeuverType.ROUNDABOUT.shortLabel)
        assertEquals("Đã đến nơi", RepiBandProtocol.ManeuverType.ARRIVE.shortLabel)
    }

    @Test
    fun vietmapBridge_parsesVietnameseAlertsAndFiltersPackages() {
        assertTrue(com.example.service.VietmapBridge.isVietmapPackage("vn.vietmap.vietmaplive"))
        assertTrue(com.example.service.VietmapBridge.isVietmapPackage("com.wynauto.wyn"))
        assertTrue(!com.example.service.VietmapBridge.isVietmapPackage("com.google.android.apps.maps"))
        assertTrue(!com.example.service.VietmapBridge.isVietmapPackage("com.aistudio.applet.tozpuj"))

        val cam = com.example.service.VietmapBridge.parseAlert(
            "Phía trước 250m có camera phạt nguội",
            "Tốc độ tối đa 60 km/h"
        )
        assertTrue(cam.isCameraWarning)
        assertEquals(250, cam.distanceMeters)
        assertEquals(60, cam.speedLimitKmh)

        val turn = com.example.service.VietmapBridge.parseAlert(
            "Rẽ trái sau 120m",
            "Vào đường Lê Lợi"
        )
        assertEquals(RepiBandProtocol.ManeuverType.TURN_LEFT, turn.maneuver)
        assertEquals(120, turn.distanceMeters)

        val speed = com.example.service.VietmapBridge.parseAlert(
            "Quá tốc độ 65/50",
            "Đường Võ Văn Kiệt"
        )
        assertTrue(speed.isSpeedWarning)
        assertEquals(65, speed.currentSpeedKmh)
        assertEquals(50, speed.speedLimitKmh)
    }

    @Test
    fun esp32StreamConfig_andTileLayers_areValid() {
        val portrait = com.example.esp32.Esp32StreamConfig(
            host = " http://192.168.137.42:9090/frame ",
            port = 8080,
            landscape = false
        )
        assertEquals("192.168.137.42", portrait.normalizedHost())
        assertEquals("http://192.168.137.42:8080/frame", portrait.frameUrl())
        assertEquals("http://192.168.137.42:8080/ping", portrait.pingUrl())
        assertEquals(240, portrait.frameWidth)
        assertEquals(320, portrait.frameHeight)

        val landscape = com.example.esp32.Esp32StreamConfig(
            host = "  ",
            port = 99999,
            landscape = true
        )
        assertEquals("192.168.4.1", landscape.normalizedHost())
        assertEquals(65535, landscape.safePort())
        assertEquals(320, landscape.frameWidth)
        assertEquals(240, landscape.frameHeight)

        val satLayers = com.example.ui.components.TileLayer.activeLayersFor(
            com.example.ui.components.MapTileStyle.SATELLITE
        )
        assertEquals(3, satLayers.size)
        val stdLayers = com.example.ui.components.TileLayer.activeLayersFor(
            com.example.ui.components.MapTileStyle.STANDARD
        )
        assertEquals(1, stdLayers.size)
    }

    @Test
    fun routeGeometryUtils_computesOffRouteDistanceAccurately() {
        val route = listOf(
            LatLngPoint(10.7760, 106.7000),
            LatLngPoint(10.7760, 106.7050),
            LatLngPoint(10.7800, 106.7050)
        )

        // Point directly on first segment
        val onRoute = LatLngPoint(10.7760, 106.7025)
        assertTrue(com.example.navigation.RouteGeometryUtils.distancePointToPolylineMeters(onRoute, route) < 1.0)

        // Point ~111m north of first segment -> should trigger off-route (> 45m)
        val offRoute = LatLngPoint(10.7770, 106.7025)
        val dist = com.example.navigation.RouteGeometryUtils.distancePointToPolylineMeters(offRoute, route)
        assertTrue("Expected ~111m off-route, got $dist", dist in 105.0..118.0)

        // Empty polyline returns 0
        assertEquals(0.0, com.example.navigation.RouteGeometryUtils.distancePointToPolylineMeters(onRoute, emptyList()), 0.001)
    }

    @Test
    fun esp32BleProvisioner_parsesStatusPayloads() {
        val connected = com.example.esp32.Esp32BleProvisioner.parseStatusPayload("CONNECTED|192.168.43.25|8080")
        assertEquals(com.example.esp32.Esp32WifiProvisionPhase.CONNECTED, connected.phase)
        assertEquals("192.168.43.25", connected.ipAddress)
        assertEquals(8080, connected.port)

        val connecting = com.example.esp32.Esp32BleProvisioner.parseStatusPayload("CONNECTING|Redmi_Hotspot|8080")
        assertEquals(com.example.esp32.Esp32WifiProvisionPhase.CONNECTING, connecting.phase)
        assertEquals("Redmi_Hotspot", connecting.detail)
        assertEquals(null, connecting.ipAddress)

        val failed = com.example.esp32.Esp32BleProvisioner.parseStatusPayload("FAILED|WrongWifi|8081")
        assertEquals(com.example.esp32.Esp32WifiProvisionPhase.FAILED, failed.phase)
        assertEquals(8081, failed.port)
    }

    @Test
    fun esp32DisplayMode_fromId_mapsCorrectly() {
        assertEquals(
            com.example.esp32.Esp32DisplayMode.MAP,
            com.example.esp32.Esp32DisplayMode.fromId("map")
        )
        assertEquals(
            com.example.esp32.Esp32DisplayMode.SIMPLE_HUD,
            com.example.esp32.Esp32DisplayMode.fromId("simple_hud")
        )
        assertEquals(
            com.example.esp32.Esp32DisplayMode.MAP,
            com.example.esp32.Esp32DisplayMode.fromId(null)
        )
    }

    @Test
    fun customHazardPin_supportsRangesDirectionsAndEndLimit() {
        // 40-40 speed zone with extra speed camera
        val pin4040 = com.example.data.CustomHazardPin(
            id = -1L,
            type = com.example.data.CustomHazardType.SPEED_LIMIT_SIGN,
            lat = 10.77,
            lng = 106.70,
            maxSpeedKmh = 40,
            rangeStartSpeedKmh = 40,
            direction = com.example.data.TravelDirection.OUTBOUND,
            headingDeg = 90f,
            extraSigns = listOf(com.example.data.CustomHazardType.SPEED_CAMERA),
            note = "Cầu Sài Gòn"
        )
        assertEquals("40-40", pin4040.speedDisplayLabel)
        assertEquals(40, pin4040.effectiveLimitKmh)
        assertTrue(pin4040.hasCamera)
        assertTrue(pin4040.toTrafficCameraHazard() != null)
        assertEquals("40-40", pin4040.toRouteSpeedSign()?.displayLabel)
        assertEquals("Chiều đi", pin4040.toRouteSpeedSign()?.directionLabel)

        // 40-60 speed band
        val pin4060 = pin4040.copy(maxSpeedKmh = 60, rangeStartSpeedKmh = 40)
        assertEquals("40-60", pin4060.speedDisplayLabel)
        assertEquals(60, pin4060.effectiveLimitKmh)

        // End of speed limit sign
        val endPin = com.example.data.CustomHazardPin(
            id = -2L,
            type = com.example.data.CustomHazardType.END_SPEED_LIMIT,
            lat = 10.78,
            lng = 106.71,
            direction = com.example.data.TravelDirection.RETURN,
            headingDeg = 270f
        )
        assertEquals("HẾT", endPin.speedDisplayLabel)
        assertTrue(endPin.hasEndSpeedLimit)
        assertTrue(endPin.toRouteSpeedSign()?.isEndLimit == true)

        // Direction matcher: outbound 90° matches 120° (diff 30°), rejects opposite 270° (diff 180°)
        assertTrue(
            com.example.data.TravelDirectionMatcher.matches(
                com.example.data.TravelDirection.OUTBOUND, 90f, 120f
            )
        )
        assertTrue(
            !com.example.data.TravelDirectionMatcher.matches(
                com.example.data.TravelDirection.OUTBOUND, 90f, 270f
            )
        )
        assertTrue(
            com.example.data.TravelDirectionMatcher.matches(
                com.example.data.TravelDirection.BOTH, 90f, 270f
            )
        )
        assertTrue(
            com.example.data.TravelDirectionMatcher.matches(
                com.example.data.TravelDirection.RETURN, 270f, null
            )
        )
    }
}
