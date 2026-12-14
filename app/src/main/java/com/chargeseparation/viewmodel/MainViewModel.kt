package com.chargeseparation.viewmodel

import android.app.Application
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chargeseparation.data.SettingsRepository
import com.chargeseparation.root.ChargeController
import com.chargeseparation.root.RootStatus
import com.chargeseparation.service.ChargeService
import com.chargeseparation.service.ChargeState
import com.chargeseparation.service.EventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row on the Apps screen. */
data class AppEntry(
    val label: String,
    val packageName: String,
    val isGame: Boolean
)

/** State of the 10-second bypass test on the main screen. */
sealed interface TestUiState {
    data object Idle : TestUiState
    data class Running(val secondsLeft: Int, val status: String, val current: String) : TestUiState
    data class Done(val message: String) : TestUiState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settings = SettingsRepository.get(application)

    val masterEnabled: StateFlow<Boolean> =
        settings.masterEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val autoStartBypass: StateFlow<Boolean> =
        settings.autoStartBypass.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    // ---- swipe panel settings ----
    val swipePanelEnabled: StateFlow<Boolean> =
        settings.swipePanelEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val handleSizeDp: StateFlow<Int> =
        settings.handleSizeDp.stateIn(viewModelScope, SharingStarted.Eagerly, 40)
    val handleSide: StateFlow<com.chargeseparation.panel.HandleSide> =
        settings.handleSide.stateIn(
            viewModelScope, SharingStarted.Eagerly, com.chargeseparation.panel.HandleSide.BOTH
        )
    val handlePositionPct: StateFlow<Int> =
        settings.handlePositionPct.stateIn(viewModelScope, SharingStarted.Eagerly, 50)
    val showBubbleOnBypassChange: StateFlow<Boolean> =
        settings.showBubbleOnBypassChange.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val _selectedApps = MutableStateFlow<Set<String>>(emptySet())
    val selectedApps: StateFlow<Set<String>> = _selectedApps.asStateFlow()

    private val _installedApps = MutableStateFlow<List<AppEntry>>(emptyList())
    val installedApps: StateFlow<List<AppEntry>> = _installedApps.asStateFlow()

    // Editable node path / values (saved explicitly with the Save button).
    private val _nodePathField = MutableStateFlow(ChargeController.DEFAULT_NODE_PATH)
    val nodePathField: StateFlow<String> = _nodePathField.asStateFlow()

    private val _valueBypassField = MutableStateFlow(ChargeController.DEFAULT_VALUE_BYPASS)
    val valueBypassField: StateFlow<String> = _valueBypassField.asStateFlow()

    private val _valueNormalField = MutableStateFlow(ChargeController.DEFAULT_VALUE_NORMAL)
    val valueNormalField: StateFlow<String> = _valueNormalField.asStateFlow()

    private val _settingsSaved = MutableStateFlow(false)
    val settingsSaved: StateFlow<Boolean> = _settingsSaved.asStateFlow()

    private val _testState = MutableStateFlow<TestUiState>(TestUiState.Idle)
    val testState: StateFlow<TestUiState> = _testState.asStateFlow()

    /** Bumped on every ON_RESUME so the UI can re-check special permissions. */
    private val _resumeTick = MutableStateFlow(0)
    val resumeTick: StateFlow<Int> = _resumeTick.asStateFlow()

    private var testJob: Job? = null
    private var rootPollJob: Job? = null

    init {
        viewModelScope.launch {
            _selectedApps.value = settings.getSelectedApps()
            _nodePathField.value = settings.getNodePath()
            _valueBypassField.value = settings.getValueBypass()
            _valueNormalField.value = settings.getValueNormal()
        }
        viewModelScope.launch {
            settings.selectedApps.collect { _selectedApps.value = it }
        }
        loadApps()
        // Fresh root check every time the app opens.
        checkRoot()
    }

    // ------------------------------------------------------------------
    // Root check (fresh processes every time - failed checks are never cached)
    // ------------------------------------------------------------------

