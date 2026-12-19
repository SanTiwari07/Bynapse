package com.bynapse.app

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Same on-device recognizer as the microphone UI. Only the decoded audio reaches Buddy. */
internal class SpeechReplay(private val activity: EvalActivity, withWake: Boolean) {
    private val wake = if (withWake) HeyBuddy(activity) {} else null
    fun close() { wake?.close() }
    data class Result(val text: String, val endedAt: Long, val finalMs: Long?,
                      val error: String? = null, val busyRetry: Boolean = false)

    fun decode(index: Int, hints: List<String>): Result {
        val first = attempt(index, hints)
        if (first.error != Ears.BUSY) return first
        // A service can still hold the previous pipe. Reopen only a refused session,
        // never replay a recognized command or retry based on correctness.
        Thread.sleep(1_800)
        return attempt(index, hints).copy(busyRetry = true)
    }

    private fun attempt(index: Int, hints: List<String>): Result {
        val path = File(activity.fixtureDir, "rehearsal-%02d.pcm".format(Locale.US, index))
        require(path.length() in 3200L..960000L)
        val skip = wake?.let {
            val bytes = path.readBytes()
            val samples = ShortArray(bytes.size / 2)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
            val trigger = it.detectPcm(samples).firstOrNull() ?: return Result("", 0, null, "Wake missed")
            (trigger.endSample - HeyBuddy.COMMAND_LEAD_SAMPLES).coerceAtLeast(0) * 2
        } ?: 0L
        val (input, sink) = ParcelFileDescriptor.createPipe()
        val done = CompletableFuture<Result>()
        val ears = Ears(activity)
        thread {
            // End-of-speech may close the reader before the silence at the end of the fixture.
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(sink).use { out ->
                    path.inputStream().use { audio ->
                        if (skip > 0) require(audio.skip(skip) == skip)
                        if (wake != null) out.write(audio.readNBytes(HeyBuddy.COMMAND_LEAD_SAMPLES * 2))
                        val buf = ByteArray(3200)
                        while (!done.isDone) {
                            val n = audio.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            Thread.sleep(n * 1000L / 32000)
                        }
                    }
                }
            }
        }
        return try {
            activity.runOnUiThread {
                var end = 0L
                ears.listen("en-IN", hints, input, object : Ears.Listener {
                    override fun onPartial(text: String) = Unit
                    override fun onEndOfSpeech() { end = SystemClock.elapsedRealtime() }
                    override fun onText(text: String) {
                        val now = SystemClock.elapsedRealtime()
                        done.complete(Result(text, if (end > 0) end else now, if (end > 0) now - end else null))
                    }
                    override fun onError(message: String) { done.complete(Result("", 0, null, message)) }
                })
            }
            done.get(40, TimeUnit.SECONDS)
        } finally {
            input.close()
            activity.runOnUiThread { ears.close() }
        }
    }
}
