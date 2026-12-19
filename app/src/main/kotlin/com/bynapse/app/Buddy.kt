package com.bynapse.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bynapse.app.LocalModel.Companion.stream
import com.google.ai.edge.litertlm.Conversation
import com.bynapse.core.Assistant
import com.bynapse.core.ActionApproval
import com.bynapse.core.CloudGateway
import com.bynapse.core.CloudKind
import com.bynapse.core.CloudTransport
import com.bynapse.core.CloudLogEntry
import com.bynapse.core.CostMeter
import com.bynapse.core.EgressGuard
import com.bynapse.core.Fact
import com.bynapse.core.Event
import com.bynapse.core.VideoCommand
import com.bynapse.core.VisualPacking
import com.bynapse.core.Change
import com.bynapse.core.Personal
import com.bynapse.core.visualSummary
import com.bynapse.core.screenItems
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

/** Numerical and fixed-code trace only. Never use user text or the pending private answer here. */
data class TurnTrace(
    val source: String,
    val online: Boolean,
    val elapsedMs: Long,
    val calls: Int,
    val costInr: Double,
    val action: String?,
    val saved: Boolean,
)

data class Line(val user: String, val reply: Reply?, val firstSoundMs: Long?, val trace: TurnTrace? = null)

/** Connects the assistant to this phone's model, voice, network and storage, and holds what the screen shows. */
class Buddy(private val context: Context, memoryName: String = "memory.enc") {
    val lines = mutableStateListOf<Line>()
    var status by mutableStateOf("Loading the on-phone model…")
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var spentInr by mutableDoubleStateOf(0.0)
        private set
    var cloudLog by mutableStateOf(emptyList<CloudLogEntry>())
        private set
    var facts by mutableStateOf(emptyList<Fact>())
        private set

    var events by mutableStateOf(emptyList<Event>())
        private set
    var review by mutableStateOf<Event?>(null)
        private set
    var analysing by mutableStateOf(false)
        private set
    fun setAnalysingCapture(active: Boolean) { analysing = active }
    private var reviewPacking = false
    private var reviewLanguage = Language.ENGLISH
    var awaitingReviewVoice by mutableStateOf(false)
        private set

    fun clearReviewVoicePrompt() { awaitingReviewVoice = false }
    private var canWrite = true
    private val worker = Executors.newSingleThreadExecutor()
    private var file = MemoryFile(context, memoryName)
    private var memory = Memory(java.time.ZoneId.systemDefault())
    private var guard = EgressGuard(SecretVault())
    @Volatile private var offline = false

    internal fun setEvalOffline(value: Boolean) {
        check(BuildConfig.DEBUG)
        offline = value
    }
    internal var evalPlaces = emptyList<String>()
        private set
    private var evaluating = false
    private var evalTextOnly = false
    private var evalCloud = false
    private var phoneSpeaking by mutableStateOf(false)
    private var cloudSpeaking by mutableStateOf(false)
    val speaking: Boolean get() = phoneSpeaking || cloudSpeaking
    private val mouth = Mouth(context) { phoneSpeaking = it }
    private val cloud = Cloud(context, { firstSound() }, { cloudSpeaking = it })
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
    internal fun resetForEval(index: Int, forceOffline: Boolean, textOnly: Boolean = false,
                              allowCloud: Boolean = false, done: () -> Unit) {
        check(BuildConfig.DEBUG)
        worker.execute {
            file = MemoryFile(context, "eval-$index.enc")
            review = null
            awaitingReviewVoice = false
            analysing = false
            memory = Memory(java.time.ZoneId.systemDefault())
            guard = EgressGuard(SecretVault())
            facts = emptyList()
            offline = forceOffline
            evaluating = true
            evalTextOnly = textOnly
            evalCloud = allowCloud
            evalPlaces = emptyList()
            startChat()
            assistant.prepareForNextTurn()
            done()
        }
    }

