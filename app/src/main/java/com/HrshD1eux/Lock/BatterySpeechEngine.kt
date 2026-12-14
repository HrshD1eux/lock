package com.HrshD1eux.Lock

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale
import java.util.UUID

data class VoiceOption(
    val voiceName: String,
    val displayLabel: String
)

/**
 * Manages a single Android TextToSpeech instance configured with USAGE_ALARM attributes.
 * Supports sequential polite English and Hindi announcements, selects calm offline voices
 * (preferring high-quality non-default / male variants when available), handles missing
 * language packs, and provides clean shutdown.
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
    private var selectedEnglishVoice: Voice? = null
    private var selectedHindiVoice: Voice? = null
    private var preferredEnglishVoiceName: String = ""
    private var preferredHindiVoiceName: String = ""

    fun initialize(
        preferredEnglishVoice: String = "",
        preferredHindiVoice: String = "",
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        synchronized(lock) {
            preferredEnglishVoiceName = preferredEnglishVoice
            preferredHindiVoiceName = preferredHindiVoice

            if (initState == InitState.READY) {
                tts?.let { applyVoices(it) }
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
                            engine.setSpeechRate(CALM_SPEECH_RATE)
                            engine.setPitch(WARM_PITCH)

                            applyVoices(engine)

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

    fun updatePreferredVoices(englishVoiceName: String, hindiVoiceName: String) {
        synchronized(lock) {
            preferredEnglishVoiceName = englishVoiceName
            preferredHindiVoiceName = hindiVoiceName
            if (initState == InitState.READY) {
                tts?.let { applyVoices(it) }
            }
        }
    }

    fun getVoiceOptions(language: AnnouncementLanguage): List<VoiceOption> {
        synchronized(lock) {
            val engine = tts ?: return emptyList()
            if (initState != InitState.READY) return emptyList()
            return buildVoiceOptions(engine, language)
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

            engine.setSpeechRate(CALM_SPEECH_RATE)
            engine.setPitch(WARM_PITCH)

            val voiceToUse = when (language) {
                AnnouncementLanguage.ENGLISH -> {
                    if (!isEnglishAvailable) return false
                    selectedEnglishVoice
                }
                AnnouncementLanguage.HINDI -> {
                    if (!isHindiAvailable) return false
                    selectedHindiVoice
                }
            }

            if (voiceToUse != null) {
                val voiceResult = engine.setVoice(voiceToUse)
                if (voiceResult == TextToSpeech.ERROR) {
                    applyFallbackLanguage(engine, language)
                }
            } else if (!applyFallbackLanguage(engine, language)) {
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

    private fun applyVoices(engine: TextToSpeech) {
        val enUsAvailable = isLocaleSupported(engine, Locale.US)
        val enInAvailable = isLocaleSupported(engine, LOCALE_EN_IN)
        val enGbAvailable = isLocaleSupported(engine, Locale.UK)
        val enGenericAvailable = isLocaleSupported(engine, Locale.ENGLISH)

        when {
            enInAvailable -> {
                englishLocale = LOCALE_EN_IN
                isEnglishAvailable = true
            }
            enUsAvailable -> {
                englishLocale = Locale.US
                isEnglishAvailable = true
            }
            enGbAvailable -> {
                englishLocale = Locale.UK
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

        selectedEnglishVoice = selectBestOfflineVoice(
            engine = engine,
            language = AnnouncementLanguage.ENGLISH,
            preferredVoiceName = preferredEnglishVoiceName
        )
        if (selectedEnglishVoice != null) {
            isEnglishAvailable = true
        }

        selectedHindiVoice = selectBestOfflineVoice(
            engine = engine,
            language = AnnouncementLanguage.HINDI,
            preferredVoiceName = preferredHindiVoiceName
        )
        if (selectedHindiVoice != null) {
            isHindiAvailable = true
        }

        if (selectedEnglishVoice != null) {
            engine.setVoice(selectedEnglishVoice)
        } else if (isEnglishAvailable) {
            engine.language = englishLocale
        }
    }

    private fun applyFallbackLanguage(
        engine: TextToSpeech,
        language: AnnouncementLanguage
    ): Boolean {
        val targetLocale = when (language) {
            AnnouncementLanguage.ENGLISH -> englishLocale
            AnnouncementLanguage.HINDI -> {
                if (isLocaleSupported(engine, LOCALE_HI_IN)) LOCALE_HI_IN else LOCALE_HI
            }
        }
        val result = engine.setLanguage(targetLocale)
        return result != TextToSpeech.LANG_MISSING_DATA &&
            result != TextToSpeech.LANG_NOT_SUPPORTED
    }

    private fun selectBestOfflineVoice(
        engine: TextToSpeech,
        language: AnnouncementLanguage,
        preferredVoiceName: String
    ): Voice? {
        val candidates = getOfflineVoicesForLanguage(engine, language)
        if (candidates.isEmpty()) return null

        if (preferredVoiceName.isNotBlank()) {
            candidates.firstOrNull { it.name == preferredVoiceName }?.let { return it }
        }

        val defaultVoiceName = try {
            engine.defaultVoice?.name
        } catch (_: Exception) {
            null
        }

        // Rank installed offline voices: prefer curated calm/male Google TTS codes, high quality,
        // and non-default variants so it switches away from the shrill default female voice.
        return candidates.maxByOrNull { voice ->
            var score = voice.quality * 10
            val lower = voice.name.lowercase(Locale.US)
            if (PREFERRED_CALM_CODES.any { code -> lower.contains("-$code-") || lower.contains("_${code}_") }) {
                score += 500
            }
            if (defaultVoiceName != null && voice.name != defaultVoiceName) {
                score += 150
            }
            if (language == AnnouncementLanguage.ENGLISH && voice.locale.country.equals("IN", ignoreCase = true)) {
                score += 40
            }
            score
        }
    }

    private fun buildVoiceOptions(
        engine: TextToSpeech,
        language: AnnouncementLanguage
    ): List<VoiceOption> {
        val voices = getOfflineVoicesForLanguage(engine, language)
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name })

        return voices.mapIndexed { index, voice ->
            val tag = extractShortVoiceTag(voice.name)
            val region = voice.locale.displayCountry.takeIf { it.isNotBlank() } ?: voice.locale.displayLanguage
            val hd = if (voice.quality >= Voice.QUALITY_HIGH) " • HD" else ""
            val label = "${index + 1}. $region ($tag)$hd"
            VoiceOption(voiceName = voice.name, displayLabel = label)
        }
    }

    private fun getOfflineVoicesForLanguage(
        engine: TextToSpeech,
        language: AnnouncementLanguage
    ): List<Voice> {
        val allVoices = try {
            engine.voices ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }

        val targetLangPrefix = when (language) {
            AnnouncementLanguage.ENGLISH -> "en"
            AnnouncementLanguage.HINDI -> "hi"
        }

        return allVoices.filter { voice ->
            val matchesLang = voice.locale?.language.equals(targetLangPrefix, ignoreCase = true)
            val offlineReady = !voice.isNetworkConnectionRequired
            val installed = !(voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) ?: false)
            matchesLang && offlineReady && installed
        }
    }

    private fun extractShortVoiceTag(voiceName: String): String {
        val tokens = voiceName.split('-', '_')
            .filter { it.isNotBlank() && it != "local" && it != "network" && it != "x" }
        return tokens.lastOrNull()?.uppercase(Locale.US) ?: voiceName
    }

    private fun shutdownInternal() {
        val engine = tts
        tts = null
        initState = InitState.UNINITIALIZED
        isEnglishAvailable = false
        isHindiAvailable = false
        selectedEnglishVoice = null
        selectedHindiVoice = null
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
        private const val CALM_SPEECH_RATE = 0.92f
        private const val WARM_PITCH = 0.96f

        private val LOCALE_EN_IN = Locale("en", "IN")
        private val LOCALE_HI_IN = Locale("hi", "IN")
        private val LOCALE_HI = Locale("hi")

        // Known Google TTS calm/male/studio offline voice variant codes
        private val PREFERRED_CALM_CODES = setOf(
            "iom", "iol", "tpd", "gbd", "end", "enc", "hid", "cfn"
        )

        fun formatAnnouncement(thresholdPercent: Int): String {
            return "Your battery has reached $thresholdPercent%. Please unplug your charger."
        }

        fun formatHindiAnnouncement(thresholdPercent: Int): String {
            return "आपके फोन की बैटरी $thresholdPercent प्रतिशत हो गई है। कृपया इसे चार्जिंग से हटा दीजिए।"
        }
    }
}
