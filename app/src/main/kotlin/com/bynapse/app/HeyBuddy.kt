package com.bynapse.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.ParcelFileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Offline "Hey Buddy" wake-word detector backed by sherpa-onnx Zipformer KWS.
 * Audio stays in memory only: nothing is written to disk, logged, or sent over the network.
 */
class HeyBuddy(context: Context, private val streamCommand: Boolean = false, private val onWake: () -> Unit) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateLock = Any()
    private val nativeLock = Any()
    private val loadLatch = CountDownLatch(1)

    @Volatile private var spotter: KeywordSpotter? = null
    @Volatile private var closed = false
    private var wantListening = false
    private var session: Session? = null
    private var generation = 0L

    // The spotter decides a few hundred ms after the last syllable. A person who
    // doesn't pause has already begun the command by then. Reuse this recorder
    // and pass just that short tail and subsequent samples to the offline recognizer.
    val commandInput: ParcelFileDescriptor? get() = synchronized(stateLock) { session?.input }

    val available: Boolean get() = spotter != null && !closed

    init {
        thread(start = true, isDaemon = true, name = "HeyBuddy-Load") {
            val loaded = runCatching {
                KeywordSpotter(
                    assetManager = appContext.assets,
                    config = KeywordSpotterConfig(
                        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                        modelConfig = OnlineModelConfig(
                            transducer = OnlineTransducerModelConfig(
                                encoder = "$ASSET_DIR/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                                decoder = "$ASSET_DIR/decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                                joiner = "$ASSET_DIR/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                            ),
                            tokens = "$ASSET_DIR/tokens.txt",
                            numThreads = 1,
                            debug = false,
                            provider = "cpu",
                            modelType = "zipformer2",
                        ),
                        maxActivePaths = 4,
                        keywordsFile = "$ASSET_DIR/keywords.txt",
                        keywordsScore = KEYWORDS_SCORE,
                        keywordsThreshold = KEYWORDS_THRESHOLD,
                        numTrailingBlanks = 1,
                    ),
                )
            }.getOrNull()

            var shouldStart = false
            synchronized(stateLock) {
                if (closed) {
                    loaded?.release()
                } else {
                    spotter = loaded
                    shouldStart = loaded != null && wantListening && session == null
                }
            }
            loadLatch.countDown()
            if (shouldStart) launchCapture()
        }
    }

    fun start() {
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val startNow = synchronized(stateLock) {
            if (closed || session != null) return
            wantListening = true
            generation++
            spotter != null
        }
        if (startNow) launchCapture()
    }

    fun stop() {
        val current = synchronized(stateLock) {
            wantListening = false
            generation++
            session.also { session = null }
        } ?: return
        current.stopRecord()
        val worker = current.thread
        if (worker != null && worker !== Thread.currentThread()) {
            runCatching { worker.join(500) }
        }
        current.releaseRecord()
    }

    fun close() {
        val current = synchronized(stateLock) {
            if (closed) return
            closed = true
            wantListening = false
            generation++
            session.also { session = null }
        }
        if (current != null) {
            current.stopRecord()
            val worker = current.thread
            if (worker != null && worker !== Thread.currentThread()) {
                runCatching { worker.join(500) }
            }
            current.releaseRecord()
        }
        synchronized(nativeLock) {
            spotter?.release()
            spotter = null
        }
    }

    private fun launchCapture() {
        val record = openMic() ?: return retryIfRequested()
        val newSession = Session(record)
        val gen = synchronized(stateLock) {
            if (closed || !wantListening || session != null || spotter == null) {
                newSession.releaseRecord()
                return
            }
            session = newSession
            generation
        }

        newSession.thread = thread(start = true, isDaemon = true, name = "HeyBuddy-Mic") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var wakeDetected = false
            val tail = if (streamCommand) ShortArray(COMMAND_LEAD_SAMPLES) else null
            val shortBuf = ShortArray(CHUNK_SAMPLES)
            val floatBuf = FloatArray(CHUNK_SAMPLES)
            val agc = SlowAgc()
            var stream: OnlineStream? = null
            try {
                stream = synchronized(nativeLock) { spotter?.createStream() } ?: return@thread
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@thread

                var silentChunks = 0
                var chunks = 0
                while (newSession.active.get() && !closed) {
                    val read = record.read(shortBuf, 0, shortBuf.size, AudioRecord.READ_BLOCKING)
                    if (read <= 0 || !newSession.active.get() || closed) {
                        if (read < 0) break
                        continue
                    }
                    if (tail != null) {
                        tail.copyInto(tail, 0, read)
                        shortBuf.copyInto(tail, tail.size - read, 0, read)
                    }
                    var peak = 0
                    for (i in 0 until read) {
                        val s = shortBuf[i].toInt()
                        val a = abs(s)
                        if (a > peak) peak = a
                        floatBuf[i] = s * PCM_SCALE
                    }
                    agc.processInPlace(floatBuf, read)
                    val samples = if (read == floatBuf.size) floatBuf else floatBuf.copyOf(read)
                    val hit = synchronized(nativeLock) {
                        val kws = spotter ?: return@synchronized null
                        processChunk(kws, stream, samples)
                    }
                    if (hit != null) {
                        if (tail != null && !closed && newSession.active.get()) {
                            val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
                            if (pipe != null) {
                                val valid = synchronized(stateLock) {
                                    if (session !== newSession || closed || generation != gen) false
                                    else {
                                        wantListening = false
                                        newSession.input = pipe[0]
                                        true
                                    }
                                }
                                if (!valid) {
                                    pipe.forEach { it.close() }
                                    return@thread
                                }
                                mainHandler.post {
                                    if (synchronized(stateLock) { session === newSession && generation == gen && !closed }) onWake()
                                }
                                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { output ->
                                    val bytes = ByteBuffer.allocate(tail.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                                    fun write(samples: ShortArray, count: Int) {
                                        bytes.asShortBuffer().put(samples, 0, count)
                                        output.write(bytes.array(), 0, count * 2)
                                    }
                                    write(tail, tail.size)
                                    val deadline = SystemClock.elapsedRealtime() + 25_000L
                                    while (newSession.active.get() && !closed && SystemClock.elapsedRealtime() < deadline) {
                                        val count = record.read(shortBuf, 0, shortBuf.size, AudioRecord.READ_BLOCKING)
                                        if (count <= 0 || !newSession.active.get()) break
                                        write(shortBuf, count)
                                    }
                                }
                                return@thread
                            }
                        }
                        wakeDetected = true
                        if (BuildConfig.DEBUG) android.util.Log.d("HeyBuddy", "woke: $hit")
                        break
                    }
                    if (BuildConfig.DEBUG && ++chunks % 10 == 0) android.util.Log.d("HeyBuddy", "peak $peak")
                    if (peak < SILENCE_PEAK) {
                        if (++silentChunks == SILENCE_RESET_CHUNKS) {
                            synchronized(nativeLock) { spotter?.reset(stream) }
                            agc.reset()
                            silentChunks = 0
                        }
                    } else {
                        silentChunks = 0
                    }
                }
            } catch (_: Throwable) {
                // Mic unavailable, revoked, or preempted: exit quietly without crashing.
            } finally {
                // The fallback recognizer owns the mic itself if Android could not create a pipe.
                tail?.fill(0)
                newSession.releaseRecord()
                synchronized(nativeLock) {
                    runCatching { stream?.release() }
                }
                val fireWake = synchronized(stateLock) {
                    val stillCurrent = session === newSession
                    if (stillCurrent) {
                        session = null
                        if (wakeDetected) wantListening = false
                    }
                    wakeDetected && stillCurrent && !closed && generation == gen
                }
                if (!wakeDetected) retryIfRequested()
                if (fireWake) {
                    mainHandler.post {
                        val valid = synchronized(stateLock) { !closed && generation == gen }
                        if (valid) onWake()
                    }
                }
            }
        }
    }

    // A preempted microphone used to leave hands-free visibly on but permanently silent.
    // Stop, backgrounding and a new request all invalidate the pending retry.
    private fun retryIfRequested() {
        val ticket = synchronized(stateLock) {
            if (closed || !wantListening || session != null) return
            generation
        }
        mainHandler.postDelayed({
            val retry = synchronized(stateLock) {
                !closed && wantListening && session == null && generation == ticket
            }
            if (retry && appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                launchCapture()
        }, 1000L)
    }

    private fun openMic(): AudioRecord? {
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBytes <= 0) return null
        val bufBytes = maxOf(minBytes, CHUNK_SAMPLES * 2 * 4)
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val rec = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes,
                )
            }.getOrNull() ?: continue
            if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
            runCatching { rec.release() }
        }
        return null
    }

    private fun processChunk(kws: KeywordSpotter, stream: OnlineStream, samples: FloatArray): String? {
        stream.acceptWaveform(samples, SAMPLE_RATE)
        while (kws.isReady(stream)) {
            kws.decode(stream)
            val kw = kws.getResult(stream).keyword
            if (kw.isNotEmpty()) {
                kws.reset(stream)
                return kw
            }
        }
        return null
    }

    /** Debug/test helper: waits for background model initialization to finish. */
    internal fun awaitReady(timeoutMs: Long = 10_000): Boolean {
        runCatching { loadLatch.await(timeoutMs, TimeUnit.MILLISECONDS) }
        return available
    }

    internal data class Detection(val keyword: String, val endSample: Long, val decodeMs: Long)

    /**
     * Debug/test helper: feeds 16 kHz mono 16-bit PCM through the exact same chunking and
     * decoding path used by the live microphone loop.
     */
    internal fun detectPcm(pcm16Le: ShortArray): List<Detection> {
        if (!awaitReady()) return emptyList()
        val hits = mutableListOf<Detection>()
        val floatBuf = FloatArray(CHUNK_SAMPLES)
        val agc = SlowAgc()
        synchronized(nativeLock) {
            val kws = spotter ?: return emptyList()
            val stream = kws.createStream()
            try {
                var offset = 0
                var totalDecodeNs = 0L
                while (offset < pcm16Le.size) {
                    val count = minOf(CHUNK_SAMPLES, pcm16Le.size - offset)
                    for (i in 0 until count) floatBuf[i] = pcm16Le[offset + i] * PCM_SCALE
                    agc.processInPlace(floatBuf, count)
                    val samples = if (count == floatBuf.size) floatBuf else floatBuf.copyOf(count)
                    val t0 = SystemClock.elapsedRealtimeNanos()
                    val hit = processChunk(kws, stream, samples)
                    totalDecodeNs += SystemClock.elapsedRealtimeNanos() - t0
                    offset += count
                    if (hit != null) {
                        hits += Detection(hit, offset.toLong(), totalDecodeNs / 1_000_000L)
                    }
                }
                // Trailing silence flushes numTrailingBlanks for clips that end immediately after speech.
                val tail = FloatArray(CHUNK_SAMPLES)
                repeat(4) {
                    val t0 = SystemClock.elapsedRealtimeNanos()
                    val hit = processChunk(kws, stream, tail)
                    totalDecodeNs += SystemClock.elapsedRealtimeNanos() - t0
                    if (hit != null) {
                        hits += Detection(hit, pcm16Le.size.toLong(), totalDecodeNs / 1_000_000L)
                    }
                }
            } finally {
                stream.release()
            }
        }
        return hits
    }

    private class Session(val record: AudioRecord) {
        val active = AtomicBoolean(true)
        private val released = AtomicBoolean(false)
        @Volatile var thread: Thread? = null
        @Volatile var input: ParcelFileDescriptor? = null

        fun stopRecord() {
            active.set(false)
            runCatching { input?.close() }
            runCatching { record.stop() }
        }

        fun releaseRecord() {
            if (released.compareAndSet(false, true)) {
                runCatching { input?.close() }
                runCatching { record.stop() }
                runCatching { record.release() }
            }
        }
    }

    private class SlowAgc(
        private val targetPeak: Float = AGC_TARGET_PEAK,
        private val maxGain: Float = AGC_MAX_GAIN,
    ) {
        private var env = 0.05f
        private var gain = 1.0f

        fun reset() {
            env = 0.05f
            gain = 1.0f
        }

        fun processInPlace(samples: FloatArray, count: Int) {
            var pk = 0f
            for (i in 0 until count) {
                val a = abs(samples[i])
                if (a > pk) pk = a
            }
            env = if (pk > env) 0.6f * pk + 0.4f * env else 0.08f * pk + 0.92f * env
            val desired = if (env > 0.004f) (targetPeak / env).coerceIn(1.0f, maxGain) else 1.0f
            gain = 0.25f * desired + 0.75f * gain
            val effGain = if (pk > 1e-6f) minOf(gain, 0.95f / pk) else gain
            if (effGain != 1.0f) {
                for (i in 0 until count) {
                    samples[i] = (samples[i] * effGain).coerceIn(-0.98f, 0.98f)
                }
            }
        }
    }

    internal companion object {
        const val COMMAND_LEAD_SAMPLES = 10_400 // 650 ms of 16 kHz mono PCM, memory only
        const val ASSET_DIR = "kws"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600 // 100 ms chunks -> low CPU wakeups & fast response
        const val PCM_SCALE = 1f / 32768f
        const val SILENCE_PEAK = 200
        const val SILENCE_RESET_CHUNKS = 80 // 8 s of silence
        const val AGC_TARGET_PEAK = 0.30f
        const val AGC_MAX_GAIN = 8.0f
        const val KEYWORDS_SCORE = 1.5f
        const val KEYWORDS_THRESHOLD = 0.25f
    }
}
