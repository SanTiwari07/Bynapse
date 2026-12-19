package com.bynapse.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** A matching city or number in another person's note is not evidence of the user's own
 * age, travel or flight. Match the relation as well as the value before answering. */
internal object RecallPersonal {
    private enum class Kind { AGE, VISIT, TRIP, FLIGHT }
    private data class Query(val kind: Kind, val place: String? = null, val needsDate: Boolean = false, val day: String? = null)

    private const val CITY = """[\p{L}\p{M}'-]+(?: [\p{L}\p{M}'-]+){0,3}?"""
    private const val PLANE = """(?:flight|plane|फ्लाइट|फ़्लाइट|उड़ान)"""
    private const val GOING = """(?:jaa? rah[ai] (?:hoon|hun|hu)|jaa?ung[ai]|jaa?na hai|जा रह[ाी] (?:हूँ|हूं|हू)|जाऊ[ँं]?ग[ाी]|जाना है)"""
    private const val WENT = """(?:gaya|gayi|gai|गया|गई)(?: tha| thi| था| थी)?"""
    private val askAge = Regex(
        """how (?:many years )?old am i(?: now| today)?|(?:what(?: is|'s|s) |tell me |do you know )my (?:current )?age|""" +
            """(?:meri|मेरी) (?:umar|umr|age|उम्र|उमर|आयु) (?:kya|kitni|क्या|कितनी) (?:hai|है)|""" +
            """(?:main|mein|मैं) (?:kitne|kitni|कितने|कितनी) (?:saal|sal|साल) (?:ka|ki|का|की)(?: hoon| hun| हूँ| हूं)?""")
    private val age = Regex(
        """(?:i am|i'm|im|my age is) (\d{1,3})(?: years? old)?|""" +
            """(?:meri (?:umar|umr|age)|मेरी (?:उम्र|उमर|आयु)) (\d{1,3})(?: saal| साल)? (?:hai|है)|""" +
            """(?:main|mein|मैं) (\d{1,3}) (?:saal|sal|साल) (?:ka|ki|का|की)(?: hoon| hun| हूँ| हूं)?""")
    private val askVisit = Regex(
        """(?:(?:when )?did i (?:ever )?(?:go to|visit|travel to)|have i (?:ever )?(?:been to|visited)|was i (?:ever )?in) ($CITY)|""" +
            """(?:kya|क्या) (?:main|mein|मैं) (?:kabhi |कभी )?($CITY) $WENT|(?:main|mein|मैं) ($CITY) (?:kab|कब) $WENT""")
    private val visited = Regex("""i (?:went to|visited|travelled to|traveled to|have been to|was in) ($CITY)|(?:main|mein|मैं) ($CITY) $WENT""")
    private val denied = Regex("""i (?:(?:didn't|did not|never) (?:go to|visit)|(?:have )?never been to) ($CITY)|(?:main|mein|मैं) ($CITY) (?:nahi|nahin|नहीं) $WENT""")
    private val askTrip = Regex(
        """(?:when|what time|what day|what date) (?:am i (?:going to|travelling to|traveling to|visiting|leaving for)|(?:do|will) i (?:go to|leave for|visit|travel to)) ($CITY)|""" +
            """(?:main|mein|mujhe|मैं|मुझे) (?:($CITY) (?:kab|कब)|(?:kab|कब) ($CITY)) $GOING""")
    private val askDestination = Regex(
        """(?:tell me |remind me )?(?:where (?:am i |i am |i'm )(?:going|headed|travelling|traveling|going to|heading|heading to)|""" +
            """where (?:do|will) i (?:go|travel)|what(?: is|'s|s) my destination)|""" +
            """(?:(?:main|mein|mujhe|मैं|मुझे) )?(?:kaha+n?|kidhar|कहाँ|कहां|किधर) $GOING""")
    private val trip = Regex(
        """(?:i am|i'm|im) (?:going to|travelling to|traveling to|visiting|leaving for|heading to|headed to) ($CITY)|""" +
            """i (?:will )?(?:leave for|travel to|go to|visit) ($CITY)|(?:main|mein|mujhe|मैं|मुझे) ($CITY) $GOING""")
    private val cancelledTrip = Regex(
        """(?:i am|i'm|im) (?:not|no longer) (?:going to|visiting|travelling to|traveling to) ($CITY)|""" +
            """i (?:won't|will not) (?:go to|visit|travel to) ($CITY)|i cancel(?:led|ed) my trip to ($CITY)|""" +
            """(?:main|mein|मैं) ($CITY) (?:nahi|nahin|नहीं) $GOING""")
    private data class Plan(val place: String, val day: String?, val time: String?, val cancelled: Boolean)
    private val unsafeDestination = Regex(
        """(?:^| )(?:a|an|i|me|my|you|he|she|we|us|they|your|him|her|them|it|this|that|here|there|somewhere|anywhere|nowhere|""" +
            """something|someone|anyone|homework|unknown|none|null|placeholder|tbd|xyz|maybe|probably|might|not|never|no|or|and|""" +
            """then|but|if|to|for|from|at|by|with|without|now|soon|later|said|says|asked|think|guess|will|would|should|want|""" +
            """do|don'?t|didn'?t|can'?t|won'?t|isn'?t|wasn'?t|cannot|can|could|please|tell|show|save|read|see|watch|find|look|""" +
            """get|give|make|buy|eat|drink|sleep|cook|learn|study|play|meet|call|leave|start|stop|send|visit|book|go|travel|""" +
            """take|click|snap|capture|shoot|record|recording|photo|photos|picture|video|camera|screen|list|items|remind|remember|""" +
            """ya|aur|nahi|nahin|mat|main|kya|kab|kahan|kaise|wahan|click|karo|करो|फोटो|फ़ोटो|वीडियो|कैमरा|या|और|नहीं|मत|""" +
            """कब|कहाँ|कहां|किधर|क्या|वहाँ|वहां|मैं|है|जा|जाना|आज|कल|कहा)(?: |$)""")
    private val leadingDateComma = Regex("""^(today|tomorrow|yesterday|aaj|kal|आज|कल),\s*""")

