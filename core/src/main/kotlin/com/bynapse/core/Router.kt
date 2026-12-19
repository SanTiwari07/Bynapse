package com.bynapse.core

enum class Language(val instruction: String) {
    ENGLISH("Reply in English."),
    HINDI("जवाब सिर्फ़ हिंदी में दें, देवनागरी लिपि में।"),
    HINGLISH("Jawab Hinglish mein do, Roman letters mein, English mein nahi. Jaise: Haan, aapka kaam ho gaya hai."),
    ;

    companion object {
        private val HINGLISH_WORDS = setOf(
            "hai", "hain", "kya", "kab", "kahan", "kaise", "kitna", "kitne", "kitni", "kaun", "mera", "meri", "mere", "mujhe", "maine",
            "main", "mein", "nahi", "nahin", "aur", "ka", "ki", "ke", "ko", "se", "batao", "bata", "karo", "kar", "kal", "aaj", "parso",
            "yaar", "bahut", "achha", "theek", "tha", "thi", "wala", "wali", "baje", "raha", "rahi", "hoon", "hun", "yaad", "chahiye", "kuch",
        )

        fun of(text: String): Language {
            val words = SpokenDigits.tokens(text)
            return when {
                words.any { word -> word.any { it in 'ऀ'..'ॿ' } } -> HINDI
                words.count { it in HINGLISH_WORDS } >= 2 || (words.size <= 3 && words.any { it in HINGLISH_WORDS }) -> HINGLISH
                else -> ENGLISH
            }
        }
    }
}

enum class Route {
    /** The user is telling us something private. Saved, never shown to a model. */
    SAVE_PRIVATE,
    /** The user wants a private fact back. Shown on the screen only. */
    SHOW_PRIVATE,
    /** "What did I save yesterday?" Answered from the dated record, with no model. */
    HISTORY,
    /** The user is telling us something worth keeping. */
    REMEMBER,
    /** A question about the user's own life. Answered from memory or "I don't know". */
    RECALL,
    /** Needs the internet. */
    LIVE_INFO,
    /** Hard enough to be worth a cloud call when there is a network. */
    COMPLEX,
    /** "What does this sign say?" Opens the camera. The text is read out and goes no further. */
    READ_SCENE,
    /** Everything else: the on-phone model. */
    CHAT,
}

/** Picks a route with plain rules, so the choice is instant, free and the same every time. */
object Router {
    private fun words(vararg lists: String) = lists.flatMap { it.split(' ') }.toSet()

    private val QUESTION = words(
        "what whats when where who which why how kya kab kahan kidhar kis kaun kaunsa kyun kaise kitna kitne kitni batao bata",
        "क्या कब कहां कहाँ किधर किस कौन कौनसा क्यों कैसे कितना कितने कितनी बताओ बता",
    )
    /** These only make a question when they come first: "Is it..." against "My meeting is...". */
    private val QUESTION_OPENERS = words("is are am was were do does did can could will would should")
    private val MINE = words("my mine i im me mera meri mere mujhe maine main mujhko मेरा मेरी मेरे मुझे मैंने मैं")
    private val POSSESSIVE = words("my mera meri mere मेरा मेरी मेरे")
    private val TOLD = words("told said saved stored store save mentioned remember bataya bola kaha yaad बताया बोला कहा याद सेव स्टोर")
    private val SAVED = words("saved stored store save सेव स्टोर")
    private val KEEP = words("remember note yaad याद")
    private val KEEP_PHRASES = listOf("keep in mind", "bear in mind", "dont forget", "don t forget")
    private val CORRECTION = words("actually instead moved shifted postponed rescheduled badal badli change changed बदल बदली असल")
    private val ABOUT_ME = words("allergic allergy allergies live work like love hate prefer name birthday meeting appointment flight parked rehta rehti pasand एलर्जी रहता रहती पसंद नाम मीटिंग")
    private val MOOD = words("mood sad tired bored happy angry thak udaas bore मूड उदास थक बोर")
    private val LIVE = words(
        "weather mausam temperature rain baarish forecast news khabar headlines score match price prices rate petrol gold stock share traffic aqi",
        "nearby restaurant restaurants cafe cafes café cafés search google latest status khojo dhundo dhoondo barish",
        "मौसम तापमान बारिश खबर खबरें समाचार स्कोर मैच दाम भाव कीमत ट्रैफिक रेस्टोरेंट कैफे कैफ़े खोजो ढूंढो ढूँढो सर्च",
    )
    /** "Why does rain slow traffic?" is not a weather report, unless it is about today. */
    private val EXPLAIN = words("why explain kyun kyon samjhao क्यों समझाओ समझाइए")
    private val NOW = words("today now aaj abhi latest current आज अभी")
    private val LIVE_PHRASES = listOf("near me", " near ", "open now", "right now", "running late", "who won", "aas paas", "ke paas", "paas mein", "आस पास", "के पास", "पास में")
    private val history = Regex("""(?:meri |मेरी )?(?:history|हिस्ट्री) (?:dikhao|दिखाओ)""")
    private val savedOverview = Regex(
        """(?:(?:tell|show|remind) me )?(?:what(?: all)?(?: things)?|everything|all)(?: (?:did|do|have|has|is|s))? """ +
            """(?:(?:i|you|we)(?: have| ve| had)? )?(?:been )?(?:stored?|saved?|remember(?:ed)?|kept|recorded|told you)""" +
            """(?: (?:about me|for me|in (?:your |my |the )?(?:memory|history|notes)|so far|till now|until now|today|yesterday|this week|last week|recently))*|""" +
            """(?:(?:have|did) i|i (?:have|ve)|have you|you have) (?:stored?|saved?)(?: today| so far)?|""" +
            """(?:what(?: is| s|s) in (?:your |my )?memory|what do you know about me|my (?:saved )?(?:memories|history|notes)|""" +
            """(?:show|read|list|open)(?: me)? (?:all )?(?:my |the )?(?:saved )?(?:notes|memories|history|items i saved))|""" +
            """(?:maine|मैंने|tumne|तुमने|aapne|आपने) (?:kya|क्या)(?: kya| क्या)? (?:save|store|yaad|सेव|स्टोर|याद) (?:kiya|rakha|किया|रखा)(?: hai| है| tha| था)?""",
    )
    private val personalQuestion = Regex(
        """^(?:did i |have i |what (?:did|have) i |who did i |where (?:am|was|did) i(?: |$)|""" +
            """when (?:did|am|will) i |what time (?:do|did|will) i |who am i$|""" +
            """(?:main|मैं) (?:(?:kal|कल|aaj|आज) )?(?:kahan|कहाँ|कहां|kaun|कौन) )""")
    private val advice = Regex("""^(?:how (?:can|could|should|do) i |what (?:can|should) i |(?:main|मैं) .+ (?:kaise|कैसे) (?:karu|karun|करूँ|करूं|सीखूं|सीखूँ))""")
    private val COMPLEX_WORDS = words("compare itinerary essay analyse analyze strategy detailed tulna vistaar तुलना विस्तार")
    private val COMPLEX_PHRASES = listOf("in detail", "step by step", "pros and cons", "plan a", "plan my", "detail mein", "विस्तार से")

