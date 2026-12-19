package com.bynapse.app

import android.app.ActivityManager
import android.os.Bundle
import android.os.Debug
import android.util.Log
import androidx.activity.ComponentActivity
import com.bynapse.app.LocalModel.Companion.stream
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/** adb shell am start -n com.bynapse.app/.BenchActivity --es model model.litertlm --ez gpu false ; adb logcat -s BynapseBench */
class BenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gpu = intent.getBooleanExtra("gpu", false)
        val file = java.io.File(getExternalFilesDir(null), intent.getStringExtra("model") ?: "model.litertlm")
        thread { runCatching { bench(file, gpu) }.onFailure { Log.e(TAG, "FAILED gpu=$gpu", it) } }
    }

    private fun bench(file: java.io.File, gpu: Boolean) {
        log("${file.name} gpu=$gpu free before load: ${freeMb()} MB")
        val model = LocalModel(this, file, gpu)
        val loadStart = System.nanoTime()
        model.load()
        log("loaded in ${ms(loadStart)} ms, free now ${freeMb()} MB, app PSS ${Debug.getPss() / 1024} MB")
        for (prompt in PROMPTS) model.conversation(SYSTEM).use { chat ->
            val start = System.nanoTime()
            var first = 0L
            var chunks = 0
            val reply = StringBuilder()
            runBlocking { chat.stream(prompt).collect { if (first == 0L) first = ms(start); chunks++; reply.append(it) } }
            val total = ms(start)
            log("first=${first}ms total=${total}ms rate=${"%.1f".format((chunks - 1) * 1000.0 / maxOf(1, total - first))}/s | $prompt => ${reply.toString().replace('\n', ' ')}")
        }
        log("app PSS at end ${Debug.getPss() / 1024} MB, free ${freeMb()} MB. DONE gpu=$gpu")
        model.close()
    }

    private fun freeMb() = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem / 1_048_576
    private fun ms(start: Long) = (System.nanoTime() - start) / 1_000_000
    private fun log(line: String) { Log.i(TAG, line) }

    private companion object {
        const val TAG = "BynapseBench"
        const val SYSTEM = "You are Buddy, a friendly voice assistant. Reply in the same language as the user (Hindi, English or Hinglish), in one or two short sentences."
        const val FACTS = "Facts the user told you, oldest first. A later fact replaces an earlier one.\n" +
            "1. My meeting with Priya is at 4 PM in Indiranagar.\n2. I am allergic to peanuts.\n3. Actually meeting 5 baje kar di.\n" +
            "Answer only from these facts. If they do not contain the answer, reply exactly: UNKNOWN\n"
        val PROMPTS = listOf(
            "Hi Buddy, how are you today?",
            "I am bored on the metro. Suggest something to do.",
            "Why is the sky blue?",
            "Yaar aaj bahut thak gaya hoon, kya karun?",
            "Mujhe ek achhi si kahani ka idea do.",
            "मुझे चाय बनाने का आसान तरीका बताओ।",
            "आज मेरा मूड खराब है।",
            "What is 15 percent of 800?",
            "Meri flight kitne baje hai?",
            "Translate 'where is the exit' to Hindi.",
            FACTS + "Question: Meri meeting kab hai aur kahan?",
            FACTS + "Question: मुझे किस चीज़ से एलर्जी है?",
            FACTS + "Question: What time is my flight?",
            FACTS + "Question: Maine apni behen ke baare mein kya bataya tha?",
        )
    }
}
