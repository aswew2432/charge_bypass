package com.chargeseparation.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.chargeseparation.panel.HandleSide
import com.chargeseparation.root.ChargeController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "charge_settings")

/**
 * DataStore-backed settings: master toggle, auto-start, selected apps,
 * swipe-panel options and the editable sysfs node path/values.
 */
class SettingsRepository private constructor(context: Context) {

    private val dataStore = context.applicationContext.dataStore

    val masterEnabled: Flow<Boolean> = dataStore.data.map { it[KEY_MASTER_ENABLED] ?: false }
    val autoStartBypass: Flow<Boolean> = dataStore.data.map { it[KEY_AUTO_START_BYPASS] ?: true }
    val selectedApps: Flow<Set<String>> = dataStore.data.map { it[KEY_SELECTED_APPS] ?: emptySet() }
    val nodePath: Flow<String> = dataStore.data.map { it[KEY_NODE_PATH] ?: ChargeController.DEFAULT_NODE_PATH }
    val valueBypass: Flow<String> = dataStore.data.map { it[KEY_VALUE_BYPASS] ?: ChargeController.DEFAULT_VALUE_BYPASS }
    val valueNormal: Flow<String> = dataStore.data.map { it[KEY_VALUE_NORMAL] ?: ChargeController.DEFAULT_VALUE_NORMAL }

    // ---- swipe panel (Game Space style side handles) ----
    val swipePanelEnabled: Flow<Boolean> = dataStore.data.map { it[KEY_SWIPE_PANEL_ENABLED] ?: true }
    val handleSizeDp: Flow<Int> = dataStore.data.map { it[KEY_HANDLE_SIZE_DP] ?: 40 }
    val handleSide: Flow<HandleSide> = dataStore.data.map {
        when (it[KEY_HANDLE_SIDE]) {
            "LEFT" -> HandleSide.LEFT
            "RIGHT" -> HandleSide.RIGHT
            else -> HandleSide.BOTH
        }
    }
    val handlePositionPct: Flow<Int> = dataStore.data.map { it[KEY_HANDLE_POSITION_PCT] ?: 50 }
    val showBubbleOnBypassChange: Flow<Boolean> =
        dataStore.data.map { it[KEY_SHOW_BUBBLE] ?: true }

    suspend fun isMasterEnabled(): Boolean = masterEnabled.first()
    suspend fun getAutoStartBypass(): Boolean = autoStartBypass.first()
    suspend fun getSelectedApps(): Set<String> = selectedApps.first()
    suspend fun getNodePath(): String = nodePath.first()
    suspend fun getValueBypass(): String = valueBypass.first()
    suspend fun getValueNormal(): String = valueNormal.first()

    suspend fun setMasterEnabled(value: Boolean) {
        dataStore.edit { it[KEY_MASTER_ENABLED] = value }
    }

    suspend fun setAutoStartBypass(value: Boolean) {
        dataStore.edit { it[KEY_AUTO_START_BYPASS] = value }
    }

    suspend fun setNodePath(value: String) {
        dataStore.edit { it[KEY_NODE_PATH] = value.trim() }
    }

    suspend fun setValueBypass(value: String) {
        dataStore.edit { it[KEY_VALUE_BYPASS] = value.trim() }
    }

    suspend fun setValueNormal(value: String) {
        dataStore.edit { it[KEY_VALUE_NORMAL] = value.trim() }
    }

    suspend fun setAppSelected(packageName: String, selected: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_SELECTED_APPS] ?: emptySet()
            prefs[KEY_SELECTED_APPS] =
                if (selected) current + packageName else current - packageName
        }
    }

    /** Adds or removes many apps in one write (bulk select from the Apps screen). */
    suspend fun setAppsSelected(packages: Collection<String>, selected: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_SELECTED_APPS] ?: emptySet()
            prefs[KEY_SELECTED_APPS] =
                if (selected) current + packages else current - packages.toSet()
        }
    }

    suspend fun clearSelectedApps() {
        dataStore.edit { it[KEY_SELECTED_APPS] = emptySet() }
    }

    // ---- swipe panel (Game Space style side handles) ----

    suspend fun setSwipePanelEnabled(value: Boolean) {
        dataStore.edit { it[KEY_SWIPE_PANEL_ENABLED] = value }
    }

    suspend fun setHandleSizeDp(value: Int) {
        dataStore.edit { it[KEY_HANDLE_SIZE_DP] = value.coerceIn(24, 64) }
    }

    suspend fun setHandleSide(value: HandleSide) {
        dataStore.edit { it[KEY_HANDLE_SIDE] = value.name }
    }

    suspend fun setHandlePositionPct(value: Int) {
        dataStore.edit { it[KEY_HANDLE_POSITION_PCT] = value.coerceIn(20, 80) }
    }

    suspend fun setShowBubbleOnBypassChange(value: Boolean) {
        dataStore.edit { it[KEY_SHOW_BUBBLE] = value }
    }

    companion object {
        private val KEY_MASTER_ENABLED = booleanPreferencesKey("master_enabled")
        private val KEY_AUTO_START_BYPASS = booleanPreferencesKey("auto_start_bypass")
        private val KEY_SELECTED_APPS = stringSetPreferencesKey("selected_apps")
        private val KEY_NODE_PATH = stringPreferencesKey("node_path")
        private val KEY_VALUE_BYPASS = stringPreferencesKey("value_bypass")
        private val KEY_VALUE_NORMAL = stringPreferencesKey("value_normal")
        private val KEY_SWIPE_PANEL_ENABLED = booleanPreferencesKey("swipe_panel_enabled")
        private val KEY_HANDLE_SIZE_DP = intPreferencesKey("handle_size_dp")
        private val KEY_HANDLE_SIDE = stringPreferencesKey("handle_side")
        private val KEY_HANDLE_POSITION_PCT = intPreferencesKey("handle_position_pct")
        private val KEY_SHOW_BUBBLE = booleanPreferencesKey("show_banner_on_bypass_change")

        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
