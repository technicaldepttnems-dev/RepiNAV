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
    val currentStreet: String = "Kết nối Repi Band và chọn điểm đến",
    val distanceToNextTurnMeters: Int = 0,
    val remainingDistanceMeters: Int = 0,
    val etaMinutes: Int = 0,
    val currentSpeedKmh: Int = 0,
    val roadSpeedLimitKmh: Int? = null,
    val speedLimitRoadName: String? = null,
    val isOverSpeedLimit: Boolean = false,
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