    private fun plan(raw: String): Plan? {
        if ('?' in raw) return null
        val body = SpokenCommand.body(raw).replaceFirst(preface, "").replaceFirst(leadingDateComma, "$1 ")
        val dates = date.findAll(body).take(2).toList()
        val times = atTime.findAll(body).take(2).toList()
        if (dates.size > 1 || times.size > 1) return null
        val clean = atTime.replace(date.replace(body, ""), "").trim()
        val cancelled = cancelledTrip.field(clean)
        val place = cancelled ?: trip.field(clean) ?: return null
        if (unsafeDestination.containsMatchIn(place) || !ActionPolicy.safeField(place) ||
            place.length < 2 || place == "the" || place.any { it == '\'' } || place.all { it == place.first() }) return null
        val time = times.firstOrNull()?.let { RecallVerifier.CLOCK.find(raw)?.value?.trimEnd('.') }
        return Plan(place, dates.firstOrNull()?.groupValues?.get(1), time, cancelled != null)
    }

    /** Only a direct positive travel statement can attach a destination to a new capture. */
    fun tripDestination(command: String): String? = plan(command)?.takeUnless { it.cancelled }?.place
    fun tripStatement(command: String) = tripDestination(command) != null

    private val cancelledFlight = Regex(
        """(?:my|our|the) $PLANE(?: to ($CITY))? (?:is|was|has been) cancel(?:led|ed)|i cancel(?:led|ed) my $PLANE(?: to ($CITY))?""")
    private val askFlight = Regex(
        """(?:(?:when|what time) (?:(?:do|will) i fly|am i flying|(?:is|does) (?:my|the|our) $PLANE(?: (?:leave|depart|take off))?)|""" +
            """when's (?:my|the|our) $PLANE)(?: to ($CITY))?|""" +
            """(?:(?:meri|मेरी|hamari|हमारी) )?$PLANE (?:kab|कब|kitne baje|कितने बजे)(?: hai| है)?|""" +
            """(?:main|mein|मैं) (?:kab|कब) (?:fly karunga|fly karungi|उड़ान भरूँगा|उड़ान भरूँगी)""")
    private val flight = Regex(
        """(?:my|our|the) $PLANE(?: (?:to|for) ($CITY))?(?: is| leaves| departs| takes off| moved to| shifted to)?(?: at)? #|""" +
            """(?:i fly|i'm flying|i am flying)(?: to ($CITY))? at #|(?:meri|मेरी|hamari|हमारी) $PLANE #(?: hai| है)?""")
    private val date = Regex(
        """(?:^| )((?:on )?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)|(?:last|next) (?:week|month|year)|today|tomorrow|yesterday|aaj|kal|आज|कल)(?= |$)""")
    private val atTime = Regex("""(?:^| )(?:at )?${RecallVerifier.CLOCK.pattern}(?= |$)""", RegexOption.IGNORE_CASE)
    private val preface = Regex("""^(?:(?:remember(?: that)?|actually|note that|yaad rakhna|याद रखना|असल में)[, ]+)+""")
    private fun Regex.field(sentence: String) = matchEntire(sentence)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

