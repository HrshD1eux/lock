package com.HrshD1eux.Lock

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates alarm audio and TextToSpeech so only a single active alert runs at any time,
 * ringtone and speech alternate cleanly without overlap, audio focus and DND policies are
 * respected, and disconnection/manual stop releases all resources immediately.
 */
class BatteryAlertController(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val audioPlayer = BatteryAudioPlayer(appContext)
    private val speechEngine = BatterySpeechEngine(appContext)

    private val lock = Any()
    private val generation = AtomicLong(0L)

    @Volatile
    private var isAlerting = false
    @Volatile
    private var pausedByAudioFocus = false
    @Volatile
    private var currentThreshold = BatteryPreferences.DEFAULT_THRESHOLD
    @Volatile
    private var boostVolume = false

    private var savedAlarmVolume: Int? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                Log.d(TAG, "Audio focus lost permanently; pausing alert audio")
                synchronized(lock) {
                    if (isAlerting) {
                        pausedByAudioFocus = true
                        pausePlaybackOnly()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Log.d(TAG, "Audio focus lost transiently; pausing alert audio")
                synchronized(lock) {
                    if (isAlerting) {
                        pausedByAudioFocus = true
                        pausePlaybackOnly()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                synchronized(lock) {
                    if (isAlerting && pausedByAudioFocus) {
                        pausedByAudioFocus = false
                        val gen = generation.get()
                        mainHandler.post { startRingtonePhase(gen) }
                    }
                }
            }
        }
    }

    fun startAlert(
        thresholdPercent: Int,
        maximizeAlarmVolume: Boolean,
        englishVoiceName: String = "",
        hindiVoiceName: String = ""
    ) {
        synchronized(lock) {
            currentThreshold = BatteryPreferences.clampThreshold(thresholdPercent)
            boostVolume = maximizeAlarmVolume

            if (isAlerting) {
                // Already alerting: update threshold and voice dynamically for next speech cycle
                speechEngine.updatePreferredVoices(englishVoiceName, hindiVoiceName)
                return
            }

            isAlerting = true
            pausedByAudioFocus = false
            val gen = generation.incrementAndGet()

            acquireWakeLock()
            applyOptionalVolumeBoostIfAllowed()
            val focusResult = requestAlarmAudioFocus()

            // Initialize TTS during the initial ringtone phase
            speechEngine.initialize(
                preferredEnglishVoice = englishVoiceName,
                preferredHindiVoice = hindiVoiceName
            )

            if (focusResult == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
                // Respect active call/audio lock; retry softly while alerting rather than dropping permanently
                Log.w(TAG, "Audio focus request failed initially; scheduling retry")
                pausedByAudioFocus = true
                scheduleAudioFocusRetry(gen, attempt = 1)
                return
            }

            mainHandler.post { startRingtonePhase(gen) }
        }
    }

    fun updateThresholdWhileAlerting(
        thresholdPercent: Int,
        englishVoiceName: String = "",
        hindiVoiceName: String = ""
    ) {
        currentThreshold = BatteryPreferences.clampThreshold(thresholdPercent)
        speechEngine.updatePreferredVoices(englishVoiceName, hindiVoiceName)
    }

    fun stopAlert() {
        synchronized(lock) {
            generation.incrementAndGet()
            isAlerting = false
            pausedByAudioFocus = false

            mainHandler.removeCallbacksAndMessages(null)
            audioPlayer.stop()
            speechEngine.shutdown()

            abandonAlarmAudioFocus()
            restoreVolumeIfModified()
            releaseWakeLock()
        }
    }

    fun release() {
        stopAlert()
        audioPlayer.release()
    }

    private fun scheduleAudioFocusRetry(gen: Long, attempt: Int) {
        if (attempt > MAX_FOCUS_RETRIES) {
            Log.w(TAG, "Audio focus remained unavailable after $MAX_FOCUS_RETRIES retries")
            return
        }
        mainHandler.postDelayed({
            synchronized(lock) {
                if (!isAlerting || generation.get() != gen || !pausedByAudioFocus) return@synchronized
                val result = requestAlarmAudioFocus()
                if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    pausedByAudioFocus = false
                    startRingtonePhase(gen)
                } else {
                    scheduleAudioFocusRetry(gen, attempt + 1)
                }
            }
        }, AUDIO_FOCUS_RETRY_MS)
    }

    private fun pausePlaybackOnly() {
        generation.incrementAndGet()
        mainHandler.removeCallbacksAndMessages(null)
        audioPlayer.stop()
        speechEngine.stop()
    }

    private fun startRingtonePhase(gen: Long) {
        synchronized(lock) {
            if (!isGenerationValid(gen)) return

            // If TTS explicitly failed, fallback to continuous looping ringtone
            val ttsFailed = speechEngine.initState == BatterySpeechEngine.InitState.FAILED
            val started = audioPlayer.start(looping = ttsFailed)

            if (ttsFailed) {
                // Looping fallback ringtone runs until stopAlert() or focus loss
                return
            }

            if (!started) {
                // Could not play ringtone; jump straight to speech phase
                startSpeechPhase(gen)
                return
            }

            mainHandler.postDelayed({
                synchronized(lock) {
                    if (isGenerationValid(gen)) {
                        audioPlayer.stop()
                        startSpeechPhase(gen)
                    }
                }
            }, RINGTONE_BURST_MS)
        }
    }

    private fun startSpeechPhase(gen: Long) {
        synchronized(lock) {
            if (!isGenerationValid(gen)) return

            when (speechEngine.initState) {
                BatterySpeechEngine.InitState.FAILED -> {
                    // Fallback to continuous ringtone
                    audioPlayer.start(looping = true)
                }
                BatterySpeechEngine.InitState.UNINITIALIZED,
                BatterySpeechEngine.InitState.INITIALIZING -> {
                    // Give TTS a short extra grace period once, otherwise loop ringtone this cycle
                    mainHandler.postDelayed({
                        synchronized(lock) {
                            if (isGenerationValid(gen)) {
                                if (speechEngine.initState == BatterySpeechEngine.InitState.READY) {
                                    speakCurrentThreshold(gen)
                                } else {
                                    // Continue with a ringtone burst and check again next cycle
                                    startRingtonePhase(gen)
                                }
                            }
                        }
                    }, TTS_INIT_GRACE_MS)
                }
                BatterySpeechEngine.InitState.READY -> {
                    speakCurrentThreshold(gen)
                }
            }
        }
    }

    private fun speakCurrentThreshold(gen: Long) {
        synchronized<Unit>(lock) {
            if (!isGenerationValid(gen)) return

            if (speechEngine.isEnglishAvailable) {
                val message = BatterySpeechEngine.formatAnnouncement(currentThreshold)
                val timeoutRunnable = Runnable {
                    synchronized(lock) {
                        if (isGenerationValid(gen)) {
                            speechEngine.stop()
                            speakHindiOrNextCycle(gen)
                        }
                    }
                }
                mainHandler.postDelayed(timeoutRunnable, SPEECH_TIMEOUT_MS)

                val spoken = speechEngine.speak(
                    message = message,
                    language = BatterySpeechEngine.AnnouncementLanguage.ENGLISH,
                    onDone = {
                        mainHandler.post {
                            synchronized(lock) {
                                mainHandler.removeCallbacks(timeoutRunnable)
                                speakHindiOrNextCycle(gen)
                            }
                        }
                    },
                    onError = {
                        mainHandler.post {
                            synchronized(lock) {
                                mainHandler.removeCallbacks(timeoutRunnable)
                                if (isGenerationValid(gen)) {
                                    if (speechEngine.isHindiAvailable) {
                                        speakHindiPhase(gen)
                                    } else {
                                        audioPlayer.start(looping = true)
                                    }
                                }
                            }
                        }
                    }
                )

                if (!spoken) {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    if (speechEngine.isHindiAvailable) {
                        speakHindiPhase(gen)
                    } else {
                        audioPlayer.start(looping = true)
                    }
                }
            } else if (speechEngine.isHindiAvailable) {
                speakHindiPhase(gen)
            } else {
                audioPlayer.start(looping = true)
            }
        }
    }

    private fun speakHindiOrNextCycle(gen: Long) {
        if (!isGenerationValid(gen)) return
        if (speechEngine.isHindiAvailable) {
            speakHindiPhase(gen)
        } else {
            scheduleNextCycle(gen)
        }
    }

    private fun speakHindiPhase(gen: Long) {
        synchronized<Unit>(lock) {
            if (!isGenerationValid(gen)) return

            val hindiMessage = BatterySpeechEngine.formatHindiAnnouncement(currentThreshold)
            val timeoutRunnable = Runnable {
                synchronized(lock) {
                    if (isGenerationValid(gen)) {
                        speechEngine.stop()
                        scheduleNextCycle(gen)
                    }
                }
            }
            mainHandler.postDelayed(timeoutRunnable, SPEECH_TIMEOUT_MS)

            val spoken = speechEngine.speak(
                message = hindiMessage,
                language = BatterySpeechEngine.AnnouncementLanguage.HINDI,
                onDone = {
                    mainHandler.post {
                        synchronized(lock) {
                            mainHandler.removeCallbacks(timeoutRunnable)
                            scheduleNextCycle(gen)
                        }
                    }
                },
                onError = {
                    mainHandler.post {
                        synchronized(lock) {
                            mainHandler.removeCallbacks(timeoutRunnable)
                            scheduleNextCycle(gen)
                        }
                    }
                }
            )

            if (!spoken) {
                mainHandler.removeCallbacks(timeoutRunnable)
                scheduleNextCycle(gen)
            }
        }
    }

    private fun scheduleNextCycle(gen: Long) {
        synchronized(lock) {
            if (!isGenerationValid(gen)) return
            mainHandler.postDelayed({
                startRingtonePhase(gen)
            }, CYCLE_GAP_MS)
        }
    }

    private fun isGenerationValid(gen: Long): Boolean {
        return isAlerting && !pausedByAudioFocus && generation.get() == gen
    }

    private fun requestAlarmAudioFocus(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(audioFocusListener, mainHandler)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_ALARM,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            )
        }
    }

    private fun abandonAlarmAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { req ->
                audioManager.abandonAudioFocusRequest(req)
            }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun applyOptionalVolumeBoostIfAllowed() {
        if (!boostVolume) return

        // Respect Do Not Disturb settings: do not attempt to override volume when DND restricts interruptions
        if (notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
            Log.i(TAG, "Do Not Disturb active; leaving system alarm volume unchanged")
            return
        }

        try {
            val current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (current < max) {
                savedAlarmVolume = current
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to adjust alarm volume due to system policy: ${e.message}")
            savedAlarmVolume = null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to boost alarm volume: ${e.message}")
            savedAlarmVolume = null
        }
    }

    private fun restoreVolumeIfModified() {
        val original = savedAlarmVolume ?: return
        savedAlarmVolume = null
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, original, 0)
        } catch (_: Exception) {
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "OneTapLock::BatteryAlertWakeLock"
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(WAKELOCK_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock acquire failed: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "BatteryAlertController"
        private const val RINGTONE_BURST_MS = 3500L
        private const val TTS_INIT_GRACE_MS = 800L
        private const val SPEECH_TIMEOUT_MS = 10000L
        private const val CYCLE_GAP_MS = 1200L
        private const val AUDIO_FOCUS_RETRY_MS = 5000L
        private const val MAX_FOCUS_RETRIES = 12
        private const val WAKELOCK_TIMEOUT_MS = 10 * 60 * 1000L // 10 min safety cap

        @Volatile
        private var sharedInstance: BatteryAlertController? = null

        fun getInstance(context: Context): BatteryAlertController {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: BatteryAlertController(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }

        fun stopActiveAlertIfAny() {
            sharedInstance?.stopAlert()
        }
    }
}
