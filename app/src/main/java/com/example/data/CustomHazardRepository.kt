package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.navigation.LatLngPoint
import com.example.navigation.RouteSpeedSign
import com.example.navigation.TrafficCameraHazard
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.customHazardsDataStore by preferencesDataStore(name = "repinav_custom_hazards")

enum class TravelDirection(val labelVi: String, val shortLabel: String) {
    BOTH("Cả 2 chiều", "2 chiều"),
    OUTBOUND("Chiều đi", "Chiều đi"),
    RETURN("Chiều về", "Chiều về")
}

enum class CustomHazardType(val labelVi: String, val shortLabel: String) {
    SPEED_CAMERA("Camera phạt nguội", "Cam phạt"),
    RED_LIGHT_CAMERA("Camera đèn đỏ", "Cam đèn đỏ"),
    SPEED_LIMIT_SIGN("Biển tốc độ", "Tốc độ"),
    END_SPEED_LIMIT("Hết giới hạn", "Hết GH"),
    URBAN_AREA("Khu dân cư", "Khu DC"),
    END_URBAN_AREA("Hết khu dân cư", "Hết KDC"),
    NO_OVERTAKING("Cấm vượt", "Cấm vượt"),
    END_NO_OVERTAKING("Hết cấm vượt", "Hết cấm vượt"),
    DANGER_SIGN("Nguy hiểm / Trường học", "Nguy hiểm");

    val isCamera: Boolean
        get() = this == SPEED_CAMERA || this == RED_LIGHT_CAMERA

    val isEndSpeedSign: Boolean
        get() = this == END_SPEED_LIMIT || this == END_URBAN_AREA
}

object TravelDirectionMatcher {
    /**
     * Shortest angular difference between two headings in degrees [0..180].
     */
    fun angleDiffDeg(a: Float, b: Float): Float {
        val diff = ((a - b + 540f) % 360f) - 180f
        return kotlin.math.abs(diff)
    }

    /**
     * Returns true when a user travelling at [userHeadingDeg] matches a sign configured with
     * [direction] and optional [signHeadingDeg]. When either heading is unknown, returns true
     * so alerts still trigger safely.
     */
    fun matches(
        direction: TravelDirection,
        signHeadingDeg: Float?,
        userHeadingDeg: Float?
    ): Boolean {
        if (direction == TravelDirection.BOTH) return true
        if (signHeadingDeg == null || userHeadingDeg == null) return true
        return angleDiffDeg(userHeadingDeg, signHeadingDeg) <= 85f
    }

    /**
     * Normalizes any degree value into [0..360).
     */
    fun normalizeHeading(deg: Float): Float = ((deg % 360f) + 360f) % 360f
}

