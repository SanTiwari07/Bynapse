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
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.bynapse.app.ui.*
import com.bynapse.core.Language
import com.bynapse.core.Route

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
        setContent { Screen(buddy) }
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

    private var handsFree by mutableStateOf(false)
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
                override fun onLost(network: Network) { online = false }
            }
            manager.registerDefaultNetworkCallback(callback)
            onDispose { manager.unregisterNetworkCallback(callback) }
        }
        val speaking = buddy.speaking
        val pending = buddy.busy || buddy.lines.lastOrNull()?.let { it.reply == null } == true
        BynapseScreen(
            ScreenState(
                ready = buddy.ready, status = buddy.status, online = online, busy = pending,
                listening = listening, heard = heard, speaking = speaking, hindi = hindi,
                handsFree = handsFree, handsFreeAvailable = false, languages = languages,
                voices = buddy.offlineVoices().mapValues { it.value.size },
                lines = buddy.lines.toList(), spentInr = buddy.spentInr, cloudLog = buddy.cloudLog,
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
                setHindi = { hindi = it }, setHandsFree = { handsFree = it },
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
                            buddy.readScene(look, lookLanguage)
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
