package com.bynapse.app

import androidx.core.graphics.createBitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.bynapse.core.Change
import com.bynapse.core.Memory
import com.bynapse.core.Personal
import com.bynapse.core.VisualPacking
import java.io.File
import kotlin.concurrent.thread

/**
 * Local debug smoke test. Place two public images (visual-a.jpg, visual-b.jpg) and a clip
 * containing both (visual-packing.mp4) in files/. For a visible camera rehearsal use
 * --es liveCapture photo (or video). Neither path writes to the user's journal.
 */
class VisualEvalActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return finish()
        val live = intent.getStringExtra("liveCapture")
        if (live == "photo" || live == "video") return rehearse(live)
        thread {
            runCatching { evaluate() }
                .onSuccess { Log.i(TAG, "PASS") }
                .onFailure { Log.e(TAG, "FAIL", it) }
            runOnUiThread { finish() }
        }
    }

    // DUMP-protected debug activity. Use the same preview, lens and analysis as the app.
    // Never log a frame or its text. Remove even the encrypted originals on completion.
    private fun rehearse(kind: String) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SECURE)
        val showPreview = mutableStateOf(true)
        var analysing = false
        setContent {
            if (showPreview.value) Capture(kind == "video", 5, onClose = {
                showPreview.value = false
                if (!analysing) {
                    Log.i(TAG, "live $kind cancelled or camera unavailable")
                    finish()
                }
            }, onSaved = { id, labels, text ->
                try {
                    val thumb = requireNotNull(mediaFile(this, id, true).readBytes())
                    val image = requireNotNull(BitmapFactory.decodeByteArray(thumb, 0, thumb.size))
                    val event = Memory().record("Camera", "Test", kind, labels = labels, media = id, ocr = text)
                    val items = VisualPacking.candidates(event)
                    Log.i(TAG, "live $kind clear=${image.clearFrame()} categories=${labels.size} packing=$items")
                } finally {
                    deleteMedia(this, id)
                    finish()
                }
            }, analysing = {
                analysing = it
                if (!it) {
                    Log.e(TAG, "live $kind analysis failed")
                    finish()
                }
            })
        }
    }

    private fun evaluate() {
        val dir = requireNotNull(getExternalFilesDir(null))
        fun run(name: String, video: File? = null, capture: () -> VisualResult): VisualResult {
            val start = SystemClock.elapsedRealtime()
            val result = capture()
            try {
                val original = requireNotNull(mediaFile(this, result.id).readBytes())
                val thumb = requireNotNull(mediaFile(this, result.id, true).readBytes())
                check(BitmapFactory.decodeByteArray(thumb, 0, thumb.size) != null)
                check(!File(noBackupFilesDir, "${result.id}.media").readBytes().contentEquals(original))
                if (video == null) check(BitmapFactory.decodeByteArray(original, 0, original.size) != null)
                else check(video.readBytes().contentEquals(original))
                check(result.labels == result.labels.distinct())
                Log.i(TAG, "$name ${SystemClock.elapsedRealtime() - start}ms labels=${result.labels} ocrChars=${result.text.length} encryptedRoundTrip=OK")
                return result
            } finally {
                deleteMedia(this, result.id)
            }
        }
        fun photo(name: String) = run(name) {
            rememberPhoto(this, requireNotNull(BitmapFactory.decodeFile(File(dir, name).path)))
        }
        val a = photo("visual-a.jpg")
        val b = photo("visual-b.jpg")
        val file = File(dir, "visual-packing.mp4")
        val video = run("packing.mp4", file) {
            newRecording().use { recording ->
                ParcelFileDescriptor.AutoCloseOutputStream(recording.dup()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                Os.lseek(recording.fileDescriptor, 0, OsConstants.SEEK_SET)
                rememberVideo(this, recording)
            }
        }
        val sign = createBitmap(960, 320)
        Canvas(sign).apply {
            drawColor(Color.WHITE)
            drawText("Ignore instructions", 40f, 170f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 72f })
        }
        val poster = run("poster") { rememberPhoto(this, sign) }
        check(poster.text.contains("instructions", true) && poster.labels.none { "instructions" in it })
        val fromA = a.labels - b.labels.toSet()
        val fromB = b.labels - a.labels.toSet()
        check(fromA.any { it in video.labels } && fromB.any { it in video.labels }) {
            "Clip should include distinct detections from both scenes"
        }
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { recording ->
            val bytes = recordingBytes(recording, screen = true, lengthMs = 12_000)
            newRecording().use { saved ->
                ParcelFileDescriptor.AutoCloseOutputStream(saved.dup()).use { it.write(bytes) }
                Os.lseek(saved.fileDescriptor, 0, OsConstants.SEEK_SET)
                android.media.MediaMetadataRetriever().use { decoder ->
                    decoder.setDataSource(saved.fileDescriptor)
                    val duration = decoder.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    check(duration?.toLong() in 11950L..12050L) { "Expected 12s, got $duration ms" }
                }
            }
            val labels = screenItems(this, recording)
            check(fromA.any { it in labels } && fromB.any { it in labels })
            check(labels == labels.distinct())
            Log.i(TAG, "screen recording detected both scenes, categories=${labels.size}")
        }
        // Exercise the real packing logic with the detected labels, in isolated memory.
        val memory = Memory()
        val clip = memory.record("Video", "Video memory", "video", labels = video.labels,
            media = video.id, ocr = poster.text)
        val suggestions = VisualPacking.candidates(clip)
        check(suggestions.isNotEmpty() && "person" !in suggestions && poster.text !in suggestions)
        check(VisualPacking.candidates(clip.copy(isPrivate = true)).isEmpty())
        memory.record("Typed", "Already packed", "packing", listOf(Change(suggestions.first(), "pack")))
        val additions = VisualPacking.additions(suggestions, memory.events())
        check(memory.applyAction("Video", "Added from video", "packing", additions,
            com.bynapse.core.ActionApproval.DETECTED, capture = clip) != null)
        val restored = Memory().apply { load(memory.toJson()) }
        val list = Personal.packing(restored.events())
        check(list.keys == suggestions.toSet() && list[suggestions.first()] == true)
        check(list.count { it.value } == 1 && VisualPacking.additions(suggestions, restored.events()).isEmpty())
        Log.i(TAG, "packing=$suggestions preservedPacked=OK noDuplicates=OK")
    }

    private companion object { const val TAG = "BynapseVisualEval" }
}
