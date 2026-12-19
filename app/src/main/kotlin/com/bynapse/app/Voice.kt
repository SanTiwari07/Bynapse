package com.bynapse.app

import android.content.Context
import android.content.Intent
import android.icu.text.Transliterator
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.concurrent.Executors

/**
 * Speech to text that cannot upload audio. Uses createOnDeviceSpeechRecognizer only:
 * EXTRA_PREFER_OFFLINE is just a preference and may still send the microphone to a server.
 * Call from the main thread.
 */
class Ears(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private val main = Handler(Looper.getMainLooper())
    private var session = 0

    interface Listener {
        fun onPartial(text: String)
        fun onEndOfSpeech()
        fun onText(text: String)
        fun onError(message: String)
    }

    val available: Boolean get() = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /**
     * [hints] are words the user is likely to say, such as names from memory. They go only to the on-device recognizer.
     * [recording] replaces the microphone with 16 kHz mono PCM, for repeatable tests.
     */
    fun listen(languageTag: String, hints: List<String> = emptyList(), recording: ParcelFileDescriptor? = null, listener: Listener) {
        listenOnce(languageTag, hints, recording, listener, retryBusy = recording == null)
    }

    private fun listenOnce(languageTag: String, hints: List<String>, recording: ParcelFileDescriptor?,
                           listener: Listener, retryBusy: Boolean) {
        if (!available) return listener.onError("This phone has no on-device speech recognition")
        val request = intent(languageTag)
        if (hints.isNotEmpty()) request.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(hints))
        if (recording != null) {
            request.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, recording)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
        }
        val engine = recognizer ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also { recognizer = it }
        if (session > 0) engine.cancel()
        val mine = ++session
        engine.setRecognitionListener(object : RecognitionListener {
            // Some phones send the finished words as "partial" results and then an empty final one.
            private val finished = StringBuilder()
            private var current = ""
            private fun heard() = "$finished $current".trim()

            /** Ends this session once. Anything that arrives later, or after a cancel, is ignored. */
            private fun end(report: () -> Unit) {
                if (session != mine) return
                session++
                report()
            }
            private fun answer(text: String) = end { if (text.isNotEmpty()) listener.onText(text) else listener.onError(NOT_HEARD) }

            override fun onPartialResults(results: Bundle) {
                if (session != mine) return
                val text = text(results) ?: return
                if (results.getBoolean("final_result")) { finished.append(' ').append(text); current = "" } else current = text
                listener.onPartial(heard())
            }
            override fun onEndOfSpeech() {
                if (session != mine) return
                listener.onEndOfSpeech()
                // A partial transcript often has the wrong name or a truncated digit group.
                // Let the offline recognizer finalize those turns before acting on them.
                val transcript = heard()
                val wait = when {
                    // A complete, unambiguous capture can settle sooner. Keep the full
                    // window for possible secrets, partial numbers and corrections.
                    SIMPLE_CAPTURE.matches(transcript.trim()) -> CAPTURE_MS
                    PRECISE.containsMatchIn(transcript) -> FINAL_MS
                    else -> SETTLE_MS
                }
                main.postDelayed({
                    if (session == mine && heard().isNotEmpty()) {
                        val partial = heard()
                        answer(partial)
                        if (session == mine + 1) engine.cancel()
                    }
                }, wait)
            }
            override fun onResults(results: Bundle) = answer(text(results) ?: heard())
            override fun onError(error: Int) = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> answer(heard())
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> end {
                    if (retryBusy && heard().isBlank()) {
                        val ticket = session
                        main.postDelayed({
                            if (session == ticket) listenOnce(languageTag, hints, null, listener, retryBusy = false)
                        }, 650)
                    } else listener.onError(BUSY)
                }
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                    end { listener.onError("The offline $languageTag speech pack is not installed") }
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> end {
                    close()
                    listener.onError("The speech service restarted. Please try again")
                }
                else -> end { listener.onError("Speech error $error") }
            }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        runCatching { engine.startListening(request) }.onFailure {
            if (session == mine) {
                close()
                listener.onError("Speech recognition couldn’t start. Try again.")
            }
        }
        // Some recognizers end the audio session without delivering a result or error.
        // Re-arm hands-free instead of leaving the app stuck on Listening.
        main.postDelayed({
            if (session == mine) {
                cancel()
                listener.onError(NOT_HEARD)
            }
        }, 30_000L)
    }

    /** The user finished speaking. */
    fun finish() { recognizer?.stopListening() }

    fun cancel() {
        session++
        recognizer?.cancel()
    }

    fun close() {
        session++
        recognizer?.destroy()
        recognizer = null
    }

    /** Reports which offline language packs are ready, and asks the phone to fetch missing ones. */
    fun checkLanguages(tags: List<String>, onResult: (Map<String, String>) -> Unit) {
        if (!available) return onResult(tags.associateWith { "no on-device recognizer" })
        val checker = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        val found = mutableMapOf<String, String>()
        fun report(tag: String, state: String) {
            found[tag] = state
            if (found.size == tags.size) {
                checker.destroy()
                onResult(found)
            }
        }
        for (tag in tags) checker.checkRecognitionSupport(intent(tag), context.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) = report(tag, when (tag) {
                in support.installedOnDeviceLanguages -> "ready"
                in support.pendingOnDeviceLanguages -> "downloading"
                in support.supportedOnDeviceLanguages -> { checker.triggerModelDownload(intent(tag)); "download requested" }
                else -> "not supported"
            })
            override fun onError(error: Int) = report(tag, "check failed ($error)")
        })
    }

    private fun text(results: Bundle) =
        results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    private fun intent(tag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

    companion object {
        internal const val BUSY = "Speech recognition is busy. Please try again."
        private const val NOT_HEARD = "I didn't catch that"
        private const val SETTLE_MS = 250L
        private const val FINAL_MS = 1_300L
        private const val CAPTURE_MS = 650L
        private val SIMPLE_CAPTURE = Regex(
            """(?:(?:hey|hello) buddy[, ]+)?(?:(?:click|take|snap) (?:a |the )?(?:photo|picture)|""" +
                """(?:do|start|make) (?:a )?(?:voice|screen) recording(?: (?:of|for) (?:[1-9]|[12][0-9]|30) seconds?)?""" +
                """(?: and (?:play it back|identify all the items))?|record my (?:voice|screen))[.!?]?""", RegexOption.IGNORE_CASE,
        )
        private val PRECISE = Regex("""\b(?:pin|otp|password|passcode|meeting|appointment|unpack|pack|packed|record|recording|video|voice|screen|play|photo|picture|find|items?|objects?|पिन|पासवर्ड|मीटिंग|पैक|रिकॉर्डिंग|वीडियो|सामान)\b|\d[ -]?\d[ -]?\d""", RegexOption.IGNORE_CASE)
    }
}

