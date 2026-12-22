package com.example.ui.components

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.navigation.DistanceFormatter
import com.example.navigation.NavigationUiState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DriveRedBg = Color(0xFFDC2626)
private val DriveNeonRed = Color(0xFFFF1744)
private val DriveBrandGreen = Color(0xFF008A52)
private val DriveInkDark = Color(0xFF111827)
private val DriveSlateText = Color(0xFF475569)
private val DriveMutedGray = Color(0xFF64748B)
private val DriveSoftGreyBtn = Color(0xFFF1F5F9)
private val DriveLaneBlue = Color(0xFF38BDF8)
private val DriveLaneDeepBlue = Color(0xFF60A5FA)
private val DriveAlertAmber = Color(0xFFD97706)
private val DriveAlertAmberBg = Color(0xFFFEF3C7)
private val DriveSafeGreen = Color(0xFF16A34A)

/**
 * Fullscreen light driving mode featuring:
 * - Stylized RepiNav brand header
 * - Extra-large solid-RED speed-limit circle with oversized bold WHITE text
 * - Bold current speed readout + unit
 * - Top-right quick controls (back to map layers, voice mute toggle)
 * - Animated sky-blue perspective lane lines with rear-view Honda Air Blade (AB) scooter
 * - Bottom-left quick hazard pin button, bottom-right settings button
 * - Pulsing neon-red full-screen glow when exceeding speed limit
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SimpleHudDialog(
    navState: NavigationUiState,
    useMetricUnits: Boolean,
    voiceAlertsEnabled: Boolean = true,
    onToggleVoice: (() -> Unit)? = null,
    onAddHazard: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    var clockText by remember {
        mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
    }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(1000L)
        }
    }

    val isOver = navState.isOverSpeedLimit
    val pulse = if (isOver) rememberNeonPulse() else 0f
    val speedUnit = if (useMetricUnits) "km/h" else "mph"
    val curSpeed = if (useMetricUnits) {
        navState.currentSpeedKmh
    } else {
        (navState.currentSpeedKmh * 0.621371).toInt()
    }
    val limitVal = navState.roadSpeedLimitKmh?.let { raw ->
        if (useMetricUnits) raw else (raw * 0.621371).toInt()
    }
    val limitText = when {
        !navState.activeSpeedRangeLabel.isNullOrBlank() -> navState.activeSpeedRangeLabel
        limitVal != null -> limitVal.toString()
        else -> "--"
    }
    val roadName = (navState.speedLimitRoadName?.takeIf { it.isNotBlank() }
        ?: navState.currentStreet.takeIf { it.isNotBlank() }
        ?: "").trim()
    val camDist = navState.nearestCameraDistanceMeters
    val showCam = camDist != null && camDist <= 1000
    val endedBanner = navState.recentlyEndedLimitText
    val dirLabel = navState.activeZoneDirectionLabel

    // Continuous motion animation for the perspective road streaks
    val laneTransition = rememberInfiniteTransition(label = "drive_lane_motion")
    val lanePhase by laneTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when {
                    navState.currentSpeedKmh >= 70 -> 650
                    navState.currentSpeedKmh >= 40 -> 950
                    navState.currentSpeedKmh >= 10 -> 1450
                    else -> 2800
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "lane_phase"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White)
                .statusBarsPadding()
                .navigationBarsPadding()
                .testTag("simple_hud_fullscreen")
        ) {
            val isLandscape = maxWidth > maxHeight
            val circleSize = if (isLandscape) 128.dp else 134.dp
            val limitFontSp = when {
                limitText.length >= 6 -> if (isLandscape) 34.sp else 36.sp
                limitText.length >= 5 -> if (isLandscape) 40.sp else 42.sp
                limitText.length >= 3 -> if (isLandscape) 52.sp else 56.sp
                else -> if (isLandscape) 64.sp else 70.sp
            }
            val speedFontSp = when {
                curSpeed >= 100 -> if (isLandscape) 64.sp else 78.sp
                else -> if (isLandscape) 72.sp else 88.sp
            }

            // Perspective blue lane lines + Honda Air Blade (AB) scooter hero layer
            DrivingLaneScene(
                lanePhase = lanePhase,
                isMoving = navState.currentSpeedKmh >= 5,
                isOverSpeed = isOver,
                isLandscape = isLandscape,
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.BottomCenter)
            )

            // Full-screen pulsing neon-red alert glow when overspeeding
            NeonOverspeedOverlay(
                visible = isOver,
                strongFill = true
            )

            // Top Header Area: RepiNav brand + Speed Limit (left) + Current Speed (center) + Quick Toggles (right)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = if (isLandscape) 8.dp else 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Brand logo header matching clean road-style wordmark
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "REPINAV",
                        color = DriveBrandGreen,
                        fontSize = if (isLandscape) 24.sp else 30.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 2.5.sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = clockText,
                        color = DriveMutedGray,
                        fontSize = if (isLandscape) 14.sp else 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(Modifier.height(if (isLandscape) 6.dp else 10.dp))

                Box(modifier = Modifier.fillMaxWidth()) {
                    // Top-Left: Extra-large solid RED speed limit circle with bold WHITE text
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.align(Alignment.TopStart)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (isOver) DriveNeonRed else DriveRedBg,
                            border = BorderStroke(
                                width = if (isOver) 5.dp else 4.dp,
                                color = if (isOver) Color(0xFFFFD6DF) else Color.White
                            ),
                            modifier = Modifier
                                .size(circleSize)
                                .shadow(
                                    elevation = 8.dp,
                                    shape = CircleShape,
                                    ambientColor = DriveRedBg.copy(alpha = 0.35f),
                                    spotColor = DriveRedBg.copy(alpha = 0.45f)
                                )
                                .graphicsLayer {
                                    val s = if (isOver) 1f + 0.06f * pulse else 1f
                                    scaleX = s
                                    scaleY = s
                                }
                                .testTag("simple_hud_limit_circle")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = limitText,
                                    color = Color.White,
                                    fontSize = limitFontSp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1
                                )
                            }
                        }

                        if (!dirLabel.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0xFFE0F2FE),
                                border = BorderStroke(1.dp, Color(0xFF38BDF8))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Navigation,
                                        contentDescription = null,
                                        tint = Color(0xFF0284C7),
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        text = dirLabel,
                                        color = Color(0xFF0369A1),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    // Top-Center: Huge current speed + unit
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = if (isLandscape) 6.dp else 18.dp)
                    ) {
                        Text(
                            text = curSpeed.toString(),
                            color = if (isOver) DriveNeonRed else DriveInkDark,
                            fontSize = speedFontSp,
                            lineHeight = speedFontSp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            modifier = Modifier.testTag("simple_hud_speed_text")
                        )
                        Text(
                            text = speedUnit,
                            color = if (isOver) DriveNeonRed else DriveSlateText,
                            fontSize = if (isLandscape) 20.sp else 24.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(8.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isOver) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = DriveNeonRed.copy(alpha = 0.85f + 0.15f * pulse)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WarningAmber,
                                            contentDescription = "Quá tốc độ",
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "QUÁ TỐC ĐỘ",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                    }
                                }
                            } else if (!endedBanner.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xFFDCFCE7),
                                    border = BorderStroke(1.dp, DriveSafeGreen)
                                ) {
                                    Text(
                                        text = endedBanner.uppercase(Locale.getDefault()),
                                        color = DriveSafeGreen,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            if (showCam && camDist != null) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = DriveAlertAmberBg,
                                    border = BorderStroke(1.2.dp, DriveAlertAmber)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CameraAlt,
                                            contentDescription = "Camera phạt nguội",
                                            tint = DriveAlertAmber,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "CAM ${DistanceFormatter.format(camDist, useMetricUnits)}",
                                            color = Color(0xFF92400E),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Top-Right: Emerald layers button (back to map) + Grey speaker toggle button
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Surface(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(14.dp),
                            color = DriveBrandGreen,
                            modifier = Modifier
                                .size(52.dp)
                                .shadow(3.dp, RoundedCornerShape(14.dp))
                                .testTag("close_simple_hud_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Layers,
                                    contentDescription = "Quay lại bản đồ",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Surface(
                            onClick = { onToggleVoice?.invoke() },
                            shape = RoundedCornerShape(14.dp),
                            color = DriveSoftGreyBtn,
                            modifier = Modifier
                                .size(52.dp)
                                .testTag("simple_hud_voice_toggle_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (voiceAlertsEnabled) {
                                        Icons.Rounded.VolumeUp
                                    } else {
                                        Icons.Rounded.VolumeOff
                                    },
                                    contentDescription = if (voiceAlertsEnabled) {
                                        "Tắt cảnh báo giọng nói"
                                    } else {
                                        "Bật cảnh báo giọng nói"
                                    },
                                    tint = if (voiceAlertsEnabled) DriveBrandGreen else DriveMutedGray,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Bottom floating controls matching the minimalist layout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Bottom-Left emerald circular action button (pin camera / speed limit sign)
                Surface(
                    onClick = { onAddHazard?.invoke() },
                    shape = CircleShape,
                    color = DriveBrandGreen,
                    modifier = Modifier
                        .size(56.dp)
                        .shadow(4.dp, CircleShape)
                        .testTag("simple_hud_add_hazard_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.AddLocationAlt,
                            contentDescription = "Báo điểm camera hoặc biển tốc độ",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                if (roadName.isNotEmpty()) {
                    Text(
                        text = roadName,
                        color = DriveSlateText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }

                // Bottom-Right soft grey circular Settings button
                Surface(
                    onClick = {
                        if (onOpenSettings != null) {
                            onOpenSettings()
                        } else {
                            onDismiss()
                        }
                    },
                    shape = CircleShape,
                    color = DriveSoftGreyBtn,
                    modifier = Modifier
                        .size(56.dp)
                        .testTag("simple_hud_settings_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Mở cài đặt",
                            tint = DriveSlateText,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrivingLaneScene(
    lanePhase: Float,
    isMoving: Boolean,
    isOverSpeed: Boolean,
    isLandscape: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scooterImageBitmap = remember(context) {
        ScooterBitmapHelper.loadTransparentScooter(context, maxSampleSize = 2)?.asImageBitmap()
    }

    BoxWithConstraints(modifier = modifier) {
        val laneColorPrimary = if (isOverSpeed) Color(0xFFFF3B5C) else Color(0xFF0EA5E9)
        val laneColorSecondary = if (isOverSpeed) Color(0xFFFF758F) else Color(0xFF38BDF8)

        // Converging 3D-style perspective lane lines & animated speed streaks (100% uninterrupted)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val horizonY = if (isLandscape) h * 0.34f else h * 0.42f
            val bottomY = if (isLandscape) h * 0.90f else h * 0.84f

            val topHalfSpread = if (isLandscape) w * 0.11f else w * 0.15f
            val bottomHalfSpread = if (isLandscape) w * 0.31f else w * 0.42f

            val centerX = w / 2f
            val leftTop = Offset(centerX - topHalfSpread, horizonY)
            val leftBot = Offset(centerX - bottomHalfSpread, bottomY)
            val rightTop = Offset(centerX + topHalfSpread, horizonY)
            val rightBot = Offset(centerX + bottomHalfSpread, bottomY)

            val leftBrush = Brush.linearGradient(
                colors = listOf(
                    laneColorPrimary.copy(alpha = 0.05f),
                    laneColorPrimary.copy(alpha = 0.85f),
                    laneColorSecondary,
                    laneColorPrimary.copy(alpha = 0.15f)
                ),
                start = leftTop,
                end = leftBot
            )
            val rightBrush = Brush.linearGradient(
                colors = listOf(
                    laneColorPrimary.copy(alpha = 0.05f),
                    laneColorPrimary.copy(alpha = 0.85f),
                    laneColorSecondary,
                    laneColorPrimary.copy(alpha = 0.15f)
                ),
                start = rightTop,
                end = rightBot
            )

            // Main bold lane rails
            val railStroke = if (isLandscape) 6.dp.toPx() else 8.dp.toPx()
            drawLine(
                brush = leftBrush,
                start = leftTop,
                end = leftBot,
                strokeWidth = railStroke,
                cap = StrokeCap.Round
            )
            drawLine(
                brush = rightBrush,
                start = rightTop,
                end = rightBot,
                strokeWidth = railStroke,
                cap = StrokeCap.Round
            )

            // Subtle inner parallel motion streaks gliding toward the driver
            val streakCount = if (isMoving) 3 else 2
            val streakStroke = 2.dp.toPx()
            for (i in 0 until streakCount) {
                val baseT = ((lanePhase + i.toFloat() / streakCount) % 1f)
                val segLen = if (isMoving) 0.14f else 0.09f
                val t0 = baseT.coerceIn(0f, 1f)
                val t1 = (baseT + segLen).coerceAtMost(1f)
                if (t1 - t0 < 0.02f) continue

                val alpha = kotlin.math.sin(t0 * Math.PI).toFloat().coerceIn(0f, 0.80f)
                val sColor = laneColorSecondary.copy(alpha = alpha * if (isMoving) 0.90f else 0.55f)

                // Left streak (just inside left rail)
                val lx0 = lerpF(leftTop.x + 12.dp.toPx(), leftBot.x + 24.dp.toPx(), t0)
                val ly0 = lerpF(horizonY, bottomY, t0)
                val lx1 = lerpF(leftTop.x + 12.dp.toPx(), leftBot.x + 24.dp.toPx(), t1)
                val ly1 = lerpF(horizonY, bottomY, t1)
                drawLine(
                    color = sColor,
                    start = Offset(lx0, ly0),
                    end = Offset(lx1, ly1),
                    strokeWidth = streakStroke,
                    cap = StrokeCap.Round
                )

                // Right streak (offset half cycle for natural asymmetry)
                val rt0 = ((lanePhase + 0.5f + i.toFloat() / streakCount) % 1f)
                val rt1 = (rt0 + segLen).coerceAtMost(1f)
                if (rt1 - rt0 >= 0.02f) {
                    val rAlpha = kotlin.math.sin(rt0 * Math.PI).toFloat().coerceIn(0f, 0.80f)
                    val rColor = laneColorSecondary.copy(alpha = rAlpha * if (isMoving) 0.90f else 0.55f)
                    val rx0 = lerpF(rightTop.x - 12.dp.toPx(), rightBot.x - 24.dp.toPx(), rt0)
                    val ry0 = lerpF(horizonY, bottomY, rt0)
                    val rx1 = lerpF(rightTop.x - 12.dp.toPx(), rightBot.x - 24.dp.toPx(), rt1)
                    val ry1 = lerpF(horizonY, bottomY, rt1)
                    drawLine(
                        color = rColor,
                        start = Offset(rx0, ry0),
                        end = Offset(rx1, ry1),
                        strokeWidth = streakStroke,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        // Centered transparent cutout rear-view Honda Air Blade (AB) scooter between the two blue lines
        val scooterSize = if (isLandscape) {
            minOf(maxHeight * 0.56f, 200.dp)
        } else {
            minOf(maxWidth * 0.56f, 228.dp)
        }
        val bottomOffset = if (isLandscape) 14.dp else (maxHeight * 0.16f)

        val avatarModifier = Modifier
            .align(Alignment.BottomCenter)
            .offset(y = -bottomOffset)
            .size(scooterSize)
            .aspectRatio(1f)
            .graphicsLayer {
                translationY = if (isMoving) {
                    kotlin.math.sin(lanePhase * Math.PI * 2.0).toFloat() * 2.5f
                } else {
                    0f
                }
            }
            .testTag("simple_hud_honda_ab_avatar")

        if (scooterImageBitmap != null) {
            Image(
                bitmap = scooterImageBitmap,
                contentDescription = "Xe máy Honda Air Blade nhìn từ phía sau",
                contentScale = ContentScale.Fit,
                modifier = avatarModifier
            )
        } else {
            Image(
                painter = painterResource(id = R.drawable.img_honda_ab_rear_1797945323350),
                contentDescription = "Xe máy Honda Air Blade nhìn từ phía sau",
                contentScale = ContentScale.Fit,
                modifier = avatarModifier
            )
        }
    }
}

private fun lerpF(start: Float, end: Float, fraction: Float): Float {
    return start + (end - start) * fraction
}
