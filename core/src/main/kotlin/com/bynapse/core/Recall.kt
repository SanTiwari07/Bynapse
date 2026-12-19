package com.bynapse.core

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The local journal is never appended to the model conversation, including its follow-up questions. */
internal class Recall(private val memory: Memory) {
    var last = emptyList<String>()

    /** Also guard mixed requests and legacy notes written before the structured journal existed. */
    fun localOnly(text: String, parsed: Boolean = false): Boolean {
        val q = text.lowercase()
        if (sensitiveTopic(q, parsed)) return true
        if (!possessive.containsMatchIn(q) && !pointer.containsMatchIn(q)) return false
        val events = memory.events()
        if (pointer.containsMatchIn(q) && events.any { it.id in last && it.kind != "note" }) return true
        val words = SpokenDigits.tokens(q).map(Personal::canonical).toSet()
        return events.any { event ->
            event.changes.any { change -> change.item.isNotBlank() &&
                (change.item in words || q.contains(change.item, true)) } ||
                event.labels.any { Personal.canonical(it) in words }
        }
    }

    fun answer(user: String, source: String, route: Route): Reply? {
        val q = user.trim().lowercase().replace('’', '\'').trimEnd('.', '!', '?', '।').replace(Regex("\\s+"), " ")
        val events = memory.events()
        fun reply(text: String, ids: List<String> = emptyList(), expand: Boolean = false) =
            Reply(text, Route.RECALL, false, evidence = ids.distinct(), expanded = expand)
        if (follow.matches(q)) {
            val found = last.mapNotNull { id -> events.find { it.id == id } }
            val first = found.firstOrNull() ?: return reply("I don't know. There's no supporting memory here.")
            val time = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)
                .withZone(memory.zone).format(Instant.ofEpochMilli(first.at))
            val origin = when (first.source) {
                "Voice" -> "You told me"
                "Typed" -> "You typed it"
                "OCR" -> "You approved a scanned list"
                else -> "I saved this ${first.kind}"
            }
            return reply("$origin on $time. Here's the evidence.", found.map(Event::id), true)
        }
        VideoCommand.seconds(q)?.let { seconds ->
            if (seconds == 0) return reply(when (Language.of(q)) {
                Language.HINDI -> "१ से ${VideoCommand.MAX} सेकंड तक का समय बताइए।"
                Language.HINGLISH -> "1 se ${VideoCommand.MAX} second tak ka time batao."
                else -> "Choose a duration from 1 to ${VideoCommand.MAX} seconds."
            })
            val line = when (Language.of(q)) {
                Language.HINDI -> "$seconds सेकंड का वीडियो रिकॉर्ड कर रहा हूँ।"
                Language.HINGLISH -> "$seconds second ka video record kar raha hoon."
                else -> "Recording for $seconds seconds."
            }
            return Reply(line, Route.READ_SCENE, false, capture = "video", seconds = seconds, packingReview = VisualPacking.requested(q))
        }
        val command = VideoCommand.command(q)
        if (VideoCommand.permitsCapture(q) && (takePhoto.containsMatchIn(command) ||
                (liveView.containsMatchIn(command) && !mediaReference.containsMatchIn(command)))) {
            val line = when (Language.of(q)) {
                Language.HINDI -> "फ़ोटो ले रहा हूँ।"
                Language.HINGLISH -> "Photo le raha hoon."
                else -> "Opening the camera."
            }
            return Reply(line, Route.READ_SCENE, false, capture = "photo", packingReview = VisualPacking.requested(q))
        }

