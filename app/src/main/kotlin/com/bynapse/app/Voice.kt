package com.bynapse.app

import android.content.Context
import android.content.Intent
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
        engine.cancel()
        engine.setRecognitionListener(object : RecognitionListener {
            // Some phones send the finished words as "partial" results and then an empty final one.
            private val finished = StringBuilder()
            private var current = ""
            private var answered = false
            private fun heard() = "$finished $current".trim()

            private fun answer(text: String) {
                if (answered) return
                answered = true
                if (text.isNotEmpty()) listener.onText(text) else listener.onError(NOT_HEARD)
            }

            override fun onPartialResults(results: Bundle) {
                val text = text(results) ?: return
                if (results.getBoolean("final_result")) { finished.append(' ').append(text); current = "" } else current = text
                listener.onPartial(heard())
            }
            override fun onEndOfSpeech() {
                listener.onEndOfSpeech()
                // The final result takes about a second more and rarely changes the words already heard.
                main.postDelayed({ if (!answered && heard().isNotEmpty()) { answer(heard()); engine.cancel() } }, SETTLE_MS)
            }
            override fun onResults(results: Bundle) = answer(text(results) ?: heard())
            override fun onError(error: Int) = if (answered) Unit else when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> answer(heard())
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                    listener.onError("The offline $languageTag speech pack is not installed")
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                    close()
                    listener.onError("The speech service restarted. Please try again")
                }
                else -> listener.onError("Speech error $error")
            }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        engine.startListening(request)
    }

    /** The user finished speaking. */
    fun finish() { recognizer?.stopListening() }

    fun cancel() { recognizer?.cancel() }

    fun close() {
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

    private companion object {
        const val NOT_HEARD = "I didn't catch that"
        const val SETTLE_MS = 250L
    }
}

/** Text to speech using only voices that are installed on the phone. */
class Mouth(context: Context, private val onReady: () -> Unit) {
    @Volatile var onFirstSound: (() -> Unit)? = null
    private var ready = false
    private val engine: TextToSpeech = TextToSpeech(context, { status -> ready = status == TextToSpeech.SUCCESS; started() }, GOOGLE_TTS)
    private val voices by lazy {
        engine.voices.orEmpty().filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
    }

    private fun started() {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { if (id != "warm-up") { onFirstSound?.invoke(); onFirstSound = null } }
            override fun onDone(id: String) = Unit
            @Deprecated("Deprecated in Java") override fun onError(id: String) = Unit
        })
        // Loading a voice takes about a second, so do it before the user is waiting.
        for (tag in listOf("hi-IN", "en-IN")) voiceFor(tag)?.let {
            engine.voice = it
            engine.speak("ok", TextToSpeech.QUEUE_ADD, Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0f) }, "warm-up")
        }
        onReady()
    }

    private fun voiceFor(tag: String) = voices.firstOrNull { it.name == PREFERRED[tag] }
        ?: voices.filter { it.locale.toLanguageTag() == tag }.maxByOrNull { it.quality }

    /** Voice names by language, for the status line and for matching the cloud voice. */
    fun offlineVoices(): Map<String, List<String>> =
        if (!ready) emptyMap() else voices.filter { it.locale.country == "IN" }.groupBy({ it.locale.toLanguageTag() }, { it.name })

    fun say(sentence: String) {
        if (!ready || sentence.isBlank()) return
        val hindi = sentence.any { it in 'ऀ'..'ॿ' }
        engine.voice = voiceFor(if (hindi) "hi-IN" else "en-IN") ?: return
        engine.speak(sentence, TextToSpeech.QUEUE_ADD, null, sentence.hashCode().toString())
    }

    fun hush() { engine.stop() }
    fun close() = engine.shutdown()

    private companion object {
        const val GOOGLE_TTS = "com.google.android.tts"
        val PREFERRED = emptyMap<String, String>()
    }
}

/** Plays the cloud voice's 24 kHz audio as it arrives. */
class PcmPlayer(private val onFirstSound: () -> Unit) {
    private val queue = Executors.newSingleThreadExecutor()
    private val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(RATE) // half a second
        .build()
    private var bytes = 0L
    @Volatile private var stopped = false
    val seconds: Double get() = bytes / 2.0 / RATE

    fun write(pcm: ByteArray) {
        if (bytes == 0L) { track.play(); onFirstSound() }
        bytes += pcm.size
        queue.execute { if (!stopped) track.write(pcm, 0, pcm.size) }
    }

    fun finish() {
        queue.execute { if (!stopped) track.stop(); track.release() }
        queue.shutdown()
    }

    fun hush() {
        stopped = true
        runCatching { track.pause(); track.flush() }
    }

    private companion object { const val RATE = 24_000 }
}
