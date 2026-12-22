package com.example.navigation

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.POST
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@JsonClass(generateAdapter = true)
data class OverpassResponse(
    @Json(name = "elements") val elements: List<OverpassElementDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class OverpassElementDto(
    @Json(name = "type") val type: String = "",
    @Json(name = "id") val id: Long = 0L,
    @Json(name = "lat") val lat: Double? = null,
    @Json(name = "lon") val lon: Double? = null,
    @Json(name = "center") val center: OverpassCenterDto? = null,
    @Json(name = "tags") val tags: Map<String, String> = emptyMap()
)

@JsonClass(generateAdapter = true)
data class OverpassCenterDto(
    @Json(name = "lat") val lat: Double,
    @Json(name = "lon") val lon: Double
)

interface OverpassApi {
    @FormUrlEncoded
    @POST("api/interpreter")
    suspend fun query(@Field("data") data: String): OverpassResponse
}

data class TrafficCameraHazard(
    val id: Long,
    val location: LatLngPoint,
    val typeLabel: String,
    val maxSpeedKmh: Int?
)

data class RoadSpeedSegment(
    val roadName: String,
    val maxSpeedKmh: Int,
    val center: LatLngPoint
)

data class RouteSpeedSign(
    val id: Long,
    val location: LatLngPoint,
    val maxSpeedKmh: Int,
    val roadName: String,
    val isExplicitSignNode: Boolean = false,
    val displayLabel: String? = null,
    val isEndLimit: Boolean = false,
    val directionLabel: String? = null
)

data class RouteHazardPack(
    val speedSigns: List<RouteSpeedSign>,
    val cameras: List<TrafficCameraHazard>
)

data class RoadHazardSnapshot(
    val speedLimitKmh: Int?,
    val speedLimitRoadName: String?,
    val cameras: List<TrafficCameraHazard>,
    val fetchedAtLocation: LatLngPoint
)

/**
 * Fetches real road speed limits (`maxspeed`), explicit speed signs (`traffic_sign`),
 * and mapped speed/traffic enforcement cameras (`highway=speed_camera`, `enforcement=maxspeed|traffic_signals`)
 * from OpenStreetMap Overpass API.
 */
class RoadHazardRepository {

    private val okHttpClient: OkHttpClient by lazy {
        val logger = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "RepiNav-Android/1.0")
                    .build()
                chain.proceed(req)
            }
            .addInterceptor(logger)
            .build()
    }

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()
    }

    private val overpassApi: OverpassApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://overpass-api.de/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(OverpassApi::class.java)
    }

    suspend fun fetchNearbyHazards(
        location: LatLngPoint,
        cameraRadiusMeters: Int = 2000
    ): Result<RoadHazardSnapshot> {
        return runCatching {
            val query = buildString {
                append("[out:json][timeout:10];")
                append("(")
                append("node[\"highway\"=\"speed_camera\"](around:$cameraRadiusMeters,${location.lat},${location.lng});")
                append("node[\"enforcement\"~\"maxspeed|traffic_signals\"](around:$cameraRadiusMeters,${location.lat},${location.lng});")
                append("way[\"highway\"][\"maxspeed\"](around:120,${location.lat},${location.lng});")
                append(");")
                append("out body center;")
            }

            val response = overpassApi.query(query)
            val cameras = mutableListOf<TrafficCameraHazard>()
            val speedSegments = mutableListOf<RoadSpeedSegment>()

            for (el in response.elements) {
                val lat = el.lat ?: el.center?.lat ?: continue
                val lon = el.lon ?: el.center?.lon ?: continue
                val point = LatLngPoint(lat, lon)
                val tags = el.tags

                val isCamera = tags["highway"] == "speed_camera" ||
                    tags["enforcement"] == "maxspeed" ||
                    tags["enforcement"] == "traffic_signals"

                if (isCamera) {
                    val camLabel = when {
                        tags["enforcement"] == "traffic_signals" -> "Camera đèn đỏ"
                        tags["highway"] == "speed_camera" || tags["enforcement"] == "maxspeed" -> "Camera phạt nguội"
                        else -> "Camera giám sát"
                    }
                    val camLimit = parseMaxSpeedKmh(tags["maxspeed"])
                    cameras.add(
                        TrafficCameraHazard(
                            id = el.id,
                            location = point,
                            typeLabel = camLabel,
                            maxSpeedKmh = camLimit
                        )
                    )
                } else if (el.type == "way" && tags.containsKey("maxspeed")) {
                    val parsedLimit = parseMaxSpeedKmh(tags["maxspeed"])
                    if (parsedLimit != null) {
                        val name = tags["name"] ?: tags["ref"] ?: "Đoạn đường hiện tại"
                        speedSegments.add(
                            RoadSpeedSegment(
                                roadName = name,
                                maxSpeedKmh = parsedLimit,
                                center = point
                            )
                        )
                    }
                }
            }

            val closestSegment = speedSegments.minByOrNull { it.center.distanceMetersTo(location) }
            val sortedCameras = cameras.distinctBy { it.id }
                .sortedBy { it.location.distanceMetersTo(location) }

            RoadHazardSnapshot(
                speedLimitKmh = closestSegment?.maxSpeedKmh,
                speedLimitRoadName = closestSegment?.roadName,
                cameras = sortedCameras,
                fetchedAtLocation = location
            )
        }
    }

    suspend fun fetchRouteHazards(routeGeometry: List<LatLngPoint>): Result<RouteHazardPack> {
        return runCatching {
            if (routeGeometry.isEmpty()) {
                return@runCatching RouteHazardPack(emptyList(), emptyList())
            }

            val sampled = downsamplePolyline(routeGeometry, maxPoints = 36)
            val polyCoords = sampled.joinToString(",") { pt ->
                String.format(java.util.Locale.US, "%.5f,%.5f", pt.lat, pt.lng)
            }

            val query = buildString {
                append("[out:json][timeout:15];")
                append("(")
                append("node[\"highway\"=\"speed_camera\"](around:180,$polyCoords);")
                append("node[\"enforcement\"~\"maxspeed|traffic_signals|speed\"](around:180,$polyCoords);")
                append("node[\"traffic_sign\"~\"maxspeed|city_limit|P.127\"](around:120,$polyCoords);")
                append("node[\"maxspeed\"](around:120,$polyCoords);")
                append("way[\"highway\"][\"maxspeed\"](around:75,$polyCoords);")
                append(");")
                append("out body center;")
            }

            val response = overpassApi.query(query)
            val rawCameras = mutableListOf<TrafficCameraHazard>()
            val rawSigns = mutableListOf<Pair<Int, RouteSpeedSign>>()

            fun closestVertexIndex(point: LatLngPoint): Int {
                var bestIdx = 0
                var bestDist = Double.MAX_VALUE
                routeGeometry.forEachIndexed { idx, v ->
                    val d = v.distanceMetersTo(point)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = idx
                    }
                }
                return bestIdx
            }

            for (el in response.elements) {
                val lat = el.lat ?: el.center?.lat ?: continue
                val lon = el.lon ?: el.center?.lon ?: continue
                val point = LatLngPoint(lat, lon)
                val tags = el.tags

                val isCamera = tags["highway"] == "speed_camera" ||
                    tags["enforcement"] == "maxspeed" ||
                    tags["enforcement"] == "traffic_signals" ||
                    tags["enforcement"] == "speed"

                if (isCamera) {
                    val camLabel = when {
                        tags["enforcement"] == "traffic_signals" -> "Camera đèn đỏ"
                        tags["highway"] == "speed_camera" ||
                            tags["enforcement"] == "maxspeed" ||
                            tags["enforcement"] == "speed" -> "Camera phạt nguội"
                        else -> "Camera giám sát"
                    }
                    val camLimit = parseMaxSpeedKmh(tags["maxspeed"])
                    rawCameras.add(
                        TrafficCameraHazard(
                            id = el.id,
                            location = point,
                            typeLabel = camLabel,
                            maxSpeedKmh = camLimit
                        )
                    )
                } else {
                    val limit = parseMaxSpeedKmh(tags["maxspeed"])
                        ?: parseMaxSpeedKmh(tags["traffic_sign"])
                    if (limit != null) {
                        val isNodeSign = el.type == "node"
                        val roadName = tags["name"] ?: tags["ref"] ?: "Khu vực tốc độ"
                        val routeIdx = closestVertexIndex(point)
                        rawSigns.add(
                            routeIdx to RouteSpeedSign(
                                id = el.id,
                                location = point,
                                maxSpeedKmh = limit,
                                roadName = roadName,
                                isExplicitSignNode = isNodeSign
                            )
                        )
                    }
                }
            }

            // Order signs along the route and deduplicate repetitive way segments of the same speed
            val orderedSigns = rawSigns.sortedWith(
                compareBy<Pair<Int, RouteSpeedSign>> { it.first }
                    .thenByDescending { it.second.isExplicitSignNode }
            ).map { it.second }

            val filteredSigns = mutableListOf<RouteSpeedSign>()
            for (sign in orderedSigns) {
                val duplicateNearby = filteredSigns.any { existing ->
                    val dist = existing.location.distanceMetersTo(sign.location)
                    if (sign.isExplicitSignNode && existing.isExplicitSignNode) {
                        dist < 120.0
                    } else if (existing.maxSpeedKmh == sign.maxSpeedKmh) {
                        dist < 380.0
                    } else {
                        dist < 75.0
                    }
                }
                if (!duplicateNearby) {
                    filteredSigns.add(sign)
                }
            }

            val dedupCameras = rawCameras.distinctBy { it.id }
                .sortedBy { closestVertexIndex(it.location) }

            RouteHazardPack(
                speedSigns = filteredSigns,
                cameras = dedupCameras
            )
        }
    }

    private fun downsamplePolyline(points: List<LatLngPoint>, maxPoints: Int): List<LatLngPoint> {
        if (points.size <= maxPoints) return points
        val result = ArrayList<LatLngPoint>(maxPoints)
        val step = (points.size - 1).toDouble() / (maxPoints - 1)
        for (i in 0 until maxPoints) {
            val idx = (i * step).roundToInt().coerceIn(0, points.lastIndex)
            result.add(points[idx])
        }
        return result.distinct()
    }

    companion object {
        fun parseMaxSpeedKmh(raw: String?): Int? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim().lowercase()
            if (trimmed.contains("mph")) {
                val digits = trimmed.substringBefore("mph").trim().toDoubleOrNull() ?: return null
                return (digits * 1.60934).roundToInt().takeIf { it in 5..200 }
            }
            val numeric = Regex("(\\d+)").find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (numeric != null && numeric in 5..200) return numeric

            return when {
                trimmed.endsWith(":urban") -> 50
                trimmed.endsWith(":rural") -> 80
                trimmed.endsWith(":motorway") -> 100
                trimmed.endsWith(":living_street") -> 20
                else -> null
            }
        }
    }
}
