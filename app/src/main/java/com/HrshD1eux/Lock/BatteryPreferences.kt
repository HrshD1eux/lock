package com.HrshD1eux.Lock

import android.content.Context
import android.content.SharedPreferences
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

    private val appContext = context.applicationContext
    private val dataStore = appContext.batteryAlertDataStore
    private val fastCache: SharedPreferences =
        appContext.getSharedPreferences(FAST_CACHE_NAME, Context.MODE_PRIVATE)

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

    /**
     * Synchronous fast-path read for BroadcastReceiver.onReceive() so startForegroundService()
     * can be invoked immediately inside the broadcast window without waiting on disk coroutines.
     * Returns null only if the fast cache has never been populated yet (e.g., fresh upgrade).
     */
    fun getFastConfigOrNull(): BatteryConfig? {
        if (!fastCache.getBoolean(CACHE_POPULATED, false)) {
            return null
        }
        return BatteryConfig(
            enabled = fastCache.getBoolean(CACHE_ENABLED, false),
            hasConfigured = fastCache.getBoolean(CACHE_HAS_CONFIGURED, false),
            thresholdPercent = clampThreshold(fastCache.getInt(CACHE_THRESHOLD, DEFAULT_THRESHOLD)),
            maximizeAlarmVolume = fastCache.getBoolean(CACHE_MAX_ALARM_VOLUME, false),
            sessionAcknowledged = fastCache.getBoolean(CACHE_SESSION_ACKNOWLEDGED, false),
            englishVoiceName = fastCache.getString(CACHE_ENGLISH_VOICE, "") ?: "",
            hindiVoiceName = fastCache.getString(CACHE_HINDI_VOICE, "") ?: ""
        )
    }

    fun setFastSessionAcknowledged(acknowledged: Boolean) {
        if (fastCache.getBoolean(CACHE_POPULATED, false)) {
            fastCache.edit().putBoolean(CACHE_SESSION_ACKNOWLEDGED, acknowledged).commit()
        }
    }

    fun recordLastEvent(summary: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        fastCache.edit().putString(CACHE_LAST_EVENT, "$time • $summary").apply()
    }

    fun getLastEvent(): String {
        return fastCache.getString(CACHE_LAST_EVENT, "") ?: ""
    }

    suspend fun getConfig(): BatteryConfig {
        val config = configFlow.first()
        writeFastCache(config, commitSync = false)
        return config
    }

    suspend fun saveUserSettings(
        enabled: Boolean,
        thresholdPercent: Int,
        maximizeAlarmVolume: Boolean,
        englishVoiceName: String = "",
        hindiVoiceName: String = ""
    ) {
        val clamped = clampThreshold(thresholdPercent)
        val currentAck = fastCache.getBoolean(CACHE_SESSION_ACKNOWLEDGED, false)
        writeFastCache(
            BatteryConfig(
                enabled = enabled,
                hasConfigured = true,
                thresholdPercent = clamped,
                maximizeAlarmVolume = maximizeAlarmVolume,
                sessionAcknowledged = currentAck,
                englishVoiceName = englishVoiceName,
                hindiVoiceName = hindiVoiceName
            ),
            commitSync = true
        )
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
        setFastSessionAcknowledged(acknowledged)
        dataStore.edit { prefs ->
            prefs[KEY_SESSION_ACKNOWLEDGED] = acknowledged
        }
    }

    private fun writeFastCache(config: BatteryConfig, commitSync: Boolean) {
        val editor = fastCache.edit()
            .putBoolean(CACHE_POPULATED, true)
            .putBoolean(CACHE_ENABLED, config.enabled)
            .putBoolean(CACHE_HAS_CONFIGURED, config.hasConfigured)
            .putInt(CACHE_THRESHOLD, config.thresholdPercent)
            .putBoolean(CACHE_MAX_ALARM_VOLUME, config.maximizeAlarmVolume)
            .putBoolean(CACHE_SESSION_ACKNOWLEDGED, config.sessionAcknowledged)
            .putString(CACHE_ENGLISH_VOICE, config.englishVoiceName)
            .putString(CACHE_HINDI_VOICE, config.hindiVoiceName)
        if (commitSync) {
            editor.commit()
        } else {
            editor.apply()
        }
    }

    companion object {
        const val MIN_THRESHOLD = 1
        const val MAX_THRESHOLD = 100
        const val DEFAULT_THRESHOLD = 95

        private const val FAST_CACHE_NAME = "battery_alert_fast_cache"
        private const val CACHE_POPULATED = "populated"
        private const val CACHE_ENABLED = "enabled"
        private const val CACHE_HAS_CONFIGURED = "has_configured"
        private const val CACHE_THRESHOLD = "threshold"
        private const val CACHE_MAX_ALARM_VOLUME = "max_alarm_volume"
        private const val CACHE_SESSION_ACKNOWLEDGED = "session_acknowledged"
        private const val CACHE_ENGLISH_VOICE = "english_voice"
        private const val CACHE_HINDI_VOICE = "hindi_voice"
        private const val CACHE_LAST_EVENT = "last_event"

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