    /** A fresh chat with a fresh ₹1 budget. Memory is kept. */
    fun startChat() {
        meter = CostMeter()
        val transports = if (!BuildConfig.DEBUG || !evaluating) cloud.transports else if (!evalCloud) {
            // Leave attempted requests visible to the evaluation, without spending a demo credit.
            CloudKind.entries.associateWith { CloudTransport { error("External call outside test scope") } }
        } else {
            val search = cloud.transports.getValue(CloudKind.SEARCH)
            val enabled = if (evalTextOnly) cloud.transports - CloudKind.LIVE else cloud.transports
            enabled + (CloudKind.SEARCH to CloudTransport { request ->
                evalPlaces = emptyList()
                search.send(request).also { reply ->
                    if (reply.modelVersion == "Serper places") {
                        evalPlaces = reply.text.lines().filter { ',' in it }.map { it.substringBefore(',') }
                    }
                }
            })
        }
        gateway = CloudGateway(guard, meter, transports, cloud.searchInr)
        assistant = Assistant(memory, guard, gateway, phoneModel, ::isOnline, { hushed }, { if (!hushed) mouth.say(it, aside = true) })
        lines.clear()
        spentInr = 0.0
        cloudLog = emptyList()
    }

    /** Reads out what the camera saw. */
    fun readScene(look: Look, language: Language, onDone: (Line) -> Unit = {}) {
        val mine = latest.incrementAndGet()
        val waiting = Line("📷", null, null).also { lines += it }
        val at = SystemClock.elapsedRealtime()
        busy = true
        worker.execute {
            running = mine
            memory.clearActionResult()
            askedAt = at
            firstSoundAt = 0
            mouth.onFirstSound = ::firstSound
            val offset = gateway.log.size
            val online = isOnline()
            val reply = assistant.readScene(look, language, ::speak)
            finish(waiting, reply, mine, "OCR", online, offset, onDone)
        }
    }

