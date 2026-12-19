package com.bynapse.core

/** Only the user's own explicit statements can answer an allergy question. Translate a
 * known noun directly and retain the user's wording for an unfamiliar one. */
internal object RecallAllergies {
    private val question = Regex(
        """(?:tell me )?(?:what am i allergic to|what are my allergies|what(?:'s| is) my allergy|do i have (?:any )?allergies)|""" +
            """mujhe kis (?:cheez |chiz )?se allergy hai|मुझे किस (?:चीज़ |चीज )?से एलर्जी है""")
    private val preface = Regex("""^(?:(?:remember(?: that)?|actually|note that|yaad rakhna|याद रखना|असल में)[, ]+)+""")
    private val positive = Regex(
        """(?:i am|i'm|im) allergic to (.+)|(?:mujhe|mujhko) (.+) se allergy hai|(?:मुझे|मुझको) (.+) से एलर्जी है""")
    private val negative = Regex(
        """(?:i am|i'm|im) (?:not|no longer) allergic to (.+)|(?:mujhe|mujhko) (?:ab )?(.+) se allergy nahi[n]? hai|""" +
            """(?:मुझे|मुझको) (?:अब )?(.+) से एलर्जी नहीं है""")
    private val none = Regex("""i have no allergies|i (?:don't|do not) have (?:any )?allergies|मुझे कोई एलर्जी नहीं है|mujhe koi allergy nahi hai""")
    private val separator = Regex("""\s*,\s*(?:and |aur |और )?|\s+(?:and|aur|और)\s+""")
    private val unsure = Regex("""(?:^| )(?:not|maybe|possibly|but|or|i|my|if|think|never|no|nahi|nahin|ya|लेकिन|नहीं|या|शायद|मेरी|मेरे)(?: |$)""")

    private data class Name(val en: String, val hi: String, val roman: String)
    private val names = buildMap {
        fun register(en: String, hi: String, roman: String, vararg variants: String) {
            val name = Name(en, hi, roman)
            for (key in listOf(en, hi, roman) + variants) put(SpokenDigits.normalize(key), name)
        }
        register("peanuts", "मूंगफली", "moongfali", "peanut", "groundnuts", "groundnut", "मूँगफली", "mungfali")
        register("cashews", "काजू", "kaju", "cashew", "cashew nuts", "kaaju")
        register("milk", "दूध", "doodh", "dudh")
        register("almonds", "बादाम", "badam", "almond", "badaam")
        register("eggs", "अंडे", "ande", "egg", "अंडा", "anda")
        register("dust", "धूल", "dhool")
        register("wheat", "गेहूँ", "gehun", "गेहूं")
    }

    fun answer(query: String, facts: List<Fact>, guard: EgressGuard, unknown: String): Reply? {
        if (!question.matches(SpokenCommand.body(query))) return null
        fun missing() = Reply(unknown, Route.RECALL, false, note = "Not in memory", verification = "no_evidence")
        val known = linkedMapOf<Name, String>()
        for (fact in facts) {
            val body = SpokenCommand.body(fact.text).replaceFirst(preface, "")
            if (none.matches(body)) {
                known.clear()
                continue
            }
            val remove = negative.matchEntire(body)
            val statement = remove ?: positive.matchEntire(body) ?: continue
            val field = statement.groupValues.drop(1).first { it.isNotEmpty() }
            if (unsure.containsMatchIn(field)) return missing()
            for (term in field.split(separator)) {
                if (!ActionPolicy.safeField(term) || term.split(" ").size > 3) return missing()
                val name = names[term] ?: Name(term, term, term)
                if (remove != null) known.remove(name) else known[name] = "note-${fact.id}"
            }
        }
        if (known.isEmpty()) return missing()
        val answer = when (Language.of(query)) {
            Language.ENGLISH -> "You said you are allergic to ${known.keys.joinToString { it.en }}."
            Language.HINDI -> "आपने बताया था कि आपको ${known.keys.joinToString { it.hi }} से एलर्जी है।"
            Language.HINGLISH -> "Aapne bataya tha ki aapko ${known.keys.joinToString { it.roman }} se allergy hai."
        }
        if (guard.containsValue(answer)) return missing()
        return Reply(answer, Route.RECALL, false, evidence = known.values.distinct().asReversed(), verification = "verified")
    }
}
