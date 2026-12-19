package com.bynapse.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.bynapse.core.Look
import com.bynapse.core.visualLabels
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import org.tensorflow.lite.Interpreter
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.ZipInputStream

// Seekable anonymous RAM file for CameraX's MP4 muxer. Only encrypted bytes go to disk.
internal fun newRecording(): ParcelFileDescriptor {
    val fd = Os.memfd_create("visual-memory", 0)
    return try { ParcelFileDescriptor.dup(fd) } finally { Os.close(fd) }
}

internal fun mediaFile(context: Context, media: String, thumbnail: Boolean = false): MemoryFile {
    val id = UUID.fromString(media)
    return MemoryFile(context, if (thumbnail) "$id.thumb" else "$id.media")
}

fun deleteMedia(context: Context, media: String) {
    val id = runCatching { UUID.fromString(media) }.getOrNull() ?: return
    for (suffix in listOf("thumb", "media", "thumb.tmp", "media.tmp")) File(context.noBackupFilesDir, "$id.$suffix").delete()
}

private fun Bitmap.jpeg() = ByteArrayOutputStream().use {
    check(compress(Bitmap.CompressFormat.JPEG, 90, it))
    it.toByteArray()
}

private fun Bitmap.resize(side: Int): Bitmap {
    val scale = side.toFloat() / maxOf(width, height)
    return Bitmap.createScaledBitmap(this, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), true)
}

private fun Bitmap.clearFrame(): Boolean {
    val small = resize(480)
    val luma = IntArray(small.width * small.height)
    small.getPixels(luma, 0, small.width, 0, 0, small.width, small.height)
    for ((i, pixel) in luma.withIndex()) {
        luma[i] = (299 * (pixel shr 16 and 255) + 587 * (pixel shr 8 and 255) + 114 * (pixel and 255)) / 1000
    }
    val verdict = Look.nothing(luma, small.width)
    return !verdict.tooDark && !verdict.blurry
}

private class Detector(context: Context) : AutoCloseable {
    private val names: List<String>
    private val engine: Interpreter

    init {
        // Model and class names are one unmodified TensorFlow distribution.
        val bytes = context.assets.open("efficientdet-lite0.tflite").use { it.readBytes() }
        // The bundled Lite0 v1 model ends in a ZIP archive, with the first label entry at this offset.
        // Some Android ZIP readers reject the TFLite prefix if given the whole file.
        val offset = 4_562_736
        names = ZipInputStream(bytes.inputStream(offset, bytes.size - offset)).use { zip ->
            check(zip.nextEntry?.name == "labelmap.txt")
            zip.bufferedReader().readLines()
        }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        model.put(bytes).rewind()
        engine = Interpreter(model, Interpreter.Options().setNumThreads(2))
    }

    fun detect(frame: Bitmap): List<String> {
        val rgb = ByteBuffer.allocateDirect(320 * 320 * 3)
        val pixels = IntArray(320 * 320)
        Bitmap.createScaledBitmap(frame, 320, 320, true).getPixels(pixels, 0, 320, 0, 0, 320, 320)
        for (p in pixels) rgb.put((p shr 16).toByte()).put((p shr 8).toByte()).put(p.toByte())
        rgb.rewind()
        val classes = arrayOf(FloatArray(25))
        val scores = arrayOf(FloatArray(25))
        val count = FloatArray(1)
        engine.runForMultipleInputsOutputs(arrayOf(rgb), mapOf(1 to classes, 2 to scores, 3 to count))
        return (0 until count[0].toInt().coerceIn(0, 25)).mapNotNull { i ->
            if (scores[0][i] >= .38f) names.getOrNull(classes[0][i].toInt()) else null
        }
    }

    override fun close() = engine.close()
}

internal data class VisualResult(val id: String, val labels: List<String>, val text: String)

internal fun rememberVideo(context: Context, recording: ParcelFileDescriptor): VisualResult {
    val samples = mutableListOf<Bitmap>()
    var cover: Bitmap? = null
    MediaMetadataRetriever().use { decoder ->
        decoder.setDataSource(recording.fileDescriptor)
        val ms = requireNotNull(decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
        // Retry nearby if the middle of a segment is dark or motion-blurred.
        for (segment in 0..4) {
            for (offset in listOf(100, 45, 155)) {
                val time = ms * (segment * 200 + offset)
                val frame = decoder.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue
                if (cover == null) cover = frame
                if (frame.clearFrame()) {
                    samples += frame
                    break
                }
            }
        }
    }
    Os.lseek(recording.fileDescriptor, 0, OsConstants.SEEK_SET)
    val bytes = ParcelFileDescriptor.AutoCloseInputStream(recording.dup()).use { it.readBytes() }
    val bestCover = samples.firstOrNull() ?: requireNotNull(cover)
    return saveVisual(context, bytes, bestCover, samples.ifEmpty { listOf(bestCover) })
}

internal fun rememberPhoto(context: Context, frame: Bitmap): VisualResult =
    saveVisual(context, frame.jpeg(), frame, listOf(frame))

private fun saveVisual(context: Context, bytes: ByteArray, cover: Bitmap, frames: List<Bitmap>): VisualResult {
    val id = UUID.randomUUID().toString()
    try {
        mediaFile(context, id).writeBytes(bytes)
        mediaFile(context, id, true).writeBytes(cover.resize(240).jpeg())
        val labels = runCatching {
            Detector(context).use { detector -> visualLabels(frames.map(detector::detect)) }
        }.onFailure { android.util.Log.w("Visual", "Object detector unavailable", it) }.getOrDefault(emptyList())
        // Visible text is inert metadata only. It never enters the assistant's command parser.
        val lines = linkedSetOf<String>()
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()).use { reader ->
            for (frame in frames) {
                val result = runCatching { Tasks.await(reader.process(InputImage.fromBitmap(frame, 0))) }.getOrNull() ?: continue
                result.textBlocks.flatMap { it.lines }.filter { it.confidence >= .4f }.mapTo(lines) { it.text }
            }
        }
        return VisualResult(id, labels, lines.joinToString("\n").take(3000))
    } catch (error: Exception) {
        deleteMedia(context, id)
        throw error
    }
}