    /**
     * Runs a fresh root check now; while root is not OK it keeps retrying every
     * 3 seconds so the card turns green as soon as the app is enabled in
     * APatch/Magisk. Called on app open, onResume and by the Retry button.
     */
    fun checkRoot() {
        rootPollJob?.cancel()
        rootPollJob = viewModelScope.launch {
            while (isActive) {
                val ok = runRootCheckOnce()
                if (ok) break
                delay(3_000)
            }
        }
    }

    private suspend fun runRootCheckOnce(): Boolean {
        val nodePath = settings.getNodePath()
        val state = withContext(Dispatchers.IO) { ChargeController.fullRootCheck(nodePath) }
        ChargeState.setRootUi(state)
        return state.status == RootStatus.OK
    }

    // ------------------------------------------------------------------
    // Master toggle / automation
    // ------------------------------------------------------------------

    fun onActivityResumed() {
        _resumeTick.value++
        refreshNow()
        // Fresh root check every time the app returns to the foreground.
        checkRoot()
    }

    /** Refreshes the status values shown on the main screen (used while the service is idle). */
    fun refreshNow() {
        viewModelScope.launch {
            // Sticky battery broadcast first (no root): charger state, level, temperature.
            try {
                val sticky = getApplication<Application>()
                    .registerReceiver(null, IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                if (sticky != null) {
                    val level = sticky.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                    val scale = sticky.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                    if (level >= 0 && scale > 0) {
                        ChargeState.setBatteryLevel((level * 100f / scale).toInt())
                    }
                    val temp = sticky.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                    if (temp != Int.MIN_VALUE) {
                        ChargeState.setTemperatureC(temp / 10f)
                    }
                    val plugged = sticky.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, -1)
                    if (plugged >= 0) {
                        ChargeState.setChargerConnected(plugged != 0)
                    }
                }
            } catch (t: Throwable) {
                // ignore
            }
            // One root call for the sysfs status values. A failed read never
            // clears the last known good charger/status values.
            val snapshot = withContext(Dispatchers.IO) { ChargeController.readSnapshot() }
            if (snapshot.readOk) {
                snapshot.batteryStatus?.let { ChargeState.setBatteryStatus(it) }
                snapshot.currentUa?.let { ChargeState.setCurrentMa(it / 1000f) }
                if (snapshot.usbOnline == true || snapshot.pcPortOnline == true) {
                    ChargeState.setChargerConnected(true)
                }
            }
            ChargeState.setBypassActive(
                ChargeState.chargerConnected.value &&
                    ChargeState.batteryStatus.value.equals("Not charging", ignoreCase = true)
            )
        }
    }

    /** Re-creates the foreground service if the master toggle was left on. */
    fun ensureServiceRunning() {
        viewModelScope.launch {
            if (settings.isMasterEnabled()) {
                ChargeService.start(getApplication(), ChargeService.ACTION_START)
            }
        }
    }

