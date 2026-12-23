package com.pelonot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Battery3Bar
import androidx.compose.material.icons.filled.Battery5Bar
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pelonot.domain.model.StrapBattery

@Composable
fun StrapBatteryLabel(
    percent: Int,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val low = StrapBattery.isLow(percent)
    val tint = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    val heartSize = if (compact) 11.dp else 14.dp
    val batterySize = if (compact) 14.dp else 18.dp

    Row(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = StrapBattery.label(percent)
            liveRegion = LiveRegionMode.Polite
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Favorite,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(heartSize)
        )
        Icon(
            imageVector = batteryIconFor(percent),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(batterySize)
        )
        Text(
            text = "$percent%",
            style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            fontWeight = if (low) FontWeight.Bold else FontWeight.Medium,
            color = tint,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun batteryIconFor(percent: Int): ImageVector = when {
    StrapBattery.isLow(percent) -> Icons.Filled.BatteryAlert
    percent <= 45 -> Icons.Filled.Battery3Bar
    percent <= 75 -> Icons.Filled.Battery5Bar
    else -> Icons.Filled.BatteryFull
}
