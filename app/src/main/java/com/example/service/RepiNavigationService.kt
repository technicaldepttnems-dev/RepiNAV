package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

class RepiNavigationService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_APP) {
            releaseKeepAliveLocks()
            RepiAppLifecycleBridge.requestStopApp()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            releaseKeepAliveLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val instruction = intent?.getStringExtra(EXTRA_INSTRUCTION) ?: "RepiNav đang dẫn đường"
        val distance = intent?.getStringExtra(EXTRA_DISTANCE) ?: ""
        val keepAliveActive = intent?.getBooleanExtra(EXTRA_KEEP_ALIVE, false) ?: false
        val streamingActive = intent?.getBooleanExtra(EXTRA_STREAMING_ACTIVE, false) ?: false
        ensureChannel(this)

        if (keepAliveActive || streamingActive) {
            acquireKeepAliveLocks()
        } else {
            releaseKeepAliveLocks()
        }

        val notification = buildNotification(instruction, distance, streamingActive)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val allowedMask = resolveAllowedFgsTypeMask(this)
            if (allowedMask == 0) {
                releaseKeepAliveLocks()
                stopSelf()
                return START_NOT_STICKY
            }
            try {
                startForeground(NOTIFICATION_ID, notification, allowedMask)
            } catch (_: SecurityException) {
                releaseKeepAliveLocks()
                stopSelf()
                return START_NOT_STICKY
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseKeepAliveLocks()
        super.onDestroy()
    }

    private fun acquireKeepAliveLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null) {
            val wl = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "RepiNav:Esp32LiveMapWakeLock"
            ).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            if (!wl.isHeld) {
                runCatching { wl.acquire(WAKE_LOCK_TIMEOUT_MS) }
            }
        }

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null) {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val lock = wifiLock ?: wm.createWifiLock(
                mode,
                "RepiNav:Esp32LiveMapWifiLock"
            ).apply {
                setReferenceCounted(false)
                wifiLock = this
            }
            if (!lock.isHeld) {
                runCatching { lock.acquire() }
            }
        }
    }

    private fun releaseKeepAliveLocks() {
        wakeLock?.let { wl ->
            if (wl.isHeld) runCatching { wl.release() }
        }
        wifiLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
    }

    private fun buildNotification(
        instruction: String,
        distance: String,
        streamingActive: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopAppIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, RepiNavigationService::class.java).apply {
                action = ACTION_STOP_APP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Dừng",
            stopAppIntent
        )
            .setShowsUserInterface(false)
            .build()

        val title = if (distance.isNotBlank()) "$distance • $instruction" else instruction
        val body = if (streamingActive) {
            "Đang truyền Live Map ESP32 (tắt màn hình vẫn chạy) · Bấm Dừng để thoát"
        } else {
            "Đang chạy RepiNav · Bấm Dừng để thoát và ngắt âm thanh"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(stopAction)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "repinav_active_channel"
        private const val ALERT_CHANNEL_ID = "repinav_watch_mirror_v2"
        private const val NOTIFICATION_ID = 4091
        private const val TURN_ALERT_BASE_ID = 5000
        private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L // 4 hours max per session
        private var alertSeq = 0
        private var lastAlertNotificationId: Int? = null
        const val ACTION_START = "com.example.action.START_NAV"
        const val ACTION_STOP = "com.example.action.STOP_NAV"
        const val ACTION_STOP_APP = "com.example.action.STOP_APP"
        const val EXTRA_INSTRUCTION = "extra_instruction"
        const val EXTRA_DISTANCE = "extra_distance"
        const val EXTRA_KEEP_ALIVE = "extra_keep_alive"
        const val EXTRA_STREAMING_ACTIVE = "extra_streaming_active"

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
            } else {
                true
            }
        }

        fun buildBatteryOptimizationSettingsIntent(): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            } else {
                Intent(Settings.ACTION_SETTINGS)
            }
        }

        fun hasLocationPermission(context: Context): Boolean {
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            return fine || coarse
        }

        fun hasConnectedDevicePermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val connect = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
                val scan = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                    PackageManager.PERMISSION_GRANTED
                connect || scan
            } else {
                true
            }
        }

        fun resolveAllowedFgsTypeMask(context: Context): Int {
            var mask = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasLocationPermission(context)) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasConnectedDevicePermission(context)) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            return mask
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java) ?: return
                if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.notification_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = context.getString(R.string.notification_channel_desc)
                    }
                    manager.createNotificationChannel(channel)
                }
                if (manager.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
                    val alertChannel = NotificationChannel(
                        ALERT_CHANNEL_ID,
                        context.getString(R.string.alert_channel_name),
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = context.getString(R.string.alert_channel_desc)
                        enableVibration(true)
                        enableLights(true)
                    }
                    manager.createNotificationChannel(alertChannel)
                }
            }
        }

        fun hasNotificationPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        @SuppressLint("MissingPermission")
        fun postTurnAlertNotification(context: Context, title: String, body: String): Boolean {
            if (!hasNotificationPermission(context)) return false
            ensureChannel(context)

            val nm = NotificationManagerCompat.from(context)
            lastAlertNotificationId?.let { prevId ->
                runCatching { nm.cancel(prevId) }
            }
            alertSeq = (alertSeq + 1) % 1000
            val nextId = TURN_ALERT_BASE_ID + alertSeq
            lastAlertNotificationId = nextId

            val openIntent = PendingIntent.getActivity(
                context,
                1,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_directions)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE or NotificationCompat.DEFAULT_SOUND)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setContentIntent(openIntent)
                .build()

            return try {
                nm.notify(nextId, notification)
                true
            } catch (_: SecurityException) {
                false
            }
        }

        fun startOrUpdate(
            context: Context,
            instruction: String,
            distance: String,
            keepAlive: Boolean = false,
            streamingActive: Boolean = false
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && resolveAllowedFgsTypeMask(context) == 0) {
                // Skip FGS promotion when neither Location nor Bluetooth runtime permissions are granted yet;
                // simulation, notifications, and TTS continue running safely in-process.
                return
            }
            val intent = Intent(context, RepiNavigationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_INSTRUCTION, instruction)
                putExtra(EXTRA_DISTANCE, distance)
                putExtra(EXTRA_KEEP_ALIVE, keepAlive)
                putExtra(EXTRA_STREAMING_ACTIVE, streamingActive)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, RepiNavigationService::class.java))
            }
        }
    }
}

object RepiAppLifecycleBridge {
    @Volatile
    var onStopAppRequested: (() -> Unit)? = null

    fun requestStopApp() {
        onStopAppRequested?.invoke()
    }
}
