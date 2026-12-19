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
    fun today(): LocalDate = Instant.ofEpochMilli(clockMs()).atZone(zone).toLocalDate()

    private val local = mutableListOf<Event>()
    private var nextId = 1

    @Synchronized fun events(): List<Event> = (facts.map(Fact::event) + local).sortedBy { it.at }

    @Synchronized fun remember(text: String, isPrivate: Boolean, source: String = "Typed"): Fact =
        Fact(nextId++, text.trim(), clockMs(), isPrivate, source).also { facts += it }

    @Synchronized fun record(source: String, text: String, kind: String, changes: List<Change> = emptyList(),
                             labels: List<String> = emptyList(), ocr: String = "", media: String = "",
                             at: Long = clockMs()): Event =
        Event(newId(), at, source, text, kind, changes, labels.distinct(), ocr, media,
            SceneText(ocr).looksPrivate || EgressGuard.mentionsSecret(text)).also { local += it }

    @Synchronized fun delete(id: Int) { facts.removeAll { it.id == id } }

    @Synchronized fun erase(ids: Set<String>): List<String> {
        val media = local.filter { it.id in ids && it.media.isNotBlank() }.map { it.media }
        local.removeAll { it.id in ids }
        facts.removeAll { "note-${it.id}" in ids }
        return media
    }

    @Synchronized fun revise(event: Event, value: String) {
        if (event.kind == "note") {
            val i = facts.indexOfFirst { "note-${it.id}" == event.id }
            if (i >= 0) facts[i] = facts[i].copy(text = value, source = "Typed", savedAtMs = clockMs(),
                previous = event.text, isPrivate = event.isPrivate || EgressGuard.mentionsSecret(value))
        } else if (event.media.isNotBlank()) {
            val i = local.indexOfFirst { it.id == event.id }
            val labels = value.split(',').map { it.trim().lowercase() }.filter(String::isNotBlank).distinct()
            if (i >= 0) local[i] = event.copy(labels = labels, previous = event.labels.joinToString(),
                isPrivate = event.isPrivate || EgressGuard.mentionsSecret(value))
        }
    }

    @Synchronized fun toJson(): String = JSONArray(facts.map {
        JSONObject().put("id", it.id).put("text", it.text).put("at", it.savedAtMs).put("private", it.isPrivate)
            .put("source", it.source).put("previous", it.previous)
    } + local.map(Event::json)).toString()

    @Synchronized fun load(json: String) {
        val array = JSONArray(json)
        val rows = List(array.length(), array::getJSONObject)
        val (journal, notes) = rows.partition { it.has("kind") }
        val restored = journal.map(Event::load)
        val saved = notes.map {
            Fact(it.getInt("id"), it.getString("text"), it.getLong("at"), it.getBoolean("private"),
                it.optString("source", "Unknown"), it.optString("previous"))
        }
        local.clear()
        local.addAll(restored)
        facts.clear()
        facts.addAll(saved)
        nextId = (saved.maxOfOrNull { it.id } ?: 0) + 1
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
