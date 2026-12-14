package com.HrshD1eux.Lock

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

enum class BatteryMonitorState {
    DISABLED,
    IDLE,
    CHARGING,
    ALERTING,
    ACKNOWLEDGED
}

data class BatteryReading(
    val levelPercent: Int,
    val isCharging: Boolean
)

data class StateTransition(
    val newState: BatteryMonitorState,
    val shouldStartAlert: Boolean,
    val shouldStopAlert: Boolean,
    val sessionAcknowledged: Boolean,
    val sessionAcknowledgedChanged: Boolean
) {
    val shouldRunService: Boolean
        get() = newState == BatteryMonitorState.CHARGING ||
            newState == BatteryMonitorState.ALERTING ||
            newState == BatteryMonitorState.ACKNOWLEDGED
}

/**
 * Thread-safe state machine managing battery threshold evaluation and charging session lifecycles.
 * Ensures duplicate alerts never fire for the same charging session and disconnection always
 * takes priority.
 */
class BatteryStateManager(
    initialEnabled: Boolean = false,
    initialThreshold: Int = BatteryPreferences.DEFAULT_THRESHOLD
) {
    private val lock = Any()

    var state: BatteryMonitorState = if (initialEnabled) BatteryMonitorState.IDLE else BatteryMonitorState.DISABLED
        private set

    var enabled: Boolean = initialEnabled
        private set

    var thresholdPercent: Int = BatteryPreferences.clampThreshold(initialThreshold)
        private set

    var sessionAcknowledged: Boolean = false
        private set

    var isChargerConnected: Boolean = false
        private set

    var lastBatteryLevel: Int? = null
        private set

    fun restore(
        enabled: Boolean,
        threshold: Int,
        persistedAcknowledged: Boolean,
        currentReading: BatteryReading?
    ): StateTransition = synchronized(lock) {
        this.enabled = enabled
        this.thresholdPercent = BatteryPreferences.clampThreshold(threshold)
        val prevAcknowledged = this.sessionAcknowledged
        val wasAlerting = state == BatteryMonitorState.ALERTING

        if (!enabled) {
            this.sessionAcknowledged = false
            this.isChargerConnected = currentReading?.isCharging ?: false
            this.lastBatteryLevel = currentReading?.levelPercent
            state = BatteryMonitorState.DISABLED
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged != false
            )
        }

        if (currentReading == null || !currentReading.isCharging) {
            this.isChargerConnected = false
            this.lastBatteryLevel = currentReading?.levelPercent
            this.sessionAcknowledged = false
            state = BatteryMonitorState.IDLE
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = persistedAcknowledged || prevAcknowledged
            )
        }

        this.isChargerConnected = true
        this.lastBatteryLevel = currentReading.levelPercent
        this.sessionAcknowledged = persistedAcknowledged

        return if (persistedAcknowledged) {
            state = BatteryMonitorState.ACKNOWLEDGED
            StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = true,
                sessionAcknowledgedChanged = false
            )
        } else if (currentReading.levelPercent >= thresholdPercent) {
            state = BatteryMonitorState.ALERTING
            StateTransition(
                newState = state,
                shouldStartAlert = !wasAlerting,
                shouldStopAlert = false,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = false
            )
        } else {
            state = BatteryMonitorState.CHARGING
            StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = false
            )
        }
    }

    fun onBatteryUpdate(levelPercent: Int, isCharging: Boolean): StateTransition = synchronized(lock) {
        val clampedLevel = levelPercent.coerceIn(0, 100)
        lastBatteryLevel = clampedLevel
        isChargerConnected = isCharging

        val wasAlerting = state == BatteryMonitorState.ALERTING
        val prevAcknowledged = sessionAcknowledged

        if (!enabled) {
            sessionAcknowledged = false
            state = BatteryMonitorState.DISABLED
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged
            )
        }

        if (!isCharging) {
            sessionAcknowledged = false
            state = BatteryMonitorState.IDLE
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged
            )
        }

        // Charging is active
        if (state == BatteryMonitorState.IDLE) {
            // New charging session begins
            sessionAcknowledged = false
        }

        if (sessionAcknowledged || state == BatteryMonitorState.ACKNOWLEDGED) {
            sessionAcknowledged = true
            state = BatteryMonitorState.ACKNOWLEDGED
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = false,
                sessionAcknowledged = true,
                sessionAcknowledgedChanged = !prevAcknowledged
            )
        }

        if (state == BatteryMonitorState.ALERTING) {
            // Already alerting for this session; do not trigger duplicate alert (e.g. 96%, 100%)
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = false,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = false
            )
        }

        return if (clampedLevel >= thresholdPercent) {
            state = BatteryMonitorState.ALERTING
            StateTransition(
                newState = state,
                shouldStartAlert = true,
                shouldStopAlert = false,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = false
            )
        } else {
            state = BatteryMonitorState.CHARGING
            StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = false,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = false
            )
        }
    }

    fun onPowerConnected(currentLevel: Int?): StateTransition = synchronized(lock) {
        val wasAlerting = state == BatteryMonitorState.ALERTING
        isChargerConnected = true
        if (currentLevel != null) {
            lastBatteryLevel = currentLevel.coerceIn(0, 100)
        }

        if (!enabled) {
            state = BatteryMonitorState.DISABLED
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = false
            )
        }

        if (state == BatteryMonitorState.IDLE) {
            sessionAcknowledged = false
            val level = lastBatteryLevel
            return if (level != null && level >= thresholdPercent) {
                state = BatteryMonitorState.ALERTING
                StateTransition(
                    newState = state,
                    shouldStartAlert = true,
                    shouldStopAlert = false,
                    sessionAcknowledged = false,
                    sessionAcknowledgedChanged = false
                )
            } else {
                state = BatteryMonitorState.CHARGING
                StateTransition(
                    newState = state,
                    shouldStartAlert = false,
                    shouldStopAlert = false,
                    sessionAcknowledged = false,
                    sessionAcknowledgedChanged = false
                )
            }
        }

        // Already CHARGING / ALERTING / ACKNOWLEDGED in current session
        return StateTransition(
            newState = state,
            shouldStartAlert = false,
            shouldStopAlert = false,
            sessionAcknowledged = sessionAcknowledged,
            sessionAcknowledgedChanged = false
        )
    }

    fun onPowerDisconnected(): StateTransition = synchronized(lock) {
        val wasAlerting = state == BatteryMonitorState.ALERTING
        val prevAcknowledged = sessionAcknowledged
        isChargerConnected = false
        sessionAcknowledged = false
        state = if (enabled) BatteryMonitorState.IDLE else BatteryMonitorState.DISABLED

        return StateTransition(
            newState = state,
            shouldStartAlert = false,
            shouldStopAlert = wasAlerting,
            sessionAcknowledged = false,
            sessionAcknowledgedChanged = prevAcknowledged
        )
    }

    fun onManualStop(): StateTransition = synchronized(lock) {
        val wasAlerting = state == BatteryMonitorState.ALERTING
        val prevAcknowledged = sessionAcknowledged

        if (!enabled) {
            sessionAcknowledged = false
            state = BatteryMonitorState.DISABLED
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged
            )
        }

        return if (isChargerConnected) {
            sessionAcknowledged = true
            state = BatteryMonitorState.ACKNOWLEDGED
            StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = true,
                sessionAcknowledgedChanged = !prevAcknowledged
            )
        } else {
            sessionAcknowledged = false
            state = BatteryMonitorState.IDLE
            StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged
            )
        }
    }

    fun onConfigUpdated(
        newEnabled: Boolean,
        newThreshold: Int,
        currentReading: BatteryReading? = null
    ): StateTransition = synchronized(lock) {
        val wasAlerting = state == BatteryMonitorState.ALERTING
        val prevAcknowledged = sessionAcknowledged

        enabled = newEnabled
        thresholdPercent = BatteryPreferences.clampThreshold(newThreshold)

        if (currentReading != null) {
            lastBatteryLevel = currentReading.levelPercent.coerceIn(0, 100)
            isChargerConnected = currentReading.isCharging
        }

        if (!enabled) {
            sessionAcknowledged = false
            state = BatteryMonitorState.DISABLED
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged
            )
        }

        if (!isChargerConnected) {
            sessionAcknowledged = false
            state = BatteryMonitorState.IDLE
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged
            )
        }

        val level = lastBatteryLevel
        if (level == null) {
            state = if (sessionAcknowledged) BatteryMonitorState.ACKNOWLEDGED else BatteryMonitorState.CHARGING
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = false,
                sessionAcknowledged = sessionAcknowledged,
                sessionAcknowledgedChanged = false
            )
        }

        // If user raised threshold above current battery level, clear acknowledgment and wait for new threshold
        if (level < thresholdPercent) {
            sessionAcknowledged = false
            state = BatteryMonitorState.CHARGING
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = wasAlerting,
                sessionAcknowledged = false,
                sessionAcknowledgedChanged = prevAcknowledged
            )
        }

        // level >= thresholdPercent while charging
        if (sessionAcknowledged) {
            state = BatteryMonitorState.ACKNOWLEDGED
            return StateTransition(
                newState = state,
                shouldStartAlert = false,
                shouldStopAlert = false,
                sessionAcknowledged = true,
                sessionAcknowledgedChanged = false
            )
        }

        state = BatteryMonitorState.ALERTING
        return StateTransition(
            newState = state,
            shouldStartAlert = !wasAlerting,
            shouldStopAlert = false,
            sessionAcknowledged = false,
            sessionAcknowledgedChanged = false
        )
    }

    companion object {
        fun parseBatteryIntent(intent: Intent?): BatteryReading? {
            if (intent == null) return null
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level < 0 || scale <= 0) return null

            val percent = ((level * 100f) / scale).toInt().coerceIn(0, 100)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = plugged != 0 ||
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            return BatteryReading(levelPercent = percent, isCharging = isCharging)
        }

        fun readCurrentBattery(context: Context): BatteryReading? {
            val intent = context.applicationContext.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            val parsed = parseBatteryIntent(intent)
            if (parsed != null) return parsed

            val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                ?: return null
            val capacity = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (capacity !in 0..100) return null
            val isCharging = batteryManager.isCharging
            return BatteryReading(levelPercent = capacity, isCharging = isCharging)
        }
    }
}
