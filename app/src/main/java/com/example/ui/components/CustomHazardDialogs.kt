package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.NotInterested
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.CustomHazardType
import com.example.data.TravelDirection
import com.example.data.TravelDirectionMatcher
import com.example.navigation.LatLngPoint
import com.example.navigation.PlaceSearchResult
import kotlin.math.roundToInt

private data class SpeedPairPreset(val start: Int, val end: Int) {
    val label: String get() = "$start-$end"
}

private val SPEED_PAIR_PRESETS = listOf(
    SpeedPairPreset(40, 40),
    SpeedPairPreset(40, 60),
    SpeedPairPreset(50, 50),
    SpeedPairPreset(50, 60),
    SpeedPairPreset(60, 60),
    SpeedPairPreset(60, 80),
    SpeedPairPreset(80, 80),
    SpeedPairPreset(80, 100)
)

private val SPEED_CHOICES = listOf(30, 40, 50, 60, 70, 80, 90, 100, 120)

fun CustomHazardType.displayIcon(): ImageVector = when (this) {
    CustomHazardType.SPEED_CAMERA -> Icons.Rounded.CameraAlt
    CustomHazardType.RED_LIGHT_CAMERA -> Icons.Rounded.Traffic
    CustomHazardType.SPEED_LIMIT_SIGN -> Icons.Rounded.Speed
    CustomHazardType.END_SPEED_LIMIT -> Icons.Rounded.NotInterested
    CustomHazardType.URBAN_AREA -> Icons.Rounded.LocationCity
    CustomHazardType.END_URBAN_AREA -> Icons.Rounded.CheckCircleOutline
    CustomHazardType.NO_OVERTAKING -> Icons.Rounded.Block
    CustomHazardType.END_NO_OVERTAKING -> Icons.Rounded.CheckCircleOutline
    CustomHazardType.DANGER_SIGN -> Icons.Rounded.WarningAmber
}

