package com.chargeseparation.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.chargeseparation.root.ChargeController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "charge_settings")

/**
 * DataStore-backed settings: master toggle, auto-start, selected apps,
 * per-app bubble positions and the editable sysfs node path/values.
 */
class SettingsRepository private constructor(context: Context) {

    private val dataStore = context.applicationContext.dataStore

    val masterEnabled: Flow<Boolean> = dataStore.data.map { it[KEY_MASTER_ENABLED] ?: false }
    val autoStartBypass: Flow<Boolean> = dataStore.data.map { it[KEY_AUTO_START_BYPASS] ?: true }
    val selectedApps: Flow<Set<String>> = dataStore.data.map { it[KEY_SELECTED_APPS] ?: emptySet() }
    val bubblePositions: Flow<Set<String>> = dataStore.data.map { it[KEY_BUBBLE_POSITIONS] ?: emptySet() }
    val nodePath: Flow<String> = dataStore.data.map { it[KEY_NODE_PATH] ?: ChargeController.DEFAULT_NODE_PATH }
    val valueBypass: Flow<String> = dataStore.data.map { it[KEY_VALUE_BYPASS] ?: ChargeController.DEFAULT_VALUE_BYPASS }
    val valueNormal: Flow<String> = dataStore.data.map { it[KEY_VALUE_NORMAL] ?: ChargeController.DEFAULT_VALUE_NORMAL }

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

    /** Bubble position per app, encoded as "packageName:x:y". */
    suspend fun setBubblePosition(packageName: String, x: Int, y: Int) {
        dataStore.edit { prefs ->
            val updated = (prefs[KEY_BUBBLE_POSITIONS] ?: emptySet())
                .filterNot { it.startsWith("$packageName:") }
                .toMutableSet()
            updated.add("$packageName:$x:$y")
            prefs[KEY_BUBBLE_POSITIONS] = updated
        }
    }

    suspend fun getBubblePosition(packageName: String): Pair<Int, Int>? {
        val entry = bubblePositions.first().firstOrNull { it.startsWith("$packageName:") }
            ?: return null
        val parts = entry.split(":")
        if (parts.size != 3) return null
        val x = parts[1].toIntOrNull() ?: return null
        val y = parts[2].toIntOrNull() ?: return null
        return x to y
    }

    companion object {
        private val KEY_MASTER_ENABLED = booleanPreferencesKey("master_enabled")
        private val KEY_AUTO_START_BYPASS = booleanPreferencesKey("auto_start_bypass")
        private val KEY_SELECTED_APPS = stringSetPreferencesKey("selected_apps")
        private val KEY_BUBBLE_POSITIONS = stringSetPreferencesKey("bubble_positions")
        private val KEY_NODE_PATH = stringPreferencesKey("node_path")
        private val KEY_VALUE_BYPASS = stringPreferencesKey("value_bypass")
        private val KEY_VALUE_NORMAL = stringPreferencesKey("value_normal")

        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
