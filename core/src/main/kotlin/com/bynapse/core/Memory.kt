package com.bynapse.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Something the user told us. Private facts are never given to any model, on the phone or off it. */
data class Fact(val id: Int, val text: String, val savedAtMs: Long, val isPrivate: Boolean, val source: String = "Typed", val previous: String = "") {
    // Older installations stored unstructured locations among ordinary notes.
    internal val localOnly by lazy { isPrivate || Recall.sensitiveTopic(text) }
    fun date(zone: ZoneId): LocalDate = Instant.ofEpochMilli(savedAtMs).atZone(zone).toLocalDate()
}

/** The dated record of what the user has said. The app stores [toJson] encrypted. */
class Memory(internal val zone: ZoneId = ZoneId.of("Asia/Kolkata"), private val clockMs: () -> Long = System::currentTimeMillis) {
    private val facts = mutableListOf<Fact>()

    @Synchronized fun all(): List<Fact> = facts.toList()
    fun publicFacts(): List<Fact> = all().filterNot { it.localOnly }
    fun privateFacts(): List<Fact> = all().filter { it.isPrivate }
    fun on(dates: ClosedRange<LocalDate>): List<Fact> = all().filter { it.date(zone) in dates }
    internal fun now() = Instant.ofEpochMilli(clockMs()).atZone(zone)
    fun today(): LocalDate = now().toLocalDate()

    private val local = mutableListOf<Event>()
    private val qa = mutableListOf<QaEntry>()
    private var nextId = 1

    data class QaEntry(val user: String, val buddy: String, val at: Long)

    @Synchronized fun events(): List<Event> = (facts.map(Fact::event) + local).sortedBy { it.at }
    @Synchronized fun recentQa(limit: Int = 6): List<QaEntry> = qa.takeLast(limit)

    @Synchronized fun recordQa(user: String, buddy: String, at: Long = clockMs()) {
        val u = user.trim()
        val b = buddy.trim()
        // Saved answers return to the model as its own words, so one false refusal would teach it the next.
        if (u.isEmpty() || b.isEmpty() || Capability.wrong(b)) return
        qa += QaEntry(u, b, at)
        while (qa.size > 200) qa.removeAt(0)
    }

    /** Lightweight local RAG: retrieves the most relevant stored Q&A turns by keyword overlap and recency. */
    @Synchronized fun retrieveQa(query: String, limit: Int = 4, excludeRecent: Int = 0): List<QaEntry> {
        val pool = qa.dropLast(excludeRecent.coerceAtLeast(0))
        if (pool.isEmpty()) return emptyList()
        val terms = ragTokens(query)
        if (terms.isEmpty()) return emptyList()
        return pool.mapIndexedNotNull { idx, entry ->
            val doc = ragTokens("${entry.user} ${entry.buddy}")
            val overlap = terms.count { it in doc }
            if (overlap == 0) null else (overlap * 1000 + idx) to entry
        }.sortedByDescending { it.first }.take(limit).map { it.second }.sortedBy { it.at }
    }

    /** Lightweight local RAG over saved public facts (beyond the recent window). */
    @Synchronized fun retrieveFacts(query: String, limit: Int = 4): List<Fact> {
        val pool = publicFacts()
        if (pool.isEmpty()) return emptyList()
        val terms = ragTokens(query)
        if (terms.isEmpty()) return emptyList()
        return pool.mapIndexedNotNull { idx, fact ->
            val doc = ragTokens(fact.text)
            val overlap = terms.count { it in doc }
            if (overlap == 0) null else (overlap * 1000 + idx) to fact
        }.sortedByDescending { it.first }.take(limit).map { it.second }.sortedBy { it.savedAtMs }
    }

    /** Lightweight local RAG over all non-private history events (notes, locations, packing, photos, videos). */
    @Synchronized fun retrieveEvents(query: String, limit: Int = 5): List<Event> {
        val pool = events().filterNot { it.isPrivate }
        if (pool.isEmpty()) return emptyList()
        val terms = ragTokens(query)
        if (terms.isEmpty()) return emptyList()
        return pool.mapIndexedNotNull { idx, event ->
            val body = buildString {
                append(event.text).append(' ')
                if (event.labels.isNotEmpty()) append(event.labels.joinToString(" ")).append(' ')
                if (event.ocr.isNotBlank()) append(event.ocr).append(' ')
                event.changes.forEach { append(it.item).append(' ').append(it.value).append(' ') }
            }
            val doc = ragTokens(body)
            val overlap = terms.count { it in doc }
            if (overlap == 0) null else (overlap * 1000 + idx) to event
        }.sortedByDescending { it.first }.take(limit).map { it.second }.sortedBy { it.at }
    }

