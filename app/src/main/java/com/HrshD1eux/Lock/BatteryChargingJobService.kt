package com.HrshD1eux.Lock

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Zero-FGS fallback charging monitor scheduled only when battery optimization restricts
 * background foreground-service starts. Automatically wakes while charging and stops cleanly
 * on unplug with zero idle drain.
 */
class BatteryChargingJobService : JobService() {

    private var jobScope: CoroutineScope? = null
    private var currentParams: JobParameters? = null
    private var stateManager: BatteryStateManager? = null
    private var receiverRegistered = false
    private var maximizeAlarmVolume = false
    private var englishVoiceName = ""
    private var hindiVoiceName = ""

    private val dynamicReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val action = intent?.action ?: return
            val manager = stateManager ?: return
            when (action) {
                Intent.ACTION_POWER_DISCONNECTED -> {
                    BatteryAlertController.stopActiveAlertIfAny()
                    cancelAlertNotification()
                    val transition = manager.onPowerDisconnected()
                    if (transition.sessionAcknowledgedChanged) {
                        persistScope.launch {
                            BatteryPreferences(applicationContext).setSessionAcknowledged(false)
                        }
                    }
                    finishJobCleanly(needsReschedule = false, rearmIfRestricted = manager.enabled)
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val reading = BatteryStateManager.parseBatteryIntent(intent) ?: return
                    val transition = manager.onBatteryUpdate(reading.levelPercent, reading.isCharging)
                    handleTransition(transition)
                }
            }
        }
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        if (params == null || BatteryMonitorService.isActivelyMonitoring()) {
            return false
        }

        activeInstance = this
        currentParams = params
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        jobScope = scope

        scope.launch {
            val prefs = BatteryPreferences(applicationContext)
            val config = prefs.getConfig()
            if (!config.enabled || BatteryMonitorService.isActivelyMonitoring()) {
                finishJobCleanly(needsReschedule = false)
                return@launch
            }

            // If user granted Unrestricted since scheduling, hand off to BatteryMonitorService immediately
            if (isBatteryOptimizationIgnored(applicationContext)) {
                try {
                    BatteryMonitorService.startOnPowerConnected(applicationContext)
                    finishJobCleanly(needsReschedule = false)
                    return@launch
                } catch (_: Exception) {
                }
            }

            val reading = BatteryStateManager.readCurrentBattery(applicationContext)
            if (reading?.isCharging != true) {
                finishJobCleanly(needsReschedule = false)
                return@launch
            }

            maximizeAlarmVolume = config.maximizeAlarmVolume
            englishVoiceName = config.englishVoiceName
            hindiVoiceName = config.hindiVoiceName

            val manager = BatteryStateManager()
            stateManager = manager
            registerDynamicReceiver()

            BatteryPreferences(applicationContext).recordLastEvent("Fallback charging job started")

            val transition = manager.restore(
                enabled = true,
                threshold = config.thresholdPercent,
                persistedAcknowledged = config.sessionAcknowledged,
                currentReading = reading
            )
            handleTransition(transition)
            if (manager.state == BatteryMonitorState.CHARGING) {
                postFallbackMonitoringNotification(manager.thresholdPercent, reading.levelPercent)
            }
        }

        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        unregisterDynamicReceiver()
        jobScope?.cancel()
        jobScope = null
        if (activeInstance === this) {
            activeInstance = null
        }

        val reading = BatteryStateManager.readCurrentBattery(applicationContext)
        val stillCharging = reading?.isCharging == true
        if (!stillCharging) {
            BatteryAlertController.stopActiveAlertIfAny()
            cancelAlertNotification()
            val wasEnabled = stateManager?.enabled ?: false
            persistScope.launch {
                BatteryPreferences(applicationContext).setSessionAcknowledged(false)
            }
            if (wasEnabled && !isBatteryOptimizationIgnored(applicationContext)) {
                scheduleChargingFallback(applicationContext)
            }
            return false
        }

        // Still charging (e.g., OS execution window limit): keep waiting/reschedule while charging
        return true
    }

    override fun onDestroy() {
        unregisterDynamicReceiver()
        jobScope?.cancel()
        jobScope = null
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    private fun handleTransition(transition: StateTransition) {
        val manager = stateManager ?: return
        val alertController = BatteryAlertController.getInstance(applicationContext)

        if (transition.shouldStopAlert) {
            alertController.stopAlert()
            cancelAlertNotification()
        }
        if (transition.shouldStartAlert) {
            alertController.startAlert(
                thresholdPercent = manager.thresholdPercent,
                maximizeAlarmVolume = maximizeAlarmVolume,
                englishVoiceName = englishVoiceName,
                hindiVoiceName = hindiVoiceName
            )
            postFallbackAlertNotification(manager.thresholdPercent)
        }
        if (transition.sessionAcknowledgedChanged) {
            val ack = transition.sessionAcknowledged
            persistScope.launch {
                BatteryPreferences(applicationContext).setSessionAcknowledged(ack)
            }
        }
        if (!transition.shouldRunService) {
            finishJobCleanly(needsReschedule = false)
        }
    }

    private fun postFallbackMonitoringNotification(threshold: Int, level: Int) {
        if (!BatteryMonitorService.hasNotificationPermission(applicationContext)) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        BatteryMonitorService.createNotificationChannels(applicationContext, manager)

        val openConfigIntent = Intent(this, BatteryThresholdActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_JOB_CONFIG,
            openConfigIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, BatteryMonitorService.CHANNEL_MONITOR_ID)
            .setSmallIcon(R.drawable.ic_battery_alert)
            .setContentTitle(getString(R.string.battery_notif_charging_title, threshold))
            .setContentText(getString(R.string.battery_notif_charging_text, level))
            .setContentIntent(contentPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        try {
            manager.notify(BatteryMonitorService.NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun postFallbackAlertNotification(threshold: Int) {
        if (!BatteryMonitorService.hasNotificationPermission(applicationContext)) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        BatteryMonitorService.createNotificationChannels(applicationContext, manager)

        val stopIntent = Intent(this, BatteryMonitorService::class.java).apply {
            action = BatteryMonitorService.ACTION_STOP_ALERT
        }
        val stopFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val stopPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(this, REQ_STOP_JOB_ALERT, stopIntent, stopFlags)
        } else {
            PendingIntent.getService(this, REQ_STOP_JOB_ALERT, stopIntent, stopFlags)
        }

        val notification = NotificationCompat.Builder(this, BatteryMonitorService.CHANNEL_ALERT_ID)
            .setSmallIcon(R.drawable.ic_battery_alert)
            .setContentTitle(getString(R.string.battery_notif_alert_title, threshold))
            .setContentText(getString(R.string.battery_notif_alert_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .addAction(0, getString(R.string.battery_action_stop_alert), stopPendingIntent)
            .build()

        try {
            manager.notify(BatteryMonitorService.NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun cancelAlertNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(BatteryMonitorService.NOTIFICATION_ID)
        manager.cancel(BatteryMonitorService.RESUME_NOTIFICATION_ID)
    }

    private fun finishJobCleanly(needsReschedule: Boolean, rearmIfRestricted: Boolean = false) {
        unregisterDynamicReceiver()
        val params = currentParams
        currentParams = null
        if (activeInstance === this) {
            activeInstance = null
        }
        if (params != null) {
            jobFinished(params, needsReschedule)
        }
        if (rearmIfRestricted && !isBatteryOptimizationIgnored(applicationContext)) {
            scheduleChargingFallback(applicationContext)
        }
    }

    private fun registerDynamicReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            this,
            dynamicReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun unregisterDynamicReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        try {
            unregisterReceiver(dynamicReceiver)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "BatteryChargingJob"
        private const val JOB_ID = 3001
        private const val REQ_STOP_JOB_ALERT = 2004
        private const val REQ_OPEN_JOB_CONFIG = 2005

        private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var activeInstance: BatteryChargingJobService? = null

        fun isBatteryOptimizationIgnored(context: Context): Boolean {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                ?: return true
            return powerManager.isIgnoringBatteryOptimizations(context.packageName)
        }

        fun scheduleChargingFallback(context: Context, forceReschedule: Boolean = false) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null) {
                if (!forceReschedule) return
                scheduler.cancel(JOB_ID)
            }

            val jobInfo = JobInfo.Builder(
                JOB_ID,
                ComponentName(context, BatteryChargingJobService::class.java)
            )
                .setRequiresCharging(true)
                .setBackoffCriteria(5000L, JobInfo.BACKOFF_POLICY_LINEAR)
                .setPersisted(true)
                .build()

            try {
                scheduler.schedule(jobInfo)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to schedule fallback charging job: ${e.message}")
            }
        }

        fun cancelChargingFallback(context: Context) {
            activeInstance?.finishJobCleanly(needsReschedule = false)
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            scheduler.cancel(JOB_ID)
        }

        fun stopActiveJobOnUnplug(context: Context) {
            val instance = activeInstance
            if (instance != null) {
                val enabled = instance.stateManager?.enabled ?: false
                BatteryAlertController.stopActiveAlertIfAny()
                instance.cancelAlertNotification()
                instance.finishJobCleanly(needsReschedule = false, rearmIfRestricted = enabled)
            } else if (!isBatteryOptimizationIgnored(context)) {
                // Keep fallback job armed if monitoring was enabled and OS restricted FGS
                persistScope.launch {
                    if (BatteryPreferences(context.applicationContext).getConfig().enabled) {
                        scheduleChargingFallback(context.applicationContext)
                    }
                }
            }
        }
    }
}
