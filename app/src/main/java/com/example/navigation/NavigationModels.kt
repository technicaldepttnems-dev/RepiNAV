package com.example.navigation

import com.example.ble.RepiBandProtocol
import com.example.data.CustomHazardPin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLngPoint(
    val lat: Double,
    val lng: Double
) {
    fun distanceMetersTo(other: LatLngPoint): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(other.lat - lat)
        val dLng = Math.toRadians(other.lng - lng)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }
}

data class PlaceSearchResult(
    val displayName: String,
    val shortName: String,
    val location: LatLngPoint
)

data class RouteStep(
    val index: Int,
    val maneuver: RepiBandProtocol.ManeuverType,
    val instruction: String,
    val streetName: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val maneuverLocation: LatLngPoint
)

data class ActiveRoute(
    val originName: String,
    val destinationName: String,
    val profile: String,
    val totalDistanceMeters: Double,
    val totalDurationSeconds: Double,
    val steps: List<RouteStep>,
    val geometry: List<LatLngPoint>
)

data class NavigationUiState(
    val activeRoute: ActiveRoute? = null,
    val currentStepIndex: Int = 0,
    val currentManeuver: RepiBandProtocol.ManeuverType = RepiBandProtocol.ManeuverType.STRAIGHT,
    val currentInstruction: String = "Sẵn sàng dẫn đường từng chặng",
    val currentStreet: String = "Chọn điểm đến và kết nối ESP32 Live Map",
    val distanceToNextTurnMeters: Int = 0,
    val remainingDistanceMeters: Int = 0,
    val etaMinutes: Int = 0,
    val currentSpeedKmh: Int = 0,
    val roadSpeedLimitKmh: Int? = null,
    val speedLimitRoadName: String? = null,
    val activeSpeedRangeLabel: String? = null,
    val activeZoneDirectionLabel: String? = null,
    val activeZoneSigns: List<String> = emptyList(),
    val isCustomSpeedZoneActive: Boolean = false,
    val recentlyEndedLimitText: String? = null,
    val isOverSpeedLimit: Boolean = false,
    val currentBearingDeg: Float? = null,
    val nearbyCameras: List<TrafficCameraHazard> = emptyList(),
    val routeCameras: List<TrafficCameraHazard> = emptyList(),
    val routeSpeedSigns: List<RouteSpeedSign> = emptyList(),
    val customHazards: List<CustomHazardPin> = emptyList(),
    val nearestCamera: TrafficCameraHazard? = null,
    val nearestCameraDistanceMeters: Int? = null,
    val isFetchingHazards: Boolean = false,
    val alertStage: RepiBandProtocol.AlertStage = RepiBandProtocol.AlertStage.CRUISE,
    val nextStepPreview: RouteStep? = null,
    val isNavigating: Boolean = false,
    val isSimulating: Boolean = false,
    val isLoadingRoute: Boolean = false,
    val isRerouting: Boolean = false,
    val offRouteDistanceMeters: Int = 0,
    val currentLocation: LatLngPoint? = null,
    val gpsStatusText: String = "Đang chờ tín hiệu GPS",
    val errorMessage: String? = null
) {
    val allCameras: List<TrafficCameraHazard>
        get() = (customHazards.mapNotNull { it.toTrafficCameraHazard() } + routeCameras + nearbyCameras)
            .distinctBy { it.id }

    val allSpeedSigns: List<RouteSpeedSign>
        get() = (customHazards.mapNotNull { it.toRouteSpeedSign() } + routeSpeedSigns)
            .distinctBy { it.id }

    val customHazardIds: Set<Long>
        get() = customHazards.mapTo(mutableSetOf()) { it.id }
}

object DistanceFormatter {
    fun format(meters: Int, metric: Boolean): String {
        val safe = meters.coerceAtLeast(0)
        return if (metric) {
            if (safe < 1000) "${safe}m" else String.format("%.1f km", safe / 1000.0)
        } else {
            val feet = (safe * 3.28084).roundToInt()
            if (feet < 1000) "$feet ft" else String.format("%.1f mi", safe / 1609.34)
        }
    }
}

object RouteGeometryUtils {
    /**
     * Computes the minimum surface distance (in meters) from [point] to the closest segment
     * of [polyline] using a fast local equirectangular projection.
     */
    fun distancePointToPolylineMeters(point: LatLngPoint, polyline: List<LatLngPoint>): Double {
        if (polyline.isEmpty()) return 0.0
        if (polyline.size == 1) return point.distanceMetersTo(polyline.first())

        val cosLat = cos(Math.toRadians(point.lat))
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cosLat.coerceAtLeast(0.01)

        var minDist = Double.MAX_VALUE
        for (i in 0 until polyline.lastIndex) {
            val a = polyline[i]
            val b = polyline[i + 1]

            val ax = (a.lng - point.lng) * metersPerDegLng
            val ay = (a.lat - point.lat) * metersPerDegLat
            val bx = (b.lng - point.lng) * metersPerDegLng
            val by = (b.lat - point.lat) * metersPerDegLat

            val abx = bx - ax
            val aby = by - ay
            val abLenSq = abx * abx + aby * aby
            val dist = if (abLenSq < 1e-6) {
                sqrt(ax * ax + ay * ay)
            } else {
                // Project origin (point) onto segment AB, clamped to [0, 1]
                val t = (-(ax * abx + ay * aby) / abLenSq).coerceIn(0.0, 1.0)
                val cx = ax + t * abx
                val cy = ay + t * aby
                sqrt(cx * cx + cy * cy)
            }
            if (dist < minDist) {
                minDist = dist
            }
        }
        return if (minDist == Double.MAX_VALUE) 0.0 else minDist
    }
}