/** Text to speech using only voices that are installed on the phone. */
class Mouth(context: Context, private val onSpeaking: (Boolean) -> Unit) {
    private val queued = mutableSetOf<String>()
    private var count = 0
    @Volatile var onFirstSound: (() -> Unit)? = null
    @Volatile private var ready = false
    private val engine: TextToSpeech = TextToSpeech(context, { status -> ready = status == TextToSpeech.SUCCESS; started() }, GOOGLE_TTS)
    private val voices by lazy {
        engine.voices.orEmpty().filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
    }

    private fun started() {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { if (id.startsWith("s")) { onFirstSound?.invoke(); onFirstSound = null } }
            override fun onDone(id: String) = finished(id)
            override fun onStop(id: String, interrupted: Boolean) = finished(id)
            @Deprecated("Deprecated in Java") override fun onError(id: String) = finished(id)
        })
        // Loading a voice takes about a second, so do it before the user is waiting.
        for (tag in listOf("hi-IN", "en-IN")) voiceFor(tag)?.let {
            engine.voice = it
            engine.speak("ok", TextToSpeech.QUEUE_ADD, Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0f) }, "warm-up")
        }
    }

    private fun finished(id: String) = synchronized(queued) { if (queued.remove(id) && queued.isEmpty()) onSpeaking(false) }

    private fun voiceFor(tag: String) = voices.firstOrNull { it.name == PREFERRED[tag] }
        ?: voices.filter { it.locale.toLanguageTag() == tag }.maxByOrNull { it.quality }

    /** Voice names by language, for the status line and for matching the cloud voice. */
    fun offlineVoices(): Map<String, List<String>> =
        if (!ready) emptyMap() else voices.filter { it.locale.country == "IN" }.groupBy({ it.locale.toLanguageTag() }, { it.name })

    private val latin by lazy { Transliterator.getInstance("Devanagari-Latin; Latin-ASCII") }

    /** [aside] is for "Let me check": it does not count as the first word of the reply. */
    fun say(sentence: String, aside: Boolean = false) {
        if (!ready || sentence.isBlank()) return
        val hindi = sentence.any { it in 'ऀ'..'ॿ' }
        // Keep Hindi text intact when only an offline English voice is available.
        val native = if (hindi) voiceFor("hi-IN") ?: voices.firstOrNull { it.locale.language == "hi" } else null
        val voice = native ?: voiceFor("en-IN") ?: voices.firstOrNull { it.locale.language == "en" } ?: return
        val spoken = if (hindi && native == null) runCatching {
            latin.transliterate(sentence)
        }.getOrDefault(sentence) else sentence
        if (engine.setVoice(voice) != TextToSpeech.SUCCESS) return
        val id = synchronized(queued) { "${if (aside) "aside" else "s"}${count++}".also { queued += it } }
        onSpeaking(true)
        if (engine.speak(spoken, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) finished(id)
    }

    fun hush() {
        engine.stop()
        synchronized(queued) { queued.clear() }
        onSpeaking(false)
    }
    fun close() = engine.shutdown()

    private companion object {
        const val GOOGLE_TTS = "com.google.android.tts"
        /** One male speaker in both languages, because Buddy says "rakhunga". Measured pitch: 128 and 137 Hz. */
        val PREFERRED = mapOf("hi-IN" to "hi-in-x-hid-local", "en-IN" to "en-in-x-end-local")
    }
}

