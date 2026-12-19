package com.bynapse.app

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.bynapse.core.Look
import com.bynapse.core.SceneText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions

/** Reads printed Hindi and English on the phone. Pictures are not saved or uploaded. */
class Eyes(private val context: Context) {
    // This model is bundled in the app and reads both Devanagari and Latin script.
    private val reader = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    private val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()

    private var generation = 0
    private var active: Pair<ProcessCameraProvider, Preview>? = null

    fun open(owner: LifecycleOwner, view: PreviewView, onFailure: () -> Unit = {}) {
        close()
        val id = generation
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (id != generation) return@addListener
            runCatching {
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val provider = future.get()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                active = provider to preview
            }.onFailure { onFailure() }
        }, ContextCompat.getMainExecutor(context))
    }

    fun close() {
        generation++
        active?.let { (provider, preview) -> runCatching { provider.unbind(preview, capture) } }
        active = null
    }

    fun look(onResult: (Look) -> Unit) = capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
        override fun onCaptureSuccess(image: ImageProxy) {
            val picture = runCatching {
                image.use {
                    Bitmap.createBitmap(it.toBitmap(), 0, 0, it.width, it.height, Matrix().apply { postRotate(it.imageInfo.rotationDegrees.toFloat()) }, true)
                }
            }.getOrNull() ?: return onResult(Look.Nothing(tooDark = false, blurry = false))
            read(picture, onResult)
        }
        override fun onError(exception: ImageCaptureException) = onResult(Look.Nothing(tooDark = false, blurry = false))
    })

    fun read(picture: Bitmap, onResult: (Look) -> Unit) {
        reader.process(InputImage.fromBitmap(picture, 0)).addOnCompleteListener { task ->
            val lines = task.takeIf { it.isSuccessful }?.result?.textBlocks.orEmpty().flatMap { it.lines }
                .filter { it.confidence >= 0.4f }.joinToString(". ") { it.text }
            onResult(if (lines.isNotBlank()) Look.Text(SceneText(lines)) else Look.nothing(luma(picture), LUMA_WIDTH))
        }
    }

    private fun luma(picture: Bitmap): IntArray {
        val small = picture.scale(LUMA_WIDTH, (LUMA_WIDTH * picture.height / picture.width).coerceAtLeast(1))
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        return IntArray(pixels.size) { i -> pixels[i].let { (299 * (it shr 16 and 255) + 587 * (it shr 8 and 255) + 114 * (it and 255)) / 1000 } }
    }

    private companion object { const val LUMA_WIDTH = 480 }
}
