package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.esp32.Esp32ConnectionStatus
import com.example.esp32.Esp32DisplayMode
import com.example.service.RepiNavigationService
import com.example.ui.RepiNavViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Esp32StreamCard(
    viewModel: RepiNavViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val streamState by viewModel.esp32StreamState.collectAsStateWithLifecycle()

    var hostInput by remember { mutableStateOf(prefs.esp32Host) }
    var portInput by remember { mutableStateOf(prefs.esp32Port.toString()) }
    var batteryUnrestricted by remember {
        mutableStateOf(RepiNavigationService.isIgnoringBatteryOptimizations(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryUnrestricted = RepiNavigationService.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(prefs.esp32Host) {
        if (hostInput != prefs.esp32Host) hostInput = prefs.esp32Host
    }
    LaunchedEffect(prefs.esp32Port) {
        val prefStr = prefs.esp32Port.toString()
        if (portInput != prefStr) portInput = prefStr
    }

    val statusColor = when (streamState.status) {
        Esp32ConnectionStatus.STREAMING -> MaterialTheme.colorScheme.primary
        Esp32ConnectionStatus.CONNECTED -> MaterialTheme.colorScheme.tertiary
        Esp32ConnectionStatus.ERROR -> MaterialTheme.colorScheme.error
        Esp32ConnectionStatus.TESTING -> MaterialTheme.colorScheme.secondary
        Esp32ConnectionStatus.IDLE -> MaterialTheme.colorScheme.outline
    }

    val parsedPort = portInput.toIntOrNull()?.coerceIn(1, 65535) ?: 8080

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("esp32_stream_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (streamState.isStreaming) 1.5.dp else 1.dp,
            color = if (streamState.isStreaming) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Status Chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = statusColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = if (streamState.isStreaming) {
                                Icons.Rounded.CastConnected
                            } else {
                                Icons.Rounded.Cast
                            },
                            contentDescription = "ESP32-2432S028 Live Map",
                            tint = statusColor,
                            modifier = Modifier
                                .padding(10.dp)
                                .size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "ESP32-2432S028 Live Map",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Truyền bản đồ qua Wi-Fi / Hotspot",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = if (streamState.isStreaming) "LIVE" else streamState.status.labelVi,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                            maxLines = 1
                        )
                    }
                }
            }

            // Live Frame Preview (exact image pushed to ILI9341 TFT)
            val previewRatio = if (prefs.esp32Landscape) 320f / 240f else 240f / 320f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                val bmp = streamState.previewBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Bản xem trước khung hình Live Map gửi tới ESP32-2432S028",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .padding(8.dp)
                            .heightIn(max = if (prefs.esp32Landscape) 210.dp else 260.dp)
                            .aspectRatio(previewRatio)
                            .clip(RoundedCornerShape(10.dp))
                            .testTag("esp32_live_preview_image")
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 22.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Map,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "Bấm \"Bắt đầu truyền Live Map\" để xem khung hình ${if (prefs.esp32Landscape) "320×240" else "240×320"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Live status & telemetry metrics
            Text(
                text = streamState.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (streamState.status == Esp32ConnectionStatus.ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (streamState.framesSent > 0 || streamState.lastFrameSizeBytes > 0) {
                val sizeKb = String.format("%.1f KB", streamState.lastFrameSizeBytes / 1024.0)
                Text(
                    text = "$sizeKb · ${streamState.lastLatencyMs} ms · ${streamState.framesSent} khung đã gửi",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // IP & Port Inputs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = { hostInput = it },
                    label = { Text("IP ESP32") },
                    placeholder = { Text("192.168.4.1") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Wifi, contentDescription = null)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("esp32_host_input")
                )
                OutlinedTextField(
                    value = portInput,
                    onValueChange = { value ->
                        portInput = value.filter { it.isDigit() }.take(5)
                    },
                    label = { Text("Cổng") },
                    placeholder = { Text("8080") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .width(100.dp)
                        .testTag("esp32_port_input")
                )
            }

            // Display Mode Chips (Map vs Simple Red-Circle Speed HUD)
            val currentMode = Esp32DisplayMode.fromId(prefs.esp32DisplayMode)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Chế độ hiển thị",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Esp32DisplayMode.entries.forEach { mode ->
                        FilterChip(
                            selected = currentMode == mode,
                            onClick = { viewModel.setEsp32DisplayMode(mode) },
                            label = { Text(mode.labelVi) },
                            modifier = Modifier.testTag("esp32_mode_${mode.id}_chip")
                        )
                    }
                }
            }

            // Orientation Chips
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Hướng màn hình CYD",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = !prefs.esp32Landscape,
                        onClick = { viewModel.setEsp32Landscape(false) },
                        label = { Text("Dọc 240×320") },
                        modifier = Modifier.testTag("esp32_orient_portrait_chip")
                    )
                    FilterChip(
                        selected = prefs.esp32Landscape,
                        onClick = { viewModel.setEsp32Landscape(true) },
                        label = { Text("Ngang 320×240") },
                        modifier = Modifier.testTag("esp32_orient_landscape_chip")
                    )
                }
            }

            // FPS & Zoom Chips (hide zoom in Simple HUD mode)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tốc độ khung hình",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 4).forEach { fps ->
                            FilterChip(
                                selected = prefs.esp32Fps == fps,
                                onClick = { viewModel.setEsp32Fps(fps) },
                                label = { Text("${fps} fps") },
                                modifier = Modifier.testTag("esp32_fps_${fps}_chip")
                            )
                        }
                    }
                }
                if (currentMode == Esp32DisplayMode.MAP) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mức thu phóng",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(15, 16, 17).forEach { z ->
                                FilterChip(
                                    selected = prefs.esp32MapZoom == z,
                                    onClick = { viewModel.setEsp32MapZoom(z) },
                                    label = { Text("z$z") },
                                    modifier = Modifier.testTag("esp32_zoom_${z}_chip")
                                )
                            }
                        }
                    }
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.testEsp32Connection(hostInput, parsedPort) },
                    enabled = streamState.status != Esp32ConnectionStatus.TESTING,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("esp32_test_connection_button")
                ) {
                    if (streamState.status == Esp32ConnectionStatus.TESTING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Rounded.NetworkCheck, contentDescription = null)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Kiểm tra")
                }

                if (streamState.isStreaming) {
                    Button(
                        onClick = { viewModel.stopEsp32Streaming() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("esp32_stop_stream_button")
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Dừng truyền", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Button(
                        onClick = { viewModel.startEsp32Streaming(hostInput, parsedPort) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("esp32_start_stream_button")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Bắt đầu Live Map", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // Screen-off background keep-alive status & battery optimization guide
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (batteryUnrestricted) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = "Chế độ chạy nền khi tắt màn hình",
                            tint = if (batteryUnrestricted) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (batteryUnrestricted) {
                                "Tắt màn hình vẫn Live: Đã bật giữ CPU + Wi-Fi và không hạn chế pin."
                            } else {
                                "Đã bật giữ CPU + Wi-Fi chạy nền. Nên đặt pin RepiNav sang \"Không hạn chế\" để tắt màn hình lâu không bị hệ thống ngắt."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (!batteryUnrestricted) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        RepiNavigationService.buildBatteryOptimizationSettingsIntent()
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("esp32_battery_settings_button")
                        ) {
                            Text("Mở cài đặt pin (Không hạn chế)", maxLines = 1)
                        }
                    }
                }
            }

            // Firmware guide note
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Text(
                    text = "Firmware Arduino cho bo ESP32-2432S028 có sẵn trong mã nguồn tại: esp32_cyd_repinav/esp32_cyd_repinav.ino (cần thư viện TFT_eSPI + TJpg_Decoder).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }
}
