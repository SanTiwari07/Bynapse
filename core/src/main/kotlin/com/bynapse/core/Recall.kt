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
        val original = SpokenCommand.body(user)
        val request = VisualRequest.capture(original, voice = source == "Voice")
        val q = request?.command ?: original
        PhoneClock.answer(q, memory)?.let { return Reply(it, Route.CHAT, false, note = "Phone clock") }
        val events = memory.events()
        fun reply(text: String, ids: List<String> = emptyList(), expand: Boolean = false) =
            Reply(text, Route.RECALL, false, evidence = ids.distinct(), expanded = expand)
        fun rejected(reset: Boolean = false) = reply(when (Language.of(user)) {
            Language.HINDI -> if (reset) "नई लिस्ट के लिए पैकिंग में New list दबाएँ।" else "कोई बदलाव नहीं हुआ। कृपया नाम जाँचें।"
            Language.HINGLISH -> if (reset) "Packing mein New list dabayein." else "Koi badlav nahi hua. Naam check karein."
            else -> if (reset) "Open Packing and confirm New list to start over." else "Nothing changed. Check the names and try again."
        })
        if (follow.matches(q)) {
            val found = last.mapNotNull { id -> events.find { it.id == id } }
            val first = found.firstOrNull() ?: return reply(when (Language.of(user)) {
                Language.HINDI -> "मुझे नहीं पता। इसका कोई रिकॉर्ड नहीं मिला।"
                Language.HINGLISH -> "Mujhe nahi pata. Iska koi record nahi mila."
                else -> "I don't know. There's no supporting memory here."
            })
            val time = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)
                .withZone(memory.zone).format(Instant.ofEpochMilli(first.at))
            val origin = when (first.source) {
                "Voice" -> "You told me"
                "Typed" -> "You typed it"
                "OCR" -> "You approved a scanned list"
                else -> "I saved this ${first.kind}"
            }
            val answer = when (Language.of(user)) {
                Language.HINDI -> "मैंने इसे $time पर सेव किया था। ये रहा रिकॉर्ड।"
                Language.HINGLISH -> "Maine ise $time par save kiya tha. Yeh raha record."
                else -> "$origin on $time. Here's the evidence."
            }
            return reply(answer, found.map(Event::id), true)
        }
        val language = Language.of(user)
        fun playback(kind: String): Reply {
            val clip = events.lastOrNull { it.isRecording && (kind == "latest" || it.kind == kind) }
                ?: return reply(when (language) {
                    Language.HINDI -> "इस फ़ोन पर ऐसी कोई रिकॉर्डिंग नहीं मिली।"
                    Language.HINGLISH -> "Is phone par aisi koi recording nahi mili."
                    else -> "There’s no matching recording on this phone yet."
                })
            val line = when (language) {
                Language.HINDI -> "आपकी रिकॉर्डिंग चला रहा हूँ।"
                Language.HINGLISH -> "Aapki ${clip.kind} recording chala raha hoon."
                else -> "Playing your ${clip.kind} recording."
            }
            return reply(line, listOf(clip.id)).copy(playBack = true)
        }
        fun camera(kind: String, line: String, seconds: Int = VideoCommand.DEFAULT): Reply {
            val packing = SceneCommand.wantsItems(q)
            val plan = request?.plan?.let { memory.remember(it, false, source).event() }
                ?: events.lastOrNull { (request?.remind == true || packing) &&
                    it.id in last && it.kind == "note" && !it.isPrivate &&
                    it.date(memory.zone) == memory.today() && RecallPersonal.tripStatement(SpokenCommand.body(it.text)) }
            val spoken = if (request?.remind != true) line else when (language) {
                Language.ENGLISH -> "$line I’ll remember the items I can identify."
                Language.HINGLISH -> "$line Jo samaan dikhega, yaad rakhunga."
                Language.HINDI -> "$line जो सामान दिखेगा, याद रखूँगा।"
            }
            return Reply(spoken, Route.READ_SCENE, false, capture = kind, seconds = seconds,
                packingReview = packing, identifyItems = request?.remind == true, planId = plan?.id.orEmpty())
        }
        VideoCommand.playbackKind(q)?.let { return playback(it) }
        val strict = VideoCommand.recording(q)
        val strictVideo = if (strict == null) VideoCommand.seconds(q) else null
        // Noisy speech: look again before asking for a duration or handing this to the language model.
        val loose = if ((strict?.seconds ?: 0) == 0 && SceneCommand.capture(q) == null) CaptureIntent.parse(q) else null
        // "Start recording my phone screen" also looks like a camera command. The screen wins.
        val heard = loose.takeIf { (strictVideo ?: 0) == 0 || it is CaptureIntent.Start && it.kind in setOf("screen", "voice") }
        when (heard) {
            is CaptureIntent.Play -> return playback(heard.kind)
            CaptureIntent.Help -> return reply(Capability.help(Language.of(user)))
            CaptureIntent.Clarify -> return reply(Capability.clarify(Language.of(user)))
            CaptureIntent.Declined -> return reply("Okay, I won’t record anything.")
            CaptureIntent.Screenshot -> return reply("I can’t save a still screenshot yet. Say “do a screen recording” and I’ll capture your screen.")
            else -> Unit
        }
        val start = heard as? CaptureIntent.Start
        val device = if (start != null && start.kind in setOf("screen", "voice"))
            VideoCommand.Recording(start.kind, start.seconds, start.playAfter, start.kind == "screen" && start.identifyItems) else strict
        device?.let { request ->
            val seconds = request.seconds
            if (seconds == 0) return reply(when (language) {
                Language.HINDI -> "१ से ${VideoCommand.MAX} सेकंड तक का समय बताइए।"
                Language.HINGLISH -> "1 se ${VideoCommand.MAX} second tak ka time batao."
                else -> "Choose one duration from 1 to ${VideoCommand.MAX} seconds."
            })
            val line = when (language) {
                Language.HINDI -> when {
                    request.identifyItems -> "स्क्रीन शेयर करने की अनुमति दें। $seconds सेकंड रिकॉर्ड करके सामान पहचानूँगा।"
                    request.kind == "screen" -> "$seconds सेकंड की रिकॉर्डिंग के लिए स्क्रीन शेयर करने की अनुमति दें।"
                    else -> "$seconds सेकंड के लिए आपकी आवाज़ रिकॉर्ड कर रहा हूँ।"
                }
                Language.HINGLISH -> when {
                    request.identifyItems -> "Screen share karne ki permission dein. $seconds second record karke items bataunga."
                    request.kind == "screen" -> "$seconds second ki recording ke liye screen share karne ki permission dein."
                    else -> "$seconds second ke liye aapki awaaz record kar raha hoon."
                }
                else -> when {
                    request.identifyItems -> "Approve screen sharing. I’ll record for $seconds seconds and identify the items."
                    request.kind == "screen" -> "Approve screen sharing to record for $seconds seconds."
                    else -> "Recording your voice for $seconds seconds."
                }
            }
            return Reply(line, Route.READ_SCENE, false, capture = request.kind, seconds = seconds,
                playBack = request.playAfter, identifyItems = request.identifyItems)
        }
        (start?.takeIf { it.kind == "video" }?.seconds ?: strictVideo)?.let { seconds ->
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
            return camera("video", line, seconds)
        }
        val scene = SceneCommand.capture(q) ?: start?.takeIf { it.kind == "photo" }?.kind
        // "This" in a sign command refers to the camera, even if the previous
        // answer cited a packing item. Let the dedicated READ_SCENE route handle it.
        if (scene == "sign") return null
        if (scene == "scan") {
            val line = when (Language.of(q)) {
                Language.HINDI -> "पैकिंग लिस्ट स्कैन करने के लिए कैमरा खोल रहा हूँ।"
                Language.HINGLISH -> "Packing list scan karne ke liye camera khol raha hoon."
                else -> "Opening the camera to scan your packing list."
            }
            return Reply(line, Route.READ_SCENE, false, capture = "scan")
        }
        // A bare list request can refer to the capture we just discussed. An explicit
        // "take a photo and list items" always requests a new capture.
        val trip = VisualRequest.destination(q)
        val listRequest = VisualPacking.asksForList(q)
        if (trip == null && listRequest && start == null && (scene == null || SceneCommand.isItemSearch(q))) {
            val screen = when {
                "screen recording" in q -> events.lastOrNull { it.kind == "screen" }
                !photoWord.containsMatchIn(q) && !videoWord.containsMatchIn(q) ->
                    events.lastOrNull { it.kind == "screen" && it.id in last }
                else -> null
            }
            if (screen != null) return reply(screen.screenItems(language), listOf(screen.id))
            if ("screen recording" in q) return reply("There’s no saved screen recording yet.")
        }
        val followUp = trip == null && listRequest && start == null && !photoWord.containsMatchIn(q) && !videoWord.containsMatchIn(q) &&
            events.any { it.id in last && !it.isRecording && it.media.isNotBlank() }
        if (scene == "photo" && !followUp) {
            val line = when (Language.of(q)) {
                Language.HINDI -> "फ़ोटो ले रहा हूँ।"
                Language.HINGLISH -> "Photo le raha hoon."
                else -> "Opening the camera."
            }
            return camera("photo", line)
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
        if (seen != null || visualQuery.containsMatchIn(q) || listRequest || addItems) {
            val kind = when {
                VisualRequest.anyCamera(q) -> null
                videoWord.containsMatchIn(q) -> "video"
                photoWord.containsMatchIn(q) -> "photo"
                else -> null
            }
            val plans = if (trip == null) emptySet() else events.filter { it.kind == "note" && !it.isPrivate &&
                RecallPersonal.tripDestination(SpokenCommand.body(it.text))?.let(RecallPersonal::placeKey) == RecallPersonal.placeKey(trip) }.map { it.id }.toSet()
            val captures = dated.filter { !it.isRecording && it.media.isNotBlank() && (kind == null || it.kind == kind) &&
                (trip == null || it.planId in plans) }
            val item = seen?.groupValues?.get(1)?.let(Personal::canonical)
            val pool = if ("last" in q || "latest" in q) captures.takeLast(1) else captures
            val event = if (addItems || followUp) pool.lastOrNull { it.id in last } else pool.lastOrNull { e -> item == null || e.labels.any { Personal.canonical(it) == item } }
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
                if (source != "Voice" && source != "Typed") return rejected()
                val added = memory.applyAction(event.source, "Added from ${event.kind}", "packing", changes,
                    ActionApproval.DETECTED, capture = event) ?: return rejected()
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
            if (dated.isEmpty() && days == null && Language.of(q) == Language.ENGLISH)
                return Reply("Nothing saved yet. Try saying “Remember my keys are on the desk.”", Route.HISTORY, false)
            return if (dated.any { it.kind != "note" }) Reply(summary(dated), Route.HISTORY, false,
                evidence = dated.asReversed().map(Event::id)) else null
        }
        val result = Personal.parse(user, events)
        if (result != null) {
            val ids = result.evidence.toMutableList()
            if (result.changes.isNotEmpty()) {
                val kind = if (result.changes.any { it.action in setOf("place", "give", "clear") }) "object" else "packing"
                val event = memory.applyAction(source, user, kind, result.changes)
                    ?: return rejected(result.changes.any { it.action == "reset" })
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
        // Make room for recent notes even when several videos were taken in succession.
        val recent = open.filter { it.media.isBlank() }.takeLast(3)
        val lines = recent.map {
            when {
                it.source == "OCR" -> "You approved a scanned packing list"
                else -> it.text
            }.trimEnd('.', '।')
        }.toMutableList()
        val media = open.filter { it.media.isNotBlank() } + hidden.filter(Event::isRecording)
        if (media.isNotEmpty()) {
            val counts = media.groupingBy { if (it.isRecording) "${it.kind} recording" else it.kind }.eachCount()
            lines += "You saved " + counts.entries.joinToString { (name, count) ->
                "$count $name" + if (count == 1) "" else "s"
            }
        }
        val more = open.count { it.media.isBlank() } - recent.size
        if (more > 0) lines += "And $more more in History"
        val privateCount = hidden.count { !it.isRecording }
        if (privateCount > 0) lines += "$privateCount private " +
            (if (privateCount == 1) "entry is" else "entries are") + " hidden"
        return lines.joinToString(". ") + "."
    }

    companion object {
        fun sensitiveTopic(q: String, parsed: Boolean = false) = Personal.isPersonal(q) || localVisual.containsMatchIn(q.lowercase()) ||
            visualQuery.containsMatchIn(q.lowercase()) || sighting.matches(q.lowercase()) || VisualPacking.asksForList(q) ||
            (!parsed && Personal.parse(q, emptyList())?.changes?.isNotEmpty() == true)

        private val possessive = Regex("""(?:^| )(?:my|our|mera|meri|mere|मेरा|मेरी|मेरे) """)
        private val pointer = Regex("""\b(?:that|it|those|these|them|this|there|the same)\b""")
        private val follow = Regex("how do you know(?: that| this)?|when did i (?:tell you|say) (?:that|this|it)|show (?:me )?(?:the |my )?(?:original memory|evidence|proof)|(?:tumhe|aapko) kaise pata(?: hai)?|maine kab bataya(?: tha)?|(?:तुम्हें|आपको) कैसे पता(?: है)?|मैंने कब बताया था")
        private val about = Regex("(?:show me |find )?(?:all )?(?:my )?memories about (.+)")
        private val changed = Regex("what (?:did i change|changed)(?: today| yesterday| this week)?")
        private val sighting = Regex("(?:have you seen|did you see|did you recognise|did you recognize) (.+?)(?: in (?:my |the )?(?:last )?(?:photo|video|picture|recording))?")
        private val videoWord = Regex("""\b(?:videos?|clips?|recordings?|record(?:ed)?)\b|वीडियो|रिकॉर्डिंग""")
        private val photoWord = Regex("""\b(?:photos?|pictures?|images?|pics?)\b|फोटो|फ़ोटो|तस्वीर""")
        private val visualQuery = Regex("""^(?:what (?:did i (?:show you|record)|(?:was|is|did you see) in .*(?:photo|picture|video|recording))|show (?:me )?.*?(?:recording|video|photo|picture|clip)|(?:kal|aaj) maine kya dikhaya|(?:कल|आज) मैंने क्या दिखाया)""")
        private val localVisual = Regex("""\b(?:my|last|this|that|original|yesterday's|my last) (?:photos?|videos?|recordings?|pictures?|images?|packing list)\b""")
    }
}

fun Event.screenItems(language: Language = Language.ENGLISH): String = when (language) {
    Language.HINDI -> if (labels.isEmpty()) "स्क्रीन पर सामान साफ़ नहीं दिखा।" else "स्क्रीन पर ${labels.joinToString()} दिखे।"
    Language.HINGLISH -> if (labels.isEmpty()) "Screen par kuch saaf nahi dikha." else "Screen par ${labels.joinToString()} dikhe."
    else -> if (labels.isEmpty()) "I have no identified items for that screen recording."
        else "I spotted ${labels.joinToString()} on screen."
}

fun Event.visualSummary(language: Language = Language.ENGLISH): String = when {
    language == Language.HINDI -> when {
        isPrivate -> "इसे फ़ोन पर निजी रखा है।"
        labels.isEmpty() -> "सेव कर लिया। कोई चीज़ साफ़ नहीं दिखी।"
        else -> "सेव कर लिया। मुझे ${labels.joinToString()} दिखे।"
    }
    language == Language.HINGLISH -> when {
        isPrivate -> "Ise phone par private rakha hai."
        labels.isEmpty() -> "Save kar liya. Kuch saaf nahi dikha."
        else -> "Save kar liya. Mujhe ${labels.joinToString()} dikhe."
    }
    isPrivate -> "Private $kind saved on this phone."
    labels.isEmpty() -> "I couldn't identify any objects confidently in this $kind."
    previous.isNotBlank() -> "Your $kind labels are ${labels.joinToString()}."
    else -> "I recognised ${labels.joinToString()} in this $kind."
}