    fun setMasterEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.setMasterEnabled(enabled)
            if (enabled) {
                ChargeService.start(getApplication(), ChargeService.ACTION_START)
            } else if (com.chargeseparation.service.ChargeState.serviceRunning.value) {
                ChargeService.start(getApplication(), ChargeService.ACTION_STOP)
            }
        }
    }

    fun setAutoStartBypass(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoStartBypass(enabled) }
    }

    fun setSwipePanelEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setSwipePanelEnabled(enabled) }
    }

    fun setHandleSizeDp(value: Int) {
        viewModelScope.launch { settings.setHandleSizeDp(value) }
    }

    fun setHandleSide(value: com.chargeseparation.panel.HandleSide) {
        viewModelScope.launch { settings.setHandleSide(value) }
    }

    fun setHandlePositionPct(value: Int) {
        viewModelScope.launch { settings.setHandlePositionPct(value) }
    }

    fun setShowBubbleOnBypassChange(enabled: Boolean) {
        viewModelScope.launch { settings.setShowBubbleOnBypassChange(enabled) }
    }

    fun setManualBypass(enabled: Boolean) {
        ChargeService.setBypass(getApplication(), enabled)
    }

    // ------------------------------------------------------------------
    // Apps screen
    // ------------------------------------------------------------------

    fun loadApps() {
        viewModelScope.launch {
            _installedApps.value = withContext(Dispatchers.IO) { queryInstalledApps() }
        }
    }

    fun toggleApp(packageName: String, selected: Boolean) {
        viewModelScope.launch { settings.setAppSelected(packageName, selected) }
    }

    /** Bulk actions from the Apps screen: select every app / every game / none. */
    fun selectAllApps() {
        viewModelScope.launch {
            settings.setAppsSelected(_installedApps.value.map { it.packageName }, true)
        }
    }

    fun selectAllGames() {
        viewModelScope.launch {
            settings.setAppsSelected(
                _installedApps.value.filter { it.isGame }.map { it.packageName },
                true
            )
        }
    }

    fun clearSelectedApps() {
        viewModelScope.launch { settings.clearSelectedApps() }
    }

    private fun queryInstalledApps(): List<AppEntry> {
        val pm = getApplication<Application>().packageManager
        val self = getApplication<Application>().packageName
        return pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .asSequence()
            .filter { it.packageName != self }
            .map { app ->
                AppEntry(
                    label = app.loadLabel(pm).toString(),
                    packageName = app.packageName,
                    isGame = app.category == ApplicationInfo.CATEGORY_GAME
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    // ------------------------------------------------------------------
    // Node path settings + 10 s test
    // ------------------------------------------------------------------

    fun onNodePathChange(value: String) {
        _nodePathField.value = value
        _settingsSaved.value = false
    }

    fun onValueBypassChange(value: String) {
        _valueBypassField.value = value
        _settingsSaved.value = false
    }

    fun onValueNormalChange(value: String) {
        _valueNormalField.value = value
        _settingsSaved.value = false
    }

    fun saveNodeSettings() {
        viewModelScope.launch {
            settings.setNodePath(_nodePathField.value)
            settings.setValueBypass(_valueBypassField.value)
            settings.setValueNormal(_valueNormalField.value)
            _settingsSaved.value = true
        }
    }

    /**
     * Turns on bypass for 10 seconds, shows status and current_now, then restores normal.
     */
    fun runTest() {
        if (testJob?.isActive == true) return
        testJob = viewModelScope.launch {
            val path = _nodePathField.value.trim()
            val bypass = _valueBypassField.value.trim()
            val normal = _valueNormalField.value.trim()
            _testState.value = TestUiState.Running(10, "starting", "")

            val wrote = withContext(Dispatchers.IO) {
                ChargeController.writeNode(path, bypass)
            }
            if (!wrote) {
                EventLog.log("Root write failed: echo $bypass > $path")
                _testState.value = TestUiState.Done(
                    "Root write failed. Grant root to this app in your root manager."
                )
                return@launch
            }

            for (seconds in 10 downTo 1) {
                delay(1_000)
                val snapshot = withContext(Dispatchers.IO) { ChargeController.readSnapshot() }
                _testState.value = TestUiState.Running(
                    secondsLeft = seconds,
                    status = snapshot.batteryStatus ?: "Unknown",
                    current = snapshot.currentUa?.let { "%.0f mA".format(it / 1000f) } ?: "n/a"
                )
            }

            val restored = withContext(Dispatchers.IO) {
                ChargeController.writeNode(path, normal)
            }
            if (!restored) {
                EventLog.log("Root write failed: echo $normal > $path")
            }
            delay(500)
            val after = withContext(Dispatchers.IO) { ChargeController.readSnapshot() }
            _testState.value = TestUiState.Done(
                "Restored. status=${after.batteryStatus ?: "Unknown"}, current=${
                    after.currentUa?.let { "%.0f mA".format(it / 1000f) } ?: "n/a"
                }"
            )
        }
    }

}
