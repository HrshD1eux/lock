package com.HrshD1eux.Lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class SetupActivity : AppCompatActivity() {

    private lateinit var devicePolicyManager: DevicePolicyManager
    private lateinit var componentName: ComponentName

    private lateinit var textAccessibilityStatus: TextView
    private lateinit var accessibilityStatusIndicator: View
    private lateinit var btnAccessibilityAction: MaterialButton

    private lateinit var textAdminStatus: TextView
    private lateinit var adminStatusIndicator: View
    private lateinit var btnAdminAction: MaterialButton

    private val adminEnableLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateUiState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        devicePolicyManager = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        componentName = ComponentName(this, LockDeviceAdminReceiver::class.java)

        textAccessibilityStatus = findViewById(R.id.text_accessibility_status)
        accessibilityStatusIndicator = findViewById(R.id.accessibility_status_indicator)
        btnAccessibilityAction = findViewById(R.id.btn_accessibility_action)

        textAdminStatus = findViewById(R.id.text_admin_status)
        adminStatusIndicator = findViewById(R.id.admin_status_indicator)
        btnAdminAction = findViewById(R.id.btn_admin_action)

        btnAccessibilityAction.setOnClickListener {
            if (LockAccessibilityService.isRunning()) {
                Toast.makeText(
                    this,
                    "Turn OFF 'One Tap Lock Service' in Accessibility settings",
                    Toast.LENGTH_LONG
                ).show()
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                startActivity(intent)
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.disclosure_title)
                    .setMessage(R.string.disclosure_message)
                    .setPositiveButton(R.string.disclosure_agree) { _, _ ->
                        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        startActivity(intent)
                    }
                    .setNegativeButton(R.string.disclosure_cancel, null)
                    .show()
            }
        }

        btnAdminAction.setOnClickListener {
            if (devicePolicyManager.isAdminActive(componentName)) {
                devicePolicyManager.removeActiveAdmin(componentName)
                updateUiState()
            } else {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName)
                    putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        getString(R.string.device_admin_explanation)
                    )
                }
                adminEnableLauncher.launch(intent)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateUiState()
    }

    private fun updateUiState() {
        // 1. Accessibility State
        val isAccessibilityActive = LockAccessibilityService.isRunning()
        if (isAccessibilityActive) {
            textAccessibilityStatus.text = getString(R.string.status_accessibility_enabled)
            accessibilityStatusIndicator.setBackgroundResource(R.drawable.bg_status_enabled)
            btnAccessibilityAction.text = getString(R.string.btn_disable)
            btnAccessibilityAction.setIconResource(R.drawable.ic_lock_open)
        } else {
            textAccessibilityStatus.text = getString(R.string.status_accessibility_disabled)
            accessibilityStatusIndicator.setBackgroundResource(R.drawable.bg_status_disabled)
            btnAccessibilityAction.text = getString(R.string.btn_configure)
            btnAccessibilityAction.setIconResource(R.drawable.ic_lock)
        }

        // 2. Admin State
        val isAdminActive = devicePolicyManager.isAdminActive(componentName)
        if (isAdminActive) {
            textAdminStatus.text = getString(R.string.status_admin_enabled)
            adminStatusIndicator.setBackgroundResource(R.drawable.bg_status_enabled)
            btnAdminAction.text = getString(R.string.btn_disable)
            btnAdminAction.setIconResource(R.drawable.ic_lock_open)
        } else {
            textAdminStatus.text = getString(R.string.status_admin_disabled)
            adminStatusIndicator.setBackgroundResource(R.drawable.bg_status_disabled)
            btnAdminAction.text = getString(R.string.btn_configure)
            btnAdminAction.setIconResource(R.drawable.ic_lock)
        }
    }
}
