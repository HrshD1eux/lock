package com.HrshD1eux.Lock

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BatteryThresholdActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var preferences: BatteryPreferences
    private lateinit var textThresholdValue: TextView
    private lateinit var sliderThreshold: Slider
    private lateinit var switchEnableMonitoring: MaterialSwitch
    private lateinit var switchMaximizeVolume: MaterialSwitch
    private lateinit var cardBatteryOptimization: MaterialCardView
    private lateinit var btnAppBatterySettings: MaterialButton
    private lateinit var btnSave: MaterialButton

    private var pendingSave: Triple<Boolean, Int, Boolean>? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                this,
                R.string.battery_notification_denied_hint,
                Toast.LENGTH_LONG
            ).show()
        }
        val pending = pendingSave ?: return@registerForActivityResult
        pendingSave = null
        persistAndFinish(pending.first, pending.second, pending.third)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_battery_threshold)

        preferences = BatteryPreferences(this)

        textThresholdValue = findViewById(R.id.text_threshold_value)
        sliderThreshold = findViewById(R.id.slider_threshold)
        switchEnableMonitoring = findViewById(R.id.switch_enable_monitoring)
        switchMaximizeVolume = findViewById(R.id.switch_maximize_volume)
        cardBatteryOptimization = findViewById(R.id.card_battery_optimization)
        btnAppBatterySettings = findViewById(R.id.btn_app_battery_settings)
        btnSave = findViewById(R.id.btn_save_threshold)

        sliderThreshold.valueFrom = BatteryPreferences.MIN_THRESHOLD.toFloat()
        sliderThreshold.valueTo = BatteryPreferences.MAX_THRESHOLD.toFloat()
        sliderThreshold.stepSize = 1f
        sliderThreshold.value = BatteryPreferences.DEFAULT_THRESHOLD.toFloat()
        updatePercentLabel(BatteryPreferences.DEFAULT_THRESHOLD)

        sliderThreshold.addOnChangeListener { _, value, _ ->
            updatePercentLabel(value.toInt())
        }

        btnAppBatterySettings.setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            startActivity(intent)
        }

        uiScope.launch {
            val config = preferences.getConfig()
            val clamped = BatteryPreferences.clampThreshold(config.thresholdPercent)
            sliderThreshold.value = clamped.toFloat()
            updatePercentLabel(clamped)
            // On first configuration, pre-enable monitoring so Save activates it immediately
            switchEnableMonitoring.isChecked = if (config.hasConfigured) config.enabled else true
            switchMaximizeVolume.isChecked = config.maximizeAlarmVolume
        }

        btnSave.setOnClickListener {
            val enabled = switchEnableMonitoring.isChecked
            val threshold = BatteryPreferences.clampThreshold(sliderThreshold.value.toInt())
            val maxVolume = switchMaximizeVolume.isChecked

            if (enabled &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !BatteryMonitorService.hasNotificationPermission(this)
            ) {
                pendingSave = Triple(enabled, threshold, maxVolume)
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                persistAndFinish(enabled, threshold, maxVolume)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateBatteryOptimizationBanner()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun updateBatteryOptimizationBanner() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            cardBatteryOptimization.visibility = View.GONE
            return
        }
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val isUnrestricted = powerManager.isIgnoringBatteryOptimizations(packageName)
        cardBatteryOptimization.visibility = if (isUnrestricted) View.GONE else View.VISIBLE
    }

    private fun updatePercentLabel(percent: Int) {
        textThresholdValue.text = getString(R.string.battery_alert_percent_format, percent)
    }

    private fun persistAndFinish(
        enabled: Boolean,
        threshold: Int,
        maximizeVolume: Boolean
    ) {
        btnSave.isEnabled = false
        uiScope.launch {
            preferences.saveUserSettings(
                enabled = enabled,
                thresholdPercent = threshold,
                maximizeAlarmVolume = maximizeVolume
            )

            val reading = BatteryStateManager.readCurrentBattery(this@BatteryThresholdActivity)
            val isChargingNow = reading?.isCharging == true

            if (enabled) {
                if (isChargingNow) {
                    BatteryMonitorService.notifyConfigUpdated(this@BatteryThresholdActivity)
                    Toast.makeText(
                        this@BatteryThresholdActivity,
                        getString(R.string.battery_alert_saved_enabled, threshold),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    if (BatteryMonitorService.isServiceRunning) {
                        BatteryMonitorService.notifyConfigUpdated(this@BatteryThresholdActivity)
                    }
                    Toast.makeText(
                        this@BatteryThresholdActivity,
                        getString(R.string.battery_alert_saved_standby, threshold),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                BatteryAlertController.stopActiveAlertIfAny()
                if (BatteryMonitorService.isServiceRunning) {
                    BatteryMonitorService.notifyConfigUpdated(this@BatteryThresholdActivity)
                }
                Toast.makeText(
                    this@BatteryThresholdActivity,
                    R.string.battery_alert_saved_disabled,
                    Toast.LENGTH_SHORT
                ).show()
            }

            finish()
        }
    }
}
