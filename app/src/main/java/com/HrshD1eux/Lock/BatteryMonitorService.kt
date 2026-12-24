package com.HrshD1eux.Lock

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BatteryMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var preferences: BatteryPreferences
    private lateinit var alertController: BatteryAlertController
    private lateinit var stateManager: BatteryStateManager
    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var maximizeAlarmVolume = false
    @Volatile
    private var englishVoiceName = ""
    @Volatile
    private var hindiVoiceName = ""
    @Volatile
    private var stateRestored = false
    private var receiverRegistered = false

    private var latestStartId: Int = 0
    @Volatile
    private var commandEpoch: Long = 0L
    private var connectGraceUntilElapsedMs: Long = 0L

    private var lastNotifiedState: BatteryMonitorState? = null
    private var lastNotifiedLevel: Int? = null
    private var lastNotifiedThreshold: Int? = null

    private val dynamicBatteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_POWER_DISCONNECTED -> {
                    handlePowerDisconnectedInternal()
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    connectGraceUntilElapsedMs = SystemClock.elapsedRealtime() + CONNECT_GRACE_MS
                    if (!stateRestored) {
                        val epoch = ++commandEpoch
                        syncStateFromPreferences(assumeChargingOnConnect = true, epoch = epoch)
                        return
                    }
                    val reading = BatteryStateManager.readCurrentBattery(this@BatteryMonitorService)
                    val transition = stateManager.onPowerConnected(reading?.levelPercent)
                    handleTransition(transition, forceNotificationUpdate = true)
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    if (!stateRestored) return
                    val reading = BatteryStateManager.parseBatteryIntent(intent) ?: return
                    val inConnectGrace = SystemClock.elapsedRealtime() < connectGraceUntilElapsedMs
                    // Protect against stale sticky ACTION_BATTERY_CHANGED reporting plugged=0 right after plug-in
                    val effectiveIsCharging = if (!reading.isCharging && inConnectGrace) {
                        true
                    } else {
                        reading.isCharging
                    }
                    val transition = stateManager.onBatteryUpdate(reading.levelPercent, effectiveIsCharging)
                    handleTransition(transition)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        isServiceRunning = true
        stopRequested = false

        preferences = BatteryPreferences(this)
        alertController = BatteryAlertController.getInstance(this)
        stateManager = BatteryStateManager()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannels(this, notificationManager)
        notificationManager.cancel(RESUME_NOTIFICATION_ID)
        BatteryChargingJobService.cancelChargingFallback(this)
        registerDynamicReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        stopRequested = false
        val epoch = ++commandEpoch
        val action = intent?.action

        // Must enter foreground immediately to comply with Android 8+/14+ startForeground rules
        enterForegroundSafely(buildStartupNotification(action))

        when (action) {
            ACTION_STOP_ALERT -> {
                alertController.stopAlert()
                if (stateRestored) {
                    val transition = stateManager.onManualStop()
                    handleTransition(transition, forceNotificationUpdate = true)
                } else {
                    serviceScope.launch {
                        val config = preferences.getConfig()
                        if (epoch != commandEpoch) return@launch
                        val reading = BatteryStateManager.readCurrentBattery(this@BatteryMonitorService)
                        val shouldAck = reading?.isCharging == true
                        preferences.setSessionAcknowledged(shouldAck)
                        val transition = stateManager.restore(
                            enabled = config.enabled,
                            threshold = config.thresholdPercent,
                            persistedAcknowledged = shouldAck,
                            currentReading = reading
                        )
                        maximizeAlarmVolume = config.maximizeAlarmVolume
                        englishVoiceName = config.englishVoiceName
                        hindiVoiceName = config.hindiVoiceName
                        stateRestored = true
                        handleTransition(transition, forceNotificationUpdate = true)
                    }
                }
            }
            ACTION_POWER_DISCONNECTED_EVENT -> {
                handlePowerDisconnectedInternal()
            }
            ACTION_POWER_CONNECTED_EVENT -> {
                connectGraceUntilElapsedMs = SystemClock.elapsedRealtime() + CONNECT_GRACE_MS
                if (stateRestored && stateManager.enabled && stateManager.state != BatteryMonitorState.IDLE) {
                    // Already in an active charging session (e.g. USB-PD renegotiation); preserve ACKNOWLEDGED
                    val reading = BatteryStateManager.readCurrentBattery(this@BatteryMonitorService)
                    val transition = stateManager.onPowerConnected(reading?.levelPercent)
                    handleTransition(transition, forceNotificationUpdate = true)
                } else {
                    syncStateFromPreferences(assumeChargingOnConnect = true, epoch = epoch)
                }
            }
            ACTION_CONFIG_UPDATED -> {
                serviceScope.launch {
                    val config = preferences.getConfig()
                    if (epoch != commandEpoch) return@launch

                    maximizeAlarmVolume = config.maximizeAlarmVolume
                    englishVoiceName = config.englishVoiceName
                    hindiVoiceName = config.hindiVoiceName
                    val reading = BatteryStateManager.readCurrentBattery(this@BatteryMonitorService)

                    val transition = if (!stateRestored) {
                        stateRestored = true
                        stateManager.restore(
                            enabled = config.enabled,
                            threshold = config.thresholdPercent,
                            persistedAcknowledged = config.sessionAcknowledged,
                            currentReading = reading
                        )
                    } else {
                        stateManager.onConfigUpdated(
                            newEnabled = config.enabled,
                            newThreshold = config.thresholdPercent,
                            currentReading = reading
                        )
                    }

                    if (stateManager.state == BatteryMonitorState.ALERTING) {
                        alertController.updateThresholdWhileAlerting(
                            config.thresholdPercent,
                            englishVoiceName,
                            hindiVoiceName
                        )
                    }
                    handleTransition(transition, forceNotificationUpdate = true)
                }
            }
            else -> {
                // ACTION_START_OR_SYNC or null (START_STICKY process recreation)
                syncStateFromPreferences(assumeChargingOnConnect = false, epoch = epoch)
            }
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        isServiceRunning = false
        stopRequested = false
        unregisterDynamicReceiver()
        alertController.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handlePowerDisconnectedInternal() {
        if (stopRequested && stateRestored && stateManager.state == BatteryMonitorState.IDLE) {
            return
        }
        commandEpoch++
        connectGraceUntilElapsedMs = 0L

        // Highest priority: silence all audio immediately
        alertController.stopAlert()
        notificationManager.cancel(RESUME_NOTIFICATION_ID)

        if (stateRestored) {
            val transition = stateManager.onPowerDisconnected()
            handleTransition(transition, forceNotificationUpdate = true)
        } else {
            persistScope.launch {
                preferences.setSessionAcknowledged(false)
            }
            stopServiceCleanly()
        }
    }

    private fun syncStateFromPreferences(assumeChargingOnConnect: Boolean, epoch: Long) {
        serviceScope.launch {
            val config = preferences.getConfig()
            if (epoch != commandEpoch) return@launch

            maximizeAlarmVolume = config.maximizeAlarmVolume
            englishVoiceName = config.englishVoiceName
            hindiVoiceName = config.hindiVoiceName

            if (!config.enabled) {
                alertController.stopAlert()
                stopServiceCleanly()
                return@launch
            }

            val rawReading = BatteryStateManager.readCurrentBattery(this@BatteryMonitorService)
            val effectiveReading = if (assumeChargingOnConnect) {
                BatteryReading(
                    levelPercent = rawReading?.levelPercent ?: 0,
                    isCharging = true
                )
            } else {
                rawReading
            }
            val persistedAck = if (assumeChargingOnConnect) false else config.sessionAcknowledged

            val transition = stateManager.restore(
                enabled = true,
                threshold = config.thresholdPercent,
                persistedAcknowledged = persistedAck,
                currentReading = effectiveReading
            )
            stateRestored = true
            handleTransition(transition, forceNotificationUpdate = true)
        }
    }

    private fun handleTransition(
        transition: StateTransition,
        forceNotificationUpdate: Boolean = false
    ) {
        if (transition.shouldStopAlert) {
            alertController.stopAlert()
        }
        if (transition.shouldStartAlert) {
            alertController.startAlert(
                thresholdPercent = stateManager.thresholdPercent,
                maximizeAlarmVolume = maximizeAlarmVolume,
                englishVoiceName = englishVoiceName,
                hindiVoiceName = hindiVoiceName
            )
        }
        if (transition.sessionAcknowledgedChanged) {
            val ack = transition.sessionAcknowledged
            persistScope.launch {
                preferences.setSessionAcknowledged(ack)
            }
        }
        if (!transition.shouldRunService) {
            // Auto-stop service when disabled or charger is unplugged (0% background battery drain)
            if (transition.newState == BatteryMonitorState.IDLE &&
                !BatteryChargingJobService.isBatteryOptimizationIgnored(this)
            ) {
                BatteryChargingJobService.scheduleChargingFallback(this, forceReschedule = false)
            } else if (transition.newState == BatteryMonitorState.DISABLED) {
                BatteryChargingJobService.cancelChargingFallback(this)
            }
            stopServiceCleanly()
            return
        }
        updateNotificationIfNeeded(force = forceNotificationUpdate)
    }

    private fun stopServiceCleanly() {
        stopRequested = true
        lastNotifiedState = null
        lastNotifiedLevel = null
        lastNotifiedThreshold = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(NOTIFICATION_ID)
        if (latestStartId > 0) {
            stopSelfResult(latestStartId)
        } else {
            stopSelf()
        }
    }

    private fun enterForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, 0)
        }
    }

    private fun updateNotificationIfNeeded(force: Boolean = false) {
        val currentState = stateManager.state
        val currentLevel = stateManager.lastBatteryLevel
        val currentThreshold = stateManager.thresholdPercent

        if (!force &&
            currentState == lastNotifiedState &&
            currentThreshold == lastNotifiedThreshold &&
            (currentState == BatteryMonitorState.ALERTING || currentLevel == lastNotifiedLevel)
        ) {
            return
        }

        lastNotifiedState = currentState
        lastNotifiedLevel = currentLevel
        lastNotifiedThreshold = currentThreshold

        val notification = buildCurrentNotification()
        if (currentState == BatteryMonitorState.ALERTING) {
            enterForegroundSafely(notification)
        } else if (hasNotificationPermission(this)) {
            try {
                notificationManager.notify(NOTIFICATION_ID, notification)
            } catch (e: SecurityException) {
                Log.w(TAG, "Notification update skipped: ${e.message}")
            }
        }
    }

    private fun buildStartupNotification(action: String?): Notification {
        if (stateRestored) {
            return buildCurrentNotification()
        }
        val openConfigIntent = Intent(this, BatteryThresholdActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_CONFIG,
            openConfigIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val reading = BatteryStateManager.readCurrentBattery(this)
        val level = reading?.levelPercent ?: 0
        val title = if (action == ACTION_POWER_CONNECTED_EVENT || reading?.isCharging == true) {
            getString(R.string.battery_notif_charging_startup_title)
        } else {
            getString(R.string.battery_notif_idle_title, BatteryPreferences.DEFAULT_THRESHOLD)
        }
        val text = if (action == ACTION_POWER_CONNECTED_EVENT || reading?.isCharging == true) {
            getString(R.string.battery_notif_charging_text, level)
        } else {
            getString(R.string.battery_notif_idle_text)
        }

        return NotificationCompat.Builder(this, CHANNEL_MONITOR_ID)
            .setSmallIcon(R.drawable.ic_battery_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun buildCurrentNotification(): Notification {
        val threshold = if (::stateManager.isInitialized) {
            stateManager.thresholdPercent
        } else {
            BatteryPreferences.DEFAULT_THRESHOLD
        }
        val level = if (::stateManager.isInitialized) stateManager.lastBatteryLevel ?: 0 else 0
        val currentState = if (::stateManager.isInitialized) stateManager.state else BatteryMonitorState.IDLE

        val openConfigIntent = Intent(this, BatteryThresholdActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_CONFIG,
            openConfigIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = if (currentState == BatteryMonitorState.ALERTING) {
            CHANNEL_ALERT_ID
        } else {
            CHANNEL_MONITOR_ID
        }

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_battery_alert)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(currentState != BatteryMonitorState.ALERTING)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        when (currentState) {
            BatteryMonitorState.ALERTING -> {
                val stopIntent = Intent(this, BatteryMonitorService::class.java).apply {
                    action = ACTION_STOP_ALERT
                }
                val stopFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                val stopPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    PendingIntent.getForegroundService(this, REQ_STOP_ALERT, stopIntent, stopFlags)
                } else {
                    PendingIntent.getService(this, REQ_STOP_ALERT, stopIntent, stopFlags)
                }
                builder.setContentTitle(getString(R.string.battery_notif_alert_title, threshold))
                    .setContentText(getString(R.string.battery_notif_alert_text))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .addAction(0, getString(R.string.battery_action_stop_alert), stopPendingIntent)
            }
            BatteryMonitorState.ACKNOWLEDGED -> {
                builder.setContentTitle(getString(R.string.battery_notif_ack_title, level))
                    .setContentText(getString(R.string.battery_notif_ack_text))
                    .setPriority(NotificationCompat.PRIORITY_LOW)
            }
            BatteryMonitorState.CHARGING -> {
                builder.setContentTitle(getString(R.string.battery_notif_charging_title, threshold))
                    .setContentText(getString(R.string.battery_notif_charging_text, level))
                    .setPriority(NotificationCompat.PRIORITY_LOW)
            }
            BatteryMonitorState.IDLE,
            BatteryMonitorState.DISABLED -> {
                builder.setContentTitle(getString(R.string.battery_notif_idle_title, threshold))
                    .setContentText(getString(R.string.battery_notif_idle_text))
                    .setPriority(NotificationCompat.PRIORITY_LOW)
            }
        }

        return builder.build()
    }

    private fun registerDynamicReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            this,
            dynamicBatteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun unregisterDynamicReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        try {
            unregisterReceiver(dynamicBatteryReceiver)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "BatteryMonitorService"
        private const val CONNECT_GRACE_MS = 15000L

        const val NOTIFICATION_ID = 1001
        const val RESUME_NOTIFICATION_ID = 1002
        const val CHANNEL_MONITOR_ID = "battery_monitor_channel"
        const val CHANNEL_ALERT_ID = "battery_alert_channel"

        const val ACTION_START_OR_SYNC = "com.HrshD1eux.Lock.action.BATTERY_START_OR_SYNC"
        const val ACTION_POWER_CONNECTED_EVENT = "com.HrshD1eux.Lock.action.BATTERY_POWER_CONNECTED"
        const val ACTION_CONFIG_UPDATED = "com.HrshD1eux.Lock.action.BATTERY_CONFIG_UPDATED"
        const val ACTION_STOP_ALERT = "com.HrshD1eux.Lock.action.BATTERY_STOP_ALERT"
        const val ACTION_POWER_DISCONNECTED_EVENT = "com.HrshD1eux.Lock.action.BATTERY_POWER_DISCONNECTED"

        private const val REQ_OPEN_CONFIG = 2001
        private const val REQ_STOP_ALERT = 2002

        private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var activeInstance: BatteryMonitorService? = null

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        private var stopRequested: Boolean = false

        fun isActivelyMonitoring(): Boolean = isServiceRunning && !stopRequested

        fun startOrSync(context: Context) {
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_START_OR_SYNC
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startOnPowerConnected(context: Context) {
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_POWER_CONNECTED_EVENT
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun notifyConfigUpdated(context: Context) {
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_CONFIG_UPDATED
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun notifyPowerDisconnected(context: Context) {
            val instance = activeInstance
            if (instance != null) {
                instance.serviceScope.launch {
                    instance.handlePowerDisconnectedInternal()
                }
                return
            }
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_POWER_DISCONNECTED_EVENT
            }
            try {
                context.stopService(intent)
            } catch (_: Exception) {
            }
        }

        fun createNotificationChannels(context: Context, manager: NotificationManager) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val monitorChannel = NotificationChannel(
                    CHANNEL_MONITOR_ID,
                    context.getString(R.string.battery_channel_monitor_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.battery_channel_monitor_desc)
                    setShowBadge(false)
                }

                val alertChannel = NotificationChannel(
                    CHANNEL_ALERT_ID,
                    context.getString(R.string.battery_channel_alert_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.battery_channel_alert_desc)
                    // Audio is managed explicitly via BatteryAlertController (USAGE_ALARM + TTS)
                    setSound(null, null)
                }

                manager.createNotificationChannel(monitorChannel)
                manager.createNotificationChannel(alertChannel)
            }
        }

        fun hasNotificationPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }
    }
}
