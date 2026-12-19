package com.bynapse.app

import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import com.bynapse.core.Look
import java.io.File

/**
 * Feeds test pictures and recordings through the real offline reader and recognizer.
 * Put name.png and hi-IN_name.pcm files in files/senses, then:
 * adb shell am start -n com.bynapse.app/.SensesActivity ; adb logcat -s BynapseSenses
 */
class SensesActivity : ComponentActivity() {
    private val ears by lazy { Ears(this) }
    private val eyes by lazy { Eyes(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        next(File(getExternalFilesDir(null), "senses").listFiles().orEmpty().sortedBy { it.name }.toMutableList())
    }

    private fun next(files: MutableList<File>) {
        val file = files.removeFirstOrNull() ?: return log("DONE")
        val start = SystemClock.elapsedRealtime()
        fun done(result: String) {
            log("${file.name} ${SystemClock.elapsedRealtime() - start}ms => $result")
            window.decorView.postDelayed({ next(files) }, 400)
        }
        if (file.extension == "png") {
            eyes.read(BitmapFactory.decodeFile(file.path)) { look ->
                done(when (look) {
                    is Look.Text -> "private=${look.scene.looksPrivate} ${look.scene.forPhoneOnly()}"
                    is Look.Nothing -> "nothing dark=${look.tooDark} blurry=${look.blurry}"
                })
            }
        } else {
            val recording = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            ears.listen(file.name.substringBefore('_'), recording, object : Ears.Listener {
                override fun onPartial(text: String) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onText(text: String) = done(text)
                override fun onError(message: String) = done("ERROR $message")
            })
        }
    }

    private fun log(text: String) { Log.i("BynapseSenses", text) }
}
