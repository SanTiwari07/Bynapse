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
import com.bynapse.core.Event
import com.bynapse.core.VideoCommand
import com.bynapse.core.SceneText
import com.bynapse.core.Change
import com.bynapse.core.Personal
import com.bynapse.core.visualSummary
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
import java.util.concurrent.atomic.AtomicInteger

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

    var events by mutableStateOf(emptyList<Event>())
        private set
    var review by mutableStateOf<Event?>(null)
        private set
    var awaitingReviewVoice by mutableStateOf(false)
        private set

    fun clearReviewVoicePrompt() { awaitingReviewVoice = false }
    private var canWrite = true
    private val worker = Executors.newSingleThreadExecutor()
    private var file = MemoryFile(context, memoryName)
    private var memory = Memory()
    private var guard = EgressGuard(SecretVault())
    private var offline = false
    private var phoneSpeaking by mutableStateOf(false)
    private var cloudSpeaking by mutableStateOf(false)
    val speaking: Boolean get() = phoneSpeaking || cloudSpeaking
    private val mouth = Mouth(context) { phoneSpeaking = it }
    private val cloud = Cloud({ firstSound() }, { cloudSpeaking = it })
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
    /** Each question gets a number. An older answer stops as soon as the user asks again or taps to interrupt. */
    private val latest = AtomicInteger()
    @Volatile private var running = 0
    private val hushed get() = running != latest.get()

    init {
        startChat()
        worker.execute {
            runCatching { file.read()?.let(memory::load) }
                .onFailure { canWrite = false; status = "Saved memory could not be opened" }
            if (canWrite && memoryName == "memory.enc") {
                // After process death, discard any unconfirmed encrypted recordings.
                val saved = memory.events().map { it.media }.toSet()
                context.noBackupFilesDir.listFiles()?.filter { it.extension == "media" && it.nameWithoutExtension !in saved }
                    ?.forEach { deleteMedia(context, it.nameWithoutExtension) }
            }
            guard.restore(memory.privateFacts())
            refresh()
            runCatching {
                check(LocalModel.modelFile(context).exists()) { "Model file missing. Run scripts/install-model.sh" }
                model.load()
                model.conversation(Assistant.PERSONA).use { runBlocking { it.stream("Hi").collect { } } } // warm up
                assistant.prepareForNextTurn()
            }.onSuccess { ready = true; if (canWrite) status = "Ready" }.onFailure { status = it.message ?: "The on-phone model did not load" }
        }
    }

    /** Run between conversations on the worker so the last prefill has finished. */
    internal fun resetForEval(index: Int, forceOffline: Boolean, done: () -> Unit) {
        check(BuildConfig.DEBUG)
        worker.execute {
            file = MemoryFile(context, "eval-$index.enc")
            memory = Memory()
            guard = EgressGuard(SecretVault())
            facts = emptyList()
            offline = forceOffline
            startChat()
            assistant.prepareForNextTurn()
            done()
        }
    }

    /** A fresh chat with a fresh ₹1 budget. Memory is kept. */
    fun startChat() {
        meter = CostMeter()
        gateway = CloudGateway(guard, meter, cloud.transports, cloud.searchInr)
        assistant = Assistant(memory, guard, gateway, phoneModel, ::isOnline, { hushed }, { if (!hushed) mouth.say(it, aside = true) })
        lines.clear()
        spentInr = 0.0
        cloudLog = emptyList()
    }

    /** Reads out what the camera saw. */
    fun readScene(look: Look, language: Language, onDone: (Line) -> Unit = {}) {
        val mine = latest.incrementAndGet()
        val waiting = Line("📷", null, null).also { lines += it }
        worker.execute {
            running = mine
            val line = Line("📷", assistant.readScene(look, language) { if (!hushed) mouth.say(it) }, null)
            replace(waiting, line)
            onDone(line)
        }
    }

    /** [askedAtMs] is when the user stopped talking, from SystemClock.elapsedRealtime. */
    fun ask(text: String, askedAtMs: Long = SystemClock.elapsedRealtime(), source: String = "Typed", onDone: (Line) -> Unit = {}) {
        if (!ready || text.isBlank()) return
        busy = true
        val mine = latest.incrementAndGet()
        val waiting = Line(text, null, null).also { lines += it }
        worker.execute {
            running = mine
            askedAt = askedAtMs
            firstSoundAt = 0
            mouth.onFirstSound = ::firstSound
            val reply = runCatching {
                val choice = if (review != null) VideoCommand.decision(text) else null
                if (choice != null) {
                    guard.inspect(text)
                    resolveReview(choice).also { speak(it.text) }
                } else assistant.reply(text, source, ::speak)
            }
                .getOrElse { Reply("Sorry, something went wrong on the phone.", Route.CHAT, false, note = it.javaClass.simpleName) }
            finish(waiting, reply, mine, onDone)
        }
    }

    private fun finish(waiting: Line, reply: Reply, mine: Int, onDone: (Line) -> Unit) {
        persist()
        cloudLog = gateway.log
        spentInr = meter.spentInr
        // Speech usually starts just after the first sentence is ready.
        val waitUntil = SystemClock.elapsedRealtime() + 1_500
        while (firstSoundAt == 0L && !hushed && SystemClock.elapsedRealtime() < waitUntil) Thread.sleep(10)
        val line = Line(waiting.user, reply, firstSoundAt.takeIf { it > 0 }?.minus(askedAt))
        replace(waiting, line)
        busy = mine != latest.get() && lines.any { it.reply == null }
        onDone(line)
        runCatching { assistant.prepareForNextTurn() }
    }

    /** The two voices never talk over each other. */
    private fun speak(sentence: String) {
        while (cloudSpeaking && !hushed) Thread.sleep(10)
        if (!hushed) mouth.say(sentence)
    }

    /** Call when the user starts to talk. */
    fun warmUp() { if (isOnline() && meter.canAffordLive()) cloud.warmUp() }

    fun networkLost() = cloud.coolDown()

    val waitingQuestion: String? get() = assistant.waitingQuestion

    /** Call when the network is back: says the answer that had to wait, without being asked again. */
    fun answerWaiting(onDone: (Line) -> Unit = {}) {
        val question = assistant.waitingQuestion ?: return
        busy = true
        val mine = latest.incrementAndGet()
        val waiting = Line(question, null, null).also { lines += it }
        worker.execute {
            running = mine
            speak(assistant.backOnline(question))
            while (phoneSpeaking && !hushed) Thread.sleep(10)
            askedAt = SystemClock.elapsedRealtime()
            firstSoundAt = 0
            mouth.onFirstSound = ::firstSound
            val reply = runCatching { assistant.answerWaiting(::speak) }.getOrNull()
                ?: Reply("Sorry, something went wrong on the phone.", Route.LIVE_INFO, false)
            finish(waiting, reply, mine, onDone)
        }
    }

    /** Does nothing if a new chat has started since. */
    private fun replace(waiting: Line, line: Line) {
        val index = lines.indexOfFirst { it === waiting }
        if (index >= 0) lines[index] = line
    }

    private fun refresh() {
        facts = memory.all()
        events = memory.events()
    }

    private fun persist(): Boolean {
        val saved = canWrite && runCatching { file.write(memory.toJson()) }.isSuccess
        if (!saved) status = "Could not save memory"
        refresh()
        return saved
    }

    fun forget(id: Int) = deleteEvents(setOf("note-$id"))

    fun deleteEvents(ids: Set<String>) = worker.execute {
        val media = memory.erase(ids)
        assistant.invalidateEvidence()
        lines.removeAll { line -> line.reply?.evidence?.any { it in ids } == true }
        if (persist()) media.forEach { deleteMedia(context, it) }
    }

    fun change(changes: List<Change>, source: String, raw: String?) = worker.execute {
        val text = changes.joinToString(", ") { (it.action + " " + it.item).trim() }
        if (guard.inspect(text).holdsSecret) {
            android.os.Handler(context.mainLooper).post {
                android.widget.Toast.makeText(context, "Keep private values out of your checklist.", android.widget.Toast.LENGTH_LONG).show()
            }
            return@execute
        }
        val event = memory.record(source, text, "packing", changes, ocr = raw.orEmpty())
        assistant.focus(event)
        persist()
    }

    fun editEvent(event: Event, text: String) = worker.execute {
        val secret = guard.inspect(text).holdsSecret
        if (event.kind == "object") {
            val changes = Personal.parse(text, memory.events())?.changes.orEmpty()
            if (secret || changes.isEmpty() || changes.any { it.action !in setOf("place", "give", "clear") }) {
                android.os.Handler(context.mainLooper).post {
                    android.widget.Toast.makeText(context, "Try “My phone is under the table”.", android.widget.Toast.LENGTH_LONG).show()
                }
                return@execute
            }
            assistant.focus(memory.record("Typed", text, "object", changes))
        } else {
            if (secret || Personal.isPersonal(text)) {
                if (event.kind == "note") memory.revise(event.copy(isPrivate = true), text)
                else memory.revise(event.copy(isPrivate = secret || event.isPrivate), text)
            } else memory.revise(event, text)
            assistant.invalidateEvidence()
            lines.removeAll { it.reply?.evidence?.contains(event.id) == true }
        }
        persist()
    }

    fun saveMedia(kind: String, at: Long, media: String, labels: List<String>, ocr: String) = worker.execute {
        if (kind == "video") {
            review?.let { deleteMedia(context, it.media) }
            val clip = Event(media, at, "Video", "Video memory", kind, labels = labels,
                ocr = ocr, media = media, isPrivate = SceneText(ocr).looksPrivate)
            awaitingReviewVoice = false
            review = clip
            val mine = latest.incrementAndGet()
            running = mine
            val details = when {
                clip.isPrivate -> "Private text detected."
                labels.isEmpty() -> "No clear objects detected."
                else -> "I recognised ${labels.joinToString()}."
            }
            val startWait = SystemClock.elapsedRealtime() + 1_500
            while ((busy || speaking) && !hushed && SystemClock.elapsedRealtime() < startWait) Thread.sleep(20)
            if (!hushed) {
                mouth.say("$details Do you want to keep this video?")
                val spokenStart = SystemClock.elapsedRealtime() + 1_500
                while (!phoneSpeaking && !hushed && SystemClock.elapsedRealtime() < spokenStart) Thread.sleep(20)
                val spokenEnd = SystemClock.elapsedRealtime() + 12_000
                while (phoneSpeaking && !hushed && SystemClock.elapsedRealtime() < spokenEnd) Thread.sleep(20)
                if (!hushed && review?.id == clip.id) awaitingReviewVoice = true
            }
            return@execute
        }
        val source = kind.replaceFirstChar { it.uppercase() }
        val event = memory.record(source, "$source memory", kind, labels = labels, ocr = ocr, media = media, at = at)
        assistant.focus(event)
        if (persist()) {
            val summary = event.visualSummary()
            lines += Line("Remember $kind", Reply(summary, Route.RECALL,
                false, evidence = listOf(event.id)), null)
            if (!busy && !speaking) mouth.say(summary)
        }
    }

    fun decide(keep: Boolean) {
        awaitingReviewVoice = false
        hush()
        worker.execute {
            if (review != null) lines += Line(if (keep) "Keep video" else "Discard video", resolveReview(keep), null)
        }
    }

    private fun resolveReview(keep: Boolean): Reply {
        awaitingReviewVoice = false
        val clip = review ?: return Reply("No video to review.", Route.RECALL, false)
        review = null
        if (!keep) {
            deleteMedia(context, clip.media)
            return Reply("Video discarded.", Route.RECALL, false)
        }
        val event = memory.record("Video", clip.text, "video", labels = clip.labels,
            ocr = clip.ocr, media = clip.media, at = clip.at)
        if (!persist()) {
            memory.erase(setOf(event.id))
            refresh()
            review = clip
            return Reply("I couldn't save the video. Please try again.", Route.RECALL, false)
        }
        assistant.focus(event)
        return Reply("Video saved. " + event.visualSummary(), Route.RECALL, false, evidence = listOf(event.id))
    }

    /** Tap to interrupt. */
    fun hush() {
        latest.incrementAndGet()
        mouth.hush()
        cloud.hush()
    }

    /** Names and places the user has mentioned, so the offline recognizer spells them right. */
    fun hints(): List<String> = COMMON_HINTS + facts.filterNot { it.isPrivate }
        .flatMap { fact -> Regex("""\p{Lu}\p{L}{2,}""").findAll(fact.text).map { it.value } }.distinct().take(40)

    fun offlineVoices() = mouth.offlineVoices()

    fun isOnline(): Boolean {
        if (offline) return false
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun firstSound() { if (firstSoundAt == 0L) firstSoundAt = SystemClock.elapsedRealtime() }

    private companion object {
        val COMMON_HINTS = listOf("Buddy", "PIN", "OTP", "Indiranagar", "Koramangala", "Halasuru", "Namma Metro", "Bengaluru", "Lenskart")
    }
}
