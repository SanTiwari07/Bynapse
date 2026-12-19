package com.bynapse.core

/** Match an explicit capture request only. Camera text never enters this parser. */
object VideoCommand {
    const val DEFAULT = 10
    const val MAX = 30
    private val plain = Regex("""(?:^|\b)(?:record (?:a |the |this |one |ek )?(?:short )?(?:video|clip)|start (?:a )?(?:video|recording)|take (?:a )?video|make (?:a )?video|remember what (?:i am|i'm) showing you|video (?:record|bana|le|shuru) ?(?:karo|kar|lo|do)?|recording (?:shuru|start) karo|वीडियो (?:रिकॉर्ड|बनाओ)|रिकॉर्ड करो)\b""")
    private const val TIME = """([\p{L}\p{M}\d]+(?: [\p{L}\p{M}]+)?)[ -]?(?:seconds?|secs?|s|सेकंड|सेकेंड)"""
    private val duration = listOf(
        Regex("record(?:ing)?(?: a| the| this)?(?: short)?(?: video| clip)?(?: for)? $TIME"),
        Regex("record(?:ing)? (?:a |the )?$TIME (?:video|clip)"),
        Regex("$TIME (?:ka |का )?(?:video record karo|वीडियो रिकॉर्ड करो)"),
        Regex("(?:video|वीडियो) $TIME (?:ke liye |के लिए )?(?:record karo|रिकॉर्ड करो)")
    )

    /** Null means unrelated. Zero means ask for a valid duration without starting the camera. */
    fun seconds(command: String): Int? {
        val q = SpokenDigits.normalize(command).trim(' ', '?', '.', '!', '।')
            .removePrefix("hey buddy").trimStart(' ', ',').removePrefix("please ")
        val number = duration.firstNotNullOfOrNull { it.find(q)?.groupValues?.get(1) }
            ?: if (plain.containsMatchIn(q) || q == "record") return DEFAULT else null
            ?: return if (q.startsWith("record for ") || q.startsWith("record a video for ")) 0 else null
        return when (number) {
            "दस", "das" -> 10
            "ग्यारह", "gyarah" -> 11
            "बारह", "barah" -> 12
            "पंद्रह", "pandrah" -> 15
            "बीस", "bees" -> 20
            "तीस", "tees" -> 30
            else -> SpokenDigits.runs(number).singleOrNull()?.digits?.toIntOrNull()?.takeIf { it in 1..MAX } ?: 0
        }
    }

    private val questionStart = Regex("""^(?:did|have|has|was|were|is|are|what|where|when|how|why|kya|क्या)\b""")
    private val rejectWords = Regex("""\b(?:no|nope|nah|dont|don't|do not|not|never|discard|delete|remove|cancel|drop|trash|nahi|nahin|mat|hata|hatao)\b|नहीं|मत|हटा""")
    private val keepWords = Regex("""\b(?:yes|yeah|yep|yup|sure|ok|okay|keep|save|store|remember|haan|ha|rakh|rakho|rakhna)\b|हाँ|हां|रख|सेव""")

    fun decision(text: String): Boolean? {
        val clean = text.lowercase().trim(' ', '?', '.', '!', '।')
            .removePrefix("hey buddy").trimStart(' ', ',')
        if (clean.isBlank() || questionStart.containsMatchIn(clean)) return null
        return when {
            rejectWords.containsMatchIn(clean) -> false
            keepWords.containsMatchIn(clean) -> true
            else -> null
        }
    }
}
