package com.bynapse.core

/** Explicit commands only. Camera text never enters this parser. */
object VideoCommand {
    const val DEFAULT = 10
    const val MAX = 30

    private val preamble = Regex("""^(?:(?:hey buddy|buddy|please|can you|could you|would you|will you|i want you to|i need you to|kya tum|kya aap|क्या आप|कृपया) )+""")
    private val spaces = Regex("""[,\s]+""")
    private val negative = Regex("""(?:^| )(?:don'?t|do not|no|not|never|stop|cancel|avoid|without|mat|nahi|nahin|ना|नहीं|मत|बंद)(?=[ .!?।]|$)""")
    private val indirect = Regex("""^(?:how (?:to|do|can|should)|did|why|when|should i|what happens|can i|could i|explain|tell me how|teach me|i said|if|अगर) """)

    internal fun command(text: String) = SpokenDigits.normalize(text).replace('’', '\'')
        .replace(spaces, " ").trim(' ', '?', '.', '!', '।').replaceFirst(preamble, "")

    fun permitsCapture(text: String): Boolean {
        val q = command(text)
        return !negative.containsMatchIn(q) && !indirect.containsMatchIn(q)
    }

    // Replace one exact duration by a marker before matching the command. Never turn a
    // malformed, fractional, negative or unsupported duration into a default-length clip.
    private val duration = Regex("""(?:^| )((?:twenty[ -])?[\p{L}\p{M}\d]+)(?:[ -]?(?:seconds?|secs?|सेकंड|सेकेंड)|(?<=\d) ?s)(?=[ .!?।]|$)""")
    private val badTime = Regex("""(?:^| )(?:\S*[-−+.,:]\d+|\d+[- ]?(?:minutes?|hours?|mins?|m|मिनट)|minutes?|hours?|mins?|मिनट|घंटे|seconds?|secs?|सेकंड|सेकेंड)(?=[ .!?।]|$)""")
    private val conflictingTime = Regex("""(?:^| )(?:or|to|minus|negative|point|या|से|से लेकर|se|ya|and|और) @|@ (?:or|to|या|से|se|ya) |(?:^| )\d+ @|(?:^| )for(?: \d+)?$""")
    private val startsVideo = Regex("""^(?:(?:record|shoot|take|make|capture|start) (?:a |the |this |one |ek )?(?:short )?(?:video|clip|recording)|record(?:ing)? for|remember what (?:i am|i'm) showing you)(?=[ .!?।]|$)""")
    private val video = Regex("""^(?:(?:record|shoot|take|make|capture|start) (?:a |the |this |one |ek )?(?:short )?(?:@ )?(?:video|clip|recording)|(?:record|recording|start recording)(?: this)?(?: for)? @|remember what (?:i am|i'm) showing you|record(?: this)?(?= and |$))(?=[ .!?।]|$)""")
    private val hindiVideo = Regex("""^(?:(?:ek|ye|yeh|एक|ये|यह) )?(?:@ (?:ka |ki |ke liye |का |की |के लिए )?)?(?:(?:video|वीडियो|recording|रिकॉर्डिंग) (?:@ (?:ke liye |के लिए )?)?(?:record|bana|banao|le|lo|shuru|start|रिकॉर्ड|बनाओ|बना|लो|शुरू)|(?:record|रिकॉर्ड) (?:karo|kar do|करो|कर दो))(?=[ .!?।]|$)""")
    private val hindiNumbers = listOf(
        "shunya शून्य", "ek एक", "do दो", "teen तीन", "char chaar चार", "panch paanch पांच पाँच",
        "chhe cheh chhah छह छः छे", "saat सात", "aath आठ", "nau नौ", "das दस", "gyarah ग्यारह",
        "barah बारह", "terah तेरह", "chaudah चौदह", "pandrah पंद्रह पन्द्रह", "solah सोलह",
        "satrah सत्रह", "atharah अठारह", "unnis unnees उन्नीस", "bees bis बीस", "ikkis इक्कीस",
        "baais बाईस", "teis तेईस", "chaubis चौबीस", "pachis पच्चीस", "chabbis छब्बीस",
        "sattais सत्ताईस", "atthais अट्ठाईस", "untis उनतीस", "tees तीस",
    ).flatMapIndexed { index, names -> names.split(' ').map { it to index } }.toMap()

    /** Null means unrelated. Zero asks for a valid duration without opening the camera. */
    fun seconds(command: String): Int? {
        if (!permitsCapture(command)) return null
        val q = this.command(command)
        val times = duration.findAll(q).take(2).toList()
        val marked = duration.replace(q, " @ ").trim().replace(spaces, " ")
        if (!video.containsMatchIn(marked) && !hindiVideo.containsMatchIn(marked)) {
            return if (startsVideo.containsMatchIn(q) && (times.isNotEmpty() || badTime.containsMatchIn(q))) 0 else null
        }
        if (times.size > 1 || badTime.containsMatchIn(marked) || conflictingTime.containsMatchIn(marked)) return 0
        val number = times.firstOrNull()?.groupValues?.get(1)
            ?: return if ("@" in q) 0 else DEFAULT
        val value = hindiNumbers[number] ?: SpokenDigits.runs(number).singleOrNull()?.digits?.toIntOrNull()
        return value?.takeIf { it in 1..MAX } ?: 0
    }

    private const val TARGET = """(?:it|this|that|(?:the |this |my |that )?(?:video|photo|image|picture|recording|clip))"""
    private val keepWithoutPacking = Regex("""(?:keep(?: $TARGET)?|(?:just |only )(?:keep|save)(?: $TARGET)?|(?:keep|save)(?: $TARGET)? only|(?:keep|save) only $TARGET|(?:sirf|bas) (?:photo |video |ise )?(?:save karo|rakh lo)|(?:सिर्फ|सिर्फ़|बस) (?:फोटो |वीडियो |इसे )?(?:सेव करो|रख लो))""")
    fun keepOnly(text: String) = keepWithoutPacking.matches(command(text).removeSuffix(" please"))
    private val accept = Regex("""(?:(?:yes|yeah|yep|yup|sure|ok|okay|haan|han|ha|हाँ|हां|जी)(?: please)?|(?:(?:yes|yeah|ok|okay|sure) )?(?:please )?(?:keep|save|store|remember)(?: $TARGET)?|(?:haan |han |हाँ |हां )?(?:ise |isko |video |photo |इसे |वीडियो |फोटो )?(?:rakh lo|rakho|rakhna|save karo|save kar do|रख लो|रखो|सेव करो|सेव कर दो))""")
    private val decline = Regex("""(?:(?:no|nope|nah|nahi|nahin|नहीं)(?: thanks)?|(?:no )?(?:please )?(?:discard|delete|cancel|remove|trash)(?: $TARGET)?|(?:i )?(?:don't|dont|do not)(?: want to)? (?:keep|save|store)(?: $TARGET)?|(?:nahi |नहीं )?(?:ise |isko |video |photo |इसे |वीडियो |फोटो )?(?:hatao|hata do|delete karo|mat rakho|हटाओ|हटा दो|मत रखो|डिलीट करो))""")

    /** An unrelated request, mixed decision or "don't delete it" leaves the review open. */
    fun decision(text: String): Boolean? {
        val clean = command(text).removeSuffix(" please")
        if (clean.isBlank() || EgressGuard.mentionsSecret(clean)) return null
        return when {
            decline.matches(clean) -> false
            accept.matches(clean) || keepWithoutPacking.matches(clean) -> true
            else -> null
        }
    }
}
