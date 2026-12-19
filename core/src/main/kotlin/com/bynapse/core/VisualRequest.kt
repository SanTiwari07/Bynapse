package com.bynapse.core

/** Recognize a plan followed by an immediate camera request. Don't search arbitrary
 * reported speech for an embedded command or confuse the subject of a reminder
 * ("in that photo or video") with a second request to start a recorder. */
internal object VisualRequest {
    data class Capture(val command: String, val plan: String?, val remind: Boolean)

    private const val THINGS = """(?:(?:all|each of) (?:of )?)?(?:the |my |these |those |visible )?(?:items?|things?|objects?|belongings|everything|stuff)"""
    private const val MEDIA = """(?:photos?|pictures?|images?|videos?|clips?)"""
    private const val RESULT = """(?:(?:that|which) (?:are |were )?)?(?:in|from|on|inside) (?:(?:this|that|the|my|your|a|last|latest|saved|recent) )*(?:it|this|that|there|one|$MEDIA(?: (?:or|and|aur) $MEDIA)?)"""
    private const val REMIND = """(?:(?:remind me|tell me)(?: of| about)?|remember|memorise|memorize|save|recall) $THINGS"""
    private const val HINDI = """(?:(?:mujhe|मुझे) )?(?:(?:saare|sab|sabhi|saara|sara|सारा|सारे|सभी|सब) )?(?:items|samaan|saman|saaman|सामान|आइटम|चीज़ें|चीजें)(?: ko| को)? (?:yaad (?:rakho|rakhna|rakh lo|dilao|dilana)|याद (?:रखो|रखना|रख लो|दिलाओ|दिलाना))"""
    private val end = Regex("""[ ,.!।]+(?:(?:and then|and|then|aur|और) )?(?:please )?(?:$REMIND(?: $RESULT)?|$HINDI)$""")
    private val reminder = Regex("""(?:$REMIND(?: $RESULT| (?:you|we) (?:saw|identified|detected|found))?|$HINDI|remind me (?:of |about )?what (?:was|is|you saw) (?:in |on )?(?:it|(?:that |this |my |the |last )*$MEDIA))""")
    private val forTrip = Regex("""(?:$REMIND|(?:(?:what|which) )?$THINGS (?:did i (?:save|say|show you)|do i (?:have|need|need to (?:take|pack)))|(?:list|show me|identify) $THINGS)(?: $RESULT)? for (?:my (?:trip|visit) to )?([\p{L}\p{M}'-]+(?: [\p{L}\p{M}'-]+){0,3})""")
    private val alsoForTrip = Regex(
        """(?:what (?:did i (?:save|show you|photograph|record)|should i (?:take|pack)|do i need to (?:take|pack))|remind me (?:of |about )?what (?:i (?:saved|showed you)|to (?:take|pack))) for (?:my trip to )?([\p{L}\p{M}'-]+(?: [\p{L}\p{M}'-]+){0,3})""")
    private val tripHindi = Regex("""([\p{L}\p{M}'-]+(?: [\p{L}\p{M}'-]+){0,3}) (?:ke liye|के लिए) (?:$HINDI|(?:kya|क्या) (?:le jana hai|le jaana hai|ले जाना है)|(?:kya |क्या )?(?:samaan|saman|saaman|items|सामान|आइटम) (?:hai|batao|dikhao|है|बताओ|दिखाओ))""")
    private val eitherMedia = Regex("""\b$MEDIA (?:or|and|aur) $MEDIA\b""")
    private val tripLead = Regex("""^(?:(?:basically|so|today|aaj|आज|actually|remember that|remember)[ ,.]+)*(?:i am|i'm|im|i will|main|mein|मैं|मुझे|mujhe) """)
    private val boundary = Regex("""[ ,.!।]+(?:(?:and then|and|so|then|aur|और) )?(?=(?:i (?:want|need|would)|can you|could you|would you|please|kindly|hey buddy|take|snap|click|capture|record|make|do|shoot|a video|ek|photo|video|एक|फोटो|फ़ोटो|वीडियो) )""")
    private val immediate = Regex("""^(?:take|snap|click|capture|record|make|do|shoot|start|begin|(?:ek |a |एक )?(?:photo|video|फोटो|फ़ोटो|वीडियो)) """)
    private val unsafePlan = Regex("""(?:^| )(?:not|don't|dont|never|no|if|said|says|say|asked|told|when|later|stop|cancel|mat|nahi|nahin|मत|नहीं|कहा)(?: |$)""")

    // A recognizer can lose a place name ("going to do ..."). A separate,
    // explicit "I want you to click ..." still stands. Never invent a destination.
    private val unclearTrip = Regex("""(?:today )?(?:i am|i'm|im) (?:going|heading) to(?: do| due| do you| do a| the)?""")
    private val fusedRecord = Regex("""^(?:recorder|recorda|ranked) (?=video (?:for |of )?(?:[0-9]+|[a-z -]+) seconds?$)""")
    private val independentRequest = Regex("""^(?:i (?:want|need|would like) you to|could you|can you|please) """)

    fun capture(q: String, voice: Boolean = false): Capture? {
        if (q.length > 480) return null
        val suffix = end.find(q)
        val base = (suffix?.let { q.take(it.range.first) } ?: q).trim().removePrefix("basically, ").removePrefix("basically ").removePrefix("so ")
        // Only a complete timed video followed by an item-reminder clause
        // makes the fused spoken form of "record a" an explicit command.
        val request = if (voice && suffix != null) base.replaceFirst(fusedRecord, "record a ") else base
        var command = request
        var plan: String? = null
        if (tripLead.containsMatchIn(request)) {
            for (separator in boundary.findAll(request)) {
                val candidate = request.take(separator.range.first).trim()
                val rest = request.substring(separator.range.last + 1)
                val spoken = SpokenCommand.body(rest)
                // An on-device recognizer can fuse the verb into a preceding name.
                // Require a timed video and the explicit item request in that case.
                val action = if (voice && suffix != null && spoken.startsWith("a video ") &&
                    VideoCommand.times(spoken) == 1) spoken.removePrefix("a ") else spoken
                if (!immediate.containsMatchIn(action) || unsafePlan.containsMatchIn(candidate)) continue
                if (voice && suffix != null && unclearTrip.matches(candidate) && independentRequest.containsMatchIn(rest)) {
                    command = action
                    break
                }
                if (!RecallPersonal.tripStatement(candidate)) continue
                command = action
                plan = candidate
                break
            }
        }
        if (plan == null && suffix == null) return null
        if (!VideoCommand.permitsCapture(command) || !immediate.containsMatchIn(command)) return null
        // Only retry a validated single camera instruction. The full original text
        // has already gone through the assistant's secret and source checks.
        if (SceneCommand.capture(command) != "photo" && VideoCommand.seconds(command) == null) return null
        return Capture(command, plan, suffix != null)
    }

    fun destination(q: String): String? {
        val match = forTrip.matchEntire(q) ?: alsoForTrip.matchEntire(q) ?: tripHindi.matchEntire(q) ?: return null
        val city = match.groupValues[1]
        return city.takeUnless { it in setOf("packing", "packing list", "my packing list", "my trip", "today", "tomorrow", "me") }
    }
    fun asksForItems(q: String) = reminder.matches(q) || destination(q) != null
    fun anyCamera(q: String) = eitherMedia.containsMatchIn(q)
}
