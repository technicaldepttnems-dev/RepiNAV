package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CustomHazardType
import com.example.service.VietmapBridge
import com.example.ui.RepiNavViewModel

@Composable
fun SettingsScreen(
    viewModel: RepiNavViewModel,
    modifier: Modifier = Modifier
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val watchAudioStatus by viewModel.watchAudioStatus.collectAsStateWithLifecycle()
    val audioProfileState by viewModel.audioProfileState.collectAsStateWithLifecycle()
    val customHazards by viewModel.customHazards.collectAsStateWithLifecycle()
    val vietmapRelayState by viewModel.vietmapRelayState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var listenerEnabled by remember {
        mutableStateOf(VietmapBridge.isNotificationListenerEnabled(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerEnabled = VietmapBridge.isNotificationListenerEnabled(context)
                viewModel.voiceAlertManager.refreshAudioDevices()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    text = "Settings & Protocol",
                    style = MaterialTheme.typography.headlineMedium
                )
            }

            // 1. Saved Repi Band Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Paired Smartband",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (!prefs.savedDeviceAddress.isNullOrBlank()) {
                                "${prefs.savedDeviceName ?: "Repi Band"} (${prefs.savedDeviceAddress})"
                            } else {
                                "No saved Repi Band yet"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-Reconnect on Launch", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Reconnects automatically to your last paired Repi Band",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.autoReconnect,
                                onCheckedChange = { viewModel.setAutoReconnect(it) },
                                modifier = Modifier.testTag("auto_reconnect_switch")
                            )
                        }

                        if (!prefs.savedDeviceAddress.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { viewModel.forgetSavedBand() },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("forget_band_button")
                            ) {
                                Text("Forget Saved Band")
                            }
                        }
                    }
                }
            }

            // 1b. Vietmap Live Notification Relay Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        1.dp,
                        if (listenerEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Liên kết Vietmap Live & WYN",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (listenerEnabled) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                }
                            ) {
                                Text(
                                    text = if (listenerEnabled) "Đã cấp quyền" else "Chưa cấp quyền",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (listenerEnabled) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Text(
                            text = "Bắt thông báo chỉ đường, tốc độ, khu dân cư & camera từ app Vietmap Live hoặc WYN rồi chuyển tiếp sang đồng hồ (H Band) và loa tiếng Việt.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Chuyển tiếp sang đồng hồ", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Tự gửi mũi tên / camera / tốc độ từ Vietmap & WYN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.vietmapRelayEnabled,
                                onCheckedChange = { viewModel.setVietmapRelayEnabled(it) },
                                modifier = Modifier.testTag("vietmap_relay_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Đọc tiếng Việt qua loa", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Phát giọng đọc cảnh báo nhận từ Vietmap & WYN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.vietmapRelayVoiceEnabled,
                                onCheckedChange = { viewModel.setVietmapRelayVoiceEnabled(it) },
                                modifier = Modifier.testTag("vietmap_voice_relay_switch")
                            )
                        }

                        if (!vietmapRelayState.lastTitle.isNullOrBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "${VietmapBridge.sourceDisplayName(vietmapRelayState.lastSourcePackage)} · Gần nhất (${vietmapRelayState.forwardedCount} lần):",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = vietmapRelayState.lastTitle.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!vietmapRelayState.lastBody.isNullOrBlank()) {
                                        Text(
                                            text = vietmapRelayState.lastBody.orEmpty(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(VietmapBridge.buildListenerSettingsIntent())
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("grant_vietmap_listener_button")
                            ) {
                                Icon(
                                    Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(
                                    if (listenerEnabled) "Quản lý quyền" else "Cấp quyền",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            OutlinedButton(
                                onClick = { viewModel.sendTestVietmapRelay() },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("test_vietmap_relay_button")
                            ) {
                                Text("Thử đẩy", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 2. Haptic & Turn Alert Thresholds
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Haptic & Turn Alerts",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Text(
                            text = "Wrist Vibration Intensity",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val levels = listOf(0 to "Off", 1 to "Mild", 2 to "Strong")
                            levels.forEach { (level, label) ->
                                FilterChip(
                                    selected = prefs.vibrationIntensity == level,
                                    onClick = { viewModel.setVibrationIntensity(level) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("vib_level_$level")
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Text(
                            text = "Pre-Turn Warning Distance",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(100, 150, 250, 300).forEach { meters ->
                                FilterChip(
                                    selected = prefs.preTurnAlertMeters == meters,
                                    onClick = { viewModel.setPreTurnAlertMeters(meters) },
                                    label = { Text("${meters}m") },
                                    modifier = Modifier.testTag("preturn_$meters")
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Voice Alerts on Watch Speaker", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    watchAudioStatus.routeSummary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.voiceAlertsEnabled,
                                onCheckedChange = { viewModel.setVoiceAlertsEnabled(it) },
                                modifier = Modifier.testTag("voice_alerts_switch")
                            )
                        }

                        Text(
                            text = "Watch Audio Route",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "auto" to "Auto",
                                "a2dp" to "Media A2DP",
                                "sco" to "Call SCO"
                            ).forEach { (mode, label) ->
                                FilterChip(
                                    selected = prefs.watchAudioRouteMode == mode,
                                    onClick = { viewModel.setWatchAudioRouteMode(mode) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("audio_route_$mode")
                                )
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Cuộc gọi điện thoại & Âm thanh nghe nhìn",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = audioProfileState.statusMessageVi,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(viewModel.openBluetoothSettings())
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("open_bluetooth_settings_button")
                                    ) {
                                        Text("Cài đặt Bluetooth", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Button(
                                        onClick = { viewModel.stopAppAndAudio() },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("stop_app_and_audio_button")
                                    ) {
                                        Text("Dừng app", maxLines = 1)
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Text(
                            text = "Nhắc lại giới hạn tốc độ đoạn đường",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                10 to "10s",
                                15 to "15s",
                                30 to "30s",
                                0 to "1 lần"
                            ).forEach { (sec, label) ->
                                FilterChip(
                                    selected = prefs.speedZoneReminderSeconds == sec,
                                    onClick = { viewModel.setSpeedZoneReminderSeconds(sec) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("speed_zone_repeat_$sec")
                                )
                            }
                        }

                        Text(
                            text = "Nhắc lại khi chạy quá tốc độ",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                5 to "5s",
                                10 to "10s",
                                15 to "15s"
                            ).forEach { (sec, label) ->
                                FilterChip(
                                    selected = prefs.overSpeedRepeatSeconds == sec,
                                    onClick = { viewModel.setOverSpeedRepeatSeconds(sec) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("overspeed_repeat_$sec")
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Metric Units (m / km)", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Toggle off for Imperial feet / miles",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.useMetricUnits,
                                onCheckedChange = { viewModel.setUseMetricUnits(it) },
                                modifier = Modifier.testTag("metric_units_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Obsidian Cockpit Dark Theme", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "High-contrast dark HUD for night & outdoor riding",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = prefs.darkCockpitTheme,
                                onCheckedChange = { viewModel.setDarkCockpitTheme(it) },
                                modifier = Modifier.testTag("dark_theme_switch")
                            )
                        }
                    }
                }
            }

            // 2b. Saved Custom Cameras & Speed Signs Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Điểm cảnh báo tự lưu (${customHazards.size})",
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (customHazards.isNotEmpty()) {
                                TextButton(
                                    onClick = { viewModel.clearAllCustomHazards() },
                                    modifier = Modifier.testTag("clear_all_custom_hazards_button")
                                ) {
                                    Text("Xóa hết", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }

                        if (customHazards.isEmpty()) {
                            Text(
                                text = "Chưa có điểm nào. Mở bản đồ ở tab Cockpit, bấm nút ghim điểm ở góc phải rồi chạm vào vị trí để lưu camera phạt nguội hoặc biển tốc độ.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            customHazards.forEachIndexed { idx, pin ->
                                if (idx > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    val icon = when (pin.type) {
                                        CustomHazardType.SPEED_CAMERA -> Icons.Rounded.CameraAlt
                                        CustomHazardType.RED_LIGHT_CAMERA -> Icons.Rounded.Traffic
                                        CustomHazardType.SPEED_LIMIT_SIGN -> Icons.Rounded.Speed
                                    }
                                    val tint = when (pin.type) {
                                        CustomHazardType.SPEED_CAMERA -> Color(0xFFE65100)
                                        CustomHazardType.RED_LIGHT_CAMERA -> Color(0xFFD32F2F)
                                        CustomHazardType.SPEED_LIMIT_SIGN -> Color(0xFFD32F2F)
                                    }
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = tint,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        val title = pin.type.labelVi +
                                            (pin.maxSpeedKmh?.let { " • $it km/h" } ?: "")
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = pin.note.ifBlank {
                                                String.format("%.5f, %.5f", pin.lat, pin.lng)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.deleteCustomHazard(pin.id) },
                                        modifier = Modifier.testTag("delete_saved_pin_${pin.id}")
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Xóa điểm cảnh báo",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. GATT Protocol Spec Reference Card
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Repi Band BLE GATT Spec",
                            style = MaterialTheme.typography.titleMedium
                        )
                        val specs = listOf(
                            "Repi Nav Service" to "0000FEE0-...-00805F9B34FB",
                            "Nav Frame Char (0xFF01)" to "Magic RN | Opcode | Dist | ETA | Text | XOR",
                            "Haptic Char (0xFF02)" to "Magic RH | Pattern | Repeat | ms | Level",
                            "SIG Alert Notif (0x1811)" to "0x2A46 New Alert (Cat 0x05 + UTF-8)",
                            "SIG Immediate Alert" to "0x1802 / 0x2A06 (0x00, 0x01, 0x02)",
                            "Nordic UART Fallback" to "6E400001 / RX 6E400002 (NAV|...)"
                        )
                        specs.forEach { (label, value) ->
                            Column {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                        }
                    }
                }
            }
        }
    }
}
