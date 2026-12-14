package com.chargeseparation

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.chargeseparation.service.ChargeState
import com.chargeseparation.ui.AppsScreen
import com.chargeseparation.ui.MainScreen
import com.chargeseparation.ui.theme.ChargeSeparationTheme
import com.chargeseparation.viewmodel.MainViewModel

/**
 * Hosts the two screens (Main and Apps) and handles the special permissions:
 * "Display over other apps", Usage Access and notifications.
 */
class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val viewModel: MainViewModel by lazy {
        ViewModelProvider(this)[MainViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ChargeSeparationTheme {
                ChargeSeparationAppUi(
                    viewModel = viewModel,
                    onOpenOverlaySettings = { openOverlaySettings() },
                    onOpenUsageSettings = { openUsageSettings() },
                    onRequestNotifications = { requestNotificationPermission() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onActivityResumed()
    }

    override fun onStart() {
        super.onStart()
        ChargeState.setMainScreenVisible(true)
    }

    override fun onStop() {
        super.onStop()
        ChargeState.setMainScreenVisible(false)
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun openUsageSettings() {
        startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun ChargeSeparationAppUi(
    viewModel: MainViewModel,
    onOpenOverlaySettings: () -> Unit,
    onOpenUsageSettings: () -> Unit,
    onRequestNotifications: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var screen by rememberSaveable { mutableStateOf(0) }

    val resumeTick by viewModel.resumeTick.collectAsState()
    val overlayGranted = remember(resumeTick) { Settings.canDrawOverlays(context) }
    val usageGranted = remember(resumeTick) { isUsageAccessGranted(context) }
    val notificationsGranted = remember(resumeTick) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    // First launch: ask for "Display over other apps", then Usage Access.
    var overlayAsked by remember { mutableStateOf(false) }
    var usageAsked by remember { mutableStateOf(false) }
    var showOverlayDialog by remember { mutableStateOf(false) }
    var showUsageDialog by remember { mutableStateOf(false) }

    LaunchedEffect(resumeTick) {
        if (!overlayGranted && !overlayAsked) {
            overlayAsked = true
            showOverlayDialog = true
        } else if (!usageGranted && !usageAsked) {
            usageAsked = true
            showUsageDialog = true
        } else if (overlayGranted && !usageGranted && !usageAsked) {
            usageAsked = true
            showUsageDialog = true
        }
    }

    // Keep the service alive when the master toggle was left on.
    LaunchedEffect(Unit) {
        viewModel.ensureServiceRunning()
    }

    if (showOverlayDialog) {
        AlertDialog(
            onDismissRequest = { showOverlayDialog = false },
            title = { Text("Display over other apps") },
            text = {
                Text(
                    "Charge Separation shows a swipe-down status panel while a toggled " +
                        "app or game is in the foreground. This needs the " +
                        "\"Display over other apps\" permission."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showOverlayDialog = false
                    onOpenOverlaySettings()
                }) { Text("Open settings") }
            },
            dismissButton = {
                TextButton(onClick = { showOverlayDialog = false }) { Text("Later") }
            }
        )
    }

    if (showUsageDialog) {
        AlertDialog(
            onDismissRequest = { showUsageDialog = false },
            title = { Text("Usage access") },
            text = {
                Text(
                    "Auto mode detects when a toggled app comes to the foreground " +
                        "using Usage Access. Please allow it for Charge Separation."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showUsageDialog = false
                    onOpenUsageSettings()
                }) { Text("Open settings") }
            },
            dismissButton = {
                TextButton(onClick = { showUsageDialog = false }) { Text("Later") }
            }
        )
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = screen == 0,
                    onClick = { screen = 0 },
                    icon = { Icon(Icons.Filled.Home, contentDescription = "Main") },
                    label = { Text("Main") }
                )
                NavigationBarItem(
                    selected = screen == 1,
                    onClick = { screen = 1 },
                    icon = { Icon(Icons.Filled.Apps, contentDescription = "Apps") },
                    label = { Text("Apps") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (screen) {
                0 -> MainScreen(
                    viewModel = viewModel,
                    overlayGranted = overlayGranted,
                    usageGranted = usageGranted,
                    notificationsGranted = notificationsGranted,
                    onRequestOverlay = onOpenOverlaySettings,
                    onRequestUsage = onOpenUsageSettings,
                    onRequestNotifications = onRequestNotifications,
                    onOpenApps = { screen = 1 }
                )
                1 -> AppsScreen(viewModel = viewModel)
            }
        }
    }
}

/** "Usage Access" is a special permission granted through Settings/AppOps. */
private fun isUsageAccessGranted(context: Context): Boolean {
    return try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        mode == AppOpsManager.MODE_ALLOWED
    } catch (t: Throwable) {
        false
    }
}
