package com.HrshD1eux.Lock

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BatteryThresholdActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var preferences: BatteryPreferences
    private lateinit var previewSpeechEngine: BatterySpeechEngine

    private lateinit var textLiveStatus: TextView
    private lateinit var textThresholdValue: TextView
    private lateinit var sliderThreshold: Slider
    private lateinit var switchEnableMonitoring: MaterialSwitch
    private lateinit var switchMaximizeVolume: MaterialSwitch
    private lateinit var dropdownEnglishVoice: MaterialAutoCompleteTextView
    private lateinit var dropdownHindiVoice: MaterialAutoCompleteTextView
    private lateinit var btnTestVoice: MaterialButton
    private lateinit var btnTtsSettings: MaterialButton
    private lateinit var cardBatteryOptimization: MaterialCardView
    private lateinit var btnAppBatterySettings: MaterialButton
    private lateinit var btnSave: MaterialButton

    private var englishOptions: List<VoiceOption> = emptyList()
    private var hindiOptions: List<VoiceOption> = emptyList()
    private var selectedEnglishVoice: String = ""
    private var selectedHindiVoice: String = ""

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
        checkBatteryOptimizationThenPersist(pending.first, pending.second, pending.third)
    }

    private val batteryOptimizationLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateBatteryOptimizationBanner()
        val pending = pendingSave ?: return@registerForActivityResult
        pendingSave = null
        persistAndFinish(pending.first, pending.second, pending.third)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_battery_threshold)

        preferences = BatteryPreferences(this)
        previewSpeechEngine = BatterySpeechEngine(this)

        textLiveStatus = findViewById(R.id.text_live_status)
        textThresholdValue = findViewById(R.id.text_threshold_value)
        sliderThreshold = findViewById(R.id.slider_threshold)
        switchEnableMonitoring = findViewById(R.id.switch_enable_monitoring)
        switchMaximizeVolume = findViewById(R.id.switch_maximize_volume)
        dropdownEnglishVoice = findViewById(R.id.dropdown_english_voice)
        dropdownHindiVoice = findViewById(R.id.dropdown_hindi_voice)
        btnTestVoice = findViewById(R.id.btn_test_voice)
        btnTtsSettings = findViewById(R.id.btn_tts_settings)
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

        switchEnableMonitoring.setOnCheckedChangeListener { _, _ ->
            updateBatteryOptimizationBanner()
        }

        dropdownEnglishVoice.setOnItemClickListener { _, _, position, _ ->
            selectedEnglishVoice = englishOptions.getOrNull(position)?.voiceName ?: ""
            previewSpeechEngine.updatePreferredVoices(selectedEnglishVoice, selectedHindiVoice)
        }

        dropdownHindiVoice.setOnItemClickListener { _, _, position, _ ->
            selectedHindiVoice = hindiOptions.getOrNull(position)?.voiceName ?: ""
            previewSpeechEngine.updatePreferredVoices(selectedEnglishVoice, selectedHindiVoice)
        }

        btnTestVoice.setOnClickListener {
            testSelectedVoice()
        }

        btnTtsSettings.setOnClickListener {
            openSystemTtsSettings()
        }

        btnAppBatterySettings.setOnClickListener {
            launchIgnoreBatteryOptimizations(forPendingSave = false)
        }

        uiScope.launch {
            val config = preferences.getConfig()
            val clamped = BatteryPreferences.clampThreshold(config.thresholdPercent)
            sliderThreshold.value = clamped.toFloat()
            updatePercentLabel(clamped)
            // On first configuration, pre-enable monitoring so Save activates it immediately
            switchEnableMonitoring.isChecked = if (config.hasConfigured) config.enabled else true
            switchMaximizeVolume.isChecked = config.maximizeAlarmVolume
            selectedEnglishVoice = config.englishVoiceName
            selectedHindiVoice = config.hindiVoiceName
            updateBatteryOptimizationBanner()
            refreshVoiceDropdowns()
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
                checkBatteryOptimizationThenPersist(enabled, threshold, maxVolume)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateBatteryOptimizationBanner()
        if (previewSpeechEngine.initState == BatterySpeechEngine.InitState.READY) {
            populateVoiceAdapters()
        } else if (::preferences.isInitialized) {
            refreshVoiceDropdowns()
        }
    }

    override fun onDestroy() {
        previewSpeechEngine.shutdown()
        uiScope.cancel()
        super.onDestroy()
    }

    private fun checkBatteryOptimizationThenPersist(
        enabled: Boolean,
        threshold: Int,
        maxVolume: Boolean
    ) {
        if (enabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !BatteryChargingJobService.isBatteryOptimizationIgnored(this)
        ) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.battery_autostart_dialog_title)
                .setMessage(R.string.battery_autostart_dialog_message)
                .setPositiveButton(R.string.battery_autostart_allow) { _, _ ->
                    pendingSave = Triple(enabled, threshold, maxVolume)
                    launchIgnoreBatteryOptimizations(forPendingSave = true)
                }
                .setNegativeButton(R.string.battery_autostart_skip) { _, _ ->
                    Toast.makeText(
                        this,
                        R.string.battery_autostart_skipped_warning,
                        Toast.LENGTH_LONG
                    ).show()
                    persistAndFinish(enabled, threshold, maxVolume)
                }
                .setOnCancelListener {
                    persistAndFinish(enabled, threshold, maxVolume)
                }
                .show()
            return
        }
        persistAndFinish(enabled, threshold, maxVolume)
    }

    @SuppressLint("BatteryLife")
    private fun launchIgnoreBatteryOptimizations(forPendingSave: Boolean) {
        val requestIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        try {
            if (forPendingSave) {
                batteryOptimizationLauncher.launch(requestIntent)
            } else {
                startActivity(requestIntent)
            }
        } catch (_: Exception) {
            try {
                if (forPendingSave) {
                    batteryOptimizationLauncher.launch(detailsIntent)
                } else {
                    startActivity(detailsIntent)
                }
            } catch (_: Exception) {
                if (forPendingSave) {
                    val pending = pendingSave ?: return
                    pendingSave = null
                    persistAndFinish(pending.first, pending.second, pending.third)
                }
            }
        }
    }

    private fun refreshVoiceDropdowns() {
        previewSpeechEngine.shutdown()
        previewSpeechEngine.initialize(
            preferredEnglishVoice = selectedEnglishVoice,
            preferredHindiVoice = selectedHindiVoice
        ) { ready ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed && ready) {
                    populateVoiceAdapters()
                }
            }
        }
    }

    private fun populateVoiceAdapters() {
        val autoLabel = getString(R.string.battery_voice_auto)

        val enVoices = previewSpeechEngine.getVoiceOptions(BatterySpeechEngine.AnnouncementLanguage.ENGLISH)
        englishOptions = listOf(VoiceOption("", autoLabel)) + enVoices
        dropdownEnglishVoice.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                englishOptions.map { it.displayLabel }
            )
        )
        val selectedEnLabel = englishOptions.firstOrNull { it.voiceName == selectedEnglishVoice }?.displayLabel
            ?: autoLabel
        dropdownEnglishVoice.setText(selectedEnLabel, false)

        val hiVoices = previewSpeechEngine.getVoiceOptions(BatterySpeechEngine.AnnouncementLanguage.HINDI)
        hindiOptions = listOf(VoiceOption("", autoLabel)) + hiVoices
        dropdownHindiVoice.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                hindiOptions.map { it.displayLabel }
            )
        )
        val selectedHiLabel = hindiOptions.firstOrNull { it.voiceName == selectedHindiVoice }?.displayLabel
            ?: autoLabel
        dropdownHindiVoice.setText(selectedHiLabel, false)
    }

    private fun testSelectedVoice() {
        if (previewSpeechEngine.initState != BatterySpeechEngine.InitState.READY) {
            Toast.makeText(this, R.string.battery_voice_unavailable, Toast.LENGTH_SHORT).show()
            refreshVoiceDropdowns()
            return
        }

        val threshold = BatteryPreferences.clampThreshold(sliderThreshold.value.toInt())
        previewSpeechEngine.updatePreferredVoices(selectedEnglishVoice, selectedHindiVoice)
        previewSpeechEngine.stop()

        val englishMsg = BatterySpeechEngine.formatAnnouncement(threshold)
        val hindiMsg = BatterySpeechEngine.formatHindiAnnouncement(threshold)

        if (previewSpeechEngine.isEnglishAvailable) {
            previewSpeechEngine.speak(
                message = englishMsg,
                language = BatterySpeechEngine.AnnouncementLanguage.ENGLISH,
                onDone = {
                    if (previewSpeechEngine.isHindiAvailable) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                previewSpeechEngine.speak(
                                    message = hindiMsg,
                                    language = BatterySpeechEngine.AnnouncementLanguage.HINDI,
                                    onDone = {},
                                    onError = {}
                                )
                            }
                        }
                    }
                },
                onError = {}
            )
        } else if (previewSpeechEngine.isHindiAvailable) {
            previewSpeechEngine.speak(
                message = hindiMsg,
                language = BatterySpeechEngine.AnnouncementLanguage.HINDI,
                onDone = {},
                onError = {}
            )
        } else {
            Toast.makeText(this, R.string.battery_voice_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSystemTtsSettings() {
        val candidates = listOf(
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun updateBatteryOptimizationBanner() {
        val isUnrestricted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            BatteryChargingJobService.isBatteryOptimizationIgnored(this)
        cardBatteryOptimization.visibility = if (isUnrestricted) View.GONE else View.VISIBLE

        val reading = BatteryStateManager.readCurrentBattery(this)
        val monitoringLine = when {
            !switchEnableMonitoring.isChecked -> getString(R.string.battery_status_disabled)
            reading?.isCharging == true -> getString(R.string.battery_status_charging, reading.levelPercent)
            else -> getString(R.string.battery_status_standby)
        }
        val autoStartLine = if (isUnrestricted) {
            getString(R.string.battery_autostart_ready)
        } else {
            getString(R.string.battery_autostart_restricted)
        }
        val lastEvent = preferences.getLastEvent()
        textLiveStatus.text = if (lastEvent.isNotBlank()) {
            "$monitoringLine\n$autoStartLine\n$lastEvent"
        } else {
            "$monitoringLine\n$autoStartLine"
        }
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
        previewSpeechEngine.shutdown()
        uiScope.launch {
            preferences.saveUserSettings(
                enabled = enabled,
                thresholdPercent = threshold,
                maximizeAlarmVolume = maximizeVolume,
                englishVoiceName = selectedEnglishVoice,
                hindiVoiceName = selectedHindiVoice
            )

            val reading = BatteryStateManager.readCurrentBattery(this@BatteryThresholdActivity)
            val isChargingNow = reading?.isCharging == true

            if (enabled) {
                preferences.recordLastEvent("Saved threshold: $threshold%")
                if (isChargingNow) {
                    BatteryChargingJobService.cancelChargingFallback(this@BatteryThresholdActivity)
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
                    if (BatteryChargingJobService.isBatteryOptimizationIgnored(this@BatteryThresholdActivity)) {
                        BatteryChargingJobService.cancelChargingFallback(this@BatteryThresholdActivity)
                    } else {
                        BatteryChargingJobService.scheduleChargingFallback(this@BatteryThresholdActivity)
                    }
                    Toast.makeText(
                        this@BatteryThresholdActivity,
                        getString(R.string.battery_alert_saved_standby, threshold),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                BatteryAlertController.stopActiveAlertIfAny()
                BatteryChargingJobService.cancelChargingFallback(this@BatteryThresholdActivity)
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
