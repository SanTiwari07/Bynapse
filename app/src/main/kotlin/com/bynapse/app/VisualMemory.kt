package com.bynapse.app

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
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
    return this.scale((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
}

internal fun Bitmap.clearFrame(): Boolean {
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
    private val rgb = ByteBuffer.allocateDirect(320 * 320 * 3)
    private val pixels = IntArray(320 * 320)
    private val input = createBitmap(320, 320)
    private val canvas = Canvas(input)
    private val target = Rect(0, 0, 320, 320)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val boxes = arrayOf(Array(25) { FloatArray(4) })
    private val classes = arrayOf(FloatArray(25))
    private val scores = arrayOf(FloatArray(25))
    private val count = FloatArray(1)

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

    private data class Detection(val name: String, val score: Float, val bounds: RectF) {
        fun overlaps(other: Detection): Boolean {
            val overlap = RectF(bounds)
            if (!overlap.intersect(other.bounds)) return false
            val area = overlap.width() * overlap.height()
            val union = bounds.width() * bounds.height() +
                other.bounds.width() * other.bounds.height() - area
            return area > .60f * union
        }
    }

    fun detect(frame: Bitmap, detailed: Boolean): Map<String, Float> {
        val w = frame.width
        val h = frame.height
        val found = mutableListOf<Detection>()
        infer(frame, Rect(0, 0, w, h), .38f, found)
        // A tall camera frame squeezed into a square can turn a bottle into a vase.
        // Preserve proportions in the centre. The centre pass keeps the object
        // the user is aiming at intact when the edge tiles cut through it.
        val side = minOf(w, h)
        if (detailed && side >= 320) {
            val x0 = (w - side) / 2
            val y0 = (h - side) / 2
            if (w != h) infer(frame, Rect(x0, y0, x0 + side, y0 + side), .40f, found)
            // Keep the wider context of standard photos for small items near edges.
            // For wide-screen video limit distortion with overlapping square crops.
            val wide = maxOf(w, h) * 2 > side * 3
            val width = if (wide) side else w * 2 / 3
            val height = if (wide) side else h * 2 / 3
            for (x in setOf(0, w - width)) for (y in setOf(0, h - height)) {
                infer(frame, Rect(x, y, x + width, y + height), .52f, found)
            }
        }
        // Across overlapping views of one frame, keep only the strongest label
        // for the same physical region. Do not merge items merely sharing a class.
        val kept = mutableListOf<Detection>()
        for (detection in found.sortedByDescending { it.score }) {
            if (kept.none { it.overlaps(detection) }) kept += detection
        }
        return kept.groupBy { it.name }.mapValues { (_, items) -> items.maxOf { it.score } }
    }

    private fun infer(frame: Bitmap, source: Rect, threshold: Float, found: MutableList<Detection>) {
        canvas.drawBitmap(frame, source, target, paint)
        input.getPixels(pixels, 0, 320, 0, 0, 320, 320)
        rgb.clear()
        for (p in pixels) rgb.put((p shr 16).toByte()).put((p shr 8).toByte()).put(p.toByte())
        rgb.rewind()
        engine.runForMultipleInputsOutputs(arrayOf(rgb), mapOf(0 to boxes, 1 to classes, 2 to scores, 3 to count))
        for (i in 0 until count[0].toInt().coerceIn(0, 25)) {
            val name = names.getOrNull(classes[0][i].toInt()) ?: continue
            val score = scores[0][i]
            if (score < threshold || name == "???") continue
            // EfficientDet returns normalised top, left, bottom, right in crop coordinates.
            val box = boxes[0][i]
            val bounds = RectF(
                source.left + box[1] * source.width(), source.top + box[0] * source.height(),
                source.left + box[3] * source.width(), source.top + box[2] * source.height(),
            )
            if (!bounds.isEmpty) found += Detection(name, score, bounds)
        }
    }

    override fun close() = engine.close()
}

internal data class VisualResult(val id: String, val labels: List<String>, val text: String)

private fun labelsFor(detected: List<Map<String, Float>>): List<String> {
    // A low confidence guess on just one video frame is often motion noise.
    // Keep strong, fleeting observations and any weaker ones seen twice.
    val appearances = detected.flatMap { it.keys }.groupingBy { it }.eachCount()
    return visualLabels(detected.map { frame ->
        frame.filter { (name, score) ->
            detected.size < 3 || score >= .55f || appearances.getValue(name) >= 2
        }.keys.toList()
    })
}

// Screen recordings stay private. Only run the local object detector on an explicit
// request. Do not OCR screen contents or send any pixels to a model service.
internal fun screenItems(context: Context, recording: ParcelFileDescriptor): List<String> {
    // On a 30-second clip, ten equally spaced frames could miss a whole screen
    // shown for two seconds. Decode at least once per second and retain only
    // the scores, not thirty full bitmaps alongside the model and MP4.
    val detected = mutableListOf<Map<String, Float>>()
    Detector(context).use { detector ->
        videoFrames(recording, screen = true) { frame, index, count ->
            detected += detector.detect(frame, index == 0 || index == count / 2 || index == count - 1)
        }
    }
    return labelsFor(detected)
}

internal fun rememberVideo(context: Context, recording: ParcelFileDescriptor): VisualResult {
    Os.lseek(recording.fileDescriptor, 0, OsConstants.SEEK_SET)
    val bytes = ParcelFileDescriptor.AutoCloseInputStream(recording.dup()).use { it.readBytes() }
    return saveVisual(context, bytes) { consume ->
        videoFrames(recording, screen = false, accept = consume)
    }
}

private fun videoFrames(recording: ParcelFileDescriptor, screen: Boolean, accept: (Bitmap, Int, Int) -> Unit) {
    var sampled = false
    var cover: Bitmap? = null
    MediaMetadataRetriever().use { decoder ->
        decoder.setDataSource(recording.fileDescriptor)
        val ms = requireNotNull(decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
        // Retry nearby if the middle of a segment is dark or motion-blurred.
        val segments = ((ms + 999) / 1000).coerceIn(3L, 30L).toInt()
        for (segment in 0 until segments) {
            for (offset in listOf(50, 22, 78)) {
                val timeUs = ms * 10 * (segment * 100 + offset) / segments
                val frame = decoder.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, 960, 960) ?: continue
                if (screen || frame.clearFrame()) {
                    cover?.recycle()
                    cover = null
                    try {
                        accept(frame, segment, segments)
                        sampled = true
                    } finally {
                        frame.recycle()
                    }
                    break
                } else if (!sampled && cover == null) cover = frame
                else frame.recycle()
            }
        }
    }
    if (!sampled) {
        val fallback = requireNotNull(cover)
        try { accept(fallback, 0, 1) } finally { fallback.recycle() }
    }
}

internal fun rememberPhoto(context: Context, frame: Bitmap): VisualResult =
    saveVisual(context, frame.jpeg()) { consume -> consume(frame, 0, 1) }

/** Write the encrypted original first. A missing detector, decoder, thumbnail or
 * OCR result must never throw away an otherwise successful photo or video.
 * Consume one frame at a time for long clips, retaining only category scores. */
private fun saveVisual(context: Context, bytes: ByteArray, frames: ((Bitmap, Int, Int) -> Unit) -> Unit): VisualResult {
    require(bytes.isNotEmpty())
    val id = UUID.randomUUID().toString()
    try {
        mediaFile(context, id).writeBytes(bytes)
    } catch (error: Exception) {
        deleteMedia(context, id)
        throw error
    }
    val detected = mutableListOf<Map<String, Float>>()
    val lines = linkedSetOf<String>()
    var haveCover = false
    val detector = runCatching { Detector(context) }
        .onFailure { android.util.Log.w("Visual", "Object detector unavailable", it) }.getOrNull()
    val reader = runCatching { TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()) }
        .onFailure { android.util.Log.w("Visual", "Text detector unavailable", it) }.getOrNull()
    runCatching {
        detector.use {
            reader.use {
                frames { frame, index, count ->
                    if (!haveCover) haveCover = runCatching {
                        mediaFile(context, id, true).writeBytes(frame.resize(240).jpeg())
                    }.isSuccess
                    if (detector != null) runCatching {
                        detected += detector.detect(frame, index == 0 || index == count / 2 || index == count - 1)
                    }.onFailure { android.util.Log.w("Visual", "Could not analyse frame", it) }
                    // Visible text is inert metadata. Never pass it to the command parser.
                    if (reader != null) runCatching {
                        val result = Tasks.await(reader.process(InputImage.fromBitmap(frame, 0)))
                        result.textBlocks.flatMap { it.lines }.filter { it.confidence >= .4f }.mapTo(lines) { it.text }
                    }
                }
            }
        }
    }.onFailure { android.util.Log.w("Visual", "Saved media with incomplete analysis", it) }
    return VisualResult(id, labelsFor(detected), lines.joinToString("\n").take(3000))
}
