package com.example.navigation

import com.example.ble.RepiBandProtocol
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class NominatimPlaceDto(
    @Json(name = "display_name") val displayName: String,
    @Json(name = "lat") val lat: String,
    @Json(name = "lon") val lon: String
)

@JsonClass(generateAdapter = true)
data class OsrmRouteResponse(
    @Json(name = "code") val code: String,
    @Json(name = "routes") val routes: List<OsrmRouteDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class OsrmRouteDto(
    @Json(name = "distance") val distance: Double,
    @Json(name = "duration") val duration: Double,
    @Json(name = "geometry") val geometry: OsrmGeometryDto? = null,
    @Json(name = "legs") val legs: List<OsrmLegDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class OsrmGeometryDto(
    @Json(name = "coordinates") val coordinates: List<List<Double>> = emptyList()
)

@JsonClass(generateAdapter = true)
data class OsrmLegDto(
    @Json(name = "steps") val steps: List<OsrmStepDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class OsrmStepDto(
    @Json(name = "distance") val distance: Double,
    @Json(name = "duration") val duration: Double,
    @Json(name = "name") val name: String = "",
    @Json(name = "maneuver") val maneuver: OsrmManeuverDto
)

@JsonClass(generateAdapter = true)
data class OsrmManeuverDto(
    @Json(name = "type") val type: String = "turn",
    @Json(name = "modifier") val modifier: String? = null,
    @Json(name = "location") val location: List<Double> = emptyList(),
    @Json(name = "exit") val exit: Int? = null
)

interface NominatimApi {
    @GET("search")
    suspend fun searchPlaces(
        @Query("q") query: String,
        @Query("format") format: String = "json",
        @Query("limit") limit: Int = 5
    ): List<NominatimPlaceDto>

    @GET("reverse")
    suspend fun reverseGeocode(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("format") format: String = "json"
    ): NominatimPlaceDto
}

interface OsrmApi {
    @GET("route/v1/{profile}/{coordinates}")
    suspend fun getRoute(
        @Path("profile") profile: String,
        @Path("coordinates") coordinates: String,
        @Query("steps") steps: Boolean = true,
        @Query("overview") overview: String = "simplified",
        @Query("geometries") geometries: String = "geojson"
    ): OsrmRouteResponse
}

class RoutingRepository {

    private val okHttpClient: OkHttpClient by lazy {
        val logger = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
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

    private val nominatimApi: NominatimApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://nominatim.openstreetmap.org/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(NominatimApi::class.java)
    }

    private val osrmApi: OsrmApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://router.project-osrm.org/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(OsrmApi::class.java)
    }

    suspend fun searchDestination(query: String): Result<List<PlaceSearchResult>> {
        return runCatching {
            val trimmed = query.trim()
            if (trimmed.length < 2) return@runCatching emptyList()
            nominatimApi.searchPlaces(trimmed).mapNotNull { dto ->
                val lat = dto.lat.toDoubleOrNull()
                val lon = dto.lon.toDoubleOrNull()
                if (lat == null || lon == null) null
                else {
                    val short = dto.displayName.split(",").take(2).joinToString(",").trim()
                    PlaceSearchResult(
                        displayName = dto.displayName,
                        shortName = short.ifBlank { dto.displayName },
                        location = LatLngPoint(lat, lon)
                    )
                }
            }
        }
    }

    suspend fun reverseGeocode(point: LatLngPoint): Result<PlaceSearchResult> {
        return runCatching {
            val dto = nominatimApi.reverseGeocode(lat = point.lat, lon = point.lng)
            val lat = dto.lat.toDoubleOrNull() ?: point.lat
            val lon = dto.lon.toDoubleOrNull() ?: point.lng
            val short = dto.displayName.split(",").take(2).joinToString(",").trim()
            PlaceSearchResult(
                displayName = dto.displayName,
                shortName = short.ifBlank { String.format("%.5f, %.5f", lat, lon) },
                location = LatLngPoint(lat, lon)
            )
        }
    }

    suspend fun fetchRoute(
        origin: LatLngPoint,
        originName: String,
        destination: LatLngPoint,
        destinationName: String,
        profile: String
    ): Result<ActiveRoute> {
        return runCatching {
            val osrmProfile = when (profile.lowercase()) {
                "cycling", "bike" -> "bike"
                "walking", "foot" -> "foot"
                else -> "car"
            }
            val coords = "${origin.lng},${origin.lat};${destination.lng},${destination.lat}"
            val response = osrmApi.getRoute(profile = osrmProfile, coordinates = coords)
            val route = response.routes.firstOrNull()
                ?: error("No route found between origin and destination.")

            val leg = route.legs.firstOrNull()
                ?: error("Route contains no navigation steps.")

            val steps = leg.steps.mapIndexed { idx, step ->
                val maneuver = mapOsrmManeuver(step.maneuver.type, step.maneuver.modifier)
                val loc = if (step.maneuver.location.size >= 2) {
                    LatLngPoint(step.maneuver.location[1], step.maneuver.location[0])
                } else {
                    origin
                }
                val street = step.name.ifBlank {
                    if (maneuver == RepiBandProtocol.ManeuverType.ARRIVE) destinationName else "Unnamed road"
                }
                val instruction = buildInstructionText(maneuver, street, step.maneuver.exit)
                RouteStep(
                    index = idx,
                    maneuver = maneuver,
                    instruction = instruction,
                    streetName = street,
                    distanceMeters = step.distance,
                    durationSeconds = step.duration,
                    maneuverLocation = loc
                )
            }

            val geometry = route.geometry?.coordinates?.mapNotNull { pt ->
                if (pt.size >= 2) LatLngPoint(pt[1], pt[0]) else null
            }.orEmpty()

            ActiveRoute(
                originName = originName,
                destinationName = destinationName,
                profile = osrmProfile,
                totalDistanceMeters = route.distance,
                totalDurationSeconds = route.duration,
                steps = steps,
                geometry = geometry
            )
        }
    }

    companion object {
        fun mapOsrmManeuver(type: String, modifier: String?): RepiBandProtocol.ManeuverType {
            val t = type.lowercase()
            val m = modifier?.lowercase().orEmpty()
            return when {
                t == "arrive" -> RepiBandProtocol.ManeuverType.ARRIVE
                t == "roundabout" || t == "rotary" || t == "roundabout turn" ->
                    RepiBandProtocol.ManeuverType.ROUNDABOUT
                t == "merge" -> RepiBandProtocol.ManeuverType.MERGE
                m == "uturn" -> RepiBandProtocol.ManeuverType.U_TURN
                m == "sharp left" -> RepiBandProtocol.ManeuverType.SHARP_LEFT
                m == "slight left" -> RepiBandProtocol.ManeuverType.SLIGHT_LEFT
                m == "left" -> RepiBandProtocol.ManeuverType.TURN_LEFT
                m == "sharp right" -> RepiBandProtocol.ManeuverType.SHARP_RIGHT
                m == "slight right" -> RepiBandProtocol.ManeuverType.SLIGHT_RIGHT
                m == "right" -> RepiBandProtocol.ManeuverType.TURN_RIGHT
                else -> RepiBandProtocol.ManeuverType.STRAIGHT
            }
        }

        private fun buildInstructionText(
            maneuver: RepiBandProtocol.ManeuverType,
            street: String,
            exit: Int?
        ): String {
            return when (maneuver) {
                RepiBandProtocol.ManeuverType.ARRIVE -> "Arrive at $street"
                RepiBandProtocol.ManeuverType.ROUNDABOUT -> {
                    if (exit != null) "Take exit $exit onto $street" else "Enter roundabout onto $street"
                }
                RepiBandProtocol.ManeuverType.STRAIGHT -> "Continue on $street"
                else -> "${maneuver.shortLabel} onto $street"
            }
        }
    }
}
