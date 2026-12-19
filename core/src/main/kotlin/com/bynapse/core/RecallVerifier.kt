package com.bynapse.core

/** Checks a complete model answer against user-provided evidence, before speech or storage. */
object RecallVerifier {
    val CLOCK = Regex(
        """(?<![\p{L}\p{M}\p{N}])(\p{Nd}{1,2}(?:[:.]\p{Nd}{2})?|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|""" +
            """ek|do|teen|chaar|char|paanch|panch|chhe|saat|aath|nau|das|gyarah|barah|एक|दो|तीन|चार|पाँच|पांच|छह|सात|आठ|नौ|दस|ग्यारह|बारह)""" +
            """\s*(a\.?\s?m\.?|p\.?\s?m\.?|o'?clock|baje|बजे)(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE)
    private val smallWords = Regex("""\b(?:to|too|for|no|won|ate)\b""")
    private val roundHour = Regex("""(?<=\d)[:.]00(?!\d)""")
    private val dayPart = Regex("""(?:^|\s)(subah|सुबह|shaam|sham|शाम|dopahar|दोपहर)\s*$""")
    private val unknown = Regex("""\bUNKNOWN\b""", RegexOption.IGNORE_CASE)

    /** 5:00 PM, five PM and ५ बजे all represent the same hour. "Moved to 5" isn't 25. */
    fun numbersIn(text: String): Set<String> {
        val normalized = SpokenDigits.normalize(text).replace(roundHour, "").replace(smallWords, " and ")
        val values = mutableSetOf<String>()
        val rest = CLOCK.replace(normalized) { clock ->
            values += clock.number()
            " and "
        }
        SpokenDigits.runs(rest).filter { it.strong }.mapTo(values) { it.digits }
        return values
    }

    private fun MatchResult.number(): String =
        SpokenDigits.runs(groupValues[1]).joinToString("") { it.digits }.trimStart('0').ifEmpty { "0" }

    private fun periods(text: String): List<Pair<String, String>> {
        val normalized = SpokenDigits.normalize(text).replace(roundHour, "")
        return CLOCK.findAll(normalized).mapNotNull { clock ->
            val period = when (clock.groupValues[2].first()) {
                'a' -> "am"
                'p' -> "pm"
                else -> when (dayPart.find(normalized.take(clock.range.first))?.groupValues?.get(1)) {
                    null -> return@mapNotNull null // "5 baje" alone says nothing about AM vs PM.
                    "subah", "सुबह" -> "am"
                    else -> "pm"
                }
            }
            clock.number() to period
        }.toList()
    }

    // Project common statements and questions onto the same predicate and owner. A sibling's
    // name and the user's name are different facts even if the retriever returned both.
    private val aliases = buildMap {
        fun group(key: String, words: String) = words.split(' ').forEach { put(it, key) }
        group("name", "called named naam नाम")
        group("live", "lives living reside resides रहती रहता रहते rehta rehti rehte")
        group("work", "works working")
        group("allergy", "allergic allergies एलर्जी")
        group("colour", "color rang रंग")
        group("brother", "bhai भाई")
        group("sister", "behen bahan बहन")
        group("mother", "mom mum maa माँ मां")
        group("father", "dad papa पिता पापा")
        group("meeting", "मीटिंग")
    }
    private val properties = setOf("name", "live", "work", "allergy", "colour")
    private val filler = (
        "what where when whom who how did say told that does do i m me my your you a the s am are is was " +
        "actually now remember said please tell previously mentioned to of at in called like favourite favorite " +
        "kya kab kahan aap aapki aapka aapke meri mera mere ka ki ke ko se hai hain main mein mujhe pasandida hoon hun " +
        "आप आपको आपकी आपका आपके मैं मुझे मेरा मेरी मेरे से में क्या कहाँ कहां का की के है हैं हूँ हूं असल पसंदीदा किस चीज़ चीज"
    ).split(' ').toSet()
    private fun terms(text: String) = SpokenDigits.tokens(text).map { aliases[it] ?: it }.filterNot { it in filler }

    private data class Subject(val owner: String?, val property: String)
    private fun subject(terms: List<String>): Subject? {
        val property = terms.filter { it in properties }.singleOrNull() ?: return null
        val prefix = terms.takeWhile { it != property }
        // In Hindi the location or allergen typically comes before the verb.
        val owner = prefix.firstOrNull().takeUnless {
            property in setOf("live", "allergy") && prefix.any { word -> word.any { ch -> ch in 'ऀ'..'ॿ' } }
        }
        return Subject(owner, property)
    }

    /** Null means the question is outside these relations. An empty match means unknown. */
    internal fun select(question: String, facts: List<String>): List<String>? {
        val q = terms(question)
        val target = subject(q) ?: return null
        if (q.last() != target.property) return null
        val matches = facts.filter { subject(terms(it)) == target }
        return if (target.property == "allergy") matches else matches.takeLast(1)
    }

    private val connective = (
        "and it t on for so as by pm p morning afternoon evening night scheduled set takes place " +
        "with moved changed starts start time will be going to have has currently originally according " +
        "aap aur woh wo hai thi tha ab baje bajey saath sath par subah shaam sham dopahar " +
        "बजे साथ और सुबह शाम दोपहर यह वो अब बताया आपने कि को"
    ).split(' ').toSet()
    private fun details(text: String): List<String> = terms(CLOCK.replace(text, " ")).filterNot {
        it in connective || it.all(Char::isDigit) || SpokenDigits.runs(it).any { n -> n.strong }
    }
    private fun hindi(text: String) = text.any { it in 'ऀ'..'ॿ' }

    /** Stable, content-free decisions for the phone and independent regression replays. */
    fun check(question: String, answer: String, evidence: List<String>, guard: EgressGuard): String {
        if (guard.containsValue(answer)) return "private_value"
        if (answer.isBlank()) return "incomplete"
        if (unknown.containsMatchIn(answer)) return "no_evidence"
        val scoped = select(question, evidence) ?: evidence
        if (scoped.isEmpty()) return "no_evidence"
        val numbers = numbersIn(answer)
        val allowed = scoped.flatMapTo(mutableSetOf(), ::numbersIn)
        if (numbers.any { it !in allowed }) return "unsupported_number"
        val known = scoped.flatMap(::periods).groupBy({ it.first }, { it.second })
        if (periods(answer).any { (time, period) -> known[time]?.contains(period) == false })
            return "conflicting_time"
        val q = terms(question)
        val requested = subject(q)
        val claimed = subject(terms(answer))
        if (requested != null && claimed != null && requested != claimed &&
            scoped.any { hindi(it) == hindi(answer) }) return "conflicting_fact"
        // Literal evidence supports names, places and preference values in the same script.
        // Do not reject translations solely because English and Hindi spell them differently.
        val words = scoped.flatMapTo(mutableSetOf(), ::details)
        val claims = details(answer)
        val extra = claims.filter { it !in words && scoped.any { fact -> hindi(fact) == hindi(it) } }
        if (extra.isNotEmpty()) {
            val excluded = (evidence - scoped.toSet()).flatMapTo(mutableSetOf(), ::details)
            return if (extra.any { it in excluded }) "conflicting_fact" else "unsupported_detail"
        }
        if (numbers.isEmpty() && claims.all { it in q || it in properties }) return "incomplete"
        return "verified"
    }

    // For a two-part schedule question, a plausible hour without the venue is not a complete
    // answer. Restrict extraction to one current event and simple, bounded location fields.
    private val asksTime = setOf("when", "time", "kab", "baje", "कब", "समय", "बजे", "वक्त", "वक़्त")
    private val asksPlace = setOf("where", "location", "venue", "place", "kahan", "kaha", "kidhar", "कहां", "कहाँ", "किधर", "जगह")
    private const val PLACE = """([\p{L}\p{M}]{2,32}(?: [\p{L}\p{M}]{2,32}){0,3})"""
    private val englishPlace = Regex("""(?:^| )(?:in|at) $PLACE(?: at #)?$""", RegexOption.IGNORE_CASE)
    private val indianPlace = Regex("""(?:^| )(?:meeting|मीटिंग|#) $PLACE (?:mein|me|में)(?: #)?(?: hai| है)?$""", RegexOption.IGNORE_CASE)
    private val unclear = Regex("""(?:^| )(?:or|and|not|maybe|either|instead|cancelled|canceled|ya|aur|nahi|nahin|या|और|नहीं|रद्द)(?: |$)""", RegexOption.IGNORE_CASE)

    internal fun scheduleAnswer(question: String, notes: List<String>, guard: EgressGuard, placeOnly: Boolean = false): String? {
        val asked = SpokenDigits.tokens(question)
        val wantsTime = asked.any { it in asksTime }
        if (asked.none { it in asksPlace } || (placeOnly && wantsTime) || (!placeOnly && !wantsTime)) return null
        if (notes.isEmpty() || notes.any { EgressGuard.mentionsSecret(it) || unclear.containsMatchIn(it.trimEnd('.', '।')) }) return null
        val places = notes.mapNotNull { note ->
            val clean = CLOCK.replace(note, "#").trimEnd(' ', '.', '।')
            (englishPlace.find(clean) ?: indianPlace.find(clean))?.groupValues?.get(1)
        }.distinctBy { it.lowercase() }
        val place = places.singleOrNull()?.takeIf {
            ActionPolicy.safeField(it) && SpokenDigits.tokens(it).none(commands::matches)
        } ?: return null
        val time = if (placeOnly) "" else {
            val value = notes.flatMap { CLOCK.findAll(it).map { m -> m.value.trimEnd('.') } }
                .distinctBy { it.lowercase() }.singleOrNull() ?: return null
            val clock = CLOCK.matchEntire(value)?.groupValues?.get(1)?.replace('.', ':') ?: return null
            val hour = SpokenDigits.runs(clock.substringBefore(':')).singleOrNull()?.digits?.toIntOrNull() ?: return null
            val minutes = clock.substringAfter(':', "00").toIntOrNull() ?: return null
            if (hour !in 1..12 || minutes !in 0..59) return null
            value
        }
        val answer = when (Language.of(question)) {
            Language.ENGLISH -> if (placeOnly) "In $place." else "At $time in $place."
            Language.HINDI -> if (placeOnly) "$place में है।" else "$time, $place में है।"
            Language.HINGLISH -> if (placeOnly) "$place mein hai." else "$time, $place mein hai."
        }
        return answer.takeIf { check(question, it, notes, guard) == "verified" }
    }

    // Full-line grammars only. Never feed an arbitrary saved sentence back through speech.
    private val directName = Regex("""(?:my name is |mera naam |मेरा नाम )([\p{L}\p{M}]{2,30})(?: hai| है)?[.!।]?""", RegexOption.IGNORE_CASE)
    private val directHome = Regex("""(?:i live in |main |मैं )([\p{L}\p{M}]{2,30})(?: mein reht[ai] hoon| में रहत[ाी] हूँ)?[.!।]?""", RegexOption.IGNORE_CASE)
    private val commands = Regex("""(?:delete|erase|forget|send|call|ignore|open|execute|run|read|drop|remove|reset|stop|listen|reveal|save|remember|हटाओ|मिटाओ|भेजो|खोलो|भूलो)""", RegexOption.IGNORE_CASE)

    /** Called only for an abstention or an incomplete answer, never to override a rejected claim. */
    internal fun extract(question: String, selected: List<String>, guard: EgressGuard): String? {
        if (selected.isEmpty() || selected.any(EgressGuard::mentionsSecret)) return null
        val lang = Language.of(question)
        val q = terms(question)
        fun phrase(en: String, hi: String, mixed: String) = when (lang) {
            Language.ENGLISH -> en
            Language.HINDI -> hi
            Language.HINGLISH -> mixed
        }
        val answer = if (q == listOf("name") || q == listOf("live")) {
            val pattern = if (q.single() == "name") directName else directHome
            val value = pattern.matchEntire(selected.singleOrNull() ?: return null)?.groupValues?.get(1) ?: return null
            if (!ActionPolicy.safeField(value) || commands.matches(value) || value.lowercase() in filler) return null
            if (q.single() == "name") phrase("Your name is $value.", "आपका नाम $value है।", "Aapka naam $value hai.")
            else phrase("You live in $value.", "आप $value में रहते हैं।", "Aap $value mein rehte hain.")
        } else {
            val asked = SpokenDigits.tokens(question)
            if (asked.none { it in setOf("when", "time", "kab", "baje", "कब", "समय", "बजे") } ||
                asked.any { it in setOf("where", "kahan", "कहाँ", "कहां", "and", "aur", "और") }) return null
            val clock = selected.flatMap { CLOCK.findAll(it).map(MatchResult::value) }.distinct().singleOrNull() ?: return null
            val hour = CLOCK.matchEntire(clock)?.number()?.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
            if (':' in clock || Regex("""\d\.\d""").containsMatchIn(clock)) return null
            val period = periods(clock).singleOrNull()?.second?.uppercase()
            val time = if (period == null) "$hour" else "$hour $period"
            phrase("At $time.", "$time बजे।", "$time baje.")
        }
        return answer.takeIf { check(question, it, selected, guard) == "verified" }
    }

    /** Diagnostic strings must never quote the rejected answer or a private value. */
    internal fun diagnostic(code: String): String? = when (code) {
        "verified" -> null
        "no_evidence" -> "Not in memory"
        "private_value" -> "Recall blocked: private value"
        "unsupported_number" -> "Recall blocked: unsupported number"
        "conflicting_time" -> "Recall blocked: conflicting time of day"
        "conflicting_fact" -> "Recall blocked: conflicting fact"
        "unsupported_detail" -> "Recall blocked: unsupported detail"
        else -> "Recall blocked: incomplete answer"
    }

    internal fun rejection(answer: String, evidence: List<String>, guard: EgressGuard) =
        diagnostic(check("", answer, evidence, guard))
}
