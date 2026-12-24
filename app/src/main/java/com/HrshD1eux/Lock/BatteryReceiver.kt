package com.HrshD1eux.Lock

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Manifest receiver for charger connection/disconnection, device reboot, and app update events.
 * Uses a synchronous fast-cache check so BatteryMonitorService starts synchronously inside
 * onReceive(ACTION_POWER_CONNECTED) without async broadcast window delays, and stops everything
 * immediately on ACTION_POWER_DISCONNECTED for 0% idle background drain.
 * Never declares ACTION_BATTERY_CHANGED in the manifest.
 */
class BatteryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext
        val prefs = BatteryPreferences(appContext)

        when (action) {
            Intent.ACTION_POWER_DISCONNECTED -> {
                // Highest priority: immediately silence active audio and cancel notifications
                BatteryAlertController.stopActiveAlertIfAny()
                BatteryChargingJobService.stopActiveJobOnUnplug(appContext)

                val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.cancel(BatteryMonitorService.RESUME_NOTIFICATION_ID)
                manager.cancel(BatteryMonitorService.NOTIFICATION_ID)

                val wasAck = prefs.getFastConfigOrNull()?.sessionAcknowledged ?: true
                prefs.setFastSessionAcknowledged(false)
                prefs.recordLastEvent("Unplugged: Stopped (0% drain)")

                if (BatteryMonitorService.isServiceRunning) {
                    BatteryMonitorService.notifyPowerDisconnected(appContext)
                } else {
                    try {
                        appContext.stopService(Intent(appContext, BatteryMonitorService::class.java))
                    } catch (_: Exception) {
                    }
                    if (wasAck) {
                        val pendingResult = goAsync()
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                prefs.setSessionAcknowledged(false)
                            } finally {
                                pendingResult.finish()
                            }
                        }
                    }
                }
            }
            Intent.ACTION_POWER_CONNECTED -> {
                val fastConfig = prefs.getFastConfigOrNull()
                if (fastConfig != null) {
                    if (!fastConfig.enabled) {
                        return
                    }
                    val needsAckReset = fastConfig.sessionAcknowledged &&
                        !BatteryMonitorService.isActivelyMonitoring()
                    if (needsAckReset) {
                        prefs.setFastSessionAcknowledged(false)
                    }
                    // Synchronous start inside onReceive() for maximum Android 12-16 reliability
                    tryStartForegroundServiceOrFallback(
                        context = appContext,
                        config = fastConfig,
                        fromPowerConnected = true
                    )
                    if (needsAckReset) {
                        val pendingResult = goAsync()
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                prefs.setSessionAcknowledged(false)
                            } finally {
                                pendingResult.finish()
                            }
                        }
                    }
                    return
                }

                // Fallback path once if upgrading from a version without fast cache
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val config = prefs.getConfig()
                        if (!config.enabled) {
                            return@launch
                        }

                        if (!BatteryMonitorService.isActivelyMonitoring()) {
                            prefs.setSessionAcknowledged(false)
                        }
                        tryStartForegroundServiceOrFallback(
                            context = appContext,
                            config = config,
                            fromPowerConnected = true
                        )
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val config = prefs.getConfig()
                        if (!config.enabled) {
                            return@launch
                        }

                        val reading = BatteryStateManager.readCurrentBattery(appContext)
                        if (reading?.isCharging != true) {
                            // Unplugged: keep 0% background drain, only arm fallback job if FGS is restricted
                            if (config.sessionAcknowledged) {
                                prefs.setSessionAcknowledged(false)
                            }
                            if (!BatteryChargingJobService.isBatteryOptimizationIgnored(appContext)) {
                                BatteryChargingJobService.scheduleChargingFallback(appContext)
                            }
                            return@launch
                        }

                        if (!BatteryMonitorService.isActivelyMonitoring()) {
                            tryStartForegroundServiceOrFallback(
                                context = appContext,
                                config = config,
                                fromPowerConnected = false
                            )
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private fun tryStartForegroundServiceOrFallback(
        context: Context,
        config: BatteryConfig,
        fromPowerConnected: Boolean
    ) {
        val prefs = BatteryPreferences(context)
        try {
            if (fromPowerConnected) {
                BatteryMonitorService.startOnPowerConnected(context)
            } else {
                BatteryMonitorService.startOrSync(context)
            }
            BatteryChargingJobService.cancelChargingFallback(context)
            prefs.recordLastEvent("Plugged in: Auto-started monitoring")
        } catch (e: Exception) {
            val isBgRestricted = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException) ||
                e is IllegalStateException

            if (isBgRestricted) {
                Log.w(TAG, "Background FGS start restricted by Android OS: ${e.message}")
                prefs.recordLastEvent("Plugged in: Blocked by Android (tap Allow Auto-Start)")
                BatteryChargingJobService.scheduleChargingFallback(context, forceReschedule = true)
                postResumeNotificationIfPermitted(context, config)
            } else {
                prefs.recordLastEvent("Plugged in error: ${e.javaClass.simpleName}")
                Log.w(TAG, "Unable to start BatteryMonitorService from receiver: ${e.message}")
            }
        }
    }

    private fun postResumeNotificationIfPermitted(context: Context, config: BatteryConfig) {
        if (!BatteryMonitorService.hasNotificationPermission(context)) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        BatteryMonitorService.createNotificationChannels(context, manager)

        val serviceIntent = Intent(context, BatteryMonitorService::class.java).apply {
            action = BatteryMonitorService.ACTION_POWER_CONNECTED_EVENT
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(context, REQ_RESUME_SERVICE, serviceIntent, flags)
        } else {
            PendingIntent.getService(context, REQ_RESUME_SERVICE, serviceIntent, flags)
        }

        val reading = BatteryStateManager.readCurrentBattery(context)
        val isAboveOnConnect = reading?.isCharging == true &&
            reading.levelPercent >= config.thresholdPercent

        val channelId = if (isAboveOnConnect) {
            BatteryMonitorService.CHANNEL_ALERT_ID
        } else {
            BatteryMonitorService.CHANNEL_MONITOR_ID
        }

        val title = if (isAboveOnConnect) {
            context.getString(R.string.battery_notif_alert_title, config.thresholdPercent)
        } else {
            context.getString(R.string.battery_notif_resume_title)
        }
        val text = context.getString(R.string.battery_notif_resume_text)

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_battery_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(
                if (isAboveOnConnect) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT
            )
            .build()

        try {
            manager.notify(BatteryMonitorService.RESUME_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        private const val TAG = "BatteryReceiver"
        private const val REQ_RESUME_SERVICE = 2003
    }
}