    private fun query(q: String): Query? {
        if (askAge.matches(q)) return Query(Kind.AGE)
        if (askFlight.matches(q)) return Query(Kind.FLIGHT, askFlight.field(q))
        askVisit.field(q)?.let { return Query(Kind.VISIT, it, q.startsWith("when ") || " kab " in q || " कब " in q) }
        askTrip.field(q)?.let { return Query(Kind.TRIP, it, true) }
        val plain = q.replaceFirst(leadingDateComma, "$1 ")
        if (askDestination.matches(date.replace(plain, "").trim())) {
            val dates = date.findAll(plain).take(2).toList()
            if (dates.size <= 1) return Query(Kind.TRIP, day = dates.firstOrNull()?.groupValues?.get(1))
        }
        return null
    }

    fun asks(command: String) = query(command) != null
    fun tells(command: String): Boolean {
        if (age.matches(command) || visited.matches(command) || denied.matches(command) || plan(command) != null) return true
        val body = date.replace(command, "").trim()
        val clean = atTime.replace(body, "").trim()
        return (clean != command && visited.matches(clean)) || cancelledFlight.matches(clean) ||
            flight.matches(RecallVerifier.CLOCK.replace(body, "#"))
    }

    // These spellings occur when the recognizer switches scripts across turns. Never
    // fuzzy-match other place names or use a partial city name as evidence.
    private val placeAliases = mapOf("ju hu" to "juhu", "juhoo" to "juhu", "johoo" to "juhu", "joo hoo" to "juhu",
        "जुहू" to "juhu", "जूहू" to "juhu", "मुंबई" to "mumbai",
        "पुणे" to "pune", "दिल्ली" to "delhi", "बेंगलुरु" to "bengaluru", "जयपुर" to "jaipur")
    fun placeKey(place: String) = placeAliases[place] ?: place
    private fun dayOf(word: String?, reference: LocalDate): LocalDate? = when (word) {
        "today", "aaj", "आज" -> reference
        // Both the statements and these questions are future-tense.
        "tomorrow", "kal", "कल" -> reference.plusDays(1)
        "yesterday" -> reference.minusDays(1)
        else -> DayOfWeek.entries.find { it.name.equals(word?.removePrefix("on "), true) }
            ?.let { reference.with(TemporalAdjusters.nextOrSame(it)) }
    }

    private data class Destination(val source: Fact, val plan: Plan, val day: LocalDate?)

    private fun findTrip(asked: Query, facts: List<Fact>, memory: Memory, today: LocalDate): Destination? {
        val wanted = asked.day?.let { dayOf(it, today) ?: return null }
        val cancelled = mutableSetOf<String>()
        val cancelledDates = mutableSetOf<Pair<String, LocalDate>>()
        val revisedDates = mutableSetOf<LocalDate>()
        var best: Destination? = null
        for (fact in facts.asReversed()) {
            val plan = plan(fact.text) ?: continue
            val place = placeKey(plan.place)
            val day = dayOf(plan.day, fact.date(memory.zone))
            if (plan.cancelled) {
                if (day == null) cancelled += place else cancelledDates += place to day
                continue
            }
            val superseded = place in cancelled || day != null && ((place to day) in cancelledDates || day in revisedDates)
            // Cancelling a correction must not revive the plan it already replaced.
            if (Router.corrects(fact.text)) {
                cancelled += place
                if (day != null) revisedDates += day
            }
            if (superseded || asked.place != null && placeKey(asked.place) != place) continue
            if (wanted != null && day != wanted) continue
            if (day != null && day < today) continue
            if (asked.needsDate && plan.day == null && plan.time == null) return null
            val previous = best
            if (previous == null || day != null && (previous.day == null || day < previous.day)) {
                best = Destination(fact, plan, day)
            }
        }
        return best
    }

