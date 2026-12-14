package com.chargeseparation.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.chargeseparation.panel.HandleSide
import com.chargeseparation.root.RootStatus
import com.chargeseparation.service.ChargeState
import com.chargeseparation.service.EventLog
import com.chargeseparation.ui.theme.BypassGreen
import com.chargeseparation.ui.theme.SafetyRed
import com.chargeseparation.viewmodel.MainViewModel
import com.chargeseparation.viewmodel.TestUiState

/**
 * Main screen: status, master toggle, manual bypass, automation, safety and
 * the editable node path/values with the 10-second test button.
 */
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    overlayGranted: Boolean,
    usageGranted: Boolean,
    notificationsGranted: Boolean,
    onRequestOverlay: () -> Unit,
    onRequestUsage: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenApps: () -> Unit
) {
    val masterEnabled by viewModel.masterEnabled.collectAsState()
    val autoStart by viewModel.autoStartBypass.collectAsState()
    val chargerConnected by ChargeState.chargerConnected.collectAsState()
    val bypassActive by ChargeState.bypassActive.collectAsState()
    val bypassRequested by ChargeState.bypassRequested.collectAsState()
    val safetyLockout by ChargeState.safetyLockout.collectAsState()

    val nodePath by viewModel.nodePathField.collectAsState()
    val valueBypass by viewModel.valueBypassField.collectAsState()
    val valueNormal by viewModel.valueNormalField.collectAsState()
    val settingsSaved by viewModel.settingsSaved.collectAsState()
    val testState by viewModel.testState.collectAsState()

    // Swipe panel settings.
    val swipePanelEnabled by viewModel.swipePanelEnabled.collectAsState()
    val handleSize by viewModel.handleSizeDp.collectAsState()
    val handleSide by viewModel.handleSide.collectAsState()
    val handlePosition by viewModel.handlePositionPct.collectAsState()
    val showBubble by viewModel.showBubbleOnBypassChange.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Charge Separation", style = MaterialTheme.typography.titleLarge)
        Text(
            "Charge bypass for a rooted Red Magic 5S",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // ---- Root access status card ----
        RootStatusCard(onRetryRoot = viewModel::checkRoot)

        // ---- Permissions banner ----
        if (!overlayGranted || !usageGranted || !notificationsGranted) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Permissions needed", style = MaterialTheme.typography.titleMedium)
                    if (!overlayGranted) {
                        PermissionRow(
                            icon = Icons.Filled.Lock,
                            text = "Display over other apps (swipe panel)",
                            button = "Grant",
                            onClick = onRequestOverlay
                        )
                    }
                    if (!usageGranted) {
                        PermissionRow(
                            icon = Icons.Filled.Security,
                            text = "Usage access (detect toggled apps)",
                            button = "Grant",
                            onClick = onRequestUsage
                        )
                    }
                    if (!notificationsGranted) {
                        PermissionRow(
                            icon = Icons.Filled.Notifications,
                            text = "Notifications (service status)",
                            button = "Grant",
                            onClick = onRequestNotifications
                        )
                    }
                }
            }
        }

        // ---- Live status ----
        LiveStatusCard()

        // ---- Master toggle ----
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Charge Separation", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Swipe panel + automatic bypass for toggled apps",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = masterEnabled, onCheckedChange = { viewModel.setMasterEnabled(it) })
            }
        }

        // ---- Manual bypass ----
        Button(
            onClick = {
                val enable = !(bypassRequested || bypassActive)
                viewModel.setManualBypass(enable)
            },
            enabled = chargerConnected && !safetyLockout,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (bypassRequested || bypassActive) SafetyRed else BypassGreen,
                contentColor = Color.White
            )
        ) {
            Icon(Icons.Filled.PowerSettingsNew, contentDescription = null)
            Spacer(modifier = Modifier.size(8.dp))
            Text(
                if (bypassRequested || bypassActive) {
                    "Manual bypass ON — tap to restore charging"
                } else {
                    "Manual bypass (charger required)"
                }
            )
        }

        // ---- Automation ----
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Start bypass automatically when the app opens",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Off: swipe in from the side and tap the card to start",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = autoStart, onCheckedChange = { viewModel.setAutoStartBypass(it) })
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Toggled apps", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Only toggled apps get the swipe panel and auto bypass",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = onOpenApps) {
                        Icon(Icons.Filled.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Apps")
                    }
                }
            }
        }

        // ---- Safety ----
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        tint = if (safetyLockout) SafetyRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("Safety", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    "Normal charging is forced below 20% battery or above 45 °C " +
                        "(the panel turns red), when the charger unplugs, when a toggled " +
                        "app closes, on any error and at boot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (safetyLockout) {
                    Banner(
                        color = SafetyRed,
                        icon = Icons.Filled.Warning,
                        text = "Safety limit reached — bypass is locked out until the battery is above 22% and the temperature below 43 °C."
                    )
                }
            }
        }

        // ---- Settings: node path + values + test ----
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Node settings", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = nodePath,
                    onValueChange = viewModel::onNodePathChange,
                    label = { Text("Node path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = valueBypass,
                        onValueChange = viewModel::onValueBypassChange,
                        label = { Text("Bypass value") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = valueNormal,
                        onValueChange = viewModel::onValueNormalChange,
                        label = { Text("Normal value") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = viewModel::saveNodeSettings) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(if (settingsSaved) "Saved" else "Save")
                    }
                    Button(
                        onClick = viewModel::runTest,
                        enabled = testState !is TestUiState.Running
                    ) {
                        Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Test (10 s)")
                    }
                }
                when (val test = testState) {
                    is TestUiState.Running -> {
                        Banner(
                            color = BypassGreen,
                            icon = Icons.Filled.Bolt,
                            text = "Bypass ON for ${test.secondsLeft}s — status=${test.status}, current=${test.current}"
                        )
                    }
                    is TestUiState.Done -> {
                        Banner(
                            color = MaterialTheme.colorScheme.secondary,
                            icon = Icons.Filled.Info,
                            text = test.message
                        )
                    }
                    TestUiState.Idle -> Unit
                }
            }
        }

        // ---- Swipe panel settings ----
        var sizeDraft by remember(handleSize) { mutableStateOf(handleSize.toFloat()) }
        var positionDraft by remember(handlePosition) { mutableStateOf(handlePosition.toFloat()) }
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Swipe panel", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Small side handles while a toggled app is in front — " +
                        "swipe inward from the side to open the status panel.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Enable swipe panel", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Off: no handle and no status panel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = swipePanelEnabled,
                        onCheckedChange = viewModel::setSwipePanelEnabled
                    )
                }
                Text(
                    "Handle size and position",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Drag the vertical sliders up or down.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Handle size", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${sizeDraft.toInt()} dp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "64",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        VerticalLineSlider(
                            value = sizeDraft,
                            onValueChange = { sizeDraft = it },
                            onValueChangeFinished = {
                                viewModel.setHandleSizeDp(sizeDraft.toInt())
                            },
                            valueRange = 24f..64f
                        )
                        Text(
                            "24",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Handle position", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${positionDraft.toInt()} % down",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "20 %",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        VerticalLineSlider(
                            value = positionDraft,
                            onValueChange = { positionDraft = it },
                            onValueChangeFinished = {
                                viewModel.setHandlePositionPct(positionDraft.toInt())
                            },
                            valueRange = 20f..80f,
                            upIncreases = false
                        )
                        Text(
                            "80 %",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text("Sides", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Which side(s) show the handle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = handleSide == HandleSide.BOTH,
                        onClick = { viewModel.setHandleSide(HandleSide.BOTH) },
                        label = { Text("Both") }
                    )
                    FilterChip(
                        selected = handleSide == HandleSide.LEFT,
                        onClick = { viewModel.setHandleSide(HandleSide.LEFT) },
                        label = { Text("Left") }
                    )
                    FilterChip(
                        selected = handleSide == HandleSide.RIGHT,
                        onClick = { viewModel.setHandleSide(HandleSide.RIGHT) },
                        label = { Text("Right") }
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show bubble when bypass changes", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Briefly shows a small bubble over the game on automatic changes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = showBubble,
                        onCheckedChange = viewModel::setShowBubbleOnBypassChange
                    )
                }
            }
        }

        // ---- Log (collapsible) ----
        var logOpen by remember { mutableStateOf(false) }
        val logEntries by EventLog.entries.collectAsState()
        val clipboard = LocalClipboardManager.current
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Log", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(EventLog.format()))
                    }) {
                        Text("Copy log")
                    }
                }
                TextButton(onClick = { logOpen = !logOpen }) {
                    Text(if (logOpen) "Hide log" else "Show log")
                }
                if (logOpen) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                            .background(Color(0x14000000), RoundedCornerShape(8.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (logEntries.isEmpty()) {
                            Text(
                                "No events yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        logEntries.forEach { entry ->
                            Text(
                                "${entry.time}  ${entry.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

/**
 * Root access status card. Shows the real reason root is (not) working:
 *  - "su binary not found"
 *  - "Root denied: open APatch Manager > Superuser and enable this app, then tap Retry"
 *  - "Root OK" (+ kernel warning when the charging node is not writable)
 * The raw su output is available in a small expandable "Details" area.
 */
@Composable
private fun RootStatusCard(onRetryRoot: () -> Unit) {
    val rootUi by ChargeState.rootUi.collectAsState()
    var detailsOpen by remember { mutableStateOf(false) }

    val statusColor = when (rootUi.status) {
        RootStatus.OK -> if (rootUi.nodeWritable) BypassGreen else SafetyRed
        RootStatus.DENIED, RootStatus.NOT_FOUND -> SafetyRed
        RootStatus.CHECKING -> Color(0xFF9E9E9E)
    }
    val statusLabel = when (rootUi.status) {
        RootStatus.OK -> "Root OK"
        RootStatus.DENIED -> "Root denied"
        RootStatus.NOT_FOUND -> "No su"
        RootStatus.CHECKING -> "Checking"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Root access", style = MaterialTheme.typography.titleMedium)
                Banner(color = statusColor, icon = Icons.Filled.Security, text = statusLabel)
            }

            when {
                rootUi.status == RootStatus.CHECKING && !rootUi.checked -> {
                    Text(
                        "Checking root access…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                rootUi.status == RootStatus.OK -> {
                    Text("Root OK", style = MaterialTheme.typography.bodyMedium, color = BypassGreen)
                    if (!rootUi.nodeWritable) {
                        Text(
                            "Your kernel does not allow bypass. Flash the patched boot image.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SafetyRed
                        )
                    }
                }
                rootUi.status == RootStatus.DENIED -> {
                    Text(
                        "Root denied: open APatch Manager > Superuser and enable this app, " +
                            "then tap Retry",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafetyRed
                    )
                }
                rootUi.status == RootStatus.NOT_FOUND -> {
                    Text(
                        "su binary not found",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafetyRed
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRetryRoot) {
                    Text("Retry root check")
                }
                TextButton(onClick = { detailsOpen = !detailsOpen }) {
                    Text(if (detailsOpen) "Hide details" else "Details")
                }
            }

            if (detailsOpen) {
                Text(
                    buildString {
                        append(rootUi.rawOutput.ifBlank { "(no su output yet)" })
                        if (rootUi.suPath.isNotBlank()) append("\nsu: ").append(rootUi.suPath)
                        if (rootUi.nodeStat.isNotBlank()) append("\nnode: ").append(rootUi.nodeStat)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun Banner(color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

@Composable
private fun PermissionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    button: String,
    onClick: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onClick) { Text(button) }
    }
}
