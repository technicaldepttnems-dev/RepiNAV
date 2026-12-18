package com.example.service

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.example.ble.RepiBandProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

data class VietmapRelayState(
    val isServiceConnected: Boolean = false,
    val lastSourcePackage: String? = null,
    val lastTitle: String? = null,
    val lastBody: String? = null,
    val lastForwardedAtMs: Long = 0L,
    val forwardedCount: Int = 0
)

data class ParsedVietmapAlert(
    val isSpeedWarning: Boolean,
    val isCameraWarning: Boolean,
    val maneuver: RepiBandProtocol.ManeuverType,
    val distanceMeters: Int,
    val speedLimitKmh: Int?,
    val currentSpeedKmh: Int?,
    val title: String,
    val body: String
)

object VietmapBridge {

    private val _relayState = MutableStateFlow(VietmapRelayState())
    val relayState: StateFlow<VietmapRelayState> = _relayState.asStateFlow()

    @Volatile
    var relayEnabled: Boolean = true

    @Volatile
    var voiceRelayEnabled: Boolean = true

    @Volatile
    private var relayHandler: ((ParsedVietmapAlert) -> Unit)? = null

    private var lastTitleKey: String = ""
    private var lastBodyKey: String = ""
    private var lastForwardedMs: Long = 0L

    fun attachHandler(handler: ((ParsedVietmapAlert) -> Unit)?) {
        relayHandler = handler
    }

    fun setServiceConnected(connected: Boolean) {
        _relayState.update { it.copy(isServiceConnected = connected) }
    }

