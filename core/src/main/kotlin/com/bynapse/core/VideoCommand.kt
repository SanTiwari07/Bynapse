package com.bynapse.core

/** Explicit commands only. Camera text never enters this parser. */
object VideoCommand {
    const val DEFAULT = 10
    const val MAX = 30

    private val spaces = Regex("""[,\s]+""")
    private val negative = Regex("""(?:^| )(?:don'?t|do not|no|not|never|stop|cancel|avoids?|without|wait|never ?mind|mat|nahi|nahin|band|rok|roko|ruko|ना|नहीं|मत|बंद|रोक|रोको|रुको|कैंसल)(?=[ .!?।]|$)""")
    private val indirect = Regex("""^(?:how (?:to|do|can|should)|did|why|when|should i|what happens|can i|could i|explain|tell me how|teach me|i said|if|अगर) """)
    // A device noun can be part of a question or describe a recording that already exists.
    private val otherSubject = Regex("""\b(?:video|recording|photo|picture|camera|screen recorder) (?:game|call|app|editor|quality|settings?|software|tutorial|tips?|permissions?|history|details|file|size|format|failed|problem|issue|does|is|was|has|had|kaise|कैसे)\b""")
    private val delayed = Regex("""\b(?:later|tomorrow|next week|बाद में|कल|baad mein|kal)\b|\b(?:in|after) [\p{L}\p{M}\d-]+[ -]?(?:seconds?|secs?|minutes?|hours?|s)\b""")
    private val differentModes = Regex(
        """\b(?:screen(?: recording)? (?:and|with|or) (?:my )?(?:voice|audio|mic|microphone)|(?:voice|audio)(?: recording)? (?:and|with|or) (?:my )?screen)\b|""" +
            """\b(?:photo|picture|video|recording|screen|voice)\b.* (?:and|or) (?:then )?(?:(?:take|click|record|do|make|capture|start) )?(?:(?:a|an|my) )?(?:photo|picture|video|(?:screen|voice|audio) recording)\b""",
    )

    /** Buddy has one recorder and no scheduled shutter. Never execute only half the request. */
    internal fun unsupportedCapture(q: String) = delayed.containsMatchIn(q) || differentModes.containsMatchIn(q)

    internal fun command(text: String) = SpokenCommand.body(text).replace(spaces, " ")

    fun permitsCapture(text: String): Boolean {
        val q = command(text)
        return !negative.containsMatchIn(q) && !indirect.containsMatchIn(q) && !otherSubject.containsMatchIn(q) &&
            !unsupportedCapture(q)
    }

