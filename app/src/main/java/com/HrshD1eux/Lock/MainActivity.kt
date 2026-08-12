package com.HrshD1eux.Lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
        finish()
    }

    private fun launchSetup() {
        val intent = Intent(this, SetupActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }
}