    /** [askedAtMs] is when the user stopped talking, from SystemClock.elapsedRealtime. */
    fun ask(text: String, askedAtMs: Long = SystemClock.elapsedRealtime(), source: String = "Typed", onDone: (Line) -> Unit = {}) {
        if (!ready || text.isBlank()) return
        busy = true
        val mine = latest.incrementAndGet()
        val waiting = Line(text, null, null).also { lines += it }
        val reviewedId = review?.id
        worker.execute {
            running = mine
            val online = isOnline()
            val callOffset = gateway.log.size
            memory.clearActionResult()
            askedAt = askedAtMs
            firstSoundAt = 0
            mouth.onFirstSound = ::firstSound
            val reply = runCatching {
                val capture = review?.takeIf { it.id == reviewedId && guard.permitsReviewCommand(text) }
                val add = capture != null && VisualPacking.addRequest(text)
                val choice = if (capture != null) VideoCommand.decision(text) else null
                if (reviewedId != null && review?.id != reviewedId && guard.permitsReviewCommand(text) &&
                    (VisualPacking.addRequest(text) || VideoCommand.decision(text) != null)) {
                    Reply("That review has closed. Nothing changed.", Route.RECALL, false).also { speak(it.text) }
                } else if (capture != null && VisualPacking.asksForList(text.lowercase().trimEnd('?', '.', '।')) && !add &&
                    VideoCommand.seconds(text) == null && !VideoCommand.isDeviceRequest(text) && !EgressGuard.mentionsSecret(text) &&
                    !Regex("""\b(?:take|capture|click|snap|shoot)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                    guard.inspect(text)
                    // A plain video review can describe every detection. Only packing
                    // prompts should filter out background objects such as chairs.
                    val names = if (reviewPacking) VisualPacking.candidates(capture) else capture.labels
                    Reply(reviewPrompt(capture, names), Route.RECALL, false).also { speak(it.text) }
                } else if (capture != null && (add || choice != null)) {
                    guard.inspect(text)
                    val keepOnly = VideoCommand.keepOnly(text)
                    val items = if (add || (reviewPacking && choice == true && !keepOnly)) VisualPacking.candidates(capture) else emptyList()
                    resolveReview(add || choice == true, items, ActionApproval.DETECTED).also { speak(it.text) }
                } else assistant.reply(text, source, ::speak)
            }
                .getOrElse { Reply("Sorry, something went wrong on the phone.", Route.CHAT, false, note = it.javaClass.simpleName) }
            finish(waiting, reply, mine, source, online, callOffset, onDone)
        }
    }

    private fun finish(waiting: Line, reply: Reply, mine: Int, source: String, online: Boolean,
                       callOffset: Int, onDone: (Line) -> Unit) {
        val saved = persist()
        cloudLog = gateway.log
        spentInr = meter.spentInr
        // Speech usually starts just after the first sentence is ready.
        val waitUntil = SystemClock.elapsedRealtime() + 1_500
        while (firstSoundAt == 0L && !hushed && SystemClock.elapsedRealtime() < waitUntil) Thread.sleep(10)
        val calls = cloudLog.drop(callOffset)
        val trace = TurnTrace(source, online, SystemClock.elapsedRealtime() - askedAt, calls.size,
            calls.sumOf { it.costInr }, memory.lastAction, saved)
        val line = Line(waiting.user, reply, firstSoundAt.takeIf { it > 0 }?.minus(askedAt), trace)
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

    fun networkLost() = cloud.coolDown()

    val waitingQuestion: String? get() = assistant.waitingQuestion

    /** Call when the network is back: says the answer that had to wait, without being asked again. */
    fun answerWaiting(onDone: (Line) -> Unit = {}): Boolean {
        if (!isOnline() || busy) return false
        val question = assistant.waitingQuestion ?: return false
        busy = true
        val mine = latest.incrementAndGet()
        val waiting = Line(question, null, null).also { lines += it }
        worker.execute {
            running = mine
            val callOffset = gateway.log.size
            memory.clearActionResult()
            speak(assistant.backOnline(question))
            while (phoneSpeaking && !hushed) Thread.sleep(10)
            askedAt = SystemClock.elapsedRealtime()
            firstSoundAt = 0
            mouth.onFirstSound = ::firstSound
            val reply = runCatching { assistant.answerWaiting(::speak) }.getOrNull()
                ?: Reply("Waiting for the network.", Route.LIVE_INFO, false, note = "Stopped")
            finish(waiting, reply, mine, "Resume", true, callOffset, onDone)
        }
        return true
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

    private fun blockedAction() {
        android.os.Handler(context.mainLooper).post {
            android.widget.Toast.makeText(context, "No changes saved. Check the names and try again.",
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    fun change(changes: List<Change>, source: String, raw: String?, capture: Event? = null) = worker.execute {
        val text = changes.joinToString(", ") { (it.action + " " + it.item).trim() }
        if (guard.privateDraft(text) || guard.privateDraft(raw.orEmpty())) {
            android.os.Handler(context.mainLooper).post {
                android.widget.Toast.makeText(context, "Keep private values out of your checklist.", android.widget.Toast.LENGTH_LONG).show()
            }
            return@execute
        }
        val event = memory.applyAction(source, text, "packing", changes, ActionApproval.REVIEWED,
            ocr = raw.orEmpty(), capture = capture) ?: return@execute blockedAction()
        if (persist()) assistant.focus(event) else {
            memory.erase(setOf(event.id))
            refresh()
            blockedAction()
        }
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
            val update = memory.applyAction("Typed", text, "object", changes, ActionApproval.REVIEWED)
                ?: return@execute blockedAction()
            if (persist()) assistant.focus(update) else {
                memory.erase(setOf(update.id))
                refresh()
                blockedAction()
            }
            return@execute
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

    internal fun saveRecording(kind: String, file: android.os.ParcelFileDescriptor, lengthMs: Long,
                               identifyItems: Boolean, done: (Event?) -> Unit) = worker.execute {
        val id = java.util.UUID.randomUUID().toString()
        val title = kind.replaceFirstChar(Char::uppercase) + " recording"
        var detectionFailed = false
        val event = runCatching {
            val labels = file.use {
                val bytes = recordingBytes(it, kind == "screen", lengthMs)
                check(bytes.isNotEmpty())
                mediaFile(context, id).writeBytes(bytes)
                if (kind == "screen" && identifyItems) runCatching { screenItems(context, it) }
                    .onFailure { error ->
                        detectionFailed = true
                        android.util.Log.w("Recording", "Screen analysis failed", error)
                    }.getOrDefault(emptyList())
                else emptyList()
            }
            val row = memory.record(kind.replaceFirstChar(Char::uppercase), title, kind, labels = labels, media = id)
            if (!persist()) {
                memory.erase(setOf(row.id))
                refresh()
                error("Recording index unavailable")
            }
            assistant.focus(row)
            row
        }.onFailure {
            deleteMedia(context, id)
            android.util.Log.w("Recording", "Save failed", it)
        }.getOrNull()
        val message = when {
            event == null -> "Couldn’t save the recording."
            detectionFailed -> "Screen recording saved. I couldn’t analyse the frames."
            identifyItems && event.labels.isEmpty() -> "Screen recording saved. I couldn’t identify any items clearly."
            identifyItems -> "Screen recording saved. " + event.screenItems()
            else -> "$title saved on this phone."
        }
        lines += Line(title, Reply(message, Route.RECALL, false, evidence = listOfNotNull(event?.id)), null)
        if (identifyItems && !busy && !speaking) mouth.say(message)
        done(event)
    }

    fun saveMedia(kind: String, at: Long, media: String, labels: List<String>, ocr: String,
                  packing: Boolean = false, language: Language = Language.ENGLISH) = worker.execute {
        val source = kind.replaceFirstChar { it.uppercase() }
        val privateCapture = assistant.isPrivateScene(ocr)
        if (kind == "video" || packing) {
            if (review != null) {
                analysing = false
                deleteMedia(context, media)
                return@execute
            }
            val clip = Event(media, at, source, "$source memory", kind, labels = labels,
                ocr = ocr, media = media, isPrivate = privateCapture)
            awaitingReviewVoice = false
            val items = VisualPacking.candidates(clip)
            reviewPacking = packing && items.isNotEmpty()
            reviewLanguage = language
            review = clip
            analysing = false
            val mine = latest.incrementAndGet()
            running = mine
            val prompt = reviewPrompt(clip, if (reviewPacking) items else labels)
            val startWait = SystemClock.elapsedRealtime() + 1_500
            while ((busy || speaking) && !hushed && SystemClock.elapsedRealtime() < startWait) Thread.sleep(20)
            if (!hushed) {
                mouth.say(prompt)
                val spokenStart = SystemClock.elapsedRealtime() + 1_500
                while (!phoneSpeaking && !hushed && SystemClock.elapsedRealtime() < spokenStart) Thread.sleep(20)
                val spokenEnd = SystemClock.elapsedRealtime() + 12_000
                while (phoneSpeaking && !hushed && SystemClock.elapsedRealtime() < spokenEnd) Thread.sleep(20)
                if (!hushed && review?.id == clip.id) awaitingReviewVoice = true
            }
            return@execute
        }
        val event = memory.record(source, "$source memory", kind, labels = labels, ocr = ocr, media = media, at = at, privateCapture = privateCapture)
        if (persist()) {
            assistant.focus(event)
            val summary = event.visualSummary()
            lines += Line("Remember $kind", Reply(summary, Route.RECALL,
                false, evidence = listOf(event.id)), null)
            if (!busy && !speaking) mouth.say(summary)
        } else {
            memory.erase(setOf(event.id))
            refresh()
            deleteMedia(context, media)
            lines += Line("Remember photo", Reply("I couldn't save that photo.", Route.RECALL, false), null)
        }
        analysing = false
    }

    private fun reviewPrompt(clip: Event, labels: List<String>): String {
        val names = labels.joinToString()
        return when (reviewLanguage) {
            Language.HINDI -> when {
                clip.isPrivate -> "निजी जानकारी मिली। इसे सेव करूँ?"
                labels.isEmpty() -> "सामान साफ़ नहीं दिखा। इसे सेव करूँ?"
                reviewPacking -> "$names दिखे। इसे सेव करके सामान पैकिंग लिस्ट में जोड़ दूँ?"
                else -> "$names दिखे। इसे सेव करूँ?"
            }
            Language.HINGLISH -> when {
                clip.isPrivate -> "Private text mila. Ise save karun?"
                labels.isEmpty() -> "Kuch saaf nahi dikha. Ise save karun?"
                reviewPacking -> "$names dikhe. Save karke packing list mein jod doon?"
                else -> "$names dikhe. Ise save karun?"
            }
            else -> when {
                clip.isPrivate -> "Private text detected. Keep this ${clip.kind}?"
                labels.isEmpty() -> "I couldn't identify the items. You can enter them under Review list. Keep this ${clip.kind}?"
                reviewPacking -> "I found $names. Keep this ${clip.kind} and add these to your packing list?"
                else -> "I recognised $names. Keep this ${clip.kind}?"
            }
        }
    }

    fun decide(id: String, keep: Boolean) = finishReview(id, keep, emptyList())
    fun approveItems(id: String, items: List<String>) = finishReview(id, true, items)

    private fun finishReview(id: String, keep: Boolean, items: List<String>) {
        val clip = review?.takeIf { it.id == id } ?: return
        awaitingReviewVoice = false
        hush()
        worker.execute {
            if (review?.id == clip.id) {
                val action = if (!keep) "Discard" else if (items.isEmpty()) "Keep" else "Keep and add items from"
                lines += Line("$action ${clip.kind}", resolveReview(keep, items, ActionApproval.REVIEWED), null)
            }
        }
    }

    private fun resolveReview(keep: Boolean, items: List<String>, approval: ActionApproval): Reply {
        awaitingReviewVoice = false
        val clip = review ?: return Reply("No capture to review.", Route.RECALL, false)
        if (!keep) {
            review = null
            deleteMedia(context, clip.media)
            val message = when (reviewLanguage) {
                Language.HINDI -> "हटा दिया।"
                Language.HINGLISH -> "Hata diya."
                else -> "${clip.source} discarded."
            }
            return Reply(message, Route.RECALL, false)
        }
        if (items.isNotEmpty() && (clip.isPrivate || guard.privateDraft(items.joinToString()))) {
            return Reply("Please remove private values from the list and try again.", Route.RECALL, false)
        }
        val changes = VisualPacking.additions(items, memory.events())
        val event = memory.record(clip.source, clip.text, clip.kind, labels = clip.labels,
            ocr = clip.ocr, media = clip.media, at = clip.at, privateCapture = clip.isPrivate)
        val list = if (changes.isEmpty()) null else memory.applyAction(clip.source, "Added from ${clip.kind}",
            "packing", changes, approval, capture = event)
        if (changes.isNotEmpty() && list == null) {
            memory.erase(setOf(event.id))
            return Reply("Nothing saved. Review the item names and try again.", Route.RECALL, false)
        }
        val evidence = listOfNotNull(list?.id, event.id)
        if (!persist()) {
            memory.erase(evidence.toSet())
            refresh()
            return Reply("I couldn't save the ${clip.kind}. Please try again.", Route.RECALL, false)
        }
        review = null
        assistant.focus(event)
        val names = changes.joinToString { it.item }
        val result = when {
            changes.isEmpty() && items.isNotEmpty() -> "Saved. Those items are already on your packing list."
            changes.isEmpty() -> "${clip.source} saved. " + event.visualSummary()
            reviewLanguage == Language.HINDI -> "सेव कर लिया। पैकिंग लिस्ट में $names जोड़ दिए।"
            reviewLanguage == Language.HINGLISH -> "Save kar liya. Packing list mein $names jod diye."
            else -> "${clip.source} saved. Added $names to your packing list."
        }
        return Reply(result, Route.RECALL, false, evidence = evidence)
    }

    /** Tap to interrupt. */
    fun hush() {
        latest.incrementAndGet()
        mouth.hush()
        cloud.hush()
    }

    /** Names and places the user has mentioned, so the offline recognizer spells them right. */
    fun hints(): List<String> {
        val notes = facts.asReversed().filterNot { it.isPrivate }
        val meetingNames = notes.mapNotNull { WITH_PERSON.find(it.text)?.groupValues?.get(1) }
            .distinct().take(8)
        val names = notes.flatMap { fact -> PROPER_NOUN.findAll(fact.text).map { it.value } }
        return (COMMON_HINTS + meetingNames.flatMap { listOf(it, "meeting with $it") } + names)
            .distinct().take(48)
    }

    fun offlineVoices() = mouth.offlineVoices()

    fun isOnline(): Boolean {
        if (offline) return false
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun firstSound() { if (firstSoundAt == 0L) firstSoundAt = SystemClock.elapsedRealtime() }

    private companion object {
        val COMMON_HINTS = listOf("Buddy", "PIN", "OTP", "ATM PIN", "UPI PIN", "I packed", "I unpacked",
            "second recording", "do a recording", "record a video", "click photo", "click a photo", "screen recording", "voice recording", "record my screen",
            "do a screen recording", "start screen recording", "what time is it", "current time",
            "today's date", "what have I stored", "what did I save", "record my voice", "play it back", "find items", "search items",
            "recording kar do", "photo kheecho", "packing list",
            "Juhu", "Indiranagar", "Koramangala", "Halasuru", "Namma Metro", "Bengaluru", "Lenskart")
        val WITH_PERSON = Regex("""\bwith\s+([\p{L}\p{M}]+)""", RegexOption.IGNORE_CASE)
        val PROPER_NOUN = Regex("""\p{Lu}\p{L}{2,}""")
    }
}
