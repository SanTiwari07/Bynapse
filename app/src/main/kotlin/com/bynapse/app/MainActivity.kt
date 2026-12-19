package com.bynapse.app

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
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

/** Retain the model across rotations without retaining an activity or starting it in debug probes. */
class BynapseApplication : Application() {
    internal val buddy by lazy { Buddy(this) }
    internal val recording by lazy { DeviceRecording(this) }
}

class MainActivity : ComponentActivity() {
    private val buddy get() = (application as BynapseApplication).buddy
    private val recording get() = (application as BynapseApplication).recording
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
    private var autoReadSign = false
    private var packingReview = false
    private var capturePlanId = ""
    private var scanText by mutableStateOf<String?>(null)
    private var lookLanguage = Language.ENGLISH
    private lateinit var eyes: Eyes
    private var micAllowed by mutableStateOf(false)
    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed = granted
        if (!granted && recording.request?.capture == "voice") recording.finish("Microphone access is required to record.")
    }
    private val shareScreen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (recording.request?.capture != "screen" || recording.saving || recording.started != 0L) return@registerForActivityResult
        if (result.resultCode != RESULT_OK || result.data == null) {
            recording.finish("Screen sharing cancelled.")
        } else runCatching {
            startForegroundService(Intent(this, ScreenRecordingService::class.java).putExtra("grant", result.data))
        }.onFailure { recording.finish("Screen sharing couldn’t start. Please try again.") }
    }
    private val askForCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) looking = true else heard = "Allow camera access to use this option."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // Android slows the model down when the screen is off.
        ears = Ears(this)
        eyes = Eyes(this)
        heyBuddy = HeyBuddy(this, streamCommand = true) { wakes++ }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) askForMic.launch(Manifest.permission.RECORD_AUDIO)
        ears.checkLanguages(listOf("en-IN", "hi-IN")) { languages = it }
        // Create the application-scoped state outside Compose's initial snapshot.
        // Quick mode can finish loading before the first composition commits.
        val session = buddy
        setContent { Screen(session) }
    }

    override fun onStart() {
        super.onStart()
        micAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        onScreen = true
    }

    /** The microphone is used only while the app is on the screen. */
    override fun onStop() {
        onScreen = false
        if (!isChangingConfigurations) recording.leaveForeground()
        if (!isChangingConfigurations && recording.request?.capture == "voice") {
            if (recording.started != 0L) recording.finish() else recording.finish("Voice recording cancelled.")
        }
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
        eyes.close()
        if (tone.isInitialized()) ready.release()
        super.onDestroy()
    }

    private fun ask(buddy: Buddy, text: String, askedAtMs: Long = SystemClock.elapsedRealtime(), source: String = "Typed") =
        buddy.ask(text, askedAtMs, source) response@{ line ->
            val reply = line.reply ?: return@response
            if (reply.route == Route.READ_SCENE || reply.playBack) runOnUiThread {
                if (!onScreen || looking || recording.request != null || buddy.lines.lastOrNull() !== line) return@runOnUiThread
                when {
                    reply.capture == "screen" || reply.capture == "voice" -> {
                        heyBuddy.stop()
                        recording.begin(reply)
                        if (reply.capture == "screen") runCatching {
                            shareScreen.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
                        }.onFailure { recording.finish("Screen sharing is unavailable.") }
                        else if (!micAllowed) askForMic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    reply.playBack -> recording.playing = buddy.events.find { it.id in reply.evidence && it.isRecording }
                    else -> openCamera(Language.of(text), reply.capture ?: "sign", reply.seconds, reply.packingReview, automatic = true, planId = reply.planId)
                }
            }
        }

    private fun openCamera(language: Language, mode: String = "sign", seconds: Int = 10, packing: Boolean = false, automatic: Boolean = false, planId: String = "") {
        if (buddy.analysing) {
            android.widget.Toast.makeText(this, "Finish the current capture first.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        buddy.dismissSuggestion()
        packingReview = packing
        capturePlanId = planId
        autoReadSign = automatic && mode == "sign"
        reading = false
        duration = seconds
        if (listening) { ears.cancel(); listening = false }
        heyBuddy.stop()
        cameraMode = mode
        captureAt = System.currentTimeMillis()
        lookLanguage = language
        askForCamera.launch(Manifest.permission.CAMERA)
    }

    private fun toggleMic(buddy: Buddy, tag: String, command: android.os.ParcelFileDescriptor? = null) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            heard = "Allow microphone access or type your reply."
            return
        }
        if (listening) return ears.finish()
        buddy.hush()
        heard = ""
        listening = true
        if (command == null) heyBuddy.stop()
        var endedAt = 0L
        ears.listen(tag, buddy.hints(), command, listener = object : Ears.Listener {
            override fun onPartial(text: String) { heard = text }
            override fun onEndOfSpeech() { endedAt = SystemClock.elapsedRealtime() }
            override fun onText(text: String) {
                heyBuddy.stop()
                listening = false
                heard = ""
                ask(buddy, text, endedAt.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(), "Voice")
            }
            override fun onError(message: String) {
                heyBuddy.stop()
                listening = false
                heard = message
            }
        })
    }

    /** Tells the user "go ahead" after "Hey Buddy". */
    private val tone = lazy { ToneGenerator(AudioManager.STREAM_MUSIC, 60) }
    private val ready by tone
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
        val request = recording.request
        val player = recording.playing
        val occupied = request != null || player != null
        LaunchedEffect(request, speaking, onScreen, micAllowed) {
            if (request?.capture == "voice" && onScreen && micAllowed && !speaking && recording.started == 0L && !recording.saving) {
                delay(160)
                if (recording.request === request && onScreen && !buddy.speaking) recording.start()
            }
        }
        val pending = occupied || buddy.busy || buddy.analysing || buddy.lines.lastOrNull()?.let { it.reply == null } == true
        LaunchedEffect(Unit) { while (!heyBuddy.available) delay(200); wakeReady = true }
        LaunchedEffect(handsFree, onScreen, micAllowed, buddy.ready, listening, pending, speaking, looking, buddy.awaitingReviewVoice) {
            if (handsFree && onScreen && micAllowed && buddy.ready && !listening && !pending && !speaking &&
                !looking && !buddy.awaitingReviewVoice) heyBuddy.start()
            else if (!listening || !onScreen || !micAllowed || !handsFree) heyBuddy.stop()
        }
        LaunchedEffect(onScreen, online, listening, pending, speaking, buddy.lines.size, looking, buddy.review) {
            if (onScreen && !buddy.awaitingReviewVoice && !looking && online && !listening && !pending && !speaking && buddy.waitingQuestion != null) {
                delay(700) // The network needs a moment after it reports ready.
                buddy.answerWaiting()
            }
        }
        LaunchedEffect(wakes) {
            if (wakes == 0) return@LaunchedEffect
            if (!onScreen || !handsFree || listening || looking || pending || speaking) {
                heyBuddy.stop()
                return@LaunchedEffect
            }
            val command = heyBuddy.commandInput
            runCatching { ready.startTone(ToneGenerator.TONE_PROP_BEEP, 80) }
            if (command == null) delay(120)
            if (onScreen && handsFree && recording.request == null && recording.playing == null &&
                !looking && !listening && !buddy.busy && !buddy.speaking)
                toggleMic(buddy, if (hindi) "hi-IN" else "en-IN", command)
            else heyBuddy.stop()
        }
        LaunchedEffect(buddy.awaitingReviewVoice, onScreen, listening, looking, speaking, pending) {
            if (buddy.awaitingReviewVoice && onScreen && !listening && !looking && !speaking && !pending) {
                delay(180)
                if (!looking && !listening && buddy.review != null && buddy.awaitingReviewVoice) {
                    ready.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
                    delay(120)
                    if (onScreen && !looking && !listening && buddy.review != null && buddy.awaitingReviewVoice) {
                        buddy.clearReviewVoicePrompt()
                        toggleMic(buddy, if (hindi) "hi-IN" else "en-IN")
                    }
                }
            }
        }
        val mode = cameraMode
        val started = captureAt
        val wantsList = packingReview
        val planId = capturePlanId
        val language = lookLanguage
        BynapseScreen(
            ScreenState(
                ready = buddy.ready, status = buddy.status, online = online, busy = pending, analysing = buddy.analysing,
                modelInstall = buddy.modelInstall,
                listening = listening, heard = heard, speaking = speaking, hindi = hindi,
                handsFree = handsFree, handsFreeAvailable = wakeReady, languages = languages,
                voices = buddy.offlineVoices().mapValues { it.value.size },
                lines = buddy.lines.toList(), spentInr = buddy.spentInr, cloudLog = buddy.cloudLog,
                events = buddy.events, duration = duration, review = buddy.review, cameraMode = mode, scanText = scanText,
                recording = request?.capture, recordingSeconds = request?.seconds ?: 0, recordingStart = recording.started,
                identifyingItems = request?.identifyItems == true,
                savingRecording = recording.saving, player = player.takeIf { onScreen && !speaking },
                facts = buddy.facts, looking = looking, reading = reading, autoReadSign = autoReadSign && onScreen,
            ),
            ScreenActions(
                stopRecording = { recording.finish() },
                cancelRecording = { recording.finish("Recording cancelled.") },
                play = { event ->
                    if (!occupied && !pending && !listening && !looking) {
                        heyBuddy.stop()
                        buddy.hush()
                        recording.playing = event
                    }
                },
                closePlayer = { recording.playing = null },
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
                addFromHistory = { changes, event -> buddy.change(changes, event.source, null, event) },
                editEvent = buddy::editEvent, deleteEvents = buddy::deleteEvents,
                capture = { kind, seconds -> openCamera(Language.ENGLISH, kind, seconds) },
                packCapture = { kind -> openCamera(if (hindi) Language.HINDI else Language.ENGLISH, kind, packing = true) },
                decide = buddy::decide,
                approveItems = buddy::approveItems,
                pauseReview = {
                    buddy.clearReviewVoicePrompt()
                    if (listening) { ears.cancel(); listening = false; heard = "" }
                    buddy.hush()
                },
                analysing = buddy::setAnalysingCapture,
                saveMedia = { media, labels, text -> buddy.saveMedia(mode, started, media, labels, text, wantsList, language, planId) },
                forget = { buddy.forget(it) },
                camera = { openCamera(if (hindi) Language.HINDI else Language.ENGLISH) },
                openPreview = { view ->
                    eyes.open(this, view) {
                        looking = false
                        android.widget.Toast.makeText(this, "Camera unavailable. Close other camera apps and try again.", android.widget.Toast.LENGTH_LONG).show()
                    }
                }, releasePreview = eyes::close,
                closeCamera = { looking = false },
                read = read@{
                    if (!onScreen || !looking || reading || started != captureAt) return@read
                    reading = true
                    eyes.look { look ->
                        if (started != captureAt || isDestroyed) return@look
                        reading = false
                        if (looking && onScreen) {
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

}
