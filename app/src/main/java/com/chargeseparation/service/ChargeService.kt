package com.chargeseparation.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.chargeseparation.ChargeSeparationApp
import com.chargeseparation.R
import com.chargeseparation.bubble.BubbleListener
import com.chargeseparation.bubble.BubbleManager
import com.chargeseparation.bubble.BubbleUiState
import com.chargeseparation.data.SettingsRepository
import com.chargeseparation.root.ChargeController
import com.chargeseparation.root.RootStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Foreground service that drives the whole engine:
 *
 *  - auto mode: shows the floating bubble while a toggled app is in front,
 *    starts bypass automatically when it opens (if the setting is on)
 *  - manual bypass via notification action / main screen
 *  - SAFETY: restores NORMAL when the service stops, the charger unplugs, a
 *    monitored app closes, on any error, below 20% battery or above 45 C
 *  - re-applies the bypass value every 10 seconds while it is active
 */
class ChargeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var settings: SettingsRepository
    private lateinit var bubbleManager: BubbleManager
    private lateinit var usageMonitor: UsageMonitor

    // ---- live mirrors of settings ----
    @Volatile private var masterEnabled = false
    @Volatile private var autoStartBypass = true
    @Volatile private var selectedApps: Set<String> = emptySet()
    @Volatile private var nodePath = ChargeController.DEFAULT_NODE_PATH
    @Volatile private var valueBypass = ChargeController.DEFAULT_VALUE_BYPASS
    @Volatile private var valueNormal = ChargeController.DEFAULT_VALUE_NORMAL

    // ---- engine state ----
    @Volatile private var bypassRequested = false
    @Volatile private var safetyLockout = false
    @Volatile private var sessionPkg: String? = null
    @Volatile private var lastForegroundPkg: String? = null
    @Volatile private var hiddenThisSession = false

    private var loopsStarted = false

    // ------------------------------------------------------------------
    // Broadcast receivers
    // ------------------------------------------------------------------

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                ChargeState.setBatteryLevel((level * 100f / scale).toInt())
            }
            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (tempTenths != Int.MIN_VALUE) {
                ChargeState.setTemperatureC(tempTenths / 10f)
            }
            scope.launch { evaluateSafety() }
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> handlePowerChanged(true)
                Intent.ACTION_POWER_DISCONNECTED -> handlePowerChanged(false)
            }
        }
    }

    // ------------------------------------------------------------------
    // Bubble callbacks
    // ------------------------------------------------------------------

    private val bubbleListener = object : BubbleListener {
        override fun onTap() {
            scope.launch {
                if (safetyLockout) return@launch
                if (bypassRequested) {
                    bypassRequested = false
                    ChargeState.setBypassRequested(false)
                    restoreNormal()
                } else if (ChargeState.chargerConnected.value) {
                    bypassRequested = true
                    ChargeState.setBypassRequested(true)
                    if (!writeBypassValue()) {
                        bypassRequested = false
                        ChargeState.setBypassRequested(false)
                    }
                }
                pushBubbleState()
                updateNotification()
            }
        }

        override fun onHideForSession() {
            hiddenThisSession = true
            scope.launch { updateBubble() }
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = SettingsRepository.get(this)
        bubbleManager = BubbleManager(this, bubbleListener)
        usageMonitor = UsageMonitor(this) { pkg -> handleForegroundChanged(pkg) }
        ChargeState.setServiceRunning(true)
        updateNotification()

        ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            this,
            powerReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        observeSettings()
        usageMonitor.start()
        startLoops()

        scope.launch {
            // Fresh root check every service start - never cached.
            ChargeState.setRootUi(ChargeController.fullRootCheck(nodePath))
            refreshSnapshot()
            evaluateSafety()
            updateNotification()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        updateNotification()
        when (intent?.action) {
            ACTION_SET_BYPASS -> {
                val enable = intent.getBooleanExtra(EXTRA_BYPASS, false)
                // Set the intent synchronously so the keep-alive check can never
                // race a cold start with master off.
                bypassRequested = enable
                ChargeState.setBypassRequested(enable)
                scope.launch { setBypassManually(enable) }
            }
            ACTION_TOGGLE_BYPASS -> scope.launch {
                setBypassManually(!bypassRequested)
            }
            ACTION_HIDE_SESSION -> {
                hiddenThisSession = true
                scope.launch { updateBubble() }
            }
            ACTION_STOP -> scope.launch {
                masterEnabled = false
                shutdown()
            }
            else -> {
                // ACTION_START / restart: nothing to do, loops are already running.
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        usageMonitor.stop()
        // The bubble must never leak.
        bubbleManager.destroy()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (t: Throwable) {
        }
        try {
            unregisterReceiver(powerReceiver)
        } catch (t: Throwable) {
        }
        scope.cancel()
        // SAFETY: always write the NORMAL value when the service stops.
        try {
            runBlocking {
                withTimeoutOrNull(3_000) {
                    withContext(Dispatchers.IO) {
                        ChargeController.forceNormal(nodePath, valueNormal)
                    }
                }
            }
        } catch (t: Throwable) {
        }
        ChargeState.setServiceRunning(false)
        ChargeState.setBypassRequested(false)
        ChargeState.setBypassActive(false)
        ChargeState.setBubbleVisible(false)
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ------------------------------------------------------------------
    // Settings
    // ------------------------------------------------------------------

    private fun observeSettings() {
        scope.launch {
            settings.masterEnabled.collectLatest { enabled ->
                val was = masterEnabled
                masterEnabled = enabled
                if (was && !enabled) {
                    // Master switch turned OFF: restore NORMAL and stop.
                    shutdown()
                } else {
                    checkKeepAlive()
                }
            }
        }
        scope.launch {
            settings.autoStartBypass.collectLatest { autoStartBypass = it }
        }
        scope.launch {
            settings.selectedApps.collectLatest {
                selectedApps = it
                // Re-evaluate the current foreground app against the new set.
                handleForegroundChanged(lastForegroundPkg)
            }
        }
        scope.launch {
            settings.nodePath.collectLatest { nodePath = it }
        }
        scope.launch {
            settings.valueBypass.collectLatest { valueBypass = it }
        }
        scope.launch {
            settings.valueNormal.collectLatest { valueNormal = it }
        }
    }

    // ------------------------------------------------------------------
    // Loops
    // ------------------------------------------------------------------

    private fun startLoops() {
        if (loopsStarted) return
        loopsStarted = true

        // Fast loop: refresh status snapshot + safety evaluation every 2 seconds.
        scope.launch {
            while (isActive) {
                refreshSnapshot()
                evaluateSafety()
                pushBubbleState()
                updateNotification()
                delay(2_000)
            }
        }

        // SAFETY: re-apply the bypass value every 10 seconds while it is active.
        scope.launch {
            while (isActive) {
                delay(10_000)
                if (bypassRequested && !safetyLockout) {
                    writeBypassValue()
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Engine
    // ------------------------------------------------------------------

    private suspend fun refreshSnapshot() {
        val snapshot = ChargeController.readSnapshot()
        ChargeState.setChargerConnected(snapshot.chargerOnline)
        ChargeState.setBatteryStatus(snapshot.batteryStatus)
        snapshot.currentUa?.let { ChargeState.setCurrentMa(it / 1000f) }
        snapshot.capacity?.let { ChargeState.setBatteryLevel(it) }
        snapshot.temperatureTenthsC?.let { ChargeState.setTemperatureC(it / 10f) }
        ChargeState.setBypassActive(snapshot.isBypassObserved)
    }

    /** SAFETY: below 20% battery or above 45 C forces NORMAL and a red bubble. */
    private suspend fun evaluateSafety() {
        val level = ChargeState.batteryLevel.value
        val temp = ChargeState.temperatureC.value

        if (!safetyLockout && ((level in 1..19) || temp > 45f)) {
            safetyLockout = true
            ChargeState.setSafetyLockout(true)
            bypassRequested = false
            ChargeState.setBypassRequested(false)
            // SAFETY: force NORMAL on any error / limit.
            restoreNormal()
            pushBubbleState()
            updateNotification()
        } else if (safetyLockout && level >= 22 && temp in 0f..43f) {
            // Hysteresis: clear the red state but never auto-restart bypass.
            safetyLockout = false
            ChargeState.setSafetyLockout(false)
            pushBubbleState()
        }
    }

    private suspend fun writeBypassValue(): Boolean {
        val ok = ChargeController.setChargingEnabled(
            enabled = false,
            nodePath = nodePath,
            valueBypass = valueBypass,
            valueNormal = valueNormal
        )
        if (ok) {
            // Keep the current root state; the UI re-checks periodically.
        } else {
            // SAFETY: on any error, restore NORMAL.
            bypassRequested = false
            ChargeState.setBypassRequested(false)
            ChargeController.forceNormal(nodePath, valueNormal)
            val current = ChargeState.rootUi.value
            ChargeState.setRootUi(
                current.copy(
                    status = RootStatus.DENIED,
                    checked = true,
                    rawOutput = (current.rawOutput +
                        "\nRoot write failed: echo $valueBypass > $nodePath").trim()
                )
            )
            updateNotification()
        }
        return ok
    }

    private suspend fun restoreNormal() {
        ChargeController.forceNormal(nodePath, valueNormal)
        ChargeState.setBypassRequested(false)
        delay(250)
        refreshSnapshot()
        updateNotification()
    }

    private suspend fun setBypassManually(enable: Boolean) {
        if (enable) {
            if (safetyLockout || !ChargeState.chargerConnected.value) {
                // Not allowed right now: clear the intent again.
                bypassRequested = false
                ChargeState.setBypassRequested(false)
                pushBubbleState()
                updateNotification()
                return
            }
            bypassRequested = true
            ChargeState.setBypassRequested(true)
            if (!writeBypassValue()) {
                bypassRequested = false
                ChargeState.setBypassRequested(false)
            }
        } else {
            bypassRequested = false
            ChargeState.setBypassRequested(false)
            restoreNormal()
            checkKeepAlive()
        }
        pushBubbleState()
        updateNotification()
    }

    // ------------------------------------------------------------------
    // Auto mode: foreground app sessions
    // ------------------------------------------------------------------

    private fun handleForegroundChanged(pkg: String?) {
        scope.launch {
            lastForegroundPkg = pkg
            val cleanPkg = pkg?.takeIf { it != packageName }
            val inSession = cleanPkg != null && cleanPkg in selectedApps
            val previous = sessionPkg

            when {
                inSession && previous == null -> {
                    sessionPkg = cleanPkg
                    hiddenThisSession = false
                    onSessionStart()
                }
                inSession && previous != cleanPkg -> {
                    // Switching between two toggled apps: keep bypass, move the bubble.
                    sessionPkg = cleanPkg
                    hiddenThisSession = false
                    if (autoStartBypass && !bypassRequested && !safetyLockout &&
                        ChargeState.chargerConnected.value
                    ) {
                        bypassRequested = true
                        ChargeState.setBypassRequested(true)
                        writeBypassValue()
                    }
                }
                !inSession && previous != null -> {
                    sessionPkg = null
                    hiddenThisSession = false
                    onSessionEnd()
                }
            }
            ChargeState.setForegroundApp(sessionPkg)
            updateBubble()
            pushBubbleState()
            updateNotification()
        }
    }

    private suspend fun onSessionStart() {
        // "Start bypass automatically when the app opens" (if the setting is on).
        if (autoStartBypass && !safetyLockout && ChargeState.chargerConnected.value) {
            bypassRequested = true
            ChargeState.setBypassRequested(true)
            writeBypassValue()
        }
    }

    private suspend fun onSessionEnd() {
        // SAFETY: when the monitored app closes, restore NORMAL.
        if (bypassRequested) {
            bypassRequested = false
            ChargeState.setBypassRequested(false)
            restoreNormal()
        }
        bubbleManager.hide()
        ChargeState.setBubbleVisible(false)
        checkKeepAlive()
    }

    fun handlePowerChanged(connected: Boolean) {
        scope.launch {
            ChargeState.setChargerConnected(connected)
            if (!connected) {
                // SAFETY: restore NORMAL when the charger unplugs.
                bypassRequested = false
                ChargeState.setBypassRequested(false)
                restoreNormal()
                hiddenThisSession = false
                bubbleManager.hide()
                ChargeState.setBubbleVisible(false)
            } else {
                // Charger plugged in while a toggled app is in front.
                val pkg = sessionPkg
                if (pkg != null && autoStartBypass && !safetyLockout && !bypassRequested) {
                    bypassRequested = true
                    ChargeState.setBypassRequested(true)
                    writeBypassValue()
                }
                updateBubble()
            }
            pushBubbleState()
            updateNotification()
        }
    }

    // ------------------------------------------------------------------
    // Bubble
    // ------------------------------------------------------------------

    private suspend fun updateBubble() {
        val pkg = sessionPkg
        val visible = masterEnabled && pkg != null &&
            ChargeState.chargerConnected.value && !hiddenThisSession
        if (visible && pkg != null) {
            bubbleManager.show(pkg, buildBubbleState())
            ChargeState.setBubbleVisible(true)
        } else {
            bubbleManager.hide()
            ChargeState.setBubbleVisible(false)
        }
    }

    private fun pushBubbleState() {
        if (ChargeState.bubbleVisible.value) {
            bubbleManager.update(buildBubbleState())
        }
    }

    private fun buildBubbleState(): BubbleUiState {
        val level = ChargeState.batteryLevel.value
        val temp = ChargeState.temperatureC.value
        val current = ChargeState.currentMa.value
        return BubbleUiState(
            safetyLockout = safetyLockout,
            bypassActive = ChargeState.bypassActive.value ||
                (bypassRequested && !safetyLockout),
            batteryText = "Battery: $level%",
            tempText = "Temp: %.1f °C".format(temp),
            currentText = "Current: %.0f mA".format(current)
        )
    }

    // ------------------------------------------------------------------
    // Notification
    // ------------------------------------------------------------------

    private fun updateNotification() {
        val text = when {
            bypassRequested || ChargeState.bypassActive.value -> getString(R.string.notif_bypass)
            ChargeState.chargerConnected.value -> getString(R.string.notif_charging)
            else -> getString(R.string.notif_idle)
        }
        val toggleIntent = Intent(this, ChargeService::class.java).setAction(ACTION_TOGGLE_BYPASS)
        val togglePending = PendingIntent.getService(
            this, 1, toggleIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val exitIntent = Intent(this, ChargeService::class.java).setAction(ACTION_STOP)
        val exitPending = PendingIntent.getService(
            this, 2, exitIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, ChargeSeparationApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bolt)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.notif_toggle), togglePending)
            .addAction(0, getString(R.string.notif_exit), exitPending)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ------------------------------------------------------------------
    // Keep-alive / shutdown
    // ------------------------------------------------------------------

    /** The service only stays alive while the master toggle or a manual bypass needs it. */
    private fun checkKeepAlive() {
        if (!masterEnabled && !bypassRequested) {
            scope.launch { shutdown() }
        }
    }

    private suspend fun shutdown() {
        bypassRequested = false
        ChargeState.setBypassRequested(false)
        restoreNormal()
        bubbleManager.hide()
        ChargeState.setBubbleVisible(false)
        stopSelf()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.chargeseparation.action.START"
        const val ACTION_STOP = "com.chargeseparation.action.STOP"
        const val ACTION_SET_BYPASS = "com.chargeseparation.action.SET_BYPASS"
        const val ACTION_TOGGLE_BYPASS = "com.chargeseparation.action.TOGGLE_BYPASS"
        const val ACTION_HIDE_SESSION = "com.chargeseparation.action.HIDE_SESSION"
        const val EXTRA_BYPASS = "bypass"

        internal var instance: ChargeService? = null

        fun start(context: Context, action: String = ACTION_START, extras: Bundle? = null) {
            val intent = Intent(context, ChargeService::class.java).setAction(action)
            extras?.let { intent.putExtras(it) }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (t: Throwable) {
                // Background FGS start restrictions: retried on next user interaction.
            }
        }

        fun setBypass(context: Context, enable: Boolean) {
            start(context, ACTION_SET_BYPASS, Bundle().apply { putBoolean(EXTRA_BYPASS, enable) })
        }

        /** Called by [com.chargeseparation.service.PowerStateReceiver]. */
        fun onPowerEvent(context: Context, connected: Boolean) {
            val service = instance
            if (service != null) {
                service.handlePowerChanged(connected)
            } else if (connected) {
                // Service not running: revive it so auto mode keeps working (master may be on).
                start(context, ACTION_START)
            }
        }
    }
}
