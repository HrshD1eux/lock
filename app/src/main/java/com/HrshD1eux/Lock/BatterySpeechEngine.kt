package com.HrshD1eux.Lock

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Manages a single Android TextToSpeech instance configured with USAGE_ALARM attributes.
 * Handles asynchronous initialization, failures, utterance completion, and clean shutdown.
 */
class BatterySpeechEngine(private val context: Context) {

    enum class InitState {
        UNINITIALIZED,
        INITIALIZING,
        READY,
        FAILED
    }

    private val lock = Any()
    private var tts: TextToSpeech? = null
    @Volatile
    var initState: InitState = InitState.UNINITIALIZED
        private set

    fun initialize(onComplete: ((Boolean) -> Unit)? = null) {
        synchronized(lock) {
            if (initState == InitState.READY) {
                onComplete?.invoke(true)
                return
            }
            if (initState == InitState.INITIALIZING) {
                return
            }

            shutdownInternal()
            initState = InitState.INITIALIZING

            try {
                tts = TextToSpeech(context.applicationContext) { status ->
                    var success = false
                    synchronized(lock) {
                        val engine = tts
                        if (status == TextToSpeech.SUCCESS && engine != null) {
                            val alarmAttributes = AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                            engine.setAudioAttributes(alarmAttributes)

                            val langResult = engine.setLanguage(Locale.getDefault())
                            if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                                langResult == TextToSpeech.LANG_NOT_SUPPORTED
                            ) {
                                // Fallback to US English if device locale data is unavailable
                                val fallbackResult = engine.setLanguage(Locale.US)
                                success = fallbackResult != TextToSpeech.LANG_MISSING_DATA &&
                                    fallbackResult != TextToSpeech.LANG_NOT_SUPPORTED
                            } else {
                                success = true
                            }

                            initState = if (success) InitState.READY else InitState.FAILED
                        } else {
                            initState = InitState.FAILED
                        }
                    }
                    onComplete?.invoke(success)
                }
            } catch (e: Exception) {
                Log.w(TAG, "TextToSpeech instantiation failed: ${e.message}")
                initState = InitState.FAILED
                onComplete?.invoke(false)
            }
        }
    }

    fun speak(
        message: String,
        onDone: () -> Unit,
        onError: () -> Unit
    ): Boolean {
        synchronized(lock) {
            val engine = tts
            if (engine == null || initState != InitState.READY) {
                return false
            }

            val utteranceId = UUID.randomUUID().toString()
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    // No-op
                }

                override fun onDone(id: String?) {
                    if (id == utteranceId) {
                        onDone()
                    }
                }

                @Deprecated("Deprecated in API 21")
                override fun onError(id: String?) {
                    if (id == utteranceId) {
                        onError()
                    }
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId) {
                        onError()
                    }
                }

                override fun onStop(id: String?, interrupted: Boolean) {
                    // Handled by caller stopping controller
                }
            })

            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_ALARM)
            }
            val result = engine.speak(message, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            return result == TextToSpeech.SUCCESS
        }
    }

    fun stop() {
        synchronized(lock) {
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
        }
    }

    fun shutdown() {
        synchronized(lock) {
            shutdownInternal()
        }
    }

    private fun shutdownInternal() {
        val engine = tts
        tts = null
        initState = InitState.UNINITIALIZED
        if (engine != null) {
            try {
                engine.stop()
            } catch (_: Exception) {
            }
            try {
                engine.shutdown()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val TAG = "BatterySpeechEngine"

        fun formatAnnouncement(thresholdPercent: Int): String {
            return "Battery reached $thresholdPercent%. Unplug it!"
        }
    }
}
