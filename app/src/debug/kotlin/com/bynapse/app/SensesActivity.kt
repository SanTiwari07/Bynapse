package com.bynapse.app

import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import com.bynapse.core.Look
import java.io.File
import kotlin.concurrent.thread

/**
 * Feeds test pictures and recordings through the real offline reader and recognizer.
 * Put name.png and hi-IN_name.pcm files in the app files folder, then:
 * adb shell am start -n com.bynapse.app/.SensesActivity ; adb logcat -s BynapseSenses
 */
class SensesActivity : ComponentActivity() {
    private val ears by lazy { Ears(this) }
    private val eyes by lazy { Eyes(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        next(getExternalFilesDir(null)!!.listFiles { file -> file.extension in listOf("png", "pcm") }.orEmpty().sortedBy { it.name }.toMutableList())
    }

    private fun next(files: MutableList<File>) {
        val file = files.removeFirstOrNull() ?: return log("DONE")
        val start = SystemClock.elapsedRealtime()
        var first = 0L
        var ended = 0L
        fun done(result: String) {
            log("${file.name} ${SystemClock.elapsedRealtime() - start}ms => $result")
            window.decorView.postDelayed({ next(files) }, 1_500)
        }
        if (file.extension == "png") {
            eyes.read(BitmapFactory.decodeFile(file.path)) { look ->
                done(when (look) {
                    is Look.Text -> "private=${look.scene.looksPrivate} ${look.scene.forPhoneOnly()}"
                    is Look.Nothing -> "nothing dark=${look.tooDark} blurry=${look.blurry}"
                })
            }
        } else {
            // A pipe, because Android will not hand the speech service a file from shared storage.
            val (recording, sink) = ParcelFileDescriptor.createPipe()
            thread {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(sink).use { out ->
                        file.readBytes().asSequence().chunked(3_200).forEach { out.write(it.toByteArray()); Thread.sleep(100) } // real time
                    }
                }
            }
            ears.listen(file.name.substringBefore('_'), listOf("Hey Buddy", "Priya", "Indiranagar", "PIN"), recording, object : Ears.Listener {
                override fun onPartial(text: String) { if (first == 0L) first = SystemClock.elapsedRealtime() - start }
                override fun onEndOfSpeech() { ended = SystemClock.elapsedRealtime() }
                override fun onText(text: String) = done("$text (first partial ${first}ms, final ${SystemClock.elapsedRealtime() - ended}ms after end of speech)")
                override fun onError(message: String) = done("ERROR $message")
            })
        }
    }

    private fun log(text: String) { Log.i("BynapseSenses", text) }
}