    private fun ragTokens(text: String): Set<String> =
        SpokenDigits.tokens(text).map { if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }
            .filter { it.length > 2 && it !in RAG_STOP }.toSet()

    @Synchronized fun remember(text: String, isPrivate: Boolean, source: String = "Typed"): Fact =
        Fact(nextId++, text.trim(), clockMs(), isPrivate, source).also { facts += it }

    /** Diagnostics deliberately contain neither submitted data nor item names. */
    @Volatile var lastAction: String? = null
        private set
    @Synchronized fun clearActionResult() { lastAction = null }
    @Synchronized internal fun blockActionSource() { lastAction = "blocked_source" }

    @Synchronized fun applyAction(source: String, text: String, kind: String, changes: List<Change>,
                                  approval: ActionApproval = ActionApproval.DIRECT, ocr: String = "",
                                  capture: Event? = null): Event? {
        val candidate = Event(newId(), clockMs(), source, text, kind, java.util.List.copyOf(changes), ocr = ocr)
        val reason = ActionPolicy.rejection(events(), candidate, approval, capture)
        if (reason != null) {
            lastAction = "blocked_$reason"
            return null
        }
        // Only approved names belong in the checklist journal. Never retain raw scan instructions here.
        val event = if (source == "OCR") candidate.copy(ocr = "") else candidate
        local += event
        lastAction = approval.name.lowercase() + "_allowed"
        return event
    }

    @Synchronized fun record(source: String, text: String, kind: String, changes: List<Change> = emptyList(),
                             labels: List<String> = emptyList(), ocr: String = "", media: String = "",
                             at: Long = clockMs(), privateCapture: Boolean = false, planId: String = ""): Event {
        if (kind == "packing" || kind == "object") {
            require(labels.isEmpty() && media.isEmpty() && !privateCapture)
            return requireNotNull(applyAction(source, text, kind, changes, ocr = ocr)) { "Action rejected by policy" }
        }
        if (kind == "screen" || kind == "voice") {
            require(source == kind.replaceFirstChar(Char::uppercase) && media.isNotBlank())
            require(changes.isEmpty() && (kind == "screen" || labels.isEmpty()) && ocr.isEmpty())
            return Event(newId(), at, source, text, kind, labels = labels.distinct(), media = media, isPrivate = true).also { local += it }
        }
        require(kind in setOf("photo", "video") && changes.isEmpty())
        require(source == "Camera" || source == kind.replaceFirstChar(Char::uppercase))
        return Event(newId(), at, source, text, kind, changes, labels.distinct(), ocr, media,
            privateCapture || SceneText(ocr).looksPrivate || EgressGuard.mentionsSecret(text),
            planId = planId.takeIf { id -> id.isNotEmpty() && facts.any { !it.isPrivate && "note-${it.id}" == id } }.orEmpty()
        ).also { local += it }
    }

    @Synchronized fun delete(id: Int) { erase(setOf("note-$id")) }

    @Synchronized fun erase(ids: Set<String>): List<String> {
        val media = local.filter { it.id in ids && it.media.isNotBlank() }.map { it.media }
        local.removeAll { it.id in ids }
        // A deleted note's numeric ID can be reused after a restart. Its old
        // capture must never appear under a subsequently created trip.
        local.indices.forEach { i ->
            if (local[i].planId in ids) local[i] = local[i].copy(planId = "")
        }
        facts.filter { "note-${it.id}" in ids }.forEach(::invalidateAnswers)
        facts.removeAll { "note-${it.id}" in ids }
        return media
    }

    // Legacy rows have no source IDs. Drop potentially stale answers but retain unrelated Q&A.
    private fun invalidateAnswers(fact: Fact) {
        val terms = ragTokens(fact.text) + SpokenDigits.literalDigits(fact.text).takeIf { it.isNotEmpty() }.orEmpty()
        qa.removeAll { row ->
            val text = row.user + " " + row.buddy
            ragTokens(text).any { it in terms } || SpokenDigits.runs(text).any { it.digits in terms }
        }
    }

