package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

data class WatchAudioStatus(
    val isBluetoothAudioConnected: Boolean = false,
    val hasMediaA2dp: Boolean = false,
    val hasCallSco: Boolean = false,
    val deviceName: String? = null,
    val routeSummary: String = "Loa điện thoại (kết nối loa Bluetooth để nghe rõ hơn)"
)

/**
 * Speaks speed limit warnings, traffic camera alerts, and turn instructions aloud
 * through the connected Bluetooth smartwatch speaker (A2DP media or HFP/SCO call audio)
 * using Android TextToSpeech.
 */
class VoiceAlertManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _audioStatus = MutableStateFlow(WatchAudioStatus())
    val audioStatus: StateFlow<WatchAudioStatus> = _audioStatus.asStateFlow()

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var vietnameseSupported = false
    private var scoActive = false
    private var enabled = true
    private var routeMode = "auto" // "auto", "a2dp", "sco"

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioDevices()
        }
    }

    init {
        audioManager?.registerAudioDeviceCallback(deviceCallback, null)
        refreshAudioDevices()

        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                val viLocale = Locale("vi", "VN")
                val viCheck = engine.isLanguageAvailable(viLocale)
                vietnameseSupported = viCheck >= TextToSpeech.LANG_AVAILABLE
                engine.language = viLocale
                engine.setSpeechRate(1.0f)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        scope.launch { releaseScoIfNeeded() }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        scope.launch { releaseScoIfNeeded() }
                    }
                })
                ttsReady = true
            }
        }
    }

    fun updateSettings(voiceEnabled: Boolean, audioRouteMode: String) {
        enabled = voiceEnabled
        routeMode = audioRouteMode
        refreshAudioDevices()
    }

    fun refreshAudioDevices() {
        val am = audioManager ?: return
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        var a2dpDevice: AudioDeviceInfo? = null
        var scoDevice: AudioDeviceInfo? = null

        for (dev in outputs) {
            when (dev.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER -> if (a2dpDevice == null) a2dpDevice = dev
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> if (scoDevice == null) scoDevice = dev
            }
        }

        val activeName = (a2dpDevice ?: scoDevice)?.productName?.toString()?.takeIf { it.isNotBlank() }
        val connected = a2dpDevice != null || scoDevice != null
        val summary = when {
            a2dpDevice != null && scoDevice != null ->
                "Loa Bluetooth: ${activeName ?: "Thiết bị ngoài"} (Nghe nhìn + Cuộc gọi)"
            a2dpDevice != null ->
                "Loa Bluetooth: ${activeName ?: "Thiết bị ngoài"} (Âm thanh nghe nhìn)"
            scoDevice != null ->
                "Loa Bluetooth: ${activeName ?: "Thiết bị ngoài"} (Đàm thoại SCO)"
            else ->
                "Loa điện thoại (có thể kết nối loa/tai nghe Bluetooth)"
        }

        _audioStatus.value = WatchAudioStatus(
            isBluetoothAudioConnected = connected,
            hasMediaA2dp = a2dpDevice != null,
            hasCallSco = scoDevice != null,
            deviceName = activeName,
            routeSummary = summary
        )
    }

    fun speakSpeedLimitZone(speedLimitKmh: Int, roadName: String?) {
        val cleanRoad = roadName?.takeIf {
            it.isNotBlank() &&
                !it.equals("Current road", ignoreCase = true) &&
                !it.equals("Speed zone", ignoreCase = true) &&
                !it.equals("Đoạn đường hiện tại", ignoreCase = true) &&
                !it.equals("Khu vực tốc độ", ignoreCase = true)
        }
        val vi = if (cleanRoad != null) {
            "Đoạn đường $cleanRoad giới hạn tốc độ tối đa $speedLimitKmh ki lô mét trên giờ"
        } else {
            "Giới hạn tốc độ tối đa $speedLimitKmh ki lô mét trên giờ"
        }
        speak(vi, queueFlush = false)
    }

    fun speakSpeedWarning(currentSpeedKmh: Int, speedLimitKmh: Int) {
        val vi = "Chú ý quá tốc độ, bạn đang chạy $currentSpeedKmh trên $speedLimitKmh ki lô mét trên giờ"
        speak(vi)
    }

    fun speakCameraWarning(distanceMeters: Int, cameraSpeedLimitKmh: Int?) {
        val viLimit = cameraSpeedLimitKmh?.let { ", tốc độ tối đa $it ki lô mét trên giờ" } ?: ""
        val vi = "Phía trước $distanceMeters mét có camera phạt nguội$viLimit"
        speak(vi)
    }

    fun speakTurnInstruction(instructionVi: String, distanceText: String) {
        val trimmedDist = distanceText.trim()
        val spokenDist = trimmedDist
            .replace(" km", " ki lô mét")
            .replace(Regex("(\\d+)m$"), "$1 mét")
        val vi = if (trimmedDist.isBlank() || trimmedDist == "0m" || instructionVi.startsWith("Đã đến") || instructionVi.startsWith("Đến ")) {
            instructionVi
        } else {
            "Còn $spokenDist, $instructionVi"
        }
        speak(vi)
    }

    fun speakRerouting() {
        speak("Bạn đã đi lệch đường, đang tính lại lộ trình")
    }

    fun speakRouteUpdated() {
        speak("Đã cập nhật tuyến đường mới")
    }

    fun speakEndSpeedLimit(isUrbanEnd: Boolean = false) {
        val vi = if (isUrbanEnd) "Hết khu dân cư, hết giới hạn tốc độ trước đó" else "Hết giới hạn tốc độ"
        speak(vi)
    }

    fun speakCustomSpeedZone(rangeLabel: String?, limitKmh: Int, roadName: String?, extraLabels: List<String>) {
        val cleanRoad = roadName?.takeIf { it.isNotBlank() }?.let { " trên $it" } ?: ""
        val extraText = if (extraLabels.isNotEmpty()) ", có ${extraLabels.joinToString(", ")}" else ""
        val speedPart = if (!rangeLabel.isNullOrBlank() && rangeLabel.contains("-")) {
            val parts = rangeLabel.split("-")
            if (parts.size == 2 && parts[0] == parts[1]) {
                "đoạn giới hạn $limitKmh ki lô mét trên giờ"
            } else {
                "đoạn tốc độ từ ${parts[0]} đến ${parts[1]} ki lô mét trên giờ"
            }
        } else {
            "giới hạn tốc độ tối đa $limitKmh ki lô mét trên giờ"
        }
        speak("Vào $speedPart$cleanRoad$extraText")
    }

    fun speakWatchSpeakerTest() {
        val vi = "Kiểm tra âm thanh dẫn đường RepiNav. Chú ý tốc độ tối đa 50 ki lô mét trên giờ."
        speak(vi, force = true)
    }

    private fun speak(
        textVi: String,
        force: Boolean = false,
        queueFlush: Boolean = true
    ) {
        if ((!enabled && !force) || !ttsReady) return
        val engine = tts ?: return

        refreshAudioDevices()
        val status = _audioStatus.value
        val useSco = when (routeMode) {
            "sco" -> status.hasCallSco
            "a2dp" -> false
            else -> !status.hasMediaA2dp && status.hasCallSco
        }

        scope.launch {
            if (useSco) {
                activateScoRouting()
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                delay(280L)
            } else {
                releaseScoIfNeeded()
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            }

            val params = Bundle().apply {
                putInt(
                    TextToSpeech.Engine.KEY_PARAM_STREAM,
                    if (useSco) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC
                )
            }
            val queueMode = if (queueFlush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(textVi, queueMode, params, UUID.randomUUID().toString())
        }
    }

    private fun activateScoRouting() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scoDev = am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }
            if (scoDev != null) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                am.setCommunicationDevice(scoDev)
                scoActive = true
            }
        } else {
            @Suppress("DEPRECATION")
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.startBluetoothSco()
            @Suppress("DEPRECATION")
            am.isBluetoothScoOn = true
            scoActive = true
        }
    }

    private fun releaseScoIfNeeded() {
        if (!scoActive) return
        scoActive = false
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            am.isBluetoothScoOn = false
            @Suppress("DEPRECATION")
            am.stopBluetoothSco()
        }
        am.mode = AudioManager.MODE_NORMAL
    }

    fun stopAndReleaseSco() {
        tts?.stop()
        releaseScoIfNeeded()
    }

    fun release() {
        releaseScoIfNeeded()
        audioManager?.unregisterAudioDeviceCallback(deviceCallback)
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }
}
