package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ble.BleConnectionState
import com.example.ble.RepiBandProtocol
import com.example.navigation.DistanceFormatter
import com.example.navigation.NavigationUiState
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldPulse
import com.example.ui.theme.SignalAmber

/**
 * Live AMOLED Wrist Display simulation mirroring the exact frame pushed to the Repi Band.
 * Pulses with concentric haptic rings whenever a BLE vibration command fires.
 */
@Composable
fun BandOledPreview(
    navState: NavigationUiState,
    bleState: BleConnectionState,
    vibrationPulseEvent: Pair<Long, RepiBandProtocol.VibrationPattern>?,
    useMetricUnits: Boolean,
    modifier: Modifier = Modifier
) {
    val pulseAnim = remember { Animatable(0f) }

    LaunchedEffect(vibrationPulseEvent?.first) {
        if (vibrationPulseEvent != null) {
            pulseAnim.snapTo(0f)
            pulseAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 750, easing = FastOutSlowInEasing)
            )
        }
    }

    val accentColor = when (navState.alertStage) {
        RepiBandProtocol.AlertStage.ARRIVED -> EmeraldPulse
        RepiBandProtocol.AlertStage.IMMEDIATE_40M -> SignalAmber
        RepiBandProtocol.AlertStage.PREPARE_150M -> ElectricCyan
        else -> ElectricCyan
    }

    val isConnected = bleState is BleConnectionState.Connected
    val formattedDist = DistanceFormatter.format(navState.distanceToNextTurnMeters, useMetricUnits)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        // Animated haptic ripple canvas behind the watch bezel
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
        ) {
            val progress = pulseAnim.value
            if (progress > 0f && progress < 1f) {
                val alpha = (1f - progress) * 0.55f
                drawRoundRect(
                    color = accentColor.copy(alpha = alpha),
                    topLeft = androidx.compose.ui.geometry.Offset(
                        x = 18f - (progress * 18f),
                        y = 14f - (progress * 14f)
                    ),
                    size = androidx.compose.ui.geometry.Size(
                        width = size.width - 36f + (progress * 36f),
                        height = size.height - 28f + (progress * 28f)
                    ),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(68f, 68f),
                    style = Stroke(width = 4.dp.toPx() * (1f - progress * 0.6f))
                )
            }
        }

        // Physical Repi Band OLED capsule
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp)
                .clip(RoundedCornerShape(34.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF05080C), Color(0xFF0B1219))
                    )
                )
                .border(
                    width = 2.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            accentColor.copy(alpha = if (isConnected) 0.85f else 0.35f),
                            Color(0xFF283747)
                        )
                    ),
                    shape = RoundedCornerShape(34.dp)
                )
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Top OLED telemetry bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isConnected) EmeraldPulse else SignalAmber)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.Bluetooth,
                            contentDescription = null,
                            tint = if (isConnected) EmeraldPulse else Color(0xFF8AA0B5),
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isConnected) {
                                (bleState as BleConnectionState.Connected).deviceName.uppercase()
                            } else {
                                "REPI OLED PREVIEW"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isConnected) EmeraldPulse else Color(0xFF8AA0B5),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (vibrationPulseEvent != null && pulseAnim.value < 0.99f && pulseAnim.value > 0f) {
                            Icon(
                                imageVector = Icons.Rounded.Vibration,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = if (navState.etaMinutes > 0) "${navState.etaMinutes}m ETA" else "READY",
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Main OLED turn-by-turn row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(accentColor.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        ManeuverGlyph(
                            maneuver = navState.currentManeuver,
                            tint = accentColor,
                            modifier = Modifier.size(38.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = formattedDist,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.displayMedium,
                                color = Color.White,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = navState.alertStage.label.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = accentColor,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        Text(
                            text = navState.currentStreet,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color(0xFFD5E1ED),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val limit = navState.roadSpeedLimitKmh
                        val camDist = navState.nearestCameraDistanceMeters
                        if (limit != null || camDist != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (limit != null) {
                                    Text(
                                        text = "${navState.currentSpeedKmh}/${limit} km/h",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (navState.isOverSpeedLimit) Color(0xFFFF5252) else EmeraldPulse
                                    )
                                }
                                if (camDist != null && camDist <= 1000) {
                                    Text(
                                        text = "◉ CAM ${DistanceFormatter.format(camDist, useMetricUnits)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = SignalAmber
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
