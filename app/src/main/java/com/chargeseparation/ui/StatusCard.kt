package com.chargeseparation.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.chargeseparation.service.ChargeState
import com.chargeseparation.ui.theme.BypassGreen
import com.chargeseparation.ui.theme.SafetyRed

/**
 * Status card: charger connected, battery %, temperature, current in mA and
 * the "Bypass active" chip (status "Not charging" while usb/online is 1).
 */
@Composable
fun StatusCard(
    chargerConnected: Boolean,
    batteryLevel: Int,
    temperatureC: Float,
    currentMa: Float,
    bypassActive: Boolean,
    safetyLockout: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Status", style = MaterialTheme.typography.titleMedium)
                if (safetyLockout) {
                    StatusChip("Safety: normal charging", SafetyRed)
                } else if (bypassActive) {
                    StatusChip("Bypass active", BypassGreen)
                } else if (chargerConnected) {
                    StatusChip("Charging", MaterialTheme.colorScheme.secondary)
                } else {
                    StatusChip("Idle", Color(0xFF9E9E9E))
                }
            }

            StatusRow(
                icon = Icons.Filled.PowerSettingsNew,
                label = "Charger connected",
                value = if (chargerConnected) "Yes" else "No"
            )
            StatusRow(
                icon = Icons.Filled.BatteryChargingFull,
                label = "Battery",
                value = "$batteryLevel%"
            )
            StatusRow(
                icon = Icons.Filled.Thermostat,
                label = "Temperature",
                value = "%.1f °C".format(temperatureC)
            )
            StatusRow(
                icon = Icons.Filled.Bolt,
                label = "Current",
                value = "%.0f mA".format(currentMa)
            )
        }
    }
}

@Composable
private fun StatusRow(icon: ImageVector, label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StatusChip(text: String, color: Color) {
    Row(
        modifier = Modifier
            .background(color.copy(alpha = 0.18f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = if (color == BypassGreen) Icons.Filled.CheckCircle else Icons.Filled.Bolt,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp)
        )
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/** Collects live state from the service and renders [StatusCard]. */
@Composable
fun LiveStatusCard() {
    val chargerConnected by ChargeState.chargerConnected.collectAsState()
    val batteryLevel by ChargeState.batteryLevel.collectAsState()
    val temperatureC by ChargeState.temperatureC.collectAsState()
    val currentMa by ChargeState.currentMa.collectAsState()
    val bypassActive by ChargeState.bypassActive.collectAsState()
    val safetyLockout by ChargeState.safetyLockout.collectAsState()
    StatusCard(
        chargerConnected = chargerConnected,
        batteryLevel = batteryLevel,
        temperatureC = temperatureC,
        currentMa = currentMa,
        bypassActive = bypassActive,
        safetyLockout = safetyLockout
    )
}
