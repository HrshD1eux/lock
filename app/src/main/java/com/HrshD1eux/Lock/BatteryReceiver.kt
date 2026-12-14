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
 * Manifest receiver for charger connection/disconnection and device reboot events.
 * Starts BatteryMonitorService automatically when the charger connects (if monitoring is enabled),
 * and ensures all audio and monitoring stop immediately when unplugged.
 * Never declares ACTION_BATTERY_CHANGED in the manifest.
 */
class BatteryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext

        when (action) {
            Intent.ACTION_POWER_DISCONNECTED -> {
                // Highest priority: immediately silence active audio and cancel any resume prompt
                BatteryAlertController.stopActiveAlertIfAny()
                val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.cancel(BatteryMonitorService.RESUME_NOTIFICATION_ID)

                if (BatteryMonitorService.isServiceRunning) {
                    BatteryMonitorService.notifyPowerDisconnected(appContext)
                } else {
                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            BatteryPreferences(appContext).setSessionAcknowledged(false)
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }
            Intent.ACTION_POWER_CONNECTED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val prefs = BatteryPreferences(appContext)
                        val config = prefs.getConfig()
                        if (!config.enabled) {
                            return@launch
                        }

                        if (!BatteryMonitorService.isServiceRunning) {
                            prefs.setSessionAcknowledged(false)
                        }
                        tryStartForegroundServiceOrNotify(
                            context = appContext,
                            config = config,
                            fromPowerConnected = true
                        )
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val prefs = BatteryPreferences(appContext)
                        val config = prefs.getConfig()
                        if (!config.enabled) {
                            return@launch
                        }

                        val reading = BatteryStateManager.readCurrentBattery(appContext)
                        if (reading?.isCharging != true) {
                            // Do not start background service after reboot while unplugged (0% idle drain)
                            if (config.sessionAcknowledged) {
                                prefs.setSessionAcknowledged(false)
                            }
                            return@launch
                        }

                        if (!BatteryMonitorService.isServiceRunning) {
                            tryStartForegroundServiceOrNotify(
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

    private fun tryStartForegroundServiceOrNotify(
        context: Context,
        config: BatteryConfig,
        fromPowerConnected: Boolean
    ) {
        try {
            if (fromPowerConnected) {
                BatteryMonitorService.startOnPowerConnected(context)
            } else {
                BatteryMonitorService.startOrSync(context)
            }
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.w(TAG, "Background FGS start restricted by Android OS: ${e.message}")
                postResumeNotificationIfPermitted(context, config)
            } else {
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
