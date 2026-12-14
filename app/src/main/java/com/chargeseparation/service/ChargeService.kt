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
import com.chargeseparation.data.SettingsRepository
import com.chargeseparation.panel.PanelCardState
import com.chargeseparation.panel.PanelListener
import com.chargeseparation.panel.PanelManager
import com.chargeseparation.panel.HandleSide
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
 *  - auto mode: shows the swipe-panel side handles while a toggled app is in
 *    front, starts bypass automatically when it opens (if the setting is on)
 *  - manual bypass via notification action / main screen / panel card
 *  - SAFETY: restores NORMAL when the service stops, the charger unplugs, a
 *    monitored app closes, on any error, below 20% battery or above 45 C
 *  - re-applies the bypass value every 10 seconds while it is active
 *  - engine events are recorded in [EventLog] for the on-screen Log section
 */
class ChargeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var settings: SettingsRepository
    private lateinit var panelManager: PanelManager
    private lateinit var usageMonitor: UsageMonitor

    // ---- live mirrors of settings ----
    @Volatile private var masterEnabled = false
    @Volatile private var autoStartBypass = true
    @Volatile private var selectedApps: Set<String> = emptySet()
    @Volatile private var nodePath = ChargeController.DEFAULT_NODE_PATH
    @Volatile private var valueBypass = ChargeController.DEFAULT_VALUE_BYPASS
    @Volatile private var valueNormal = ChargeController.DEFAULT_VALUE_NORMAL
    @Volatile private var swipePanelEnabled = true
    @Volatile private var handleSizeDp = 40
    @Volatile private var handleSide = HandleSide.BOTH
    @Volatile private var handlePositionPct = 50
    @Volatile private var bubbleEnabled = true

    // ---- engine state ----
    @Volatile private var bypassRequested = false
    @Volatile private var safetyLockout = false
    @Volatile private var sessionPkg: String? = null
    @Volatile private var lastForegroundPkg: String? = null
    @Volatile private var hiddenThisSession = false

    private var loopsStarted = false
    private var endSessionJob: Job? = null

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
            // Charger state without root: EXTRA_PLUGGED != 0 means a charger.
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
            if (plugged >= 0) {
                ChargeState.setChargerConnected(plugged != 0)
            }
            scope.launch {
                evaluateSafety()
                pushPanelState()
            }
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
    // Swipe panel callbacks
    // ------------------------------------------------------------------

    private val panelListener = object : PanelListener {
        override fun onTap() {
            scope.launch {
                if (safetyLockout) return@launch
                if (bypassRequested) {
                    bypassRequested = false
                    ChargeState.setBypassRequested(false)
                    EventLog.log("Bypass OFF (panel tap)")
                    restoreNormal("panel tap")
                } else if (ChargeState.chargerConnected.value) {
                    bypassRequested = true
                    ChargeState.setBypassRequested(true)
                    if (writeBypassValue()) {
                        EventLog.log("Bypass ON (panel tap)")
                        // Confirm the hardware state so the card updates at once.
                        refreshSnapshot()
                    } else {
                        bypassRequested = false
                        ChargeState.setBypassRequested(false)
                    }
                }
                pushPanelState()
                updateNotification()
            }
        }

        override fun onHideForSession() {
            hiddenThisSession = true
            scope.launch { updateOverlay() }
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = SettingsRepository.get(this)
        panelManager = PanelManager(this, panelListener)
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
            pushPanelState()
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
                scope.launch { updateOverlay() }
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
        // The overlay views must never leak.
        panelManager.destroy()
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
        EventLog.log("restoreNormal (service stop)")
        try {
            runBlocking {
                withTimeoutOrNull(3_000) {
                    withContext(Dispatchers.IO) {
                        val ok = ChargeController.forceNormal(nodePath, valueNormal)
                        if (!ok) {
                            EventLog.log("Root write failed: echo $valueNormal > $nodePath")
                        }
                    }
                }
            }
        } catch (t: Throwable) {
        }
        ChargeState.setServiceRunning(false)
        ChargeState.setBypassRequested(false)
        ChargeState.setBypassActive(false)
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
        scope.launch {
            settings.swipePanelEnabled.collectLatest {
                swipePanelEnabled = it
                pushPanelConfig()
            }
        }
        scope.launch {
            settings.handleSizeDp.collectLatest {
                handleSizeDp = it
                pushPanelConfig()
            }
        }
        scope.launch {
            settings.handleSide.collectLatest {
                handleSide = it
                pushPanelConfig()
            }
        }
        scope.launch {
            settings.handlePositionPct.collectLatest {
                handlePositionPct = it
                pushPanelConfig()
            }
        }
        scope.launch {
            settings.showBubbleOnBypassChange.collectLatest {
                bubbleEnabled = it
                pushPanelConfig()
            }
        }
    }

    private fun pushPanelConfig() {
        panelManager.updateConfig(
            PanelManager.PanelConfig(
                enabled = swipePanelEnabled,
                handleSizeDp = handleSizeDp,
                handleSide = handleSide,
                handlePositionPct = handlePositionPct,
                bubbleEnabled = bubbleEnabled
            )
        )
    }

    // ------------------------------------------------------------------
    // Loops
    // ------------------------------------------------------------------

    private fun startLoops() {
        if (loopsStarted) return
        loopsStarted = true

        // Status refresh: 2 s while the main screen or the swipe panel is
        // visible, 10 s otherwise (battery events still arrive via receiver).
        scope.launch {
            while (isActive) {
                refreshSnapshot()
                evaluateSafety()
                pushPanelState()
                updateNotification()
                val fast = ChargeState.mainScreenVisible.value ||
                    panelManager.isAnyOverlayVisible()
                delay(if (fast) FAST_REFRESH_MS else SLOW_REFRESH_MS)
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
        if (snapshot.readOk) {
            snapshot.batteryStatus?.let { ChargeState.setBatteryStatus(it) }
            snapshot.currentUa?.let { ChargeState.setCurrentMa(it / 1000f) }
            // The sysfs reads only ever CONFIRM "charger online". A failed root
            // read never clears the last known good value from the broadcast.
            if (snapshot.usbOnline == true || snapshot.pcPortOnline == true) {
                ChargeState.setChargerConnected(true)
            }
        }
        ChargeState.setBypassActive(
            ChargeState.chargerConnected.value &&
                ChargeState.batteryStatus.value.equals("Not charging", ignoreCase = true)
        )
    }

    /** SAFETY: below 20% battery or above 45 C forces NORMAL and a red card. */
    private suspend fun evaluateSafety() {
        val level = ChargeState.batteryLevel.value
        val temp = ChargeState.temperatureC.value

        if (!safetyLockout && ((level in 1..19) || temp > 45f)) {
            safetyLockout = true
            ChargeState.setSafetyLockout(true)
            EventLog.log(
                "Safety limit reached (battery=$level%, temp=${"%.1f".format(temp)} °C)"
            )
            val hadBypass = bypassRequested
            if (hadBypass) {
                EventLog.log("Bypass OFF (safety limit)")
            }
            bypassRequested = false
            ChargeState.setBypassRequested(false)
            // SAFETY: force NORMAL on any error / limit.
            restoreNormal("safety limit")
            pushPanelState()
            updateNotification()
            if (hadBypass) {
                // The bubble shows "Battery low" / "Too hot".
                panelManager.showBubble(buildPanelState())
            }
        } else if (safetyLockout && level >= 22 && temp in 0f..43f) {
            // Hysteresis: clear the red state but never auto-restart bypass.
            safetyLockout = false
            ChargeState.setSafetyLockout(false)
            pushPanelState()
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
            EventLog.log("Root write failed: echo $valueBypass > $nodePath")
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

    private suspend fun restoreNormal(reason: String) {
        EventLog.log("restoreNormal ($reason)")
        val ok = ChargeController.forceNormal(nodePath, valueNormal)
        if (!ok) {
            EventLog.log("Root write failed: echo $valueNormal > $nodePath")
        }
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
                pushPanelState()
                updateNotification()
                return
            }
            bypassRequested = true
            ChargeState.setBypassRequested(true)
            if (writeBypassValue()) {
                EventLog.log("Bypass ON (manual)")
                refreshSnapshot()
            } else {
                bypassRequested = false
                ChargeState.setBypassRequested(false)
            }
        } else {
            bypassRequested = false
            ChargeState.setBypassRequested(false)
            EventLog.log("Bypass OFF (manual)")
            restoreNormal("manual")
            checkKeepAlive()
        }
        pushPanelState()
        updateNotification()
    }

    // ------------------------------------------------------------------
    // Auto mode: foreground app sessions
    // ------------------------------------------------------------------

    private fun handleForegroundChanged(pkg: String?) {
        // Opening this app itself changes nothing at all: keep the current
        // session, the overlay and the bypass state exactly as they are.
        if (pkg == packageName) return
        scope.launch {
            if (pkg != lastForegroundPkg) {
                EventLog.log("Foreground: ${pkg ?: "(none)"}")
            }
            lastForegroundPkg = pkg
            val inSession = pkg != null && pkg in selectedApps
            val previous = sessionPkg

            when {
                inSession && previous == null -> {
                    endSessionJob?.cancel()
                    endSessionJob = null
                    sessionPkg = pkg
                    hiddenThisSession = false
                    EventLog.log("Session start: $pkg")
                    onSessionStart()
                }
                inSession && previous != pkg -> {
                    // Switching between two toggled apps: keep bypass, move the overlay.
                    endSessionJob?.cancel()
                    endSessionJob = null
                    sessionPkg = pkg
                    hiddenThisSession = false
                    EventLog.log("Session start: $pkg (was $previous)")
                    if (autoStartBypass && !bypassRequested && !safetyLockout &&
                        ChargeState.chargerConnected.value
                    ) {
                        bypassRequested = true
                        ChargeState.setBypassRequested(true)
                        if (writeBypassValue()) {
                            EventLog.log("Bypass ON (auto start)")
                            refreshSnapshot()
                            pushPanelState()
                            panelManager.showBubble(buildPanelState())
                        }
                    }
                }
                inSession && previous == pkg -> {
                    // The toggled app came back within the debounce window:
                    // cancel the pending session end.
                    endSessionJob?.cancel()
                    endSessionJob = null
                }
                !inSession && previous != null -> {
                    // 2 s debounce before ending the session; cancelled when a
                    // toggled app comes back in time.
                    scheduleSessionEnd()
                }
            }
            ChargeState.setForegroundApp(sessionPkg)
            updateOverlay()
            pushPanelState()
            updateNotification()
        }
    }

    private fun scheduleSessionEnd() {
        endSessionJob?.cancel()
        endSessionJob = scope.launch {
            delay(SESSION_END_DEBOUNCE_MS)
            val pkg = sessionPkg
            val hadBypass = bypassRequested
            sessionPkg = null
            hiddenThisSession = false
            EventLog.log("Session end: ${pkg ?: "(unknown)"}")
            if (bypassRequested) {
                EventLog.log("Bypass OFF (app closed)")
                bypassRequested = false
                ChargeState.setBypassRequested(false)
                restoreNormal("app closed")
            }
            // Remove the overlay views when the session ends (nothing may leak).
            panelManager.hidePanel()
            updateOverlay()
            ChargeState.setForegroundApp(null)
            pushPanelState()
            updateNotification()
            if (hadBypass) {
                panelManager.showBubble(buildPanelState())
            }
            checkKeepAlive()
        }
    }

    private suspend fun onSessionStart() {
        // "Start bypass automatically when the app opens" (if the setting is on).
        if (autoStartBypass && !safetyLockout && ChargeState.chargerConnected.value) {
            bypassRequested = true
            ChargeState.setBypassRequested(true)
            if (writeBypassValue()) {
                EventLog.log("Bypass ON (auto start)")
                refreshSnapshot()
                pushPanelState()
                panelManager.showBubble(buildPanelState())
            }
        }
    }

    fun handlePowerChanged(connected: Boolean) {
        scope.launch {
            ChargeState.setChargerConnected(connected)
            if (!connected) {
                // SAFETY: restore NORMAL when the charger unplugs.
                val hadBypass = bypassRequested
                if (hadBypass) {
                    EventLog.log("Bypass OFF (charger unplugged)")
                }
                bypassRequested = false
                ChargeState.setBypassRequested(false)
                restoreNormal("charger unplugged")
                hiddenThisSession = false
                panelManager.hidePanel()
                updateOverlay()
                pushPanelState()
                updateNotification()
                if (hadBypass) {
                    panelManager.showBubble(buildPanelState())
                }
            } else {
                // Charger plugged in while a toggled app is in front.
                val pkg = sessionPkg
                if (pkg != null && autoStartBypass && !safetyLockout && !bypassRequested) {
                    bypassRequested = true
                    ChargeState.setBypassRequested(true)
                    if (writeBypassValue()) {
                        EventLog.log("Bypass ON (auto start)")
                        refreshSnapshot()
                        pushPanelState()
                        panelManager.showBubble(buildPanelState())
                    }
                }
                updateOverlay()
            }
            pushPanelState()
            updateNotification()
        }
    }

    // ------------------------------------------------------------------
    // Swipe panel
    // ------------------------------------------------------------------

    /** Show or hide the side handles (same session logic as before). */
    private fun updateOverlay() {
        val visible = masterEnabled && sessionPkg != null &&
            ChargeState.chargerConnected.value && !hiddenThisSession
        panelManager.setHandlesVisible(visible)
    }

    private fun pushPanelState() {
        panelManager.update(buildPanelState())
    }

    /**
     * Card state from the real hardware state (status "Not charging" with a
     * charger online) COMBINED with the requested state, so the card never
     * shows ON while charging has not actually stopped.
     */
    private fun buildPanelState(): PanelCardState {
        val level = ChargeState.batteryLevel.value
        val temp = ChargeState.temperatureC.value
        val current = ChargeState.currentMa.value
        val active = bypassRequested && ChargeState.bypassActive.value && !safetyLockout
        val reason = when {
            !safetyLockout -> null
            level in 1..19 -> "Battery low"
            else -> "Too hot"
        }
        return PanelCardState(
            active = active,
            batteryText = "$level%",
            tempText = "%.1f °C".format(temp),
            currentText = "%.0f mA".format(current),
            safetyReason = reason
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
        restoreNormal("shutdown")
        panelManager.setHandlesVisible(false)
        panelManager.hidePanel()
        stopSelf()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val FAST_REFRESH_MS = 2_000L
        private const val SLOW_REFRESH_MS = 10_000L
        private const val SESSION_END_DEBOUNCE_MS = 2_000L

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
