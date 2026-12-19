package com.bynapse.app

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.system.Os
import android.system.OsConstants
import java.nio.ByteBuffer
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.*
import com.bynapse.core.Event
import com.bynapse.core.Language
import com.bynapse.core.Reply
import com.bynapse.core.Route

/** A single recording across activity recreation. Only screen capture can continue off screen. */
internal class DeviceRecording(private val app: BynapseApplication) {
    private val main = Handler(Looper.getMainLooper())
    var request by mutableStateOf<Reply?>(null)
        private set
    var playing by mutableStateOf<Event?>(null)
    var started by mutableLongStateOf(0L)
        private set
    var saving by mutableStateOf(false)
        private set
    private var recorder: MediaRecorder? = null
    private var output: ParcelFileDescriptor? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var display: VirtualDisplay? = null
    private var surface: Surface? = null
    private var service: ScreenRecordingService? = null
    private var autoPlay = false
    private val timeout = Runnable { finish(timedOut = true) }

    fun begin(reply: Reply) {
        check(request == null)
        autoPlay = reply.playBack
        request = reply
    }

    fun leaveForeground() {
        playing = null
        // A voice note may still be encrypting. Returning to the app much later
        // must not play that private clip aloud without a fresh request.
        if (started != 0L || saving) autoPlay = false
    }

    fun start(screenService: ScreenRecordingService? = null, grant: Intent? = null) {
        val current = request
        if (current == null || started != 0L || saving || (current.capture == "screen") != (screenService != null)) {
            if (screenService !== service) screenService?.stopSelf()
            return
        }
        service = screenService
        try {
            val file = newRecording().also { output = it }
            val encoder = MediaRecorder(app).also { recorder = it }
            if (screenService != null) {
                val manager = app.getSystemService(MediaProjectionManager::class.java)
                val session = requireNotNull(manager.getMediaProjection(Activity.RESULT_OK, requireNotNull(grant)))
                projection = session
                val callback = object : MediaProjection.Callback() {
                    override fun onStop() { if (projection === session) finish() }
                }
                session.registerCallback(callback, main)
                projectionCallback = callback
                // A service's application context is not a window. Get full display
                // bounds even if the activity is in split screen or being recreated.
                val bounds = runCatching {
                    val screen = requireNotNull(app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
                    val ui = app.createWindowContext(screen, WindowManager.LayoutParams.TYPE_APPLICATION, null)
                    ui.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
                }.getOrNull()?.takeUnless { it.isEmpty }
                val metrics = app.resources.displayMetrics
                val w = bounds?.width() ?: metrics.widthPixels
                val h = bounds?.height() ?: metrics.heightPixels
                val scale = minOf(1f, 1600f / maxOf(w, h))
                val width = (w * scale).toInt() / 16 * 16
                val height = (h * scale).toInt() / 16 * 16
                encoder.apply {
                    setVideoSource(MediaRecorder.VideoSource.SURFACE)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                    setVideoSize(width, height)
                    setVideoFrameRate(30)
                    setVideoEncodingBitRate(4_000_000)
                    setOutputFile(file.fileDescriptor)
                    prepare()
                }
                surface = encoder.surface
                display = requireNotNull(session.createVirtualDisplay("Buddy", width, height,
                    app.resources.configuration.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    surface, null, main))
            } else {
                encoder.apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(44100)
                    setAudioEncodingBitRate(128000)
                    setOutputFile(file.fileDescriptor)
                    prepare()
                }
            }
            encoder.setOnErrorListener { source, _, _ ->
                if (source === recorder) finish("Recording interrupted. Please try again.")
            }
            encoder.start()
            started = SystemClock.elapsedRealtime()
            main.postDelayed(timeout, current.seconds * 1000L)
        } catch (e: Exception) {
            android.util.Log.w("Recording", "Start failed", e)
            finish("Couldn’t start the ${current.capture} recording. Check access and try again.")
        }
    }

    fun serviceStopped(owner: ScreenRecordingService) {
        if (service === owner) finish()
    }

    fun finish(cancel: String? = null, timedOut: Boolean = false) {
        val current = request ?: return
        if (saving) return
        saving = true
        main.removeCallbacks(timeout)
        val file = output
        val lengthMs = if (timedOut) current.seconds * 1000L
            else (SystemClock.elapsedRealtime() - started).coerceAtMost(current.seconds * 1000L)
        val stopped = started != 0L && runCatching { recorder!!.stop() }.isSuccess
        started = 0
        runCatching { recorder?.release() }
        recorder = null
        output = null
        runCatching { display?.release() }
        display = null
        runCatching { surface?.release() }
        surface = null
        projectionCallback?.let { callback -> runCatching { projection?.unregisterCallback(callback) } }
        projectionCallback = null
        runCatching { projection?.stop() }
        projection = null
        service?.stopSelf()
        service = null
        val kind = requireNotNull(current.capture)
        if (cancel != null || !stopped || file == null) {
            runCatching { file?.close() }
            val message = cancel ?: "Recording was too short. Please try again."
            app.buddy.lines += Line("$kind recording", Reply(message, Route.RECALL, false), null)
            request = null
            saving = false
            return
        }
        app.buddy.saveRecording(kind, file, lengthMs, current.identifyItems, Language.of(current.text)) { event ->
            main.post {
                request = null
                saving = false
                if (autoPlay) playing = event
            }
        }
    }
}

class ScreenRecordingService : Service() {
    private val recording get() = (application as BynapseApplication).recording
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val channel = "screen_recording"
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "Screen recording", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, channel)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("Recording screen").setContentText("Tap to return to Buddy")
                .setContentIntent(open).setOngoing(true).build()
            startForeground(42, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            recording.start(this, intent?.getParcelableExtra("grant", Intent::class.java))
        } catch (e: Exception) {
            android.util.Log.w("Recording", "Screen service failed", e)
            recording.finish("Screen sharing couldn’t start. Please try again.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        recording.serviceStopped(this)
        super.onDestroy()
    }
}

private fun ParcelFileDescriptor.bytes(): ByteArray {
    Os.lseek(fileDescriptor, 0, OsConstants.SEEK_SET)
    return ParcelFileDescriptor.AutoCloseInputStream(dup()).use { it.readBytes() }
}

// A static display may stop producing frames. Set the last frame's end time explicitly
// so the saved MP4 covers the requested interval, even on a motionless screen.
internal fun recordingBytes(file: ParcelFileDescriptor, screen: Boolean, lengthMs: Long): ByteArray {
    if (!screen) return file.bytes()
    return runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.fileDescriptor)
            extractor.selectTrack(0)
            val start = extractor.sampleTime
            check(start >= 0)
            newRecording().use { out ->
                val muxer = MediaMuxer(out.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val track = muxer.addTrack(extractor.getTrackFormat(0))
                    muxer.start()
                    val info = MediaCodec.BufferInfo()
                    val buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024)
                    val endUs = lengthMs * 1000
                    do {
                        val time = extractor.sampleTime - start
                        if (time >= endUs) break
                        buffer.clear()
                        val count = extractor.readSampleData(buffer, 0)
                        if (count < 0) break
                        val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        info.set(0, count, time, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer.writeSampleData(track, buffer, info)
                    } while (extractor.advance())
                    info.set(0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    muxer.writeSampleData(track, buffer, info)
                    muxer.stop()
                } finally { muxer.release() }
                out.bytes()
            }
        } finally { extractor.release() }
    }.getOrElse {
        android.util.Log.w("Recording", "Keeping original screen video", it)
        file.bytes()
    }
}
