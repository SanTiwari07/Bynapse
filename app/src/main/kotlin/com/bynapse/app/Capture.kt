package com.bynapse.app

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bynapse.app.ui.Mint
import com.bynapse.app.ui.Navy
import kotlinx.coroutines.*

// Analysis outlives the preview so the user can keep talking while OCR completes.
private val analysis = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

@Composable
fun Capture(video: Boolean, duration: Int, onClose: () -> Unit, onSaved: (media: String, labels: List<String>, ocr: String) -> Unit,
            analysing: (Boolean) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val owner = LocalLifecycleOwner.current
    val main = ContextCompat.getMainExecutor(context)
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var seconds by remember { mutableIntStateOf(duration) }
    var started by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(2) }
    val scope = rememberCoroutineScope()
    var closed by remember { mutableStateOf(false) }
    fun dismiss() {
        if (closed) return
        closed = true
        recording?.stop()
        onClose()
    }
    fun failed() {
        if (!closed) {
            Toast.makeText(app, "Camera unavailable. Check camera access and try again.", Toast.LENGTH_LONG).show()
            dismiss()
        }
    }
    fun process(block: () -> VisualResult) {
        analysing(true)
        dismiss()
        Toast.makeText(app, "Analysing on this phone…", Toast.LENGTH_SHORT).show()
        analysis.launch {
            val result = runCatching(block).onFailure { android.util.Log.w("Visual", "Cannot save capture", it) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (result == null) {
                    analysing(false)
                    Toast.makeText(app, "Couldn’t save. Please try again.", Toast.LENGTH_LONG).show()
                }
                else {
                    onSaved(result.id, result.labels, result.text)
                }
            }
        }
    }

    BackHandler { dismiss() }
    DisposableEffect(view, owner, video) {
        val provider = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val photo = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
        val movie = if (!video) null else VideoCapture.withOutput(Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)))
            .setTargetVideoEncodingBitRate(4_000_000).build())
        provider.addListener({
            if (closed) return@addListener
            var pending: ParcelFileDescriptor? = null
            try {
                val camera = provider.get()
                if (movie != null) {
                    camera.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, movie)
                    val data = newRecording()
                    pending = data
                    val options = FileDescriptorOutputOptions.Builder(data).apply { setDurationLimitMillis(duration * 1000L) }.build()
                    // Deliberately silent. Never contend for the wake listener's microphone.
                    recording = movie.output.prepareRecording(context, options).start(main) { event ->
                        seconds = (duration - event.recordingStats.recordedDurationNanos / 1_000_000_000).toInt().coerceAtLeast(0)
                        when (event) {
                            is VideoRecordEvent.Start -> started = true
                            is VideoRecordEvent.Finalize -> {
                                recording = null
                                if (closed) data.close()
                                else if (event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED) {
                                    android.util.Log.w("Visual", "Recorder failed: ${event.error}", event.cause)
                                    data.close()
                                    failed()
                                } else process { data.use { rememberVideo(app, it) } }
                            }
                        }
                    }
                } else {
                    camera.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, photo)
                    val callback = object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val frame = runCatching {
                                image.use {
                                    val matrix = Matrix().apply { postRotate(it.imageInfo.rotationDegrees.toFloat()) }
                                    Bitmap.createBitmap(it.toBitmap(), 0, 0, it.width, it.height, matrix, true)
                                }
                            }.getOrNull()
                            main.execute {
                                if (!closed && frame != null) process { rememberPhoto(app, frame) }
                                else if (!closed) failed()
                            }
                        }
                        override fun onError(exception: ImageCaptureException) = main.execute { failed() }
                    }
                    // Give the preview and autofocus time to settle, and the user time to frame the items.
                    scope.launch {
                        while (!closed && countdown > 0) {
                            delay(1000)
                            countdown--
                        }
                        if (!closed) runCatching { photo.takePicture(Dispatchers.IO.asExecutor(), callback) }
                            .onFailure { failed() }
                    }
                }
            } catch (error: Exception) {
                android.util.Log.w("Visual", "Camera could not start", error)
                pending?.close()
                failed()
            }
        }, main)
        onDispose {
            closed = true
            recording?.stop()
            if (provider.isDone) runCatching { provider.get().unbind(preview, movie ?: photo) }
        }
    }
    Column(Modifier.fillMaxSize().background(Navy).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (video) "Video memory" else "Remember photo", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(16.dp))
        Box(Modifier.weight(1f).clip(RoundedCornerShape(24.dp))) {
            AndroidView({ view }, Modifier.fillMaxSize())
            Text(when {
                !video && countdown > 0 -> "Hold steady   ·   $countdown"
                !video -> "Capturing photo…"
                started -> "●  REC   ${seconds}s   ·   Silent"
                else -> "Starting camera…"
            }, Modifier.align(Alignment.TopCenter).padding(16.dp).background(Navy.copy(.86f), RoundedCornerShape(24.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp), color = if (started) Color(0xffff8d91) else Mint)
        }
        Spacer(Modifier.height(16.dp))
        Text(if (video) "Move slowly. Hold each item in view for a moment." else "Keep the items well lit and separated.",
            color = Mint, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedButton(onClick = { dismiss() }) { Text("Cancel") }
            if (video) Button(onClick = { recording?.stop() }, enabled = started && seconds < duration) { Text("Stop early") }
        }
    }
}