    private fun tripLine(found: Destination, language: Language, today: LocalDate): String {
        val (source, plan, day) = found
        val rawName = source.text.indexOf(plan.place, ignoreCase = true)
        val place = if (rawName >= 0) source.text.substring(rawName, rawName + plan.place.length) else plan.place
        fun say(en: String, hi: String, mixed: String) = when (language) {
            Language.ENGLISH -> en
            Language.HINDI -> hi
            Language.HINGLISH -> mixed
        }
        val dateText = when {
            day == null -> plan.day.orEmpty()
            day == today -> say("today", "आज", "aaj")
            day == today.plusDays(1) -> say("tomorrow", "कल", "kal")
            else -> ""
        }
        val dateLabel = if (day != null && (dateText.isBlank() || DayOfWeek.entries.any { it.name.equals(plan.day?.removePrefix("on "), true) })) {
            val locale = if (language == Language.HINDI) Locale.forLanguageTag("hi-IN") else Locale.ENGLISH
            val label = day.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale))
            if (dateText.isEmpty()) say("on $label", "$label को", "$label ko") else "$dateText ($label)"
        } else dateText
        val time = plan.time?.let { say("at $it", it, it) }.orEmpty()
        val whenText = listOf(dateLabel, time).filter { it.isNotBlank() }.joinToString(" ")
        return say("You said you’re going to $place $whenText.", "आपने $whenText $place जाने की बात कही थी।",
            "Aapne $whenText $place jaane ki baat kahi thi.").replace("  ", " ").replace(" .", ".")
    }

    fun answer(user: String, facts: List<Fact>, value: (Fact) -> String, guard: EgressGuard, unknown: String, memory: Memory): Reply? {
        val asked = query(SpokenCommand.body(user)) ?: return null
        fun missing() = Reply(unknown, Route.RECALL, false, note = "Not in memory", verification = "no_evidence")
        fun cite(fact: Fact, en: String, hi: String, mixed: String): Reply {
            val text = when (Language.of(user)) {
                Language.ENGLISH -> en
                Language.HINDI -> hi
                Language.HINGLISH -> mixed
            }
            if (guard.containsValue(text)) return missing()
            return Reply(text, Route.RECALL, false, evidence = listOf("note-${fact.id}"), verification = "verified")
        }
        if (asked.kind == Kind.TRIP) {
            val today = memory.today()
            val found = findTrip(asked, facts, memory, today) ?: return missing()
            val line = tripLine(found, Language.of(user), today)
            return cite(found.source, line, line, line)
        }
        for (fact in facts.asReversed()) {
            val note = value(fact).trim().trimEnd('.', '!', '।')
            val body = SpokenCommand.body(note).replaceFirst(preface, "")
            when (asked.kind) {
                Kind.AGE -> {
                    val n = age.field(body)?.toIntOrNull() ?: continue
                    if (n !in 1..125) return missing()
                    return cite(fact, "You told me you were $n years old.", "आपने अपनी उम्र $n साल बताई थी।", "Aapne apni umar $n saal batayi thi.")
                }
                Kind.FLIGHT -> {
                    if (cancelledFlight.matches(body)) {
                        val destination = cancelledFlight.field(body)
                        if (destination == null || asked.place == null || asked.place == destination) return missing()
                    }
                    val pattern = RecallVerifier.CLOCK.replace(date.replace(body, "").trim(), "#")
                    if (!flight.matches(pattern) || (asked.place != null && asked.place != flight.field(pattern))) continue
                    val clock = RecallVerifier.CLOCK.findAll(note).singleOrNull()?.value ?: continue
                    return cite(fact, "You said $clock.", "आपने $clock बताया था।", "Aapne $clock bataya tha.")
                }
                Kind.TRIP -> return missing() // Handled above across the whole dated journal.
                Kind.VISIT -> {
                    val place = asked.place ?: return missing()
                    val clean = atTime.replace(date.replace(body, ""), "").trim()
                    if (denied.field(clean) == place) return missing()
                    if (visited.field(clean) != place) continue
                    if (asked.needsDate && body == clean) return missing()
                    if (!ActionPolicy.safeField(place)) return missing()
                    // Preserve the original reference date, even after a restart. “Tomorrow”
                    // is relative to when the user said it, not the current date.
                    val quote = note.takeLast(body.length).takeIf { SpokenDigits.normalize(it) == body } ?: body
                    return cite(fact, "You said “$quote”.", "आपने कहा था “$quote”।", "Aapne kaha tha “$quote”.")
                }
            }
        }
        return missing()
    }
}
