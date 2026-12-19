package com.bynapse.app

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.bynapse.app.ui.*
import com.bynapse.core.*

/** Launch with --es sample idle|manual|loading|listening|thinking|speaking|chat|private|hindi|empty|camera|reading and --ef scale 1.3. */
class UiSampleActivity : ComponentActivity() {
    private var looking by mutableStateOf(false)
    private val camera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { looking = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val eyes by lazy { Eyes(this) }
        val sample = intent.getStringExtra("sample")
        val mockCamera = sample == "camera" || sample == "reading"
        looking = mockCamera
        val now = System.currentTimeMillis()
        val chat = listOf(
            Line("Meri car kahan hai?", Reply("You parked on level two, near the lift.", Route.RECALL, false), 370),
            Line("Is it raining in Bengaluru?", Reply("Light rain is expected this evening. Take an umbrella.", Route.CHAT, true), 940),
        )
        val hindi = Line("मेट्रो से स्टेशन कैसे पहुँचूँ?", Reply(
            "अगले स्टेशन पर उतरकर बैंगनी लाइन की ओर चलिए। वहाँ से दूसरी ट्रेन लीजिए और तीन स्टेशन के बाद उतर जाइए। " +
                "बाहर निकलने के लिए दाईं ओर लगे नीले संकेतों का पालन कीजिए। अगर आपके पास भारी सामान है तो सीढ़ियों के पास वाली लिफ़्ट का इस्तेमाल कीजिए।",
            Route.CHAT, false), 620)
        val lines = when (sample) {
            "thinking" -> chat + Line("What should I pack?", null, null)
            "speaking", "chat" -> chat
            "private" -> chat + Line("Show my PIN", Reply("Only on your screen.", Route.SHOW_PRIVATE, false, "Demo PIN 1234"), 210)
            "hindi" -> chat + hindi
            else -> emptyList()
        }
        val initial = ScreenState(
            reading = sample == "reading", ready = sample != "loading", status = if (sample == "loading") "Loading the on-phone model…" else "Ready",
            online = sample !in listOf("listening", "hindi", "private"), busy = sample == "thinking",
            speaking = sample == "speaking", listening = sample == "listening", hindi = sample == "hindi",
            heard = if (sample == "listening") "Meri car kahan hai" else "", handsFreeAvailable = sample != "manual",
            languages = mapOf("en-IN" to "ready", "hi-IN" to "ready"), voices = mapOf("en-IN" to 2, "hi-IN" to 1),
            lines = lines, spentInr = if (lines.isEmpty()) 0.0 else .078,
            cloudLog = if (lines.isEmpty()) emptyList() else listOf(
                CloudLogEntry(CloudKind.SEARCH, "Is it raining in Bengaluru?", .061, "Web search", 290, "OK"),
                CloudLogEntry(CloudKind.TEXT, "Is it raining in Bengaluru?", .017, "Gemini Flash", 620, "OK"),
            ),
            facts = if (sample == "empty") emptyList() else listOf(
                Fact(1, "I prefer tea without sugar.", now - 86400000, false),
                Fact(2, "Demo PIN 1234", now, true),
                Fact(3, "I parked on level two, near the lift.", now, false),
            ),
        )
        setContent {
            var s by remember { mutableStateOf(initial) }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, intent.getFloatExtra("scale", density.fontScale))) {
                BynapseScreen(s.copy(looking = looking), ScreenActions(
                    talk = {
                        s = s.copy(listening = !s.listening && !s.speaking && !s.busy, busy = false, speaking = false,
                            lines = s.lines.filter { it.reply != null }, heard = "")
                    },
                    send = { s = s.copy(lines = s.lines + Line(it, Reply("Got it.", Route.CHAT, false), 250)) },
                    newChat = { s = s.copy(lines = emptyList(), cloudLog = emptyList(), spentInr = 0.0, speaking = false) },
                    setHindi = { s = s.copy(hindi = it) }, setHandsFree = { s = s.copy(handsFree = it) },
                    forget = { id -> s = s.copy(facts = s.facts.filterNot { it.id == id }) },
                    camera = { camera.launch(Manifest.permission.CAMERA) },
                    openPreview = { if (!mockCamera) eyes.open(this, it) }, releasePreview = { if (!mockCamera) eyes.close() }, closeCamera = { looking = false },
                    read = {
                        looking = false
                        s = s.copy(lines = s.lines + Line("📷", Reply("Platform two", Route.READ_SCENE, false), null))
                    },
                ))
            }
        }
    }
}