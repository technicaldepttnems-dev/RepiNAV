package com.example.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ble.BleConnectionState
import com.example.ble.DeliveryStatus
import com.example.ble.RepiBandProtocol
import com.example.service.RepiNavigationService
import com.example.ui.RepiNavViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(
    viewModel: RepiNavViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bleState by viewModel.bleState.collectAsStateWithLifecycle()
    val devices by viewModel.discoveredDevices.collectAsStateWithLifecycle()
    val logs by viewModel.transmissionLogs.collectAsStateWithLifecycle()
    val wearablesOnly by viewModel.wearablesOnlyFilter.collectAsStateWithLifecycle()
    val watchMirrorEnabled by viewModel.watchMirrorEnabled.collectAsStateWithLifecycle()
    val watchAudioStatus by viewModel.watchAudioStatus.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()

    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allGranted = grants.values.all { it }
        if (allGranted) {
            viewModel.startBleScan()
        } else {
            Toast.makeText(
                context,
                "Bluetooth permissions are required to scan and pair with Repi Band.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    var hasNotifPermission by remember {
        mutableStateOf(RepiNavigationService.hasNotificationPermission(context))
    }
    var showAllGattChars by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted || RepiNavigationService.hasNotificationPermission(context)
        if (hasNotifPermission) {
            viewModel.onNotificationPermissionGranted()
        }
    }

    val enableBtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (viewModel.bleManager.isBluetoothEnabled()) {
            viewModel.startBleScan()
        }
    }

    val requiredBlePermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
        )
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    val visibleDevices = if (wearablesOnly) {
        devices.filter { it.isRepiCandidate }
    } else {
        devices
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
            // 1. Hero Repi Band Pairing Banner
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_repi_hero_1797604399569),
                                contentDescription = "Repi Band smartwatch pairing preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color(0xD90A0F14)
                                            )
                                        )
                                    )
                            )
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(16.dp)
                            ) {
                                Text(
                                    text = "Repi Band BLE Link",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = Color.White
                                )
                                Text(
                                    text = when (val st = bleState) {
                                        is BleConnectionState.Connected ->
                                            "Paired to ${st.deviceName} (${st.address}) · MTU ${st.mtu}"
                                        is BleConnectionState.Connecting ->
                                            "Connecting to ${st.deviceName}…"
                                        is BleConnectionState.DiscoveringServices ->
                                            "Discovering GATT navigation services…"
                                        is BleConnectionState.Scanning ->
                                            "Scanning nearby BLE wearables…"
                                        is BleConnectionState.Error -> st.message
                                        BleConnectionState.Disconnected ->
                                            "Pair your Repi Band to stream turn alerts & haptic pulses"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFFD5E1ED),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Scan / Connect Action Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isScanning = bleState is BleConnectionState.Scanning
                            val isConnected = bleState is BleConnectionState.Connected

                            if (!viewModel.bleManager.isBluetoothAvailable()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Rounded.BluetoothDisabled,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "No BLE radio on this device/emulator — use local OLED & packet preview below.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                Button(
                                    onClick = {
                                        when {
                                            isScanning -> viewModel.stopBleScan()
                                            !viewModel.bleManager.hasScanPermission() ||
                                                !viewModel.bleManager.hasConnectPermission() -> {
                                                blePermissionLauncher.launch(requiredBlePermissions)
                                            }
                                            !viewModel.bleManager.isBluetoothEnabled() -> {
                                                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                            }
                                            else -> viewModel.startBleScan()
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("ble_scan_button")
                                ) {
                                    if (isScanning) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Stop Scan")
                                    } else {
                                        Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Scan Repi Band")
                                    }
                                }

                                if (isConnected) {
                                    OutlinedButton(
                                        onClick = { viewModel.disconnectBand() },
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error
                                        ),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("ble_disconnect_button")
                                    ) {
                                        Text("Disconnect")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 1b. Watch Notification Mirror (H Band / REPI Band Bridge)
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Watch Mirror (H Band)",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = if (hasNotifPermission) {
                                            "Ready • Mirrors turn alerts via H Band"
                                        } else {
                                            "Notification permission needed"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (hasNotifPermission) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        }
                                    )
                                }
                            }
                            Switch(
                                checked = watchMirrorEnabled,
                                onCheckedChange = { viewModel.setWatchMirrorEnabled(it) },
                                modifier = Modifier.testTag("watch_mirror_switch")
                            )
                        }

                        Text(
                            text = "REPI Band uses the H Band app for message push. Keep your band paired in H Band, enable RepiNav under H Band → Device → Message Push → Other Apps, and leave Watch Mirror ON (disconnect raw GATT above if H Band drops).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                Button(
                                    onClick = {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("grant_notifications_button")
                                ) {
                                    Text("Allow Notifications")
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = {
                                        viewModel.sendWatchMirrorTestAlert()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("test_watch_mirror_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.NotificationsActive,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Test Watch Alert Push")
                                }
                            }
                        }
                    }
                }
            }

            // 1c. Watch Speaker Voice Alerts (Bluetooth Audio A2DP / Call SCO)
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = if (watchAudioStatus.isBluetoothAudioConnected) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (watchAudioStatus.isBluetoothAudioConnected) {
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Rounded.VolumeUp,
                                    contentDescription = null,
                                    tint = if (watchAudioStatus.isBluetoothAudioConnected) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Watch Speaker Voice Alerts",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = watchAudioStatus.routeSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (watchAudioStatus.isBluetoothAudioConnected) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                            Switch(
                                checked = prefs.voiceAlertsEnabled,
                                onCheckedChange = { viewModel.setVoiceAlertsEnabled(it) },
                                modifier = Modifier.testTag("devices_voice_alerts_switch")
                            )
                        }

                        Text(
                            text = "Reads speed warnings, camera alerts, and turn cues aloud via the smartwatch speaker. Pair REPI Band Audio / Call Audio in Android Bluetooth settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "auto" to "Auto",
                                "a2dp" to "Media (A2DP)",
                                "sco" to "Call Audio (SCO)"
                            ).forEach { (mode, label) ->
                                FilterChip(
                                    selected = prefs.watchAudioRouteMode == mode,
                                    onClick = { viewModel.setWatchAudioRouteMode(mode) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("devices_audio_route_$mode")
                                )
                            }
                        }

                        FilledTonalButton(
                            onClick = { viewModel.testWatchSpeaker() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("test_watch_speaker_button")
                        ) {
                            Icon(
                                Icons.Rounded.VolumeUp,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Test Watch Speaker")
                        }
                    }
                }
            }

            // 2. Active Connected Telemetry Card
            (bleState as? BleConnectionState.Connected)?.let { connected ->
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary)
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
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Rounded.BluetoothConnected,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = connected.deviceName,
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = connected.address,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.bleManager.refreshSignalAndBattery() },
                                    modifier = Modifier.testTag("refresh_telemetry_button")
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh battery & RSSI")
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                AssistChip(
                                    onClick = {},
                                    label = {
                                        Text(connected.batteryPercent?.let { "Battery $it%" } ?: "Battery N/A")
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.BatteryStd, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                )
                                AssistChip(
                                    onClick = {},
                                    label = {
                                        Text(connected.rssi?.let { "RSSI $it dBm" } ?: "MTU ${connected.mtu}")
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                )
                            }

                            Text(
                                text = "Active Channels: ${connected.supportedChannels.joinToString(" · ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                OutlinedButton(
                                    onClick = {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("enable_watch_mirror_notifications_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.NotificationsActive,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Allow Notifications for Watch Mirroring")
                                }
                            }

                            val writableChars = connected.discoveredCharacteristics.filter { it.isWritable }
                            if (writableChars.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Text(
                                    text = "Writable GATT Targets (${writableChars.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    writableChars.forEach { info ->
                                        val isSelected = connected.selectedCustomTarget?.characteristicUuid == info.characteristicUuid &&
                                            connected.selectedCustomTarget.serviceUuid == info.serviceUuid
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = { viewModel.selectGattTarget(info) },
                                            label = { Text("${info.shortUuid} (${info.propertiesLabel})") },
                                            modifier = Modifier.testTag("gatt_target_${info.shortUuid}")
                                        )
                                    }
                                }
                            }

                            if (connected.discoveredCharacteristics.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Discovered GATT (${connected.discoveredCharacteristics.size} chars)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    TextButton(
                                        onClick = { showAllGattChars = !showAllGattChars },
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Text(if (showAllGattChars) "Hide" else "Inspect")
                                    }
                                }
                                if (showAllGattChars) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        connected.discoveredCharacteristics.forEach { charInfo ->
                                            Text(
                                                text = "${charInfo.shortUuid} [${charInfo.propertiesLabel}] • ${charInfo.characteristicUuid}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Discovered BLE Devices List
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Nearby BLE Devices (${visibleDevices.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    FilterChip(
                        selected = wearablesOnly,
                        onClick = { viewModel.setWearablesOnlyFilter(!wearablesOnly) },
                        label = { Text("Wearables Only") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Watch, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        modifier = Modifier.testTag("wearables_filter_chip")
                    )
                }
            }

            if (visibleDevices.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bluetooth,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = if (bleState is BleConnectionState.Scanning) {
                                    "Listening for Repi Band BLE advertisements…"
                                } else {
                                    "Tap \"Scan Repi Band\" to discover nearby Bluetooth LE wearables"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(visibleDevices, key = { it.address }) { device ->
                    val isThisConnected = (bleState as? BleConnectionState.Connected)?.address == device.address
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (device.isRepiCandidate) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ble_device_${device.address}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (device.isRepiCandidate) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (device.isRepiCandidate) Icons.Rounded.Watch else Icons.Rounded.Bluetooth,
                                    contentDescription = null,
                                    tint = if (device.isRepiCandidate) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = device.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = device.address,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        Icons.Rounded.SignalCellularAlt,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "${device.rssi} dBm",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    if (isThisConnected) viewModel.disconnectBand()
                                    else viewModel.connectToBand(device)
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("pair_device_${device.address}")
                            ) {
                                Text(if (isThisConnected) "Unpair" else "Pair")
                            }
                        }
                    }
                }
            }

            // 4. Turn-by-Turn & Vibration Signal Test Console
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
                            text = "Test Navigation & Vibration Signals",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Send live BLE maneuver frames and haptic pulse patterns directly to your Repi Band (or preview packets locally).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "Turn-by-Turn Alerts",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val maneuverTests = listOf(
                                Triple(RepiBandProtocol.ManeuverType.TURN_LEFT, 120, "Đường Lê Lợi"),
                                Triple(RepiBandProtocol.ManeuverType.TURN_RIGHT, 40, "Đường Nguyễn Huệ"),
                                Triple(RepiBandProtocol.ManeuverType.ROUNDABOUT, 180, "Lối ra 2 · Pasteur"),
                                Triple(RepiBandProtocol.ManeuverType.U_TURN, 35, "Võ Văn Kiệt"),
                                Triple(RepiBandProtocol.ManeuverType.ARRIVE, 0, "Điểm đến")
                            )
                            maneuverTests.forEach { (maneuver, dist, street) ->
                                FilledTonalButton(
                                    onClick = { viewModel.sendManualManeuverTest(maneuver, dist, street) },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("test_maneuver_${maneuver.name.lowercase()}")
                                ) {
                                    Text(
                                        if (dist > 0) "${maneuver.watchSymbol} ${maneuver.shortLabel} ${dist}m"
                                        else "${maneuver.watchSymbol} ${maneuver.shortLabel}"
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Speed & Traffic Camera Alerts",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { viewModel.sendTestSpeedAlert() },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("test_speed_limit_alert")
                            ) {
                                Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("⚠ Quá tốc độ 65/50")
                            }
                            FilledTonalButton(
                                onClick = { viewModel.sendTestCameraAlert() },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("test_camera_alert")
                            ) {
                                Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("◉ Camera phạt nguội 250m")
                            }
                        }

                        Text(
                            text = "Haptic Vibration Patterns",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.tertiary
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RepiBandProtocol.VibrationPattern.entries.forEach { pattern ->
                                OutlinedButton(
                                    onClick = { viewModel.sendVibrationSignal(pattern) },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("test_vib_${pattern.name.lowercase()}")
                                ) {
                                    Icon(Icons.Rounded.Vibration, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(pattern.displayName)
                                }
                            }
                        }
                    }
                }
            }

            // 5. Live BLE GATT Packet Inspector
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "BLE GATT Packet Inspector (${logs.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (logs.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.bleManager.clearLogs() },
                            modifier = Modifier.testTag("clear_logs_button")
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear packet logs")
                        }
                    }
                }
            }

            if (logs.isEmpty()) {
                item {
                    Text(
                        text = "No packets sent yet. Start a route or tap a test command above to inspect GATT payloads.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                }
            } else {
                items(logs, key = { it.id }) { log ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${log.channelName} [${log.characteristicUuid}]",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                val statusColor = when (log.status) {
                                    DeliveryStatus.SENT -> MaterialTheme.colorScheme.secondary
                                    DeliveryStatus.PREVIEW_ONLY -> MaterialTheme.colorScheme.tertiary
                                    DeliveryStatus.FAILED -> MaterialTheme.colorScheme.error
                                    DeliveryStatus.QUEUED -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    text = log.status.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusColor,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = log.summary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = log.payloadHex,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
