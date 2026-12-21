package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class MapTileStyle(val id: String, val labelVi: String) {
    STANDARD("standard", "Bản đồ"),
    SATELLITE("satellite", "Vệ tinh");

    fun toggled(): MapTileStyle = if (this == STANDARD) SATELLITE else STANDARD

    companion object {
        fun fromId(id: String?): MapTileStyle =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD
    }
}

enum class TileLayer(val prefix: String) {
    OSM_STANDARD("osm"),
    ESRI_IMAGERY("sat"),
    ESRI_ROADS("sat_road"),
    ESRI_LABELS("sat_lbl");

    fun tileUrl(z: Int, x: Int, y: Int): String = when (this) {
        OSM_STANDARD -> "https://tile.openstreetmap.org/$z/$x/$y.png"
        ESRI_IMAGERY -> "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x"
        ESRI_ROADS -> "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/$z/$y/$x"
        ESRI_LABELS -> "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/$z/$y/$x"
    }

    companion object {
        fun activeLayersFor(style: MapTileStyle): List<TileLayer> =
            if (style == MapTileStyle.SATELLITE) {
                listOf(ESRI_IMAGERY, ESRI_ROADS, ESRI_LABELS)
            } else {
                listOf(OSM_STANDARD)
            }
    }
}

/**
 * Shared LRU tile cache storing raw Android [Bitmap]s so both Compose [InteractiveRouteMap]
 * and the ESP32-2432S028 JPEG frame renderer reuse downloaded OSM/Esri tiles with zero duplication.
 */
object MapTileLoader {
    private val bitmapCache = LruCache<String, Bitmap>(420)
    private val imageCache = LruCache<String, ImageBitmap>(420)
    private val inFlight = mutableSetOf<String>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun getCachedBitmap(layer: TileLayer, z: Int, x: Int, y: Int): Bitmap? =
        bitmapCache.get("${layer.prefix}/$z/$x/$y")

    fun getCached(layer: TileLayer, z: Int, x: Int, y: Int): ImageBitmap? {
        val key = "${layer.prefix}/$z/$x/$y"
        imageCache.get(key)?.let { return it }
        val bmp = bitmapCache.get(key) ?: return null
        val img = bmp.asImageBitmap()
        imageCache.put(key, img)
        return img
    }

    suspend fun loadBitmap(layer: TileLayer, z: Int, x: Int, y: Int): Bitmap? {
        val key = "${layer.prefix}/$z/$x/$y"
        bitmapCache.get(key)?.let { return it }
        synchronized(inFlight) {
            if (!inFlight.add(key)) return null
        }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(layer.tileUrl(z, x, y))
                    .header("User-Agent", "RepiNav-Android/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val bytes = resp.body?.bytes() ?: return@withContext null
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
                    bitmapCache.put(key, bmp)
                    imageCache.put(key, bmp.asImageBitmap())
                    bmp
                }
            } catch (_: Throwable) {
                null
            } finally {
                synchronized(inFlight) { inFlight.remove(key) }
            }
        }
    }

    suspend fun loadTile(layer: TileLayer, z: Int, x: Int, y: Int): ImageBitmap? {
        val bmp = loadBitmap(layer, z, x, y) ?: return null
        val key = "${layer.prefix}/$z/$x/$y"
        return imageCache.get(key) ?: bmp.asImageBitmap().also { imageCache.put(key, it) }
    }
}
