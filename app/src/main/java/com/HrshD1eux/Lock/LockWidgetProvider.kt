package com.HrshD1eux.Lock

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.app.admin.DevicePolicyManager
import android.widget.RemoteViews

class LockWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.lock_widget)

            val intent = Intent(context, LockWidgetProvider::class.java).apply {
                action = ACTION_LOCK_DEVICE
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)

            views.setOnClickPendingIntent(R.id.widget_button, pendingIntent)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_LOCK_DEVICE) {
            val locked = if (LockAccessibilityService.isRunning()) {
                LockAccessibilityService.lockDevice()
            } else {
                val devicePolicyManager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                val componentName = ComponentName(context, LockDeviceAdminReceiver::class.java)
                if (devicePolicyManager.isAdminActive(componentName)) {
                    try {
                        devicePolicyManager.lockNow()
                        true
                    } catch (e: SecurityException) {
                        false
                    }
                } else {
                    false
                }
            }

            if (!locked) {
                launchSetup(context)
            }
        }
    }

    private fun launchSetup(context: Context) {
        val intent = Intent(context, SetupActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    companion object {
        const val ACTION_LOCK_DEVICE = "com.HrshD1eux.Lock.action.LOCK_DEVICE"
    }
}
