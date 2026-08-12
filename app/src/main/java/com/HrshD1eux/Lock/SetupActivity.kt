package com.HrshD1eux.Lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class SetupActivity : AppCompatActivity() {

    private lateinit var devicePolicyManager: DevicePolicyManager
    private lateinit var componentName: ComponentName

    private lateinit var statusText: TextView
    private lateinit var statusCard: MaterialCardView
    private lateinit var actionButton: MaterialButton
    private lateinit var statusIndicator: View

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

        statusText = findViewById(R.id.text_status)
        statusCard = findViewById(R.id.card_status)
        actionButton = findViewById(R.id.btn_action)
        statusIndicator = findViewById(R.id.status_indicator)

        actionButton.setOnClickListener {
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
        val isActive = devicePolicyManager.isAdminActive(componentName)
        if (isActive) {
            statusText.text = getString(R.string.status_enabled)
            statusIndicator.setBackgroundResource(R.drawable.bg_status_enabled)
            actionButton.text = getString(R.string.btn_disable)
            actionButton.setIconResource(R.drawable.ic_lock_open)
        } else {
            statusText.text = getString(R.string.status_disabled)
            statusIndicator.setBackgroundResource(R.drawable.bg_status_disabled)
            actionButton.text = getString(R.string.btn_enable)
            actionButton.setIconResource(R.drawable.ic_lock)
        }
    }
}
