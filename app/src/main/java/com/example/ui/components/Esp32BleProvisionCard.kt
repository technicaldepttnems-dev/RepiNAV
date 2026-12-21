package com.example.ui.components

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.esp32.Esp32BleConnectionState
import com.example.esp32.Esp32WifiProvisionPhase
import com.example.ui.RepiNavViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Esp32BleProvisionCard(
    viewModel: RepiNavViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bleState by viewModel.esp32BleState.collectAsStateWithLifecycle()
    val devices by viewModel.discoveredEsp32Devices.collectAsStateWithLifecycle()
    val wifiStatus by viewModel.esp32BleWifiStatus.collectAsStateWithLifecycle()
    val statusNote by viewModel.esp32BleNote.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()

    var ssidInput by remember { mutableStateOf(prefs.esp32WifiSsid) }
    var passwordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    LaunchedEffect(prefs.esp32WifiSsid) {
        if (ssidInput.isEmpty() && prefs.esp32WifiSsid.isNotEmpty()) {
            ssidInput = prefs.esp32WifiSsid
        }
    }

    val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
        )
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    val enableBtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (viewModel.esp32BleProvisioner.isBluetoothEnabled()) {
            viewModel.startEsp32BleScan()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            if (!viewModel.esp32BleProvisioner.isBluetoothEnabled()) {
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                viewModel.startEsp32BleScan()
            }
        } else {
            Toast.makeText(
                context,
                "Cần quyền Bluetooth để tìm và gửi Wi-Fi cho ESP32",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val connected = bleState as? Esp32BleConnectionState.Connected
    val isScanning = bleState is Esp32BleConnectionState.Scanning
    val isConnecting = bleState is Esp32BleConnectionState.Connecting

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("esp32_ble_provision_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (connected != null) 1.5.dp else 1.dp,
            color = if (connected != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (connected != null) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        }
                    ) {
                        Icon(
                            imageVector = when {
                                connected != null -> Icons.Rounded.BluetoothConnected
                                isScanning || isConnecting -> Icons.Rounded.BluetoothSearching
                                else -> Icons.Rounded.Bluetooth
                            },
                            contentDescription = "Cấu hình Bluetooth ESP32",
                            tint = if (connected != null) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier
                                .padding(10.dp)
                                .size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Kết nối Bluetooth → Wi-Fi Hotspot",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Gửi mạng Wi-Fi phát từ điện thoại cho ESP32 & tự lấy IP",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Status note
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = when {
                    bleState is Esp32BleConnectionState.Error ->
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                    wifiStatus.phase == Esp32WifiProvisionPhase.CONNECTED ->
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                val message = when (val st = bleState) {
                    is Esp32BleConnectionState.Error -> st.message
                    else -> statusNote
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (bleState is Esp32BleConnectionState.Error) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }

            // Scan / Disconnect Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (connected != null) {
                    OutlinedButton(
                        onClick = { viewModel.disconnectEsp32Ble() },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("esp32_ble_disconnect_button")
                    ) {
                        Text("Ngắt BLE (${connected.deviceName})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Button(
                        onClick = {
                            if (isScanning) {
                                viewModel.stopEsp32BleScan()
                            } else {
                                if (!viewModel.esp32BleProvisioner.hasScanPermission() ||
                                    !viewModel.esp32BleProvisioner.hasConnectPermission()
                                ) {
                                    permissionLauncher.launch(requiredPermissions)
                                } else if (!viewModel.esp32BleProvisioner.isBluetoothEnabled()) {
                                    enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                } else {
                                    viewModel.startEsp32BleScan()
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("esp32_ble_scan_button")
                    ) {
                        if (isScanning || isConnecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (isConnecting) "Đang nối…" else "Dừng quét")
                        } else {
                            Icon(Icons.Rounded.BluetoothSearching, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Quét RepiNav-ESP32")
                        }
                    }
                }
            }

            // Discovered BLE devices list
            if (connected == null && devices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Thiết bị Bluetooth tìm thấy",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    devices.forEach { dev ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (dev.matchesRepiNav) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            border = BorderStroke(
                                1.dp,
                                if (dev.matchesRepiNav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.connectEsp32Ble(dev) }
                                .testTag("esp32_ble_device_${dev.address}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = dev.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (dev.matchesRepiNav) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${dev.address} · RSSI ${dev.rssi} dBm",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "Kết nối",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            // Wi-Fi Hotspot Provisioning Form (shown when connected over BLE)
            if (connected != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "Thông tin Wi-Fi Hotspot phát từ điện thoại",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                OutlinedTextField(
                    value = ssidInput,
                    onValueChange = { ssidInput = it },
                    label = { Text("Tên Wi-Fi Hotspot (SSID)") },
                    placeholder = { Text("Ví dụ: Redmi_Hotspot") },
                    leadingIcon = { Icon(Icons.Rounded.Wifi, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("esp32_hotspot_ssid_input")
                )

                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    label = { Text("Mật khẩu Hotspot") },
                    placeholder = { Text("Để trống nếu không đặt mật khẩu") },
                    leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(
                            onClick = { showPassword = !showPassword },
                            modifier = Modifier.testTag("esp32_toggle_wifi_password")
                        ) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPassword) "Ẩn mật khẩu" else "Hiện mật khẩu"
                            )
                        }
                    },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("esp32_hotspot_password_input")
                )

                Button(
                    onClick = {
                        if (ssidInput.isBlank()) {
                            Toast.makeText(context, "Nhập tên Wi-Fi Hotspot trước", Toast.LENGTH_SHORT).show()
                        } else {
                            viewModel.sendWifiConfigToEsp32(ssidInput, passwordInput)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("esp32_send_wifi_button")
                ) {
                    Icon(Icons.Rounded.Send, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Gửi Wi-Fi qua Bluetooth cho ESP32")
                }

                // Auto-start button once ESP32 reports connected IP
                if (wifiStatus.phase == Esp32WifiProvisionPhase.CONNECTED && !wifiStatus.ipAddress.isNullOrBlank()) {
                    Button(
                        onClick = {
                            viewModel.startEsp32Streaming(wifiStatus.ipAddress, wifiStatus.port)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("esp32_autostart_stream_button")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Bắt đầu Live Map (${wifiStatus.ipAddress})")
                    }
                }

                // Quick BLE Control Chips
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val nextLandscape = !prefs.esp32Landscape
                            viewModel.setEsp32Landscape(nextLandscape)
                            viewModel.sendEsp32BleControl(if (nextLandscape) "ROT:1" else "ROT:0")
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("esp32_ble_rotate_button")
                    ) {
                        Icon(Icons.Rounded.ScreenRotation, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Xoay màn hình")
                    }

                    OutlinedButton(
                        onClick = { viewModel.sendEsp32BleControl("CLEAR_WIFI") },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("esp32_ble_clear_wifi_button")
                    ) {
                        Icon(Icons.Rounded.WifiOff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Xóa Wi-Fi")
                    }
                }
            }
        }
    }
}
