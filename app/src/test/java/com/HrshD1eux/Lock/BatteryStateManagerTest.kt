package com.HrshD1eux.Lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryStateManagerTest {

    @Test
    fun `default threshold is 95 and clamping enforces 1 to 100`() {
        assertEquals(95, BatteryPreferences.DEFAULT_THRESHOLD)
        assertEquals(1, BatteryPreferences.clampThreshold(0))
        assertEquals(1, BatteryPreferences.clampThreshold(-50))
        assertEquals(100, BatteryPreferences.clampThreshold(101))
        assertEquals(93, BatteryPreferences.clampThreshold(93))
    }

    @Test
    fun `disabled state ignores charging and battery updates`() {
        val manager = BatteryStateManager(initialEnabled = false, initialThreshold = 95)
        assertEquals(BatteryMonitorState.DISABLED, manager.state)

        val connect = manager.onPowerConnected(99)
        assertEquals(BatteryMonitorState.DISABLED, connect.newState)
        assertFalse(connect.shouldStartAlert)

        val update = manager.onBatteryUpdate(100, isCharging = true)
        assertEquals(BatteryMonitorState.DISABLED, update.newState)
        assertFalse(update.shouldStartAlert)
    }

    @Test
    fun `charging below threshold enters CHARGING and crosses threshold exactly once`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 95)

        val below = manager.onBatteryUpdate(90, isCharging = true)
        assertEquals(BatteryMonitorState.CHARGING, below.newState)
        assertFalse(below.shouldStartAlert)

        val crossed = manager.onBatteryUpdate(95, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, crossed.newState)
        assertTrue(crossed.shouldStartAlert)

        // Subsequent updates including 100% must NOT trigger duplicate alerts
        val at96 = manager.onBatteryUpdate(96, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, at96.newState)
        assertFalse(at96.shouldStartAlert)

        val at100 = manager.onBatteryUpdate(100, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, at100.newState)
        assertFalse(at100.shouldStartAlert)
    }

    @Test
    fun `charging begins above threshold triggers immediately`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 90)
        val start = manager.onPowerConnected(currentLevel = 95)

        assertEquals(BatteryMonitorState.ALERTING, start.newState)
        assertTrue(start.shouldStartAlert)
    }

    @Test
    fun `battery jumping across threshold triggers alert`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 93)
        manager.onBatteryUpdate(91, isCharging = true)

        val jump = manager.onBatteryUpdate(96, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, jump.newState)
        assertTrue(jump.shouldStartAlert)
    }

    @Test
    fun `threshold 1 percent and 100 percent edge cases work properly`() {
        val managerMin = BatteryStateManager(initialEnabled = true, initialThreshold = 1)
        val tMin = managerMin.onBatteryUpdate(1, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, tMin.newState)
        assertTrue(tMin.shouldStartAlert)

        val managerMax = BatteryStateManager(initialEnabled = true, initialThreshold = 100)
        val t99 = managerMax.onBatteryUpdate(99, isCharging = true)
        assertEquals(BatteryMonitorState.CHARGING, t99.newState)
        assertFalse(t99.shouldStartAlert)

        val t100 = managerMax.onBatteryUpdate(100, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, t100.newState)
        assertTrue(t100.shouldStartAlert)
    }

    @Test
    fun `charger disconnection stops alert immediately and reconnection allows new session`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 95)
        manager.onBatteryUpdate(95, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, manager.state)

        val disconnect = manager.onPowerDisconnected()
        assertEquals(BatteryMonitorState.IDLE, disconnect.newState)
        assertTrue(disconnect.shouldStopAlert)
        assertFalse(disconnect.sessionAcknowledged)
        assertFalse(disconnect.shouldRunService)

        val reconnect = manager.onPowerConnected(currentLevel = 95)
        assertEquals(BatteryMonitorState.ALERTING, reconnect.newState)
        assertTrue(reconnect.shouldStartAlert)
        assertTrue(reconnect.shouldRunService)
    }

    @Test
    fun `manual stop moves to ACKNOWLEDGED and suppresses alert until unplug`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 95)
        manager.onBatteryUpdate(95, isCharging = true)

        val stop = manager.onManualStop()
        assertEquals(BatteryMonitorState.ACKNOWLEDGED, stop.newState)
        assertTrue(stop.shouldStopAlert)
        assertTrue(stop.sessionAcknowledged)

        // Further charging updates in same session stay ACKNOWLEDGED
        val at100 = manager.onBatteryUpdate(100, isCharging = true)
        assertEquals(BatteryMonitorState.ACKNOWLEDGED, at100.newState)
        assertFalse(at100.shouldStartAlert)

        // Unplug resets session
        val unplug = manager.onPowerDisconnected()
        assertEquals(BatteryMonitorState.IDLE, unplug.newState)
        assertFalse(unplug.sessionAcknowledged)

        // Next session triggers again
        val replug = manager.onBatteryUpdate(95, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, replug.newState)
        assertTrue(replug.shouldStartAlert)
    }

    @Test
    fun `lowering threshold below current charging level triggers alert immediately`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 95)
        manager.onBatteryUpdate(93, isCharging = true)
        assertEquals(BatteryMonitorState.CHARGING, manager.state)

        val updated = manager.onConfigUpdated(
            newEnabled = true,
            newThreshold = 90,
            currentReading = BatteryReading(levelPercent = 93, isCharging = true)
        )
        assertEquals(BatteryMonitorState.ALERTING, updated.newState)
        assertTrue(updated.shouldStartAlert)
    }

    @Test
    fun `raising threshold above current charging level stops alert and waits until new threshold`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 95)
        val initial = manager.onBatteryUpdate(96, isCharging = true)
        assertTrue(initial.shouldStartAlert)

        val raised = manager.onConfigUpdated(
            newEnabled = true,
            newThreshold = 98,
            currentReading = BatteryReading(levelPercent = 96, isCharging = true)
        )
        assertEquals(BatteryMonitorState.CHARGING, raised.newState)
        assertTrue(raised.shouldStopAlert)
        assertFalse(raised.shouldStartAlert)

        val at97 = manager.onBatteryUpdate(97, isCharging = true)
        assertEquals(BatteryMonitorState.CHARGING, at97.newState)
        assertFalse(at97.shouldStartAlert)

        val at98 = manager.onBatteryUpdate(98, isCharging = true)
        assertEquals(BatteryMonitorState.ALERTING, at98.newState)
        assertTrue(at98.shouldStartAlert)
    }

    @Test
    fun `process recreation restores acknowledged state without duplicate alerts`() {
        val manager = BatteryStateManager()
        val restored = manager.restore(
            enabled = true,
            threshold = 95,
            persistedAcknowledged = true,
            currentReading = BatteryReading(levelPercent = 98, isCharging = true)
        )
        assertEquals(BatteryMonitorState.ACKNOWLEDGED, restored.newState)
        assertFalse(restored.shouldStartAlert)
    }

    @Test
    fun `process recreation while unplugged clears stale acknowledgment`() {
        val manager = BatteryStateManager()
        val restored = manager.restore(
            enabled = true,
            threshold = 95,
            persistedAcknowledged = true,
            currentReading = BatteryReading(levelPercent = 80, isCharging = false)
        )
        assertEquals(BatteryMonitorState.IDLE, restored.newState)
        assertFalse(restored.sessionAcknowledged)
        assertTrue(restored.sessionAcknowledgedChanged)
    }

    @Test
    fun `speech announcement dynamically formats polite messages in English and Hindi`() {
        assertEquals(
            "Your battery has reached 95%. Please unplug your charger.",
            BatterySpeechEngine.formatAnnouncement(95)
        )
        assertEquals(
            "Your battery has reached 93%. Please unplug your charger.",
            BatterySpeechEngine.formatAnnouncement(93)
        )
        assertEquals(
            "Your battery has reached 1%. Please unplug your charger.",
            BatterySpeechEngine.formatAnnouncement(1)
        )
        assertEquals(
            "Your battery has reached 100%. Please unplug your charger.",
            BatterySpeechEngine.formatAnnouncement(100)
        )

        assertEquals(
            "आपके फोन की बैटरी 90 प्रतिशत हो गई है। कृपया इसे चार्जिंग से हटा दीजिए।",
            BatterySpeechEngine.formatHindiAnnouncement(90)
        )
        assertEquals(
            "आपके फोन की बैटरी 95 प्रतिशत हो गई है। कृपया इसे चार्जिंग से हटा दीजिए।",
            BatterySpeechEngine.formatHindiAnnouncement(95)
        )
    }

    @Test
    fun `service runs only while enabled and charger is connected`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 90)

        val restoredUnplugged = manager.restore(
            enabled = true,
            threshold = 90,
            persistedAcknowledged = false,
            currentReading = BatteryReading(levelPercent = 50, isCharging = false)
        )
        assertEquals(BatteryMonitorState.IDLE, restoredUnplugged.newState)
        assertFalse(restoredUnplugged.shouldRunService)

        val pluggedIn = manager.onPowerConnected(currentLevel = 50)
        assertEquals(BatteryMonitorState.CHARGING, pluggedIn.newState)
        assertTrue(pluggedIn.shouldRunService)

        val manualStoppedWhilePlugged = manager.onManualStop()
        assertEquals(BatteryMonitorState.ACKNOWLEDGED, manualStoppedWhilePlugged.newState)
        assertTrue(manualStoppedWhilePlugged.shouldRunService)

        val unpluggedAfterAck = manager.onPowerDisconnected()
        assertEquals(BatteryMonitorState.IDLE, unpluggedAfterAck.newState)
        assertFalse(unpluggedAfterAck.shouldRunService)
    }

    @Test
    fun `duplicate power connected during same session preserves acknowledged state`() {
        val manager = BatteryStateManager(initialEnabled = true, initialThreshold = 90)
        manager.onBatteryUpdate(92, isCharging = true)
        val stopped = manager.onManualStop()
        assertEquals(BatteryMonitorState.ACKNOWLEDGED, stopped.newState)

        // Simulate USB-PD renegotiation sending another ACTION_POWER_CONNECTED without unplugging
        val duplicateConnect = manager.onPowerConnected(currentLevel = 93)
        assertEquals(BatteryMonitorState.ACKNOWLEDGED, duplicateConnect.newState)
        assertFalse(duplicateConnect.shouldStartAlert)
        assertTrue(duplicateConnect.sessionAcknowledged)
    }
}