@JsonClass(generateAdapter = true)
data class CustomHazardPin(
    val id: Long,
    val type: CustomHazardType,
    val lat: Double,
    val lng: Double,
    val maxSpeedKmh: Int? = null,
    val rangeStartSpeedKmh: Int? = null,
    val direction: TravelDirection = TravelDirection.BOTH,
    val headingDeg: Float? = null,
    val extraSigns: List<CustomHazardType> = emptyList(),
    val note: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val location: LatLngPoint
        get() = LatLngPoint(lat, lng)

    val allSignTypes: List<CustomHazardType>
        get() = (listOf(type) + extraSigns).distinct()

    val hasCamera: Boolean
        get() = allSignTypes.any { it.isCamera }

    val hasSpeedLimit: Boolean
        get() = allSignTypes.contains(CustomHazardType.SPEED_LIMIT_SIGN) ||
            allSignTypes.contains(CustomHazardType.URBAN_AREA)

    val hasEndSpeedLimit: Boolean
        get() = allSignTypes.any { it.isEndSpeedSign }

    /**
     * Compact label for speed range zones such as "40-40", "40-60", or single "60".
     */
    val speedDisplayLabel: String?
        get() {
            if (hasEndSpeedLimit && !hasSpeedLimit) return "HẾT"
            val max = maxSpeedKmh ?: return null
            val start = rangeStartSpeedKmh
            return if (start != null && start > 0) "$start-$max" else max.toString()
        }

    /**
     * Effective upper enforcement limit in km/h (used for overspeed neon flashing alerts).
     */
    val effectiveLimitKmh: Int?
        get() = when {
            maxSpeedKmh != null -> maxSpeedKmh
            allSignTypes.contains(CustomHazardType.URBAN_AREA) -> 50
            else -> null
        }

    fun toTrafficCameraHazard(): TrafficCameraHazard? {
        if (!hasCamera) return null
        val camType = allSignTypes.firstOrNull { it.isCamera } ?: return null
        val label = when (camType) {
            CustomHazardType.RED_LIGHT_CAMERA -> "Camera đèn đỏ (Tự lưu)"
            else -> "Camera phạt nguội (Tự lưu)"
        }
        return TrafficCameraHazard(
            id = id,
            location = location,
            typeLabel = label,
            maxSpeedKmh = maxSpeedKmh
        )
    }

    fun toRouteSpeedSign(): RouteSpeedSign? {
        if (hasEndSpeedLimit && !hasSpeedLimit) {
            return RouteSpeedSign(
                id = id,
                location = location,
                maxSpeedKmh = 0,
                roadName = note.ifBlank { type.labelVi },
                isExplicitSignNode = true,
                displayLabel = "HẾT",
                isEndLimit = true,
                directionLabel = if (direction != TravelDirection.BOTH) direction.shortLabel else null
            )
        }
        val speed = effectiveLimitKmh ?: return null
        if (!hasSpeedLimit) return null
        val name = note.ifBlank {
            if (allSignTypes.contains(CustomHazardType.URBAN_AREA)) "Khu dân cư" else "Biển tốc độ tự lưu"
        }
        return RouteSpeedSign(
            id = id,
            location = location,
            maxSpeedKmh = speed,
            roadName = name,
            isExplicitSignNode = true,
            displayLabel = speedDisplayLabel,
            isEndLimit = false,
            directionLabel = if (direction != TravelDirection.BOTH) direction.shortLabel else null
        )
    }
}

class CustomHazardRepository(private val context: Context) {

    private val moshi: Moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    private val listType = Types.newParameterizedType(List::class.java, CustomHazardPin::class.java)
    private val adapter = moshi.adapter<List<CustomHazardPin>>(listType)

    private object Keys {
        val PINS_JSON = stringPreferencesKey("custom_hazard_pins_json")
    }

    val pinsFlow: Flow<List<CustomHazardPin>> = context.customHazardsDataStore.data.map { prefs ->
        decodePins(prefs[Keys.PINS_JSON])
    }

    suspend fun addPin(
        type: CustomHazardType,
        location: LatLngPoint,
        maxSpeedKmh: Int?,
        note: String,
        rangeStartSpeedKmh: Int? = null,
        direction: TravelDirection = TravelDirection.BOTH,
        headingDeg: Float? = null,
        extraSigns: List<CustomHazardType> = emptyList()
    ): CustomHazardPin {
        val pin = CustomHazardPin(
            id = -System.currentTimeMillis(), // Negative ID prevents collisions with positive OSM IDs
            type = type,
            lat = location.lat,
            lng = location.lng,
            maxSpeedKmh = maxSpeedKmh,
            rangeStartSpeedKmh = rangeStartSpeedKmh,
            direction = direction,
            headingDeg = headingDeg?.let { TravelDirectionMatcher.normalizeHeading(it) },
            extraSigns = extraSigns.filter { it != type }.distinct(),
            note = note.trim(),
            createdAtMs = System.currentTimeMillis()
        )
        context.customHazardsDataStore.edit { prefs ->
            val current = decodePins(prefs[Keys.PINS_JSON])
            val updated = listOf(pin) + current
            prefs[Keys.PINS_JSON] = adapter.toJson(updated)
        }
        return pin
    }

    suspend fun deletePin(id: Long) {
        context.customHazardsDataStore.edit { prefs ->
            val current = decodePins(prefs[Keys.PINS_JSON])
            val updated = current.filterNot { it.id == id }
            prefs[Keys.PINS_JSON] = adapter.toJson(updated)
        }
    }

    suspend fun clearAllPins() {
        context.customHazardsDataStore.edit { prefs ->
            prefs.remove(Keys.PINS_JSON)
        }
    }

    private fun decodePins(raw: String?): List<CustomHazardPin> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { adapter.fromJson(raw).orEmpty() }.getOrDefault(emptyList())
    }
}
