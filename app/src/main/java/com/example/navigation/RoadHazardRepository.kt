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

data class RoadHazardSnapshot(
    val speedLimitKmh: Int?,
    val speedLimitRoadName: String?,
    val cameras: List<TrafficCameraHazard>,
    val fetchedAtLocation: LatLngPoint
)

/**
 * Fetches real road speed limits (`maxspeed`) and mapped speed/traffic enforcement cameras
 * (`highway=speed_camera`, `enforcement=maxspeed|traffic_signals`) from OpenStreetMap Overpass API.
 */
class RoadHazardRepository {

    private val okHttpClient: OkHttpClient by lazy {
        val logger = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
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
                        tags["enforcement"] == "traffic_signals" -> "Red-Light Camera"
                        tags["highway"] == "speed_camera" || tags["enforcement"] == "maxspeed" -> "Speed Camera"
                        else -> "Enforcement Camera"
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
                        val name = tags["name"] ?: tags["ref"] ?: "Current road"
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
