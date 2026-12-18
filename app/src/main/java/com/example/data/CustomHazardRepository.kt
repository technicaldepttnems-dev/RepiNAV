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

enum class CustomHazardType(val labelVi: String) {
    SPEED_CAMERA("Camera phạt nguội"),
    RED_LIGHT_CAMERA("Camera đèn đỏ"),
    SPEED_LIMIT_SIGN("Biển tốc độ")
}

@JsonClass(generateAdapter = true)
data class CustomHazardPin(
    val id: Long,
    val type: CustomHazardType,
    val lat: Double,
    val lng: Double,
    val maxSpeedKmh: Int? = null,
    val note: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val location: LatLngPoint
        get() = LatLngPoint(lat, lng)

    fun toTrafficCameraHazard(): TrafficCameraHazard? {
        if (type == CustomHazardType.SPEED_LIMIT_SIGN) return null
        val label = when (type) {
            CustomHazardType.RED_LIGHT_CAMERA -> "Camera đèn đỏ (Tự lưu)"
            CustomHazardType.SPEED_CAMERA -> "Camera phạt nguội (Tự lưu)"
            CustomHazardType.SPEED_LIMIT_SIGN -> return null
        }
        return TrafficCameraHazard(
            id = id,
            location = location,
            typeLabel = label,
            maxSpeedKmh = maxSpeedKmh
        )
    }

    fun toRouteSpeedSign(): RouteSpeedSign? {
        if (type != CustomHazardType.SPEED_LIMIT_SIGN) return null
        val speed = maxSpeedKmh ?: return null
        val name = note.ifBlank { "Biển tốc độ tự lưu" }
        return RouteSpeedSign(
            id = id,
            location = location,
            maxSpeedKmh = speed,
            roadName = name,
            isExplicitSignNode = true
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
        note: String
    ): CustomHazardPin {
        val pin = CustomHazardPin(
            id = -System.currentTimeMillis(), // Negative ID prevents collisions with positive OSM IDs
            type = type,
            lat = location.lat,
            lng = location.lng,
            maxSpeedKmh = maxSpeedKmh,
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
