package com.bynapse.app
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import java.io.File
class VoicesActivity : ComponentActivity() {
    private lateinit var tts: TextToSpeech
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, {
            tts.voices.filter { it.locale.country == "IN" && it.locale.language in listOf("hi", "en") && !it.isNetworkConnectionRequired }.forEach {
                tts.voice = it
                tts.synthesizeToFile(if (it.locale.language == "hi") "हे बडी।" else "Hey Buddy.", null, File(getExternalFilesDir(null), "voice_${it.name}.wav"), it.name)
            }
        }, "com.google.android.tts")
    }
}
