package com.bynapse.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bynapse.app.LocalModel.Companion.stream
import com.google.ai.edge.litertlm.Conversation
import com.bynapse.core.Assistant
import com.bynapse.core.CloudGateway
import com.bynapse.core.CloudLogEntry
import com.bynapse.core.CostMeter
import com.bynapse.core.EgressGuard
import com.bynapse.core.Fact
import com.bynapse.core.Language
import com.bynapse.core.Look
import com.bynapse.core.Memory
import com.bynapse.core.PhoneModel
import com.bynapse.core.Reply
import com.bynapse.core.Route
import com.bynapse.core.SecretVault
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors

data class Line(val user: String, val reply: Reply?, val firstSoundMs: Long?)

/** Connects the assistant to this phone's model, voice, network and storage, and holds what the screen shows. */
class Buddy(private val context: Context, memoryName: String = "memory.enc") {
    val lines = mutableStateListOf<Line>()
    var status by mutableStateOf("Loading the on-phone model…")
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var spentInr by mutableStateOf(0.0)
        private set
    var cloudLog by mutableStateOf(emptyList<CloudLogEntry>())
        private set
    var facts by mutableStateOf(emptyList<Fact>())
        private set

    private val worker = Executors.newSingleThreadExecutor()
    private val file = MemoryFile(context, memoryName)
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private val mouth = Mouth(context) { }
    private val cloud = Cloud { firstSound() }
    private val model = LocalModel(context)
    private val phoneModel = object : PhoneModel {
        private var prepared: Pair<String, Conversation>? = null

        override fun prepare(system: String) {
            if (prepared?.first == system) return
            prepared?.second?.close() // The engine allows one conversation at a time.
            prepared = null
            prepared = system to model.conversation(system)
        }

        override fun generate(system: String, prompt: String, onText: (String) -> Boolean) {
            prepare(system)
            val chat = prepared!!.second
            prepared = null // Each conversation answers one turn: context is rebuilt so cloud turns are included.
            chat.use { runBlocking { it.stream(prompt).takeWhile { text -> !hushed && onText(text) }.collect { } } }
        }
    }
    private var meter = CostMeter()
    private lateinit var gateway: CloudGateway
    private lateinit var assistant: Assistant

    @Volatile private var askedAt = 0L
    @Volatile private var firstSoundAt = 0L
    @Volatile private var hushed = false

    init {
        startChat()
        worker.execute {
            runCatching { file.read()?.let(memory::load) }
                .onFailure { status = "Saved memory could not be opened" }
            guard.restore(memory.privateFacts())
            facts = memory.all()
            runCatching {
                check(LocalModel.modelFile(context).exists()) { "Model file missing. Run scripts/install-model.sh" }
                model.load()
                model.conversation(Assistant.PERSONA).use { runBlocking { it.stream("Hi").collect { } } } // warm up
                assistant.prepareForNextTurn()
            }.onSuccess { ready = true; status = "Ready" }.onFailure { status = it.message ?: "The on-phone model did not load" }
        }
    }

    /** A fresh chat with a fresh ₹1 budget. Memory is kept. */
    fun startChat() {
        meter = CostMeter()
        gateway = CloudGateway(guard, meter, cloud.transports, cloud.searchInr)
        assistant = Assistant(memory, guard, gateway, phoneModel, ::isOnline)
        lines.clear()
        spentInr = 0.0
        cloudLog = emptyList()
    }

    /** Reads out what the camera saw. */
    fun readScene(look: Look, language: Language, onDone: (Line) -> Unit = {}) {
        hushed = false
        lines += Line("📷", null, null)
        val index = lines.lastIndex
        worker.execute {
            val line = Line("📷", assistant.readScene(look, language) { if (!hushed) mouth.say(it) }, null)
            if (index < lines.size) lines[index] = line
            onDone(line)
        }
    }

    /** [askedAtMs] is when the user stopped talking, from SystemClock.elapsedRealtime. */
    fun ask(text: String, askedAtMs: Long = SystemClock.elapsedRealtime(), onDone: (Line) -> Unit = {}) {
        if (!ready || text.isBlank()) return
        busy = true
        hushed = false
        askedAt = askedAtMs
        firstSoundAt = 0
        lines += Line(text, null, null)
        val index = lines.lastIndex
        mouth.onFirstSound = ::firstSound
        worker.execute {
            val reply = runCatching { assistant.reply(text) { if (!hushed) mouth.say(it) } }
                .getOrElse { Reply("Sorry, something went wrong on the phone.", Route.CHAT, false, note = it.javaClass.simpleName) }
            runCatching { file.write(memory.toJson()) }.onFailure { status = "Could not save memory" }
            facts = memory.all()
            cloudLog = gateway.log
            spentInr = meter.spentInr
            // Speech usually starts just after the first sentence is ready.
            val waitUntil = SystemClock.elapsedRealtime() + 1_500
            while (firstSoundAt == 0L && !hushed && SystemClock.elapsedRealtime() < waitUntil) Thread.sleep(10)
            val line = Line(text, reply, firstSoundAt.takeIf { it > 0 }?.minus(askedAt))
            if (index < lines.size) lines[index] = line
            busy = false
            onDone(line)
            runCatching { assistant.prepareForNextTurn() }
        }
    }

    fun forget(id: Int) = worker.execute {
        memory.delete(id)
        runCatching { file.write(memory.toJson()) }.onFailure { status = "Could not save memory" }
        facts = memory.all()
    }

    /** Tap to interrupt. */
    fun hush() {
        hushed = true
        mouth.hush()
        cloud.hush()
    }

    /** Names and places the user has mentioned, so the offline recognizer spells them right. */
    fun hints(): List<String> = COMMON_HINTS + facts.filterNot { it.isPrivate }
        .flatMap { fact -> Regex("""\p{Lu}\p{L}{2,}""").findAll(fact.text).map { it.value } }.distinct().take(40)

    fun offlineVoices() = mouth.offlineVoices()

    fun isOnline(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun firstSound() { if (firstSoundAt == 0L) firstSoundAt = SystemClock.elapsedRealtime() }


    private companion object {
        val COMMON_HINTS = listOf("Buddy", "PIN", "OTP", "Indiranagar", "Koramangala", "Halasuru", "Namma Metro", "Bengaluru", "Lenskart")
    }
}