    // Replace one exact duration by a marker before matching the command. Never turn a
    // malformed, fractional, negative or unsupported duration into a default-length clip.
    private val duration = Regex("""(?:^| )((?:twenty[ -])?[\p{L}\p{M}\d]+)(?:[ -]?(?:seconds?|secs?|सेकंड|सेकेंड|सेकण्ड|सेकन्ड|सेकेंड्स|सेकंड्स)|(?<=\d) ?s)(?=[ .!?।]|$)""")
    private val badTime = Regex("""(?:^| )(?:\S*[-−+.,:]\d+|\d+[- ]?(?:minutes?|hours?|mins?|m|मिनट)|minutes?|hours?|mins?|मिनट|घंटे|seconds?|secs?|सेकंड|सेकेंड)(?=[ .!?।]|$)""")
    private val conflictingTime = Regex("""(?:^| )(?:or|to|minus|negative|point|या|से|से लेकर|se|ya|and|और) @|@ (?:or|to|या|से|se|ya) |(?:^| )\d+ @|(?:^| )for(?: \d+)?$""")
    // Only a single, completely parsed number is a usable duration. For instance, the
    // trailing "five seconds" in "thirty five seconds" is not a 5-second request.
    private val unsupportedTime = Regex("""(?:^| )(?:half|quarter|milliseconds?|घंटा|मिनिट|ghante?|secondon|minus|negative|point|decimal|डेढ़|साढ़े|माइनस|दशमलव|[-−+]|(?:for|of) (?:one|two|ek|do|एक|दो))(?: |$)""")
    private const val MOVIE = """(?:video(?: recording)?|clip|(?:camera )?recording)"""
    private const val ACTION = """(?:record|shoot|take|make|capture|start|begin)"""
    private const val ARTICLE = """(?:a |the |this |one |ek )?(?:short )?"""
    private const val SUBJECT = """(?:video|वीडियो|recording|रिकॉर्डिंग|रिकार्डिंग)"""
    private const val RECORD = """(?:record|रिकॉर्ड|रिकार्ड)"""
    private const val KAR = """(?:kar(?: do| de| dena| lo)?|karo|kijiye|कर(?: दो| दे| देना| लो)?|करो|कीजिए)"""
    private const val TIME = """@(?: ka| ki| ke liye| का| की| के लिए)?"""
    private const val START = """(?:start|shuru|chalu|शुरू|चालू)"""
    private const val VIDEO_VERB = """(?:(?:$RECORD|$START)(?: $KAR)?|$KAR|bana(?: do| de| lo)?|banao|le(?: lo)?|lo|बना(?: दो| लो)?|बनाओ|लो|ले लो)"""
    private val english = Regex("""^(?:$ACTION $ARTICLE(?:@ )?$MOVIE|(?:record|recording|start recording)(?: this)?(?: for)? @|remember what (?:i am|i'm) showing you|record(?: this)?(?= and |$))(?=[ .!?।]|$)""")
    // The time can precede the noun, follow it, or come after the verb ("recording kar do das second ki").
    private val hindi = Regex("""^(?:(?:ek|ye|yeh|एक|ये|यह) )?(?:$TIME )?(?:$SUBJECT (?:$TIME )?$VIDEO_VERB|$RECORD $KAR)(?: $TIME)?(?: abhi| अभी)?(?= (?:and|aur|और|for) |$)""")
    private val timedRequest = Regex("""^(?:record(?:ing)? for |(?:$ACTION|do) (?!i |you |we |they |my )(?:.* )?$MOVIE(?: |$)|$SUBJECT (?:$VIDEO_VERB|cut|@)|$RECORD $KAR |$TIME $SUBJECT )""")
    private val unclearTime = Regex("""(?:kar do|कर दो) (?:seconds?|secs?|सेकंड|सेकेंड)(?: |$)""")
    // Short commands survive the wake-word handoff even if the recognizer drops "do".
    // Only the full timed noun phrase qualifies, never mentions of a previous clip.
    private const val LENGTH = """(?:(?:for|of) )?@"""
    // The recognizer sometimes hears "do a recording" as "to a recording".
    // Require a complete, timed request for this spelling.
    private val misheardDo = Regex("""to a (?:@ $MOVIE|$MOVIE $LENGTH)""")
    private const val DEVICE = """(?:screen|voice|audio)"""
    private const val DEVICE_ACTION = """(?:(?:do|to|$ACTION) )?(?:an |$ARTICLE)(?:@ )?$DEVICE recording|(?:start )?record(?:ing)? (?:my |the |this )?(?:(?:phone|mobile)(?:'s)? )?$DEVICE"""
    private val devicePrefix = Regex("""^(?:$DEVICE_ACTION)(?: |$)""")
    private val deviceRequest = Regex("""(?:$DEVICE_ACTION)(?: $LENGTH)?(?: now)?""")
    // Strip only a complete object-search clause. Leave any other words or extra
    // durations in the request so they cannot silently start a default-length clip.
    private val itemConnector = Regex(""" (?:and(?: then)?|then|to|aur|और)(?: please)?$""")
    private val screenLocation = Regex(""" (?:in (?:it|this|that|(?:the |this )?(?:screen )?recording)|on (?:my |the |this )?screen)$""")
    private val playAfter = Regex(""" and (?:then )?(?:play (?:it|that|the recording) back|play it|replay it)(?: for me| also)?$""")
    private val playback = Regex("""(?:play(?: back)?|replay)(?: (?:it|that|this)| (?:my |the |that |this )?(?:last |latest )?(?:($DEVICE) )?(?:recording|voice note|clip))(?: back| again)?(?: for me)?""")
    internal fun playbackKind(q: String): String? {
        val body = command(q)
        val match = playback.matchEntire(body) ?: return null
        return when (match.groupValues[1]) {
            "screen" -> "screen"
            "audio", "voice" -> "voice"
            else -> if ("voice note" in body) "voice" else "latest"
        }
    }

