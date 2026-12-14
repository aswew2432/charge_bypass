package com.chargeseparation.service

import com.chargeseparation.root.RootUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared observable state between [ChargeService] and the Compose UI.
 * The service writes these values; the UI only reads them.
 */
object ChargeState {

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    /** Root access state for the status card (fresh check every time, never cached). */
    private val _rootUi = MutableStateFlow(RootUiState())
    val rootUi: StateFlow<RootUiState> = _rootUi.asStateFlow()

    private val _chargerConnected = MutableStateFlow(false)
    val chargerConnected: StateFlow<Boolean> = _chargerConnected.asStateFlow()

    private val _batteryLevel = MutableStateFlow(0)
    val batteryLevel: StateFlow<Int> = _batteryLevel.asStateFlow()

    private val _temperatureC = MutableStateFlow(0f)
    val temperatureC: StateFlow<Float> = _temperatureC.asStateFlow()

    private val _currentMa = MutableStateFlow(0f)
    val currentMa: StateFlow<Float> = _currentMa.asStateFlow()

    private val _batteryStatus = MutableStateFlow("Unknown")
    val batteryStatus: StateFlow<String> = _batteryStatus.asStateFlow()

    /** What the user/service wants (toggled). */
    private val _bypassRequested = MutableStateFlow(false)
    val bypassRequested: StateFlow<Boolean> = _bypassRequested.asStateFlow()

    /** What the hardware reports ("Not charging" + charger online). */
    private val _bypassActive = MutableStateFlow(false)
    val bypassActive: StateFlow<Boolean> = _bypassActive.asStateFlow()

    /** Battery below 20% or temperature above 45 C forces NORMAL and a red bubble. */
    private val _safetyLockout = MutableStateFlow(false)
    val safetyLockout: StateFlow<Boolean> = _safetyLockout.asStateFlow()

    private val _foregroundApp = MutableStateFlow<String?>(null)
    val foregroundApp: StateFlow<String?> = _foregroundApp.asStateFlow()

    private val _bubbleVisible = MutableStateFlow(false)
    val bubbleVisible: StateFlow<Boolean> = _bubbleVisible.asStateFlow()

    /** True while the main screen is visible (drives the 2 s/10 s refresh rate). */
    private val _mainScreenVisible = MutableStateFlow(false)
    val mainScreenVisible: StateFlow<Boolean> = _mainScreenVisible.asStateFlow()

    // ---- internal setters used by the service ----

    internal fun setServiceRunning(value: Boolean) {
        _serviceRunning.value = value
    }

    internal fun setRootUi(value: RootUiState) {
        _rootUi.value = value
    }

    internal fun setChargerConnected(value: Boolean) {
        _chargerConnected.value = value
    }

    internal fun setBatteryLevel(value: Int) {
        _batteryLevel.value = value
    }

    internal fun setTemperatureC(value: Float) {
        _temperatureC.value = value
    }

    internal fun setCurrentMa(value: Float) {
        _currentMa.value = value
    }

    internal fun setBatteryStatus(value: String) {
        _batteryStatus.value = value
    }

    internal fun setBypassRequested(value: Boolean) {
        _bypassRequested.value = value
    }

    internal fun setBypassActive(value: Boolean) {
        _bypassActive.value = value
    }

    internal fun setSafetyLockout(value: Boolean) {
        _safetyLockout.value = value
    }

    internal fun setForegroundApp(value: String?) {
        _foregroundApp.value = value
    }

    internal fun setBubbleVisible(value: Boolean) {
        _bubbleVisible.value = value
    }

    internal fun setMainScreenVisible(value: Boolean) {
        _mainScreenVisible.value = value
    }
}
