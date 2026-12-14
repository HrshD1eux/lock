package com.HrshD1eux.Lock

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.batteryAlertDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "battery_alert_prefs"
)

data class BatteryConfig(
    val enabled: Boolean = false,
    val hasConfigured: Boolean = false,
    val thresholdPercent: Int = BatteryPreferences.DEFAULT_THRESHOLD,
    val maximizeAlarmVolume: Boolean = false,
    val sessionAcknowledged: Boolean = false,
    val englishVoiceName: String = "",
    val hindiVoiceName: String = ""
)

class BatteryPreferences(private val context: Context) {

    private val dataStore = context.applicationContext.batteryAlertDataStore

    val configFlow: Flow<BatteryConfig> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            BatteryConfig(
                enabled = prefs[KEY_ENABLED] ?: false,
                hasConfigured = prefs[KEY_HAS_CONFIGURED] ?: false,
                thresholdPercent = clampThreshold(prefs[KEY_THRESHOLD] ?: DEFAULT_THRESHOLD),
                maximizeAlarmVolume = prefs[KEY_MAX_ALARM_VOLUME] ?: false,
                sessionAcknowledged = prefs[KEY_SESSION_ACKNOWLEDGED] ?: false,
                englishVoiceName = prefs[KEY_ENGLISH_VOICE] ?: "",
                hindiVoiceName = prefs[KEY_HINDI_VOICE] ?: ""
            )
        }

    suspend fun getConfig(): BatteryConfig = configFlow.first()

    suspend fun saveUserSettings(
        enabled: Boolean,
        thresholdPercent: Int,
        maximizeAlarmVolume: Boolean,
        englishVoiceName: String = "",
        hindiVoiceName: String = ""
    ) {
        val clamped = clampThreshold(thresholdPercent)
        dataStore.edit { prefs ->
            prefs[KEY_ENABLED] = enabled
            prefs[KEY_HAS_CONFIGURED] = true
            prefs[KEY_THRESHOLD] = clamped
            prefs[KEY_MAX_ALARM_VOLUME] = maximizeAlarmVolume
            prefs[KEY_ENGLISH_VOICE] = englishVoiceName
            prefs[KEY_HINDI_VOICE] = hindiVoiceName
        }
    }

    suspend fun setSessionAcknowledged(acknowledged: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SESSION_ACKNOWLEDGED] = acknowledged
        }
    }

    companion object {
        const val MIN_THRESHOLD = 1
        const val MAX_THRESHOLD = 100
        const val DEFAULT_THRESHOLD = 95

        private val KEY_ENABLED = booleanPreferencesKey("monitoring_enabled")
        private val KEY_HAS_CONFIGURED = booleanPreferencesKey("has_configured")
        private val KEY_THRESHOLD = intPreferencesKey("threshold_percent")
        private val KEY_MAX_ALARM_VOLUME = booleanPreferencesKey("maximize_alarm_volume")
        private val KEY_SESSION_ACKNOWLEDGED = booleanPreferencesKey("session_acknowledged")
        private val KEY_ENGLISH_VOICE = stringPreferencesKey("english_voice_name")
        private val KEY_HINDI_VOICE = stringPreferencesKey("hindi_voice_name")

        fun clampThreshold(value: Int): Int {
            return value.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
        }
    }
}
