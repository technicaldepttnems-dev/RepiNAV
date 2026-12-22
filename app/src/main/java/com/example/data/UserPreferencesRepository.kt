package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "repinav_prefs")

data class RepiUserPreferences(
    val savedDeviceAddress: String? = null,
    val savedDeviceName: String? = null,
    val autoReconnect: Boolean = true,
    val vibrationIntensity: Int = 2, // 0 = Off, 1 = Mild, 2 = Strong
    val preTurnAlertMeters: Int = 150,
    val useMetricUnits: Boolean = true,
    val travelProfile: String = "driving",
    val darkCockpitTheme: Boolean = true,
    val voiceAlertsEnabled: Boolean = true,
    val watchAudioRouteMode: String = "auto", // "auto", "a2dp", "sco"
    val mapTileStyle: String = "standard", // "standard", "satellite"
    val speedZoneReminderSeconds: Int = 15, // 0 = announce once per zone
    val overSpeedRepeatSeconds: Int = 5,
    val vietmapRelayEnabled: Boolean = true,
    val vietmapRelayVoiceEnabled: Boolean = true,
    val esp32Host: String = "192.168.4.1",
    val esp32Port: Int = 8080,
    val esp32Landscape: Boolean = false,
    val esp32Fps: Int = 2,
    val esp32JpegQuality: Int = 65,
    val esp32MapZoom: Int = 16,
    val esp32WifiSsid: String = "",
    val esp32DisplayMode: String = "map" // "map", "simple_hud"
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val SAVED_DEVICE_ADDRESS = stringPreferencesKey("saved_device_address")
        val SAVED_DEVICE_NAME = stringPreferencesKey("saved_device_name")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val VIBRATION_INTENSITY = intPreferencesKey("vibration_intensity")
        val PRE_TURN_ALERT_METERS = intPreferencesKey("pre_turn_alert_meters")
        val USE_METRIC_UNITS = booleanPreferencesKey("use_metric_units")
        val TRAVEL_PROFILE = stringPreferencesKey("travel_profile")
        val DARK_COCKPIT_THEME = booleanPreferencesKey("dark_cockpit_theme")
        val VOICE_ALERTS_ENABLED = booleanPreferencesKey("voice_alerts_enabled")
        val WATCH_AUDIO_ROUTE_MODE = stringPreferencesKey("watch_audio_route_mode")
        val MAP_TILE_STYLE = stringPreferencesKey("map_tile_style")
        val SPEED_ZONE_REMINDER_SECONDS = intPreferencesKey("speed_zone_reminder_seconds")
        val OVER_SPEED_REPEAT_SECONDS = intPreferencesKey("over_speed_repeat_seconds")
        val VIETMAP_RELAY_ENABLED = booleanPreferencesKey("vietmap_relay_enabled")
        val VIETMAP_RELAY_VOICE_ENABLED = booleanPreferencesKey("vietmap_relay_voice_enabled")
        val ESP32_HOST = stringPreferencesKey("esp32_host")
        val ESP32_PORT = intPreferencesKey("esp32_port")
        val ESP32_LANDSCAPE = booleanPreferencesKey("esp32_landscape")
        val ESP32_FPS = intPreferencesKey("esp32_fps")
        val ESP32_JPEG_QUALITY = intPreferencesKey("esp32_jpeg_quality")
        val ESP32_MAP_ZOOM = intPreferencesKey("esp32_map_zoom")
        val ESP32_WIFI_SSID = stringPreferencesKey("esp32_wifi_ssid")
        val ESP32_DISPLAY_MODE = stringPreferencesKey("esp32_display_mode")
    }

    val preferencesFlow: Flow<RepiUserPreferences> = context.dataStore.data.map { prefs ->
        RepiUserPreferences(
            savedDeviceAddress = prefs[Keys.SAVED_DEVICE_ADDRESS],
            savedDeviceName = prefs[Keys.SAVED_DEVICE_NAME],
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            vibrationIntensity = prefs[Keys.VIBRATION_INTENSITY] ?: 2,
            preTurnAlertMeters = prefs[Keys.PRE_TURN_ALERT_METERS] ?: 150,
            useMetricUnits = prefs[Keys.USE_METRIC_UNITS] ?: true,
            travelProfile = prefs[Keys.TRAVEL_PROFILE] ?: "driving",
            darkCockpitTheme = prefs[Keys.DARK_COCKPIT_THEME] ?: true,
            voiceAlertsEnabled = prefs[Keys.VOICE_ALERTS_ENABLED] ?: true,
            watchAudioRouteMode = prefs[Keys.WATCH_AUDIO_ROUTE_MODE] ?: "auto",
            mapTileStyle = prefs[Keys.MAP_TILE_STYLE] ?: "standard",
            speedZoneReminderSeconds = prefs[Keys.SPEED_ZONE_REMINDER_SECONDS] ?: 15,
            overSpeedRepeatSeconds = prefs[Keys.OVER_SPEED_REPEAT_SECONDS] ?: 5,
            vietmapRelayEnabled = prefs[Keys.VIETMAP_RELAY_ENABLED] ?: true,
            vietmapRelayVoiceEnabled = prefs[Keys.VIETMAP_RELAY_VOICE_ENABLED] ?: true,
            esp32Host = prefs[Keys.ESP32_HOST] ?: "192.168.4.1",
            esp32Port = prefs[Keys.ESP32_PORT] ?: 8080,
            esp32Landscape = prefs[Keys.ESP32_LANDSCAPE] ?: false,
            esp32Fps = prefs[Keys.ESP32_FPS] ?: 2,
            esp32JpegQuality = prefs[Keys.ESP32_JPEG_QUALITY] ?: 65,
            esp32MapZoom = prefs[Keys.ESP32_MAP_ZOOM] ?: 16,
            esp32WifiSsid = prefs[Keys.ESP32_WIFI_SSID] ?: "",
            esp32DisplayMode = prefs[Keys.ESP32_DISPLAY_MODE] ?: "map"
        )
    }

    suspend fun savePairedDevice(address: String, name: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SAVED_DEVICE_ADDRESS] = address
            prefs[Keys.SAVED_DEVICE_NAME] = name
        }
    }

    suspend fun clearPairedDevice() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.SAVED_DEVICE_ADDRESS)
            prefs.remove(Keys.SAVED_DEVICE_NAME)
        }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_RECONNECT] = enabled }
    }

    suspend fun setVibrationIntensity(level: Int) {
        context.dataStore.edit { it[Keys.VIBRATION_INTENSITY] = level.coerceIn(0, 2) }
    }

    suspend fun setPreTurnAlertMeters(meters: Int) {
        context.dataStore.edit { it[Keys.PRE_TURN_ALERT_METERS] = meters }
    }

    suspend fun setUseMetricUnits(metric: Boolean) {
        context.dataStore.edit { it[Keys.USE_METRIC_UNITS] = metric }
    }

    suspend fun setTravelProfile(profile: String) {
        context.dataStore.edit { it[Keys.TRAVEL_PROFILE] = profile }
    }

    suspend fun setDarkCockpitTheme(dark: Boolean) {
        context.dataStore.edit { it[Keys.DARK_COCKPIT_THEME] = dark }
    }

    suspend fun setVoiceAlertsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VOICE_ALERTS_ENABLED] = enabled }
    }

    suspend fun setWatchAudioRouteMode(mode: String) {
        context.dataStore.edit { it[Keys.WATCH_AUDIO_ROUTE_MODE] = mode }
    }

    suspend fun setMapTileStyle(style: String) {
        context.dataStore.edit { it[Keys.MAP_TILE_STYLE] = style }
    }

    suspend fun setSpeedZoneReminderSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.SPEED_ZONE_REMINDER_SECONDS] = seconds.coerceAtLeast(0) }
    }

    suspend fun setOverSpeedRepeatSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.OVER_SPEED_REPEAT_SECONDS] = seconds.coerceIn(3, 60) }
    }

    suspend fun setVietmapRelayEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VIETMAP_RELAY_ENABLED] = enabled }
    }

    suspend fun setVietmapRelayVoiceEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VIETMAP_RELAY_VOICE_ENABLED] = enabled }
    }

    suspend fun setEsp32Host(host: String) {
        context.dataStore.edit { it[Keys.ESP32_HOST] = host.trim() }
    }

    suspend fun setEsp32Port(port: Int) {
        context.dataStore.edit { it[Keys.ESP32_PORT] = port.coerceIn(1, 65535) }
    }

    suspend fun setEsp32Landscape(landscape: Boolean) {
        context.dataStore.edit { it[Keys.ESP32_LANDSCAPE] = landscape }
    }

    suspend fun setEsp32Fps(fps: Int) {
        context.dataStore.edit { it[Keys.ESP32_FPS] = fps.coerceIn(1, 5) }
    }

    suspend fun setEsp32JpegQuality(quality: Int) {
        context.dataStore.edit { it[Keys.ESP32_JPEG_QUALITY] = quality.coerceIn(35, 92) }
    }

    suspend fun setEsp32MapZoom(zoom: Int) {
        context.dataStore.edit { it[Keys.ESP32_MAP_ZOOM] = zoom.coerceIn(11, 18) }
    }

    suspend fun setEsp32WifiSsid(ssid: String) {
        context.dataStore.edit { it[Keys.ESP32_WIFI_SSID] = ssid.trim() }
    }

    suspend fun setEsp32DisplayMode(mode: String) {
        context.dataStore.edit { it[Keys.ESP32_DISPLAY_MODE] = mode }
    }
}
