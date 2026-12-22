package com.example.esp32

import android.graphics.Bitmap
import com.example.navigation.NavigationUiState
import com.example.ui.components.MapTileStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class Esp32DisplayMode(val id: String, val labelVi: String) {
    MAP("map", "Bản đồ Live"),
    SIMPLE_HUD("simple_hud", "HUD Đơn giản");

    companion object {
        fun fromId(id: String?): Esp32DisplayMode {
            return entries.firstOrNull { it.id == id } ?: MAP
        }
    }
}

data class Esp32StreamConfig(
    val host: String = "192.168.4.1",
    val port: Int = 8080,
    val landscape: Boolean = false,
    val fps: Int = 2,
    val jpegQuality: Int = 65,
    val zoom: Int = 16,
    val displayMode: Esp32DisplayMode = Esp32DisplayMode.MAP
) {
    val frameWidth: Int get() = if (landscape) 320 else 240
    val frameHeight: Int get() = if (landscape) 240 else 320

    fun normalizedHost(): String = host
        .trim()
        .removePrefix("http://")
        .removePrefix("https://")
        .substringBefore("/")
        .substringBefore(":")
        .ifBlank { "192.168.4.1" }

    fun safePort(): Int = port.coerceIn(1, 65535)

    fun frameUrl(): String = "http://${normalizedHost()}:${safePort()}/frame"

    fun pingUrl(): String = "http://${normalizedHost()}:${safePort()}/ping"
}

enum class Esp32ConnectionStatus(val labelVi: String) {
    IDLE("Chưa kết nối"),
    TESTING("Đang kiểm tra…"),
    CONNECTED("Sẵn sàng"),
    STREAMING("Đang truyền Live Map"),
    ERROR("Lỗi kết nối")
}

data class Esp32StreamState(
    val status: Esp32ConnectionStatus = Esp32ConnectionStatus.IDLE,
    val statusMessage: String = "Nhập IP hiển thị trên màn hình ESP32-2432S028",
    val previewBitmap: Bitmap? = null,
    val framesSent: Long = 0L,
    val lastFrameSizeBytes: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastError: String? = null,
    val isStreaming: Boolean = false
)

/**
 * Streams rendered JPEG Live Map frames over local Wi-Fi (hotspot or LAN) to an ESP32-2432S028
 * ("Cheap Yellow Display") running the bundled RepiNav Arduino WebServer sketch.
 */
class Esp32LiveMapStreamer {