    private val TOLD_PHRASES = listOf("did i say", "did i tell")
    /** "Say my PIN" asks for it. "Let me tell you my password" and "my password is..." do not. */
    private val REVEAL = Regex(""" (?:say|show|reveal|speak|repeat|give me|tell me|read out) (?:\w+ )?(?:my|the) | (?:dikhao|sunao|bolo|दिखाओ|सुनाओ|बोलो) $""")
    private val GIVES = words("is hai है")

    fun corrects(text: String) = SpokenDigits.tokens(text).any { it in CORRECTION }

    fun route(text: String): Route {
        val said = SpokenDigits.tokens(text)
        val padded = said.joinToString(" ", " ", " ")
        fun any(set: Set<String>) = said.any { it in set }
        val command = SpokenCommand.body(text)
        val body = SpokenDigits.tokens(command)
        val asks = text.trim().endsWith("?") || any(QUESTION) || said.firstOrNull() in QUESTION_OPENERS ||
            body.firstOrNull() in QUESTION_OPENERS

        if (EgressGuard.mentionsSecret(text)) {
            val givesValue = SpokenDigits.runs(text).any { it.digits.length >= 3 && (it.strong || it.digits.length >= 4) }
            val wantsIt = !EgressGuard.givesPassword(text) && (asks || (REVEAL.containsMatchIn(padded) && !any(GIVES) && !any(KEEP)))
            return if (wantsIt && !givesValue) Route.SHOW_PRIVATE else Route.SAVE_PRIVATE
        }
        return when {
            history.matches(command) || savedOverview.matches(body.joinToString(" ")) -> Route.HISTORY
            SceneCommand.capture(command) != null -> Route.READ_SCENE
            (command.startsWith("remember ") || command.startsWith("save that ") ||
                command.startsWith("store that ")) && !any(QUESTION) -> Route.REMEMBER
            !asks && (any(KEEP) || KEEP_PHRASES.any { it in padded } || any(CORRECTION)) -> Route.REMEMBER
            !asks && (" i live " in padded || " i work " in padded || " i prefer " in padded || " i like " in padded) -> Route.REMEMBER
            asks && any(SAVED) && any(MINE) -> Route.HISTORY
            asks && ((any(TOLD) && any(MINE)) || TOLD_PHRASES.any { it in padded }) -> Route.RECALL
            RecallPersonal.asks(command) -> Route.RECALL
            !asks && RecallPersonal.tells(command) -> Route.REMEMBER
            (any(LIVE) && (!any(EXPLAIN) || any(NOW))) || LIVE_PHRASES.any { it in padded } || EgressGuard.postalQuery(text) -> Route.LIVE_INFO
            personalQuestion.containsMatchIn(command) -> Route.RECALL
            advice.containsMatchIn(command) && !any(COMPLEX_WORDS) && COMPLEX_PHRASES.none { it in padded } -> Route.CHAT
            (asks || command.startsWith("tell me ") || command.startsWith("remind me ")) && any(POSSESSIVE) -> Route.RECALL
            asks && any(MINE) && any(ABOUT_ME) -> Route.RECALL
            !asks && any(MINE) && !any(MOOD) && (any(POSSESSIVE) || any(ABOUT_ME)) -> Route.REMEMBER
            any(COMPLEX_WORDS) || COMPLEX_PHRASES.any { it in padded } || said.size > 30 -> Route.COMPLEX
            else -> Route.CHAT
        }
    }
}
