package com.bynapse.core

/** Checks a complete model answer against user-provided evidence, before speech or storage. */
internal object RecallVerifier {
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

    /** Diagnostic strings must never quote the rejected answer or a private value. */
    fun rejection(answer: String, evidence: List<String>, guard: EgressGuard): String? {
        if (answer.isBlank() || unknown.containsMatchIn(answer)) return "Not in memory"
        if (guard.containsValue(answer)) return "Recall blocked: private value"
        val allowed = evidence.flatMapTo(mutableSetOf(), ::numbersIn)
        if (numbersIn(answer).any { it !in allowed }) return "Recall blocked: unsupported number"
        val known = evidence.flatMap(::periods).groupBy({ it.first }, { it.second })
        if (periods(answer).any { (time, period) -> known[time]?.contains(period) == false })
            return "Recall blocked: conflicting time of day"
        return null
    }
}
