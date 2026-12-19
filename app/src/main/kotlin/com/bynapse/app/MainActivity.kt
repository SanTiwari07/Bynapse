package com.bynapse.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bynapse.core.CloudLogEntry
import com.bynapse.core.Fact
import com.bynapse.core.Language
import com.bynapse.core.Route
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Colors = darkColorScheme(
    primary = Color(0xFF39D8FF), onPrimary = Color(0xFF06202B), background = Color(0xFF0B1324), onBackground = Color(0xFFE8F4FA),
    surface = Color(0xFF131E33), onSurface = Color(0xFFE8F4FA), onSurfaceVariant = Color(0xFF9DB4C6), error = Color(0xFFFF9E80),
)
private val India: ZoneId = ZoneId.of("Asia/Kolkata")

class MainActivity : ComponentActivity() {
    private lateinit var ears: Ears
    private var listening by mutableStateOf(false)
    private var heard by mutableStateOf("")
    private var languages by mutableStateOf(emptyMap<String, String>())
    private var looking by mutableStateOf(false)
    private var lookLanguage = Language.ENGLISH
    private lateinit var eyes: Eyes
    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val askForCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) looking = true else heard = "Allow the camera to read signs"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // Android slows the model down when the screen is off.
        ears = Ears(this)
        eyes = Eyes(this)
        val buddy = buddy ?: Buddy(applicationContext).also { buddy = it }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) askForMic.launch(Manifest.permission.RECORD_AUDIO)
        ears.checkLanguages(listOf("en-IN", "hi-IN")) { languages = it }
        setContent { MaterialTheme(colorScheme = Colors) { Screen(buddy) } }
    }

    override fun onDestroy() {
        ears.close()
        super.onDestroy()
    }

    private fun ask(buddy: Buddy, text: String, askedAtMs: Long = SystemClock.elapsedRealtime()) =
        buddy.ask(text, askedAtMs) { line -> if (line.reply?.route == Route.READ_SCENE) runOnUiThread { openCamera(Language.of(text)) } }

    private fun openCamera(language: Language) {
        lookLanguage = language
        askForCamera.launch(Manifest.permission.CAMERA)
    }

    private fun toggleMic(buddy: Buddy, tag: String) {
        if (listening) return ears.finish()
        buddy.hush()
        heard = ""
        listening = true
        var endedAt = 0L
        ears.listen(tag, buddy.hints(), listener = object : Ears.Listener {
            override fun onPartial(text: String) { heard = text }
            override fun onEndOfSpeech() { endedAt = SystemClock.elapsedRealtime() }
            override fun onText(text: String) {
                listening = false
                heard = ""
                ask(buddy, text, endedAt.takeIf { it > 0 } ?: SystemClock.elapsedRealtime())
            }
            override fun onError(message: String) {
                listening = false
                heard = message
            }
        })
    }

    @Composable
    private fun Screen(buddy: Buddy) {
        var tab by rememberSaveable { mutableStateOf("Talk") }
        var hindi by rememberSaveable { mutableStateOf(false) }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Bynapse", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("₹%.2f of ₹1.00".format(buddy.spentInr), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row {
                    for (name in listOf("Talk", "Cloud log", "History")) TextButton({ tab = name }) {
                        Text(name, color = if (tab == name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(buddy::startChat, enabled = !buddy.busy) { Text("New chat") }
                }
                if (looking) CameraView(buddy, Modifier.weight(1f)) else when (tab) {
                    "Cloud log" -> CloudLog(buddy, Modifier.weight(1f))
                    "History" -> History(buddy, Modifier.weight(1f))
                    else -> Talk(buddy, hindi, { hindi = !hindi }, Modifier.weight(1f))
                }
            }
        }
    }

    @Composable
    private fun CameraView(buddy: Buddy, modifier: Modifier) {
        var reading by remember { mutableStateOf(false) }
        DisposableEffect(Unit) { onDispose { eyes.close() } }
        AndroidView({ PreviewView(it).also { view -> eyes.open(this, view) } }, modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)))
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton({ looking = false }, Modifier.height(56.dp)) { Text("Close") }
            Button({
                reading = true
                eyes.look { look -> looking = false; buddy.readScene(look, lookLanguage) }
            }, Modifier.weight(1f).height(56.dp), enabled = !reading) { Text(if (reading) "Reading…" else "Read this") }
        }
    }

    @Composable
    private fun Talk(buddy: Buddy, hindi: Boolean, switchLanguage: () -> Unit, modifier: Modifier) {
        val list = rememberLazyListState()
        LaunchedEffect(buddy.lines.size, buddy.busy) { if (buddy.lines.isNotEmpty()) list.animateScrollToItem(buddy.lines.lastIndex) }
        LazyColumn(modifier.fillMaxWidth(), list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (buddy.lines.isEmpty()) item { Note(setupNote(buddy)) }
            items(buddy.lines) { Exchange(it) }
        }
        if (heard.isNotEmpty()) Text(heard, Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        var typed by rememberSaveable { mutableStateOf("") }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(typed, { typed = it }, Modifier.weight(1f), placeholder = { Text("Or type here") }, singleLine = true)
            TextButton({ ask(buddy, typed); typed = "" }, enabled = buddy.ready && !buddy.busy && typed.isNotBlank()) { Text("Send") }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton({ openCamera(if (hindi) Language.HINDI else Language.ENGLISH) }, Modifier.height(56.dp), enabled = buddy.ready && !buddy.busy) { Text("Camera") }
            TextButton(switchLanguage, Modifier.height(56.dp)) { Text(if (hindi) "हिंदी" else "English") }
            Button(
                { if (buddy.busy) buddy.hush() else toggleMic(buddy, if (hindi) "hi-IN" else "en-IN") },
                Modifier.weight(1f).height(56.dp), enabled = buddy.ready,
                colors = if (listening) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
            ) { Text(when { !buddy.ready -> "Loading…"; buddy.busy -> "Stop"; listening -> "Done"; else -> "Talk" }) }
        }
    }

    private fun setupNote(buddy: Buddy): String {
        val voices = buddy.offlineVoices()
        return listOf(
            buddy.status,
            "Offline speech: " + languages.entries.joinToString { "${it.key} ${it.value}" }.ifEmpty { "checking" },
            "Offline voices: " + listOf("en-IN", "hi-IN").joinToString { "$it ${voices[it]?.size ?: 0}" },
        ).joinToString("\n")
    }

    @Composable
    private fun Exchange(line: Line) = Column(Modifier.fillMaxWidth()) {
        Text(line.user, Modifier.align(Alignment.End).padding(start = 48.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        val reply = line.reply ?: return@Column Note("Thinking…")
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(14.dp)) {
            Text(reply.text, style = MaterialTheme.typography.bodyLarge)
            reply.onScreenOnly?.let { secret ->
                var shown by remember { mutableStateOf(false) }
                Text(if (shown) secret else "Tap to show", Modifier.padding(top = 8.dp).clickable { shown = !shown }, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
            Text(
                listOfNotNull(
                    if (reply.usedCloud) "Cloud" else "On phone",
                    line.firstSoundMs?.let { "first word %.1f s".format(it / 1000.0) },
                    reply.note,
                ).joinToString("  ·  "),
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium,
                color = if (reply.usedCloud) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
    }

    @Composable
    private fun CloudLog(buddy: Buddy, modifier: Modifier) = LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val local = buddy.lines.count { it.reply?.usedCloud == false }
        item { Note("$local of ${buddy.lines.size} turns stayed on the phone. ${buddy.cloudLog.size} cloud calls, ₹%.3f in total.".format(buddy.spentInr)) }
        items(buddy.cloudLog) { entry: CloudLogEntry ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(14.dp)) {
                Text("${entry.kind.name.lowercase()}  ·  ₹%.3f  ·  ${entry.latencyMs} ms  ·  ${entry.outcome}".format(entry.costInr), color = MaterialTheme.colorScheme.primary)
                Text(entry.modelVersion, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Exactly what was sent:", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                Text(entry.payloadSent)
            }
        }
    }

    @Composable
    private fun History(buddy: Buddy, modifier: Modifier) = LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (buddy.facts.isEmpty()) item { Note("Nothing saved yet. Tell Buddy something about yourself.") }
        for ((date, facts) in buddy.facts.reversed().groupBy { it.date(India) }) {
            item { Text(date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), Modifier.padding(top = 10.dp), fontWeight = FontWeight.Bold) }
            items(facts, key = Fact::id) { fact ->
                var shown by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (fact.isPrivate && !shown) "Private. Tap to show" else fact.text, Modifier.weight(1f).clickable(fact.isPrivate) { shown = !shown }.padding(vertical = 14.dp))
                    TextButton({ buddy.forget(fact.id) }) { Text("Delete") }
                }
            }
        }
    }

    @Composable
    private fun Note(text: String) = Text(text, Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

    companion object {
        /** Survives rotation: the model takes seconds to load. */
        @Volatile internal var buddy: Buddy? = null
    }
}
