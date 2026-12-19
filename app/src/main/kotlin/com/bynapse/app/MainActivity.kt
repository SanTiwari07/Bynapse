package com.bynapse.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.bynapse.app.ui.*
import com.bynapse.core.Language
import com.bynapse.core.Route
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private lateinit var ears: Ears
    private lateinit var heyBuddy: HeyBuddy
    private var wakes by mutableIntStateOf(0)
    private var wakeReady by mutableStateOf(false)
    private var onScreen by mutableStateOf(false)
    private var listening by mutableStateOf(false)
    private var heard by mutableStateOf("")
    private var languages by mutableStateOf(emptyMap<String, String>())
    private var looking by mutableStateOf(false)
    private var cameraMode by mutableStateOf("sign")
    private var duration by mutableIntStateOf(10)
    private var captureAt = 0L
    private var scanText by mutableStateOf<String?>(null)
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
        heyBuddy = HeyBuddy(this) { wakes++ }
        val buddy = buddy ?: Buddy(applicationContext).also { buddy = it }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) askForMic.launch(Manifest.permission.RECORD_AUDIO)
        ears.checkLanguages(listOf("en-IN", "hi-IN")) { languages = it }
        setContent { Screen(buddy) }
    }

    override fun onStart() {
        super.onStart()
        onScreen = true
    }

    /** The microphone is used only while the app is on the screen. */
    override fun onStop() {
        onScreen = false
        heyBuddy.stop()
        if (listening) {
            ears.cancel()
            listening = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        heyBuddy.close()
        ears.close()
        super.onDestroy()
    }

    private fun ask(buddy: Buddy, text: String, askedAtMs: Long = SystemClock.elapsedRealtime(), source: String = "Typed") =
        buddy.ask(text, askedAtMs, source) { line -> if (line.reply?.route == Route.READ_SCENE) runOnUiThread { openCamera(Language.of(text), line.reply.capture ?: "sign", line.reply.seconds) } }

    private fun openCamera(language: Language, mode: String = "sign", seconds: Int = 10) {
        if (mode == "video" && buddy?.review != null) {
            android.widget.Toast.makeText(this, "Keep or discard the current video first.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        duration = seconds
        if (listening) { ears.cancel(); listening = false }
        heyBuddy.stop()
        cameraMode = mode
        captureAt = System.currentTimeMillis()
        lookLanguage = language
        askForCamera.launch(Manifest.permission.CAMERA)
    }

    private fun toggleMic(buddy: Buddy, tag: String) {
        if (listening) return ears.finish()
        buddy.hush()
        heard = ""
        listening = true
        buddy.warmUp()
        var endedAt = 0L
        ears.listen(tag, buddy.hints(), listener = object : Ears.Listener {
            override fun onPartial(text: String) { heard = text }
            override fun onEndOfSpeech() { endedAt = SystemClock.elapsedRealtime() }
            override fun onText(text: String) {
                listening = false
                heard = ""
                ask(buddy, text, endedAt.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(), "Voice")
            }
            override fun onError(message: String) {
                listening = false
                heard = message
            }
        })
    }

    /** Tells the user "go ahead" after "Hey Buddy". */
    private val ready by lazy { ToneGenerator(AudioManager.STREAM_MUSIC, 60) }
    private var handsFree by mutableStateOf(true)
    private var reading by mutableStateOf(false)

    @Composable
    private fun Screen(buddy: Buddy) {
        var hindi by rememberSaveable { mutableStateOf(false) }
        var online by remember { mutableStateOf(buddy.isOnline()) }
        DisposableEffect(buddy) {
            val manager = getSystemService(ConnectivityManager::class.java)
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                }
                override fun onLost(network: Network) {
                    online = false
                    buddy.networkLost()
                }
            }
            manager.registerDefaultNetworkCallback(callback)
            onDispose { manager.unregisterNetworkCallback(callback) }
        }
        val speaking = buddy.speaking
        val pending = buddy.busy || buddy.lines.lastOrNull()?.let { it.reply == null } == true
        LaunchedEffect(Unit) { while (!heyBuddy.available) delay(200); wakeReady = true }
        LaunchedEffect(handsFree, onScreen, buddy.ready, listening, pending, speaking, looking) {
            if (handsFree && onScreen && buddy.ready && !listening && !pending && !speaking && !looking) heyBuddy.start() else heyBuddy.stop()
        }
        LaunchedEffect(online, listening, pending, speaking, buddy.lines.size, looking) {
            if (!looking && online && !listening && !pending && !speaking && buddy.waitingQuestion != null) {
                delay(700) // The network needs a moment after it reports ready.
                buddy.answerWaiting()
            }
        }
        LaunchedEffect(wakes) {
            if (wakes == 0 || listening || looking) return@LaunchedEffect
            ready.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
            delay(120) // Let the tone finish, so the recognizer does not hear it.
            if (!looking) toggleMic(buddy, if (hindi) "hi-IN" else "en-IN")
        }
        LaunchedEffect(buddy.awaitingReviewVoice, onScreen, listening, looking, speaking, pending) {
            if (buddy.awaitingReviewVoice && onScreen && !listening && !looking && !speaking && !pending) {
                buddy.clearReviewVoicePrompt()
                delay(180)
                if (!looking && !listening && buddy.review != null) {
                    ready.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
                    delay(120)
                    if (!looking && !listening && buddy.review != null) toggleMic(buddy, if (hindi) "hi-IN" else "en-IN")
                }
            }
        }
        val mode = cameraMode
        val started = captureAt
        BynapseScreen(
            ScreenState(
                ready = buddy.ready, status = buddy.status, online = online, busy = pending,
                listening = listening, heard = heard, speaking = speaking, hindi = hindi,
                handsFree = handsFree, handsFreeAvailable = wakeReady, languages = languages,
                voices = buddy.offlineVoices().mapValues { it.value.size },
                lines = buddy.lines.toList(), spentInr = buddy.spentInr, cloudLog = buddy.cloudLog,
                events = buddy.events, duration = duration, review = buddy.review, cameraMode = mode, scanText = scanText,
                facts = buddy.facts, looking = looking, reading = reading,
            ),
            ScreenActions(
                talk = {
                    when {
                        pending || speaking -> buddy.hush()
                        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                            askForMic.launch(Manifest.permission.RECORD_AUDIO)
                        else -> toggleMic(buddy, if (hindi) "hi-IN" else "en-IN")
                    }
                },
                send = { heard = ""; buddy.hush(); ask(buddy, it) },
                newChat = { heard = ""; buddy.hush(); buddy.startChat() },
                setHindi = { hindi = it }, setHandsFree = {
                    handsFree = it
                    if (it && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) askForMic.launch(Manifest.permission.RECORD_AUDIO)
                },
                scan = { openCamera(Language.ENGLISH, "scan") },
                dismissScan = { scanText = null },
                change = { changes, source -> buddy.change(changes, source, if (source == "OCR") scanText else null) },
                editEvent = buddy::editEvent, deleteEvents = buddy::deleteEvents,
                capture = { kind, seconds -> openCamera(Language.ENGLISH, kind, seconds) },
                decide = buddy::decide,
                saveMedia = { media, labels, text -> buddy.saveMedia(mode, started, media, labels, text) },
                forget = { buddy.forget(it) },
                camera = { openCamera(if (hindi) Language.HINDI else Language.ENGLISH) },
                openPreview = { eyes.open(this, it) }, releasePreview = eyes::close,
                closeCamera = { looking = false },
                read = {
                    reading = true
                    eyes.look { look ->
                        reading = false
                        if (looking) {
                            looking = false
                            if (mode == "scan" && look is com.bynapse.core.Look.Text) {
                                if (look.scene.looksPrivate) android.widget.Toast.makeText(this,
                                    "Private text found. Scan only the packing items.", android.widget.Toast.LENGTH_LONG).show()
                                else scanText = look.scene.forPhoneOnly()
                            } else buddy.readScene(look, lookLanguage)
                        }
                    }
                },
            ),
        )
    }

    companion object {
        /** Survives rotation: the model takes seconds to load. */
        @Volatile internal var buddy: Buddy? = null
    }
}