    @Synchronized fun revise(event: Event, value: String) {
        if (event.kind == "note") {
            val i = facts.indexOfFirst { "note-${it.id}" == event.id }
            val saved = facts.getOrNull(i) ?: return
            if (saved.text != event.text) return
            invalidateAnswers(saved)
            facts[i] = saved.copy(text = value, source = "Typed", savedAtMs = clockMs(),
                previous = saved.text, isPrivate = saved.isPrivate || event.isPrivate || EgressGuard.mentionsSecret(value))
        } else if (event.media.isNotBlank()) {
            val i = local.indexOfFirst { it.id == event.id }
            val saved = local.getOrNull(i) ?: return
            // Bind the edit to the stored capture. A stale or fabricated UI row cannot replace an
            // action, unmask an older capture, or inject changes by borrowing another row's ID.
            if (saved.kind !in setOf("photo", "video") || saved.media.isBlank() ||
                event.copy(isPrivate = saved.isPrivate) != saved) return
            val labels = value.split(',').map { it.trim().lowercase() }.filter(String::isNotBlank).distinct()
            local[i] = saved.copy(labels = labels, previous = saved.labels.joinToString(),
                isPrivate = saved.isPrivate || event.isPrivate || EgressGuard.mentionsSecret(value))
        }
    }

    @Synchronized fun toJson(): String = JSONArray(facts.map {
        JSONObject().put("id", it.id).put("text", it.text).put("at", it.savedAtMs).put("private", it.isPrivate)
            .put("source", it.source).put("previous", it.previous)
    } + local.map(Event::json) + qa.map {
        JSONObject().put("qa", true).put("u", it.user).put("b", it.buddy).put("at", it.at)
    }).toString()

    @Synchronized fun load(json: String) {
        val array = JSONArray(json)
        val rows = List(array.length(), array::getJSONObject)
        val (qaRows, rest) = rows.partition { it.optBoolean("qa", false) }
        val (journal, notes) = rest.partition { it.has("kind") }
        val restored = journal.map(Event::load)
        val saved = notes.map {
            Fact(it.getInt("id"), it.getString("text"), it.getLong("at"), it.getBoolean("private"),
                it.optString("source", "Unknown"), it.optString("previous"))
        }
        val restoredQa = qaRows.map { QaEntry(it.getString("u"), it.getString("b"), it.optLong("at", 0L)) }
            .filterNot { Capability.wrong(it.buddy) }
        local.clear()
        local.addAll(restored)
        facts.clear()
        facts.addAll(saved)
        qa.clear()
        qa.addAll(restoredQa.takeLast(200))
        nextId = (saved.maxOfOrNull { it.id } ?: 0) + 1
    }

    private companion object {
        val RAG_STOP = setOf(
            "the", "and", "for", "with", "that", "this", "from", "what", "when", "where", "who", "how",
            "why", "was", "were", "are", "have", "has", "had", "did", "does", "can", "could", "would",
            "should", "about", "into", "your", "mine", "you", "they", "them", "there", "then", "than",
            "just", "also", "tell", "said", "told", "answer", "previous", "last", "buddy", "hey",
            "kya", "hai", "hain", "tha", "thi", "the", "mein", "par", "aur", "batao",
        )
    }
}

/** A date or range named in a question about the past, in English, Hindi or Hinglish. */
object SpokenDate {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val hindiMonths = listOf("जनवरी", "फरवरी", "मार्च", "अप्रैल", "मई", "जून", "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर")

    /** "kal" and "parso" can also mean the future. A question about what was saved is always about the past. */
    fun past(text: String, today: LocalDate): ClosedRange<LocalDate>? {
        val words = SpokenDigits.tokens(text)
        fun said(vararg options: String) = words.any { it in options }
        for ((i, word) in words.withIndex()) {
            val month = months.indexOfFirst { word.length >= 3 && word.startsWith(it) && word.length <= 9 }
                .takeIf { it >= 0 && (word.length == 3 || word in FULL_MONTHS) } ?: hindiMonths.indexOf(word).takeIf { it >= 0 } ?: continue
            val day = listOfNotNull(words.getOrNull(i - 1), words.getOrNull(i - 2), words.getOrNull(i + 1))
                .firstNotNullOfOrNull { it.toIntOrNull() } ?: continue
            val date = runCatching { LocalDate.of(today.year, month + 1, day) }.getOrNull() ?: continue
            return (if (date > today) date.minusYears(1) else date).let { it..it }
        }
        return when {
            said("parso", "parson", "परसों") || "day before yesterday" in text.lowercase() -> today.minusDays(2).let { it..it }
            said("yesterday", "kal", "कल") -> today.minusDays(1).let { it..it }
            said("week", "hafte", "हफ्ते") -> today.minusDays(6)..today
            said("today", "aaj", "आज") -> today..today
            else -> null
        }
    }

    private val FULL_MONTHS = setOf(
        "january", "february", "march", "april", "june", "july", "august", "september", "sept", "october", "november", "december",
    )
}