        val days = SpokenDate.past(q, memory.today())
        val dated = events.filter { days == null || it.date(memory.zone) in days }
        val topic = about.matchEntire(q)?.groupValues?.get(1)
        val changes = changed.matches(q)
        if (topic != null || changes) {
            val selected = if (changes) dated.filter { e ->
                e.previous.isNotBlank() || e.changes.any { change ->
                    change.action in setOf("pack", "unpack", "clear", "remove", "reset") ||
                        events.takeWhile { it.id != e.id }.any { it.changes.any { old -> old.item == change.item } }
                } || e.text.startsWith("actually", true)
            } else {
                val term = Personal.canonical(topic!!)
                dated.filter { e -> !e.isPrivate && (term in e.text.lowercase() || term in e.ocr.lowercase() ||
                    e.changes.any { it.item == term } || e.labels.any { Personal.canonical(it) == term }) }
            }
            return reply(summary(selected), selected.asReversed().map(Event::id), true)
        }
        val seen = sighting.matchEntire(q)
        val addItems = VisualPacking.addRequest(q)
        if (seen != null || visualQuery.containsMatchIn(q) || VisualPacking.asksForList(q) || addItems) {
            val kind = when {
                videoWord.containsMatchIn(q) -> "video"
                photoWord.containsMatchIn(q) -> "photo"
                else -> null
            }
            val captures = dated.filter { it.media.isNotBlank() && (kind == null || it.kind == kind) }
            val item = seen?.groupValues?.get(1)?.let(Personal::canonical)
            val pool = if ("last" in q || "latest" in q) captures.takeLast(1) else captures
            val event = if (addItems) pool.lastOrNull { it.id in last } else pool.lastOrNull { e -> item == null || e.labels.any { Personal.canonical(it) == item } }
            fun localized(en: String, hi: String, mixed: String) = when (Language.of(q)) {
                Language.ENGLISH -> en
                Language.HINDI -> hi
                Language.HINGLISH -> mixed
            }
            if (event == null) return reply(localized("I don't know. I have no matching visual evidence.",
                "मुझे नहीं पता। कोई ऐसी फ़ोटो या वीडियो नहीं मिला।", "Mujhe nahi pata. Aisi photo ya video nahi mili."))
            if (addItems && !event.isPrivate) {
                val items = VisualPacking.candidates(event)
                val changes = VisualPacking.additions(items, events)
                if (items.isEmpty()) return reply(localized("I didn't recognise any packing items. Try a closer view.",
                    "सामान साफ़ नहीं दिखा। थोड़ा पास से दिखाइए।", "Samaan saaf nahi dikha. Thoda paas se dikhao."), listOf(event.id))
                if (changes.isEmpty()) return reply(localized("These items are already on your packing list.",
                    "ये सामान पहले से पैकिंग लिस्ट में है।", "Yeh sab pehle se packing list mein hai."), listOf(event.id))
                val added = memory.record(source, "Added from ${event.kind}", "packing", changes)
                val names = changes.joinToString { it.item }
                return reply(localized("Added $names to your packing list.", "पैकिंग लिस्ट में $names जोड़ दिया।",
                    "Packing list mein $names add kar diya."), listOf(added.id, event.id))
            }
            val answer = when {
                event.isPrivate -> localized("I found a private ${event.kind}. You can review it on screen.",
                    "यह निजी है। इसे स्क्रीन पर देखिए।", "Yeh private hai. Ise screen par dekho.")
                item != null -> "I have a ${event.kind} labelled $item."
                event.labels.isEmpty() -> localized(event.visualSummary(), "कोई चीज़ साफ़ नहीं दिखी।", "Kuch saaf nahi dikha.")
                else -> localized(event.visualSummary(), "मुझे ${event.labels.joinToString()} दिखे।", "Mujhe ${event.labels.joinToString()} dikhe.")
            }
            return reply(answer, listOf(event.id), q.startsWith("show"))
        }
        if (route == Route.HISTORY) {
            return if (dated.any { it.kind != "note" }) Reply(summary(dated), Route.HISTORY, false,
                evidence = dated.asReversed().map(Event::id)) else null
        }
        val result = Personal.parse(user, events)
        if (result != null) {
            val ids = result.evidence.toMutableList()
            if (result.changes.isNotEmpty()) {
                val kind = if (result.changes.any { it.action in setOf("place", "give", "clear") }) "object" else "packing"
                val event = memory.record(source, user, kind, result.changes)
                ids.add(0, event.id)
            }
            return reply(result.answer, ids)
        }
        if (localOnly(user, parsed = true)) {
            if (memory.retrieveEvents(user, limit = 1).isNotEmpty()) return null
            return reply("I don't know. Please tell me the item and where you kept it, or open Packing.")
        }
        return null
    }

    private fun summary(events: List<Event>): String {
        if (events.isEmpty()) return "I didn't find any memories for that."
        val (hidden, open) = events.partition(Event::isPrivate)
        val lines = open.takeLast(3).map {
            when {
                it.media.isNotBlank() -> it.visualSummary()
                it.source == "OCR" -> "You approved a scanned packing list"
                else -> it.text
            }.trimEnd('.', '।')
        }.toMutableList()
        if (open.size > 3) lines += "And ${open.size - 3} more"
        if (hidden.isNotEmpty()) lines += "Plus ${hidden.size} private, which I won't read out"
        return lines.joinToString(". ") + "."
    }

    companion object {
        fun sensitiveTopic(q: String, parsed: Boolean = false) = Personal.isPersonal(q) || localVisual.containsMatchIn(q.lowercase()) ||
            visualQuery.containsMatchIn(q.lowercase()) || sighting.matches(q.lowercase()) || VisualPacking.asksForList(q) ||
            (!parsed && Personal.parse(q, emptyList())?.changes?.isNotEmpty() == true)

        private val possessive = Regex("""(?:^| )(?:my|our|mera|meri|mere|मेरा|मेरी|मेरे) """)
        private val pointer = Regex("""\b(?:that|it|those|these|them|this|there|the same)\b""")
        private val follow = Regex("how do you know(?: that)?|when did i (?:tell you|say) (?:that|this|it)|show (?:me )?(?:the |my )?(?:original memory|evidence)|tumhe kaise pata|maine kab bataya(?: tha)?|तुम्हें कैसे पता|मैंने कब बताया था")
        private val takePhoto = Regex("""^(?:remember this$|(?:take|click|capture|snap|shoot|remember|record|save) (?:a |an |the |this |one |ek |my )?(?:photo|picture|pic|snap|image|snapshot)|(?:ek |ye |yeh )?(?:photo|pic|picture|image) (?:khicho|khincho|lo|le lo|click karo|kheecho|kheencho)|yeh? yaad rakho|इसे याद रखो|(?:एक |ये |यह )?(?:फोटो|फ़ोटो|तस्वीर) (?:लो|खींचो|ले लो|क्लिक करो))(?=[ .!?।]|$)""")
        private val liveView = Regex("""^(?:what (?:(?:objects?|items?|things?) )?(?:can|do) you see|what (?:objects?|items?|things?|is|are) (?:is |are )?(?:in front of|before|near) me|(?:identify|list|show|detect) (?:all )?(?:the )?(?:items|objects|things) (?:here|in front of me|you (?:can )?see)|saa?mne kya hai|सामने क्या है)(?=[ .!?।]|$)""")
        private val mediaReference = Regex("""(?:^| )(?:photos?|pictures?|images?|videos?|recordings?|clips?|pics?|फोटो|फ़ोटो|तस्वीर|वीडियो)(?=[ .!?।]|$)""")
        private val about = Regex("(?:show me |find )?(?:all )?(?:my )?memories about (.+)")
        private val changed = Regex("what (?:did i change|changed)(?: today| yesterday| this week)?")
        private val sighting = Regex("(?:have you seen|did you see|did you recognise|did you recognize) (.+?)(?: in (?:my |the )?(?:last )?(?:photo|video|picture|recording))?")
        private val videoWord = Regex("""\b(?:videos?|clips?|recordings?|record(?:ed)?)\b|वीडियो""")
        private val photoWord = Regex("""\b(?:photos?|pictures?|images?|pics?)\b|फोटो|फ़ोटो|तस्वीर""")
        private val visualQuery = Regex("""^(?:what (?:did i (?:show you|record)|(?:was|is|did you see) in .*(?:photo|picture|video|recording))|show me .*?(?:recording|video|photo|picture)|(?:kal|aaj) maine kya dikhaya|(?:कल|आज) मैंने क्या दिखाया)""")
        private val localVisual = Regex("""\b(?:my|last|this|that|original|yesterday's|my last) (?:photos?|videos?|recordings?|pictures?|images?|packing list)\b""")
    }
}

fun Event.visualSummary(): String = when {
    isPrivate -> "Private $kind saved on this phone."
    labels.isEmpty() -> "I couldn't identify any objects confidently in this $kind."
    previous.isNotBlank() -> "Your $kind labels are ${labels.joinToString()}."
    else -> "I recognised ${labels.joinToString()} in this $kind."
}