    fun isVietmapPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return packageName.contains("vietmap", ignoreCase = true) ||
            packageName.equals("com.wynauto.wyn", ignoreCase = true) ||
            packageName.contains("wynauto", ignoreCase = true)
    }

    fun sourceDisplayName(packageName: String?): String = when {
        packageName.isNullOrBlank() -> "Ứng dụng ngoài"
        packageName.contains("wyn", ignoreCase = true) -> "WYN"
        packageName.contains("vietmap", ignoreCase = true) -> "Vietmap Live"
        else -> packageName
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        return runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        }.getOrDefault(false)
    }

    fun buildListenerSettingsIntent(): Intent {
        return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun parseAlert(rawTitle: String, rawBody: String): ParsedVietmapAlert {
        val title = rawTitle.trim()
        val body = rawBody.trim()
        val combined = "$title $body".lowercase()

        val distanceMeters = extractDistanceMeters(combined)
        val (currentSpeed, speedLimit) = extractSpeeds(combined)

        val isCamera = combined.contains("camera") ||
            combined.contains("phạt nguội") ||
            combined.contains("đèn đỏ") ||
            combined.contains("bắn tốc độ")

        val isSpeed = combined.contains("quá tốc độ") ||
            combined.contains("vượt tốc độ") ||
            combined.contains("giới hạn tốc độ") ||
            combined.contains("tốc độ tối đa") ||
            combined.contains("khu dân cư") ||
            combined.contains("cấm vượt") ||
            combined.contains("over speed") ||
            combined.contains("speed limit")

        val maneuver = when {
            combined.contains("quay đầu") || combined.contains("u-turn") ->
                RepiBandProtocol.ManeuverType.U_TURN
            combined.contains("vòng xuyến") || combined.contains("bùng binh") || combined.contains("roundabout") ->
                RepiBandProtocol.ManeuverType.ROUNDABOUT
            combined.contains("ngoặt trái") || combined.contains("sharp left") ->
                RepiBandProtocol.ManeuverType.SHARP_LEFT
            combined.contains("chếch trái") || combined.contains("slight left") || combined.contains("bên trái") ->
                RepiBandProtocol.ManeuverType.SLIGHT_LEFT
            combined.contains("rẽ trái") || combined.contains("turn left") ->
                RepiBandProtocol.ManeuverType.TURN_LEFT
            combined.contains("ngoặt phải") || combined.contains("sharp right") ->
                RepiBandProtocol.ManeuverType.SHARP_RIGHT
            combined.contains("chếch phải") || combined.contains("slight right") || combined.contains("bên phải") ->
                RepiBandProtocol.ManeuverType.SLIGHT_RIGHT
            combined.contains("rẽ phải") || combined.contains("turn right") ->
                RepiBandProtocol.ManeuverType.TURN_RIGHT
            combined.contains("nhập làn") || combined.contains("merge") ->
                RepiBandProtocol.ManeuverType.MERGE
            combined.contains("đã đến") || combined.contains("điểm đến") || combined.contains("arrived") ->
                RepiBandProtocol.ManeuverType.ARRIVE
            isCamera || isSpeed ->
                RepiBandProtocol.ManeuverType.OFF_ROUTE
            else ->
                RepiBandProtocol.ManeuverType.STRAIGHT
        }

        return ParsedVietmapAlert(
            isSpeedWarning = isSpeed && !isCamera,
            isCameraWarning = isCamera,
            maneuver = maneuver,
            distanceMeters = distanceMeters,
            speedLimitKmh = speedLimit,
            currentSpeedKmh = currentSpeed,
            title = title.ifBlank { body.take(40) },
            body = body.ifBlank { title }
        )
    }

    fun dispatchRelay(
        context: Context,
        sourcePackage: String,
        rawTitle: String,
        rawBody: String,
        isTest: Boolean = false
    ): Boolean {
        if (!isTest) {
            if (!relayEnabled) return false
            // CRITICAL: never re-process our own mirrored notifications
            if (sourcePackage == context.packageName) return false
            if (!isVietmapPackage(sourcePackage)) return false
        }

        val cleanTitle = rawTitle.trim()
        val cleanBody = rawBody.trim()
        if (cleanTitle.isBlank() && cleanBody.isBlank()) return false

        val now = System.currentTimeMillis()
        if (!isTest) {
            val isDuplicate = cleanTitle == lastTitleKey && cleanBody == lastBodyKey
            if (isDuplicate && (now - lastForwardedMs) < 8_000L) return false
            if ((now - lastForwardedMs) < 1_200L) return false
        }

        lastTitleKey = cleanTitle
        lastBodyKey = cleanBody
        lastForwardedMs = now

        val parsed = parseAlert(cleanTitle, cleanBody)
        _relayState.update { state ->
            state.copy(
                lastSourcePackage = sourcePackage,
                lastTitle = parsed.title,
                lastBody = parsed.body,
                lastForwardedAtMs = now,
                forwardedCount = state.forwardedCount + 1
            )
        }

        val handler = relayHandler
        if (handler != null) {
            handler(parsed)
        } else {
            // Fallback when UI/ViewModel is not in memory: mirror straight to H Band via notification
            val prefix = when {
                parsed.isCameraWarning -> "◉ CAM"
                parsed.isSpeedWarning -> "⚠"
                else -> parsed.maneuver.watchSymbol
            }
            val distLabel = if (parsed.distanceMeters > 0) " ${parsed.distanceMeters}m" else ""
            RepiNavigationService.postTurnAlertNotification(
                context = context,
                title = "$prefix$distLabel • ${parsed.title}",
                body = parsed.body
            )
        }
        return true
    }

    private fun extractDistanceMeters(textLower: String): Int {
        val kmMatch = Regex("(\\d+(?:[.,]\\d+)?)\\s*km").find(textLower)
        if (kmMatch != null) {
            // Avoid mistaking "60 km/h" for a distance
            val endIdx = kmMatch.range.last + 1
            val tail = textLower.substring(endIdx, (endIdx + 3).coerceAtMost(textLower.length))
            if (!tail.startsWith("/")) {
                val value = kmMatch.groupValues[1].replace(',', '.').toDoubleOrNull()
                if (value != null && value in 0.1..500.0) {
                    return (value * 1000.0).roundToInt()
                }
            }
        }
        val mMatch = Regex("(\\d+)\\s*m\\b").find(textLower)
        if (mMatch != null) {
            val value = mMatch.groupValues[1].toIntOrNull()
            if (value != null && value in 5..50000) return value
        }
        return 0
    }

    private fun extractSpeeds(textLower: String): Pair<Int?, Int?> {
        // Pattern like "65/50"
        val ratioMatch = Regex("(\\d{2,3})\\s*/\\s*(\\d{2,3})").find(textLower)
        if (ratioMatch != null) {
            val cur = ratioMatch.groupValues[1].toIntOrNull()?.takeIf { it in 5..250 }
            val lim = ratioMatch.groupValues[2].toIntOrNull()?.takeIf { it in 20..150 }
            if (cur != null && lim != null) return cur to lim
        }
        // Pattern like "tối đa 60" / "giới hạn 50" / "60 km/h"
        val limitMatch = Regex("(?:tối đa|giới hạn|limit|max)\\s*(\\d{2,3})").find(textLower)
            ?: Regex("(\\d{2,3})\\s*km/h").find(textLower)
        val limit = limitMatch?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 20..150 }
        return null to limit
    }
}

class VietmapNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        VietmapBridge.setServiceConnected(true)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        VietmapBridge.setServiceConnected(false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val statusBar = sbn ?: return
        val pkg = statusBar.packageName ?: return
        if (pkg == applicationContext.packageName) return
        if (!VietmapBridge.isVietmapPackage(pkg)) return

        val extras = statusBar.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        val body = when {
            bigText.isNotBlank() -> bigText
            text.isNotBlank() -> text
            else -> subText
        }

        VietmapBridge.dispatchRelay(
            context = applicationContext,
            sourcePackage = pkg,
            rawTitle = title,
            rawBody = body
        )
    }
}