    private val jpegMediaType = "image/jpeg".toMediaType()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .writeTimeout(3000, TimeUnit.MILLISECONDS)
        .readTimeout(3000, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val _state = MutableStateFlow(Esp32StreamState())
    val state: StateFlow<Esp32StreamState> = _state.asStateFlow()

    private val streamScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var streamJob: Job? = null

    suspend fun testConnection(config: Esp32StreamConfig): Boolean {
        _state.update {
            it.copy(
                status = Esp32ConnectionStatus.TESTING,
                statusMessage = "Đang gọi ${config.pingUrl()}…",
                lastError = null
            )
        }
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            try {
                val request = Request.Builder()
                    .url(config.pingUrl())
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val latency = System.currentTimeMillis() - startedAt
                    if (resp.isSuccessful) {
                        val bodyText = resp.body?.string()?.trim().orEmpty()
                        _state.update {
                            it.copy(
                                status = if (it.isStreaming) Esp32ConnectionStatus.STREAMING else Esp32ConnectionStatus.CONNECTED,
                                statusMessage = "Đã thấy ESP32 (${latency}ms) ${if (bodyText.isNotEmpty()) "· $bodyText" else ""}".trim(),
                                lastLatencyMs = latency,
                                lastError = null
                            )
                        }
                        true
                    } else {
                        val msg = "ESP32 trả mã HTTP ${resp.code}"
                        _state.update {
                            it.copy(
                                status = Esp32ConnectionStatus.ERROR,
                                statusMessage = msg,
                                lastError = msg
                            )
                        }
                        false
                    }
                }
            } catch (e: Throwable) {
                val msg = "Không kết nối được ${config.normalizedHost()}:${config.safePort()}"
                _state.update {
                    it.copy(
                        status = Esp32ConnectionStatus.ERROR,
                        statusMessage = msg,
                        lastError = e.localizedMessage ?: msg
                    )
                }
                false
            }
        }
    }

    fun startStreaming(
        @Suppress("UNUSED_PARAMETER") scope: CoroutineScope? = null,
        configProvider: () -> Esp32StreamConfig,
        navStateProvider: () -> NavigationUiState,
        mapStyleProvider: () -> MapTileStyle,
        useMetricProvider: () -> Boolean,
        vehicleBitmapProvider: (() -> Bitmap?)? = null
    ) {
        if (streamJob?.isActive == true) return
        _state.update {
            it.copy(
                isStreaming = true,
                status = Esp32ConnectionStatus.STREAMING,
                statusMessage = "Đang khởi tạo luồng Live Map…",
                lastError = null
            )
        }

        streamJob = streamScope.launch(Dispatchers.Default) {
            var consecutiveErrors = 0
            var flashPhase = false
            while (isActive) {
                val frameStart = System.currentTimeMillis()
                val cfg = configProvider()
                val nav = navStateProvider()
                val style = mapStyleProvider()
                val metric = useMetricProvider()
                val vehicleBmp = vehicleBitmapProvider?.invoke()
                flashPhase = if (nav.isOverSpeedLimit) !flashPhase else false

                val rendered = try {
                    Esp32MapFrameRenderer.render(
                        navState = nav,
                        mapStyle = style,
                        width = cfg.frameWidth,
                        height = cfg.frameHeight,
                        zoom = cfg.zoom,
                        useMetric = metric,
                        jpegQuality = cfg.jpegQuality,
                        displayMode = cfg.displayMode,
                        flashPhase = flashPhase,
                        vehicleBitmap = vehicleBmp
                    )
                } catch (e: Throwable) {
                    _state.update {
                        it.copy(
                            lastError = e.localizedMessage ?: "Lỗi dựng ảnh bản đồ",
                            statusMessage = "Lỗi dựng khung hình bản đồ"
                        )
                    }
                    delay(500L)
                    continue
                }

                // Update live preview immediately so user sees the exact frame sent to CYD
                _state.update {
                    it.copy(
                        previewBitmap = rendered.bitmap,
                        lastFrameSizeBytes = rendered.jpegBytes.size
                    )
                }

                val sendResult = sendFrame(cfg, nav, rendered.jpegBytes)
                if (sendResult.isSuccess) {
                    consecutiveErrors = 0
                    val latency = sendResult.getOrDefault(0L)
                    _state.update {
                        it.copy(
                            status = Esp32ConnectionStatus.STREAMING,
                            statusMessage = "Đang truyền tới ${cfg.normalizedHost()}:${cfg.safePort()}",
                            framesSent = it.framesSent + 1,
                            lastLatencyMs = latency,
                            lastError = null
                        )
                    }
                } else {
                    consecutiveErrors++
                    val err = sendResult.exceptionOrNull()?.localizedMessage ?: "Mất kết nối ESP32"
                    _state.update {
                        it.copy(
                            status = Esp32ConnectionStatus.ERROR,
                            statusMessage = "Không gửi được khung hình tới ${cfg.normalizedHost()} ($consecutiveErrors)",
                            lastError = err
                        )
                    }
                }

                val targetFps = if (nav.isOverSpeedLimit) maxOf(cfg.fps, 3) else cfg.fps
                val minFrameIntervalMs = (1000L / targetFps.coerceIn(1, 5)).coerceAtLeast(200L)
                val elapsed = System.currentTimeMillis() - frameStart
                val backoffMs = if (consecutiveErrors >= 3) 1200L else (minFrameIntervalMs - elapsed).coerceAtLeast(40L)
                delay(backoffMs)
            }
        }
    }

    private suspend fun sendFrame(
        cfg: Esp32StreamConfig,
        nav: NavigationUiState,
        jpegBytes: ByteArray
    ): Result<Long> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val encodedInstruction = URLEncoder.encode(
                nav.currentInstruction.take(80),
                Charsets.UTF_8.name()
            )
            val roadText = (nav.speedLimitRoadName?.takeIf { it.isNotBlank() }
                ?: nav.currentStreet).take(80)
            val encodedRoad = URLEncoder.encode(roadText, Charsets.UTF_8.name())
            val clockText = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date())
            val request = Request.Builder()
                .url(cfg.frameUrl())
                .post(jpegBytes.toRequestBody(jpegMediaType))
                .header("X-Nav-Maneuver", nav.currentManeuver.name)
                .header("X-Nav-Dist", nav.distanceToNextTurnMeters.toString())
                .header("X-Nav-Speed", nav.currentSpeedKmh.toString())
                .header("X-Nav-Limit", (nav.roadSpeedLimitKmh ?: 0).toString())
                .header("X-Nav-Cam", (nav.nearestCameraDistanceMeters ?: -1).toString())
                .header("X-Nav-Over", if (nav.isOverSpeedLimit) "1" else "0")
                .header("X-Nav-Clock", clockText)
                .header("X-Nav-Road", encodedRoad)
                .header("X-Nav-Instruction", encodedInstruction)
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
                }
                Result.success(System.currentTimeMillis() - start)
            }
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    fun stopStreaming() {
        streamJob?.cancel()
        streamJob = null
        _state.update {
            it.copy(
                isStreaming = false,
                status = Esp32ConnectionStatus.IDLE,
                statusMessage = "Đã dừng truyền Live Map"
            )
        }
    }

    fun release() {
        stopStreaming()
    }

    fun shutdown() {
        stopStreaming()
        streamScope.cancel()
    }
}
