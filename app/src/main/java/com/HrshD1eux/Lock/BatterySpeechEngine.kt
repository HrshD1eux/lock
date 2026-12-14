package com.HrshD1eux.Lock

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Manages a single Android TextToSpeech instance configured with USAGE_ALARM attributes.
 * Supports sequential English and Hindi announcements, handles asynchronous initialization,
 * missing language packs, utterance completion, and clean shutdown.
 */
class BatterySpeechEngine(private val context: Context) {

    enum class InitState {
        UNINITIALIZED,
        INITIALIZING,
        READY,
        FAILED
    }

    enum class AnnouncementLanguage {
        ENGLISH,
        HINDI
    }

    private val lock = Any()
    private var tts: TextToSpeech? = null

    @Volatile
    var initState: InitState = InitState.UNINITIALIZED
        private set

    @Volatile
    var isEnglishAvailable: Boolean = false
        private set

    @Volatile
    var isHindiAvailable: Boolean = false
        private set

    private var englishLocale: Locale = Locale.US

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

                            val enUsAvailable = isLocaleSupported(engine, Locale.US)
                            val enInAvailable = isLocaleSupported(engine, LOCALE_EN_IN)
                            val enGenericAvailable = isLocaleSupported(engine, Locale.ENGLISH)

                            when {
                                enUsAvailable -> {
                                    englishLocale = Locale.US
                                    isEnglishAvailable = true
                                }
                                enInAvailable -> {
                                    englishLocale = LOCALE_EN_IN
                                    isEnglishAvailable = true
                                }
                                enGenericAvailable -> {
                                    englishLocale = Locale.ENGLISH
                                    isEnglishAvailable = true
                                }
                                else -> {
                                    isEnglishAvailable = false
                                }
                            }

                            isHindiAvailable = isLocaleSupported(engine, LOCALE_HI_IN) ||
                                isLocaleSupported(engine, LOCALE_HI)

                            if (isEnglishAvailable) {
                                engine.language = englishLocale
                            } else if (isHindiAvailable) {
                                engine.language = if (isLocaleSupported(engine, LOCALE_HI_IN)) {
                                    LOCALE_HI_IN
                                } else {
                                    LOCALE_HI
                                }
                            }

                            success = isEnglishAvailable || isHindiAvailable
                            initState = if (success) InitState.READY else InitState.FAILED
                        } else {
                            isEnglishAvailable = false
                            isHindiAvailable = false
                            initState = InitState.FAILED
                        }
                    }
                    onComplete?.invoke(success)
                }
            } catch (e: Exception) {
                Log.w(TAG, "TextToSpeech instantiation failed: ${e.message}")
                isEnglishAvailable = false
                isHindiAvailable = false
                initState = InitState.FAILED
                onComplete?.invoke(false)
            }
        }
    }

    fun speak(
        message: String,
        language: AnnouncementLanguage = AnnouncementLanguage.ENGLISH,
        onDone: () -> Unit,
        onError: () -> Unit
    ): Boolean {
        synchronized(lock) {
            val engine = tts
            if (engine == null || initState != InitState.READY) {
                return false
            }

            val targetLocale = when (language) {
                AnnouncementLanguage.ENGLISH -> {
                    if (!isEnglishAvailable) return false
                    englishLocale
                }
                AnnouncementLanguage.HINDI -> {
                    if (!isHindiAvailable) return false
                    if (isLocaleSupported(engine, LOCALE_HI_IN)) LOCALE_HI_IN else LOCALE_HI
                }
            }

            val langSetResult = engine.setLanguage(targetLocale)
            if (langSetResult == TextToSpeech.LANG_MISSING_DATA ||
                langSetResult == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                Log.w(TAG, "TTS language unavailable for $targetLocale: code=$langSetResult")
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
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM)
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
        isEnglishAvailable = false
        isHindiAvailable = false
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

    private fun isLocaleSupported(engine: TextToSpeech, locale: Locale): Boolean {
        return try {
            val availability = engine.isLanguageAvailable(locale)
            availability >= TextToSpeech.LANG_AVAILABLE
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val TAG = "BatterySpeechEngine"
        private val LOCALE_EN_IN = Locale("en", "IN")
        private val LOCALE_HI_IN = Locale("hi", "IN")
        private val LOCALE_HI = Locale("hi")

        fun formatAnnouncement(thresholdPercent: Int): String {
            return "Battery reached $thresholdPercent%. Unplug it!"
        }

        fun formatHindiAnnouncement(thresholdPercent: Int): String {
            return "फोन की बैटरी $thresholdPercent प्रतिशत हो गई है, इसको चार्जिंग से हटा दो!"
        }
    }
}
