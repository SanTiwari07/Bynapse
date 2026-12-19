package com.bynapse.app

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Plays a typed conversation and logs timing and routing only.
 * adb shell am start -n com.bynapse.app/.DemoActivity ; adb logcat -s BynapseDemo
 * Turns come from files/turns.txt if it exists, one per line. "!offline" and "!online" wait for the network to change.
 */
class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        File(noBackupFilesDir, "demo.enc").delete()
        val buddy = Buddy(applicationContext, "demo.enc")
        val custom = File(getExternalFilesDir(null), "turns.txt")
        val turns = if (intent.getBooleanExtra("personal", false)) PERSONAL else if (custom.exists()) custom.readLines().filter { it.isNotBlank() } else TURNS
        thread {
            val start = SystemClock.elapsedRealtime()
            while (!buddy.ready && SystemClock.elapsedRealtime() - start < 30_000) Thread.sleep(100)
            log("${buddy.status}, online=${buddy.isOnline()}, voices=${buddy.offlineVoices()}")
            for (turn in turns) {
                if (turn == "!offline" || turn == "!online") {
                    log("WAITING $turn")
                    while (buddy.isOnline() != (turn == "!online")) Thread.sleep(50)
                    if (buddy.waitingQuestion != null && buddy.isOnline()) {
                        Thread.sleep(700)
                        val answered = CountDownLatch(1)
                        runOnUiThread {
                            val started = buddy.answerWaiting {
                                log("BACK ONLINE first=${it.firstSoundMs}ms route=${it.reply?.route}")
                                answered.countDown()
                            }
                            if (!started) answered.countDown()
                        }
                        answered.await()
                    }
                    continue
                }
                log("ASK")
                val done = CountDownLatch(1)
                runOnUiThread {
                    buddy.ask(turn) { line ->
                        val reply = line.reply!!
                        log("${reply.route} first=${line.firstSoundMs}ms cloud=${reply.usedCloud} screenOnly=${reply.onScreenOnly != null}")
                        done.countDown()
                    }
                }
                done.await()
                if (turn == turns.last()) while (buddy.speaking) Thread.sleep(50)
                buddy.hush()
                Thread.sleep(LISTENING_MS)
            }
            buddy.cloudLog.forEach { log("CLOUD ${it.kind} ₹" + "%.3f".format(it.costInr) + " ${it.latencyMs}ms") }
            log("₹%.3f, %d cloud calls. DONE".format(buddy.spentInr, buddy.cloudLog.size))
        }
    }

    private fun log(text: String) { Log.i("BynapseDemo", text) }

    private companion object {
        /** About how long a person takes to hear the reply and ask the next thing. */
        const val LISTENING_MS = 2_500L
        val PERSONAL = listOf(
            "Remember my phone is under the table.",
            "Remember I need to pack my laptop, charger, wallet, phone and keys.",
            "Laptop charger wallet aur keys pack kar liye.",
            "!offline", "What is left to pack?", "Charger wapas nikaal liya.",
            "How do you know?", "What is left to pack?", "!online", "Where is my mobile?",
        )
        val TURNS = listOf(
            "Hi Buddy, my name is Rohan",
            "My meeting with Priya is at 4 PM in Indiranagar",
            "मुझे मूंगफली से एलर्जी है",
            "My ATM PIN is 4829",
            "Meri meeting kab hai?",
            "Actually meeting 5 baje kar di",
            "मेरी मीटिंग कितने बजे है और कहाँ?",
            "What am I allergic to?",
            "What time is my flight?",
            "Meri behen ka naam kya hai?",
            "What is my ATM PIN?",
            "Yaar aaj bahut thak gaya hoon, kya karun?",
            "Why is the sky blue?",
            "What did I save today?",
            "What is the weather in Bengaluru today?",
        )
    }
}