    private val shorthand = Regex("""(?:(?:do )?$ARTICLE@ (?:of )?$MOVIE|do $ARTICLE$MOVIE(?: $LENGTH)?|$MOVIE $LENGTH|$TIME (?:वीडियो|रिकॉर्डिंग|recording|video))(?: now)?(?: (?:and|aur|और) .+| for (?:my )?packing(?: list)?)?""")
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
        // Whole-phrase aliases only. The S24 FE en-IN recognizer fused "do ten"
        // into "deuten" during speech replay. Neither "cut" nor "deuten" is a general verb.
        if (q == "recording cut the second ka" || q == "deuten second recording") return 10
        val times = duration.findAll(q).take(2).toList()
        val marked = duration.replace(q, " @ ").trim().replace(spaces, " ")
        if (devicePrefix.containsMatchIn(marked)) return null
        if (!english.containsMatchIn(marked) && !hindi.containsMatchIn(marked) &&
            !shorthand.matches(marked) && !misheardDo.matches(marked) &&
            !shorthand.matches(SceneCommand.withoutItemSearch(marked))) {
            val hasTime = times.isNotEmpty() || badTime.containsMatchIn(q) || q.any(Char::isDigit)
            return if (hasTime && timedRequest.containsMatchIn(marked)) 0 else null
        }
        return length(q, marked, times)
    }

    internal data class Recording(val kind: String, val seconds: Int, val playAfter: Boolean, val identifyItems: Boolean)

    fun isDeviceRequest(text: String): Boolean = recording(text) != null ||
        (CaptureIntent.parse(text) as? CaptureIntent.Start)?.kind in setOf("screen", "voice")

    internal fun recording(text: String): Recording? {
        if (!permitsCapture(text)) return null
        val body = command(text)
        val q = body.replace(playAfter, "")
        val times = duration.findAll(q).take(2).toList()
        val marked = duration.replace(q, " @ ").trim().replace(spaces, " ")
        val prefix = devicePrefix.find(marked) ?: return null
        val kind = if ("screen" in prefix.value) "screen" else "voice"
        val target = marked.replace(screenLocation, "")
        val base = SceneCommand.withoutItemSearch(target)
        val identify = kind == "screen" && base != target
        val request = if (identify) base.replace(itemConnector, "") else marked
        val seconds = if (deviceRequest.matches(request)) length(q, marked, times) else 0
        return Recording(kind, seconds, q != body, identify)
    }

    private fun length(q: String, marked: String, times: List<MatchResult>): Int {
        if (times.size > 1 || marked.any(Char::isDigit) || badTime.containsMatchIn(marked) ||
            conflictingTime.containsMatchIn(marked) || unsupportedTime.containsMatchIn(marked) ||
            unclearTime.containsMatchIn(q) || "@" in q) return 0
        if (SpokenDigits.runs(marked).any(SpokenDigits.Run::strong)) return 0
        val number = times.firstOrNull()?.groupValues?.get(1)
            ?: return DEFAULT
        if (number in setOf("for", "to", "too", "won", "tree", "ate", "no", "oh", "o")) return 0
        val value = hindiNumbers[number] ?: SpokenDigits.runs(number).singleOrNull()?.digits?.toIntOrNull()
        return value?.takeIf { it in 1..MAX } ?: 0
    }

    internal fun times(text: String) = duration.findAll(text).count()
    internal fun withoutDuration(text: String) = duration.replace(text, " ")

    /** Length for a request found by [CaptureIntent]. Any unclear number still asks instead of guessing. */
    internal fun spokenLength(q: String): Int {
        val times = duration.findAll(q).take(2).toList()
        val marked = duration.replace(q, " @ ").trim().replace(spaces, " ")
        return length(q, marked, times)
    }

    private const val MEDIA = """(?:video|photo|pic|image|picture|recording|clip|वीडियो|फोटो|फ़ोटो|तस्वीर|रिकॉर्डिंग)"""
    private const val TARGET = """(?:it|this|that|(?:the |this |my |that )?$MEDIA)"""
    private const val HINDI_TARGET = """(?:ise|isse|isko|इसे|इसको|(?:ye |yeh |is |यह |ये |इस )?$MEDIA(?: ko| को)?)"""
    private const val CONFIRM = """(?:yes|yeah|yep|yup|sure|ok|okay|haan|han|ha|हाँ|हां|ji haan|जी(?: हाँ| हां)?|theek hai|ठीक है)"""
    private const val REJECT = """(?:no|nope|nah|nahi|nahin|नहीं)"""
    private const val DO = """(?:kar do|kar de|kar dena|kar lo|karo|kijiye|करो|कर दो|कर दे|कर देना|कर लो|कीजिए)"""
    private val affirmative = Regex(CONFIRM)
    private val confirmationPrefix = Regex("""^$CONFIRM (?:please )?""")
    internal fun withoutConfirmation(command: String) = command.replaceFirst(confirmationPrefix, "")

    // A plain "yes" accepts the whole prompt. Asking to save the media alone never
    // silently adds the detected items to a packing list.
    private val saveMedia = Regex("""(?:just |only )?(?:keep|save|store|remember)(?: only)?(?: $TARGET)?(?: only)?""")
    private val saveHindi = Regex("""(?:sirf |bas |सिर्फ |सिर्फ़ |बस )?(?:$HINDI_TARGET )?(?:(?:save|सेव) $DO|rakh lo|rakho|rakhna|rakh do|रख लो|रखो|रखना|रख दो)""")
    private val decline = Regex("""$REJECT(?: thanks)?|(?:$REJECT )?(?:please )?(?:discard|delete|cancel|remove|trash)(?: $TARGET)?|(?:i )?(?:don'?t|do not)(?: want to)? (?:keep|save|store)(?: $TARGET)?""")
    private val declineHindi = Regex("""(?:$REJECT )?(?:$HINDI_TARGET )?(?:(?:delete|discard|डिलीट|डिलिट) $DO|hatao|hata do|mita do|mat rakho|हटाओ|हटा दो|मिटा दो|मत रखो)""")

    private val skipList = Regex("""skip(?: it| the list| packing)?|not now|(?:do not|don'?t) add (?:it|them|these|those)(?: to (?:my |the )?packing list)?|रहने दो|अभी नहीं|rehne do|abhi nahi""")

    /** Declining a packing suggestion is not consent to delete its saved photo or video. */
    fun explicitDiscard(text: String): Boolean {
        val clean = command(text)
        return decision(text) == false && deletion.containsMatchIn(clean)
    }

    private val deletion = Regex("""(?:^| )(?:discard|delete|trash|डिलीट|डिलिट|हटा दो|मिटा दो|hata do|mita do)(?: |$)""")

    fun keepOnly(text: String): Boolean {
        val request = withoutConfirmation(command(text))
        return saveMedia.matches(request) || saveHindi.matches(request)
    }

    /** An unrelated request, mixed decision or "don't delete it" leaves the review open. */
    fun decision(text: String): Boolean? {
        val clean = command(text)
        if (clean.isBlank() || EgressGuard.mentionsSecret(clean)) return null
        return when {
            decline.matches(clean) || declineHindi.matches(clean) || skipList.matches(clean) -> false
            affirmative.matches(clean) || keepOnly(clean) -> true
            else -> null
        }
    }
}