fun CustomHazardType.displayTint(): Color = when (this) {
    CustomHazardType.SPEED_CAMERA -> Color(0xFFE65100)
    CustomHazardType.RED_LIGHT_CAMERA -> Color(0xFFDC2626)
    CustomHazardType.SPEED_LIMIT_SIGN -> Color(0xFFDC2626)
    CustomHazardType.END_SPEED_LIMIT -> Color(0xFF475569)
    CustomHazardType.URBAN_AREA -> Color(0xFF0284C7)
    CustomHazardType.END_URBAN_AREA -> Color(0xFF16A34A)
    CustomHazardType.NO_OVERTAKING -> Color(0xFFB91C1C)
    CustomHazardType.END_NO_OVERTAKING -> Color(0xFF16A34A)
    CustomHazardType.DANGER_SIGN -> Color(0xFFD97706)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddCustomHazardDialog(
    location: LatLngPoint,
    currentBearingDeg: Float? = null,
    onReverseGeocode: suspend (LatLngPoint) -> PlaceSearchResult?,
    onSave: (
        type: CustomHazardType,
        maxSpeedKmh: Int?,
        note: String,
        rangeStartSpeedKmh: Int?,
        direction: TravelDirection,
        headingDeg: Float?,
        extraSigns: List<CustomHazardType>
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedSigns by remember { mutableStateOf(setOf(CustomHazardType.SPEED_LIMIT_SIGN)) }
    var useSpeedRange by remember { mutableStateOf(true) }
    var rangeStartSpeed by remember { mutableStateOf<Int?>(40) }
    var selectedMaxSpeed by remember { mutableStateOf<Int?>(40) }
    var selectedDirection by remember { mutableStateOf(TravelDirection.BOTH) }
    var baseHeadingDeg by remember {
        mutableStateOf(TravelDirectionMatcher.normalizeHeading(currentBearingDeg ?: 0f))
    }
    var hasManualFlip by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var hasAutoFilledRoad by remember { mutableStateOf(false) }

    LaunchedEffect(location) {
        if (!hasAutoFilledRoad) {
            val place = onReverseGeocode(location)
            if (place != null && note.isBlank()) {
                note = place.shortName
            }
            hasAutoFilledRoad = true
        }
    }

    val primaryType = remember(selectedSigns) {
        when {
            selectedSigns.contains(CustomHazardType.SPEED_LIMIT_SIGN) -> CustomHazardType.SPEED_LIMIT_SIGN
            selectedSigns.contains(CustomHazardType.URBAN_AREA) -> CustomHazardType.URBAN_AREA
            selectedSigns.contains(CustomHazardType.END_SPEED_LIMIT) -> CustomHazardType.END_SPEED_LIMIT
            selectedSigns.contains(CustomHazardType.END_URBAN_AREA) -> CustomHazardType.END_URBAN_AREA
            selectedSigns.contains(CustomHazardType.SPEED_CAMERA) -> CustomHazardType.SPEED_CAMERA
            selectedSigns.contains(CustomHazardType.RED_LIGHT_CAMERA) -> CustomHazardType.RED_LIGHT_CAMERA
            else -> selectedSigns.firstOrNull() ?: CustomHazardType.SPEED_LIMIT_SIGN
        }
    }

    val hasSpeedSign = selectedSigns.contains(CustomHazardType.SPEED_LIMIT_SIGN) ||
        selectedSigns.contains(CustomHazardType.URBAN_AREA)
    val hasCamera = selectedSigns.any { it.isCamera }
    val showSpeedSection = hasSpeedSign || hasCamera
    val isOnlyEndSign = selectedSigns.any { it.isEndSpeedSign } && !hasSpeedSign

    val effectiveHeadingDeg: Float? = when (selectedDirection) {
        TravelDirection.BOTH -> null
        TravelDirection.OUTBOUND -> TravelDirectionMatcher.normalizeHeading(
            if (hasManualFlip) baseHeadingDeg + 180f else baseHeadingDeg
        )
        TravelDirection.RETURN -> TravelDirectionMatcher.normalizeHeading(
            if (hasManualFlip) baseHeadingDeg else baseHeadingDeg + 180f
        )
    }

    val previewLabel = when {
        isOnlyEndSign -> "HẾT"
        hasSpeedSign && useSpeedRange && rangeStartSpeed != null && selectedMaxSpeed != null ->
            "${rangeStartSpeed}-${selectedMaxSpeed}"
        selectedMaxSpeed != null -> selectedMaxSpeed.toString()
        selectedSigns.contains(CustomHazardType.URBAN_AREA) -> "50"
        else -> "--"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header with live sign preview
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
                        Icon(
                            imageVector = Icons.Rounded.AddLocationAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Cài đặt biển báo & giới hạn",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = String.format("%.5f, %.5f", location.lat, location.lng),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Live speed-sign preview badge
                    Surface(
                        shape = if (previewLabel.length >= 4) RoundedCornerShape(50) else CircleShape,
                        color = if (isOnlyEndSign) Color.White else Color(0xFFDC2626),
                        border = BorderStroke(
                            2.5.dp,
                            if (isOnlyEndSign) Color(0xFF64748B) else Color.White
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("hazard_preview_badge")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = if (previewLabel.length >= 4) 12.dp else 14.dp)
                        ) {
                            Text(
                                text = previewLabel,
                                color = if (isOnlyEndSign) Color(0xFF1E293B) else Color.White,
                                fontSize = if (previewLabel.length >= 4) 15.sp else 20.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 1
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 1. Multi-select sign types
                Text(
                    text = "Chọn các biển báo có ở đó (chọn nhiều được)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CustomHazardType.entries.forEach { signType ->
                        val isSelected = selectedSigns.contains(signType)
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                val next = selectedSigns.toMutableSet()
                                if (isSelected) {
                                    if (next.size > 1) next.remove(signType)
                                } else {
                                    // Keep end-limit vs active-speed coherent when toggled directly
                                    if (signType == CustomHazardType.END_SPEED_LIMIT) {
                                        next.remove(CustomHazardType.SPEED_LIMIT_SIGN)
                                    } else if (signType == CustomHazardType.SPEED_LIMIT_SIGN) {
                                        next.remove(CustomHazardType.END_SPEED_LIMIT)
                                        if (selectedMaxSpeed == null) selectedMaxSpeed = 40
                                    } else if (signType == CustomHazardType.END_URBAN_AREA) {
                                        next.remove(CustomHazardType.URBAN_AREA)
                                    } else if (signType == CustomHazardType.URBAN_AREA) {
                                        next.remove(CustomHazardType.END_URBAN_AREA)
                                        if (selectedMaxSpeed == null) selectedMaxSpeed = 50
                                    }
                                    next.add(signType)
                                }
                                selectedSigns = next
                            },
                            label = { Text(signType.shortLabel) },
                            leadingIcon = {
                                Icon(
                                    imageVector = signType.displayIcon(),
                                    contentDescription = null,
                                    tint = signType.displayTint(),
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier.testTag("hazard_sign_${signType.name.lowercase()}")
                        )
                    }
                }

                // 2. Speed limit & range presets (40-40, 40-60, etc.)
                if (showSpeedSection) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    if (hasSpeedSign) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Giới hạn đoạn đường",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = useSpeedRange,
                                    onClick = {
                                        useSpeedRange = true
                                        if (rangeStartSpeed == null) rangeStartSpeed = selectedMaxSpeed ?: 40
                                        if (selectedMaxSpeed == null) selectedMaxSpeed = rangeStartSpeed ?: 40
                                    },
                                    label = { Text("Cặp (40-60)") },
                                    modifier = Modifier.testTag("speed_mode_range")
                                )
                                FilterChip(
                                    selected = !useSpeedRange,
                                    onClick = { useSpeedRange = false },
                                    label = { Text("1 biển") },
                                    modifier = Modifier.testTag("speed_mode_single")
                                )
                            }
                        }

                        if (useSpeedRange) {
                            Text(
                                text = "Chọn nhanh cặp tốc độ",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                SPEED_PAIR_PRESETS.forEach { preset ->
                                    val active = rangeStartSpeed == preset.start && selectedMaxSpeed == preset.end
                                    FilterChip(
                                        selected = active,
                                        onClick = {
                                            rangeStartSpeed = preset.start
                                            selectedMaxSpeed = preset.end
                                        },
                                        label = { Text(preset.label, fontWeight = FontWeight.Bold) },
                                        modifier = Modifier.testTag("speed_pair_${preset.start}_${preset.end}")
                                    )
                                }
                            }

                            Text(
                                text = "Tốc độ đầu đoạn (km/h)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                SPEED_CHOICES.forEach { spd ->
                                    FilterChip(
                                        selected = rangeStartSpeed == spd,
                                        onClick = {
                                            rangeStartSpeed = spd
                                            if ((selectedMaxSpeed ?: 0) < spd) {
                                                selectedMaxSpeed = spd
                                            }
                                        },
                                        label = { Text("$spd") },
                                        modifier = Modifier.testTag("hazard_start_speed_$spd")
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = when {
                            hasSpeedSign && useSpeedRange -> "Tốc độ tối đa cảnh báo (km/h)"
                            hasSpeedSign -> "Tốc độ tối đa (km/h)"
                            else -> "Giới hạn tốc độ tại camera (tùy chọn)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!hasSpeedSign) {
                            FilterChip(
                                selected = selectedMaxSpeed == null,
                                onClick = { selectedMaxSpeed = null },
                                label = { Text("Không rõ") },
                                modifier = Modifier.testTag("hazard_speed_none")
                            )
                        }
                        SPEED_CHOICES.forEach { spd ->
                            FilterChip(
                                selected = selectedMaxSpeed == spd,
                                onClick = { selectedMaxSpeed = spd },
                                label = { Text("$spd") },
                                modifier = Modifier.testTag("hazard_speed_$spd")
                            )
                        }
                    }

                    if (hasSpeedSign && selectedMaxSpeed != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFDC2626).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Vào đoạn $previewLabel km/h: chạy quá $selectedMaxSpeed km/h sẽ nháy đỏ màn hình kiểu neon.",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFDC2626),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                } else if (isOnlyEndSign) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF16A34A).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFF16A34A).copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Khi đi qua điểm này, RepiNav sẽ tắt giới hạn tốc độ & cảnh báo nháy đỏ trước đó.",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF15803D),
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }

                // 3. Direction selector (Cả 2 chiều / Chiều đi / Chiều về)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chiều áp dụng",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (selectedDirection != TravelDirection.BOTH) {
                        TextButton(
                            onClick = { hasManualFlip = !hasManualFlip },
                            modifier = Modifier.testTag("flip_direction_heading_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = "Đảo chiều hướng la bàn",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Đảo 180°")
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TravelDirection.entries.forEach { dir ->
                        FilterChip(
                            selected = selectedDirection == dir,
                            onClick = { selectedDirection = dir },
                            label = { Text(dir.labelVi) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Navigation,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("hazard_direction_${dir.name.lowercase()}")
                        )
                    }
                }
                if (effectiveHeadingDeg != null) {
                    Text(
                        text = if (currentBearingDeg != null) {
                            "Áp dụng cho hướng đi ~${effectiveHeadingDeg.roundToInt()}° (tự nhận từ GPS hiện tại)"
                        } else {
                            "Áp dụng cho hướng ~${effectiveHeadingDeg.roundToInt()}° (bấm Đảo 180° để đổi chiều ngược lại)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // 4. Note / road name
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Tên đường / ghi chú") },
                    placeholder = { Text("VD: Cầu Sài Gòn, Ngã tư Võ Văn Kiệt") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hazard_note_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("cancel_add_hazard_button")
                    ) {
                        Text("Hủy")
                    }
                    Button(
                        onClick = {
                            val maxToSave = when {
                                isOnlyEndSign -> null
                                hasSpeedSign -> selectedMaxSpeed ?: 40
                                else -> selectedMaxSpeed
                            }
                            val startToSave = if (hasSpeedSign && useSpeedRange && !isOnlyEndSign) {
                                rangeStartSpeed ?: maxToSave
                            } else {
                                null
                            }
                            val extras = selectedSigns.filter { it != primaryType }
                            onSave(
                                primaryType,
                                maxToSave,
                                note,
                                startToSave,
                                selectedDirection,
                                effectiveHeadingDeg,
                                extras
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_hazard_button")
                    ) {
                        Text("Lưu biển báo", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
