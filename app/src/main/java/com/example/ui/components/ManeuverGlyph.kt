package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MergeType
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RoundaboutLeft
import androidx.compose.material.icons.rounded.TurnLeft
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.TurnSharpLeft
import androidx.compose.material.icons.rounded.TurnSharpRight
import androidx.compose.material.icons.rounded.TurnSlightLeft
import androidx.compose.material.icons.rounded.TurnSlightRight
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.ble.RepiBandProtocol

fun maneuverVector(maneuver: RepiBandProtocol.ManeuverType): ImageVector {
    return when (maneuver) {
        RepiBandProtocol.ManeuverType.STRAIGHT -> Icons.Rounded.ArrowUpward
        RepiBandProtocol.ManeuverType.SLIGHT_LEFT -> Icons.Rounded.TurnSlightLeft
        RepiBandProtocol.ManeuverType.TURN_LEFT -> Icons.Rounded.TurnLeft
        RepiBandProtocol.ManeuverType.SHARP_LEFT -> Icons.Rounded.TurnSharpLeft
        RepiBandProtocol.ManeuverType.SLIGHT_RIGHT -> Icons.Rounded.TurnSlightRight
        RepiBandProtocol.ManeuverType.TURN_RIGHT -> Icons.Rounded.TurnRight
        RepiBandProtocol.ManeuverType.SHARP_RIGHT -> Icons.Rounded.TurnSharpRight
        RepiBandProtocol.ManeuverType.U_TURN -> Icons.Rounded.UTurnLeft
        RepiBandProtocol.ManeuverType.ROUNDABOUT -> Icons.Rounded.RoundaboutLeft
        RepiBandProtocol.ManeuverType.MERGE -> Icons.AutoMirrored.Rounded.MergeType
        RepiBandProtocol.ManeuverType.ARRIVE -> Icons.Rounded.Flag
        RepiBandProtocol.ManeuverType.OFF_ROUTE -> Icons.Rounded.Refresh
    }
}

@Composable
fun ManeuverGlyph(
    maneuver: RepiBandProtocol.ManeuverType,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Icon(
        imageVector = maneuverVector(maneuver),
        contentDescription = maneuver.shortLabel,
        tint = tint,
        modifier = modifier
    )
}
