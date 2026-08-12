package com.HrshD1eux.Lock

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

class LockTileService : TileService() {
    override fun onClick() {
        val locked = if (LockAccessibilityService.isRunning()) {
            LockAccessibilityService.lockDevice()
        } else {
            val devicePolicyManager = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val componentName = ComponentName(this, LockDeviceAdminReceiver::class.java)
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
            launchSetup()
        }
    }

    private fun launchSetup() {
        val intent = Intent(this, SetupActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