/** Plays the cloud voice's 24 kHz audio as it arrives. */
class PcmPlayer(private val onFirstSound: () -> Unit, private val onSpeaking: (Boolean) -> Unit) {
    private val queue = Executors.newSingleThreadExecutor()
    private val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(RATE) // half a second
        .build()
    private var bytes = 0L
    @Volatile private var stopped = false
    val seconds: Double get() = bytes / 2.0 / RATE

    @Synchronized fun write(pcm: ByteArray) {
        if (stopped || queue.isShutdown || pcm.isEmpty()) return
        if (bytes == 0L) { track.play(); onFirstSound(); onSpeaking(true) }
        bytes += pcm.size
        queue.execute { if (!stopped) track.write(pcm, 0, pcm.size) }
    }

    @Synchronized fun finish() {
        if (queue.isShutdown) return
        queue.execute {
            try {
                if (!stopped && bytes > 0) {
                    val unplayed = bytes / 2 - track.playbackHeadPosition
                    track.stop()
                    Thread.sleep((unplayed * 1000 / RATE).coerceIn(0, 1_000))
                }
            } finally {
                track.release()
                onSpeaking(false)
            }
        }
        queue.shutdown()
    }

    fun hush() {
        stopped = true
        runCatching { track.pause(); track.flush() }
    }

    private companion object { const val RATE = 24_000 }
}
