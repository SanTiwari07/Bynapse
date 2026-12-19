package com.bynapse.app

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Debug-only harness to measure HeyBuddy wake-word hit rate, false wakes, and detection delay
 * on repeatable 16 kHz mono 16-bit PCM files under files/wake/{pos,neg}.
 *
 * adb shell am start -n com.bynapse.wake/com.bynapse.app.WakeActivity
 * adb logcat -s BynapseWake
 */
class WakeActivity : ComponentActivity() {
    private lateinit var wake: HeyBuddy

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val tInit = SystemClock.elapsedRealtime()
        wake = HeyBuddy(this) { log("LIVE_ON_WAKE") }
        thread(start = true, name = "WakeBench") {
            val ready = wake.awaitReady(15_000)
            log("READY=$ready loadMs=${SystemClock.elapsedRealtime() - tInit}")
            if (!ready) {
                log("DONE")
                return@thread
            }

            requireNotNull(getExternalFilesDir("wake"))
            fun clips(folder: String): List<File> {
                val dir = requireNotNull(getExternalFilesDir("wake/$folder"))
                return requireNotNull(dir.listFiles()) { "Unable to read wake fixtures" }
                    .filter { it.extension == "pcm" }.sortedBy { it.name }
            }
            val posFiles = clips("pos")
            val negFiles = clips("neg")

            var posHits = 0
            val plainDelaysMs = mutableListOf<Long>()
            for (file in posFiles) {
                val pcm = readPcm(file)
                val t0 = SystemClock.elapsedRealtime()
                val hits = wake.detectPcm(pcm)
                val wallMs = SystemClock.elapsedRealtime() - t0
                val durMs = pcm.size * 1000L / 16_000L
                val speechEndMs = lastSpeechSample(pcm) * 1000L / 16_000L
                if (hits.isNotEmpty()) {
                    posHits++
                    // Standalone "Hey Buddy." clips measure exact end-of-speech -> wake delay.
                    if (file.name.contains("_plain")) {
                        val hitMs = hits.first().endSample * 1000L / 16_000L
                        plainDelaysMs += (hitMs - speechEndMs)
                    }
                }
                val summary = if (hits.isEmpty()) "MISS" else hits.joinToString {
                    val hitMs = it.endSample * 1000L / 16_000L
                    "${it.keyword}@${hitMs}ms(speechEnd=${speechEndMs}ms,decode=${it.decodeMs}ms)"
                }
                log("POS ${file.name} dur=${durMs}ms wall=${wallMs}ms => $summary")
            }

            var negWakes = 0
            var negSamples = 0L
            var negWallMs = 0L
            for (file in negFiles) {
                val pcm = readPcm(file)
                negSamples += pcm.size
                val t0 = SystemClock.elapsedRealtime()
                val hits = wake.detectPcm(pcm)
                negWallMs += SystemClock.elapsedRealtime() - t0
                if (hits.isNotEmpty()) {
                    negWakes += hits.size
                    val summary = hits.joinToString { "${it.keyword}@${it.endSample * 1000L / 16_000L}ms" }
                    log("NEG_FALSE ${file.name} => $summary")
                }
            }

            val negSec = negSamples / 16_000.0
            val rtf = if (negSec > 0.0) (negWallMs / 1000.0) / negSec else 0.0
            val sortedDelays = plainDelaysMs.sorted()
            val medianDelay = sortedDelays.getOrNull(sortedDelays.size / 2) ?: -1L
            val meanDelay = if (plainDelaysMs.isNotEmpty()) plainDelaysMs.average().toLong() else -1L
            log("SUMMARY pos=$posHits/${posFiles.size} negFalse=$negWakes negSec=${"%.1f".format(negSec)} negWallMs=$negWallMs rtf=${"%.4f".format(rtf)} plainDelayMedianMs=$medianDelay plainDelayMeanMs=$meanDelay plainDelays=$sortedDelays")

            // Smoke-test live AudioRecord start/double-start/stop lifecycle on hardware.
            wake.start()
            wake.start()
            Thread.sleep(400)
            val tStop = SystemClock.elapsedRealtime()
            wake.stop()
            log("MIC_SMOKE available=${wake.available} stopMs=${SystemClock.elapsedRealtime() - tStop}")
            log("DONE")
        }
    }

    override fun onDestroy() {
        wake.close()
        super.onDestroy()
    }

    private fun lastSpeechSample(pcm: ShortArray): Long {
        for (i in pcm.lastIndex downTo 0) {
            if (abs(pcm[i].toInt()) > 500) return i.toLong()
        }
        return pcm.size.toLong()
    }

    private fun readPcm(file: File): ShortArray {
        val bytes = file.readBytes()
        val shorts = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        return shorts
    }

    private fun log(text: String) { Log.i("BynapseWake", text) }
}
