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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.RepiNavViewModel

@Composable
fun SettingsScreen(
    viewModel: RepiNavViewModel,
    modifier: Modifier = Modifier
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val watchAudioStatus by viewModel.watchAudioStatus.collectAsStateWithLifecycle()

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
