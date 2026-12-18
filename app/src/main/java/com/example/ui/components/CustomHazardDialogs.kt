package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.data.CustomHazardType
import com.example.navigation.LatLngPoint
import com.example.navigation.PlaceSearchResult

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddCustomHazardDialog(
    location: LatLngPoint,
    onReverseGeocode: suspend (LatLngPoint) -> PlaceSearchResult?,
    onSave: (type: CustomHazardType, maxSpeedKmh: Int?, note: String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedType by remember { mutableStateOf(CustomHazardType.SPEED_CAMERA) }
    var selectedSpeed by remember { mutableStateOf<Int?>(60) }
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

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddLocationAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Lưu điểm cảnh báo mới",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = String.format("%.5f, %.5f", location.lat, location.lng),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = "Loại cảnh báo",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedType == CustomHazardType.SPEED_CAMERA,
                        onClick = { selectedType = CustomHazardType.SPEED_CAMERA },
                        label = { Text("Camera phạt nguội") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.CameraAlt,
                                contentDescription = null,
                                tint = Color(0xFFE65100),
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.testTag("hazard_type_speed_camera")
                    )
                    FilterChip(
                        selected = selectedType == CustomHazardType.RED_LIGHT_CAMERA,
                        onClick = { selectedType = CustomHazardType.RED_LIGHT_CAMERA },
                        label = { Text("Camera đèn đỏ") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Traffic,
                                contentDescription = null,
                                tint = Color(0xFFD32F2F),
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.testTag("hazard_type_red_light")
                    )
                    FilterChip(
                        selected = selectedType == CustomHazardType.SPEED_LIMIT_SIGN,
                        onClick = {
                            selectedType = CustomHazardType.SPEED_LIMIT_SIGN
                            if (selectedSpeed == null) selectedSpeed = 60
                        },
                        label = { Text("Biển tốc độ") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Speed,
                                contentDescription = null,
                                tint = Color(0xFFD32F2F),
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.testTag("hazard_type_speed_sign")
                    )
                }

                Text(
                    text = if (selectedType == CustomHazardType.SPEED_LIMIT_SIGN) {
                        "Tốc độ tối đa (km/h)"
                    } else {
                        "Giới hạn tốc độ tại camera (tùy chọn)"
                    },
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (selectedType != CustomHazardType.SPEED_LIMIT_SIGN) {
                        FilterChip(
                            selected = selectedSpeed == null,
                            onClick = { selectedSpeed = null },
                            label = { Text("Không rõ") },
                            modifier = Modifier.testTag("hazard_speed_none")
                        )
                    }
                    listOf(30, 40, 50, 60, 70, 80, 90, 100, 120).forEach { spd ->
                        FilterChip(
                            selected = selectedSpeed == spd,
                            onClick = { selectedSpeed = spd },
                            label = { Text("$spd") },
                            modifier = Modifier.testTag("hazard_speed_$spd")
                        )
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Tên đường / ghi chú") },
                    placeholder = { Text("VD: Ngã tư Võ Văn Kiệt") },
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
                            val speedToSave = if (selectedType == CustomHazardType.SPEED_LIMIT_SIGN) {
                                selectedSpeed ?: 60
                            } else {
                                selectedSpeed
                            }
                            onSave(selectedType, speedToSave, note)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_hazard_button")
                    ) {
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("Lưu điểm", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
