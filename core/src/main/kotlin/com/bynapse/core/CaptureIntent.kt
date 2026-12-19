package com.bynapse.core

/**
 * Second chance for photo, video, screen and voice requests.
 *
 * [VideoCommand] and [SceneCommand] match whole sentences. Live speech is messier: "do" arrives as
 * "2", the wake word is repeated, or background talk is glued to the end. Those requests used to
 * reach the language model, which cannot open a recorder and said so. This parser looks for the
 * command inside the noise. It runs only after the strict parsers decline.
 */
internal object CaptureIntent {
    sealed interface Result
    /** [seconds] is 0 when a duration was said but cannot be used. */
    data class Start(val kind: String, val seconds: Int, val identifyItems: Boolean, val playAfter: Boolean) : Result
    data class Play(val kind: String) : Result
    /** "Can I...", "why can't you...": answer from what the app can do, never from the model. */
    data object Help : Result
    data object Clarify : Result
    data object Declined : Result
    data object Screenshot : Result

    // The text is reduced to lowercase words with one space between them and at both ends.
    private const val RECORDING = """(?:recordings?|record|recorded|recorder|according|cording|regarding|रिकॉर्डिंग|रिकार्डिंग|रिकॉर्ड|रिकार्ड)"""
    private const val OWN = """(?:(?:of|my|the|this|your|our|phone(?: s)?|mobile(?: s)?|whole|entire|full|meri|mera|apni|मेरी|मेरा) )*"""
    private const val SCREEN = """(?:(?:screen|screens|scream|skin|स्क्रीन) (?:(?:do|to|too|two|2|the|ki|ka|ko|की|का|को) )?(?:$RECORDING|video|capture|वीडियो)|screenrecording|screencast|(?:record|recording|capture|video of) $OWN(?:screen|display|स्क्रीन))"""
    private const val VOICE = """(?:(?:voice|voices|boys|wise|invoice|audio|sound|awaa?z|वॉइस|वॉयस|ऑडियो|आवाज़|आवाज) (?:(?:ki|ka|ko|की|का|को) )?(?:$RECORDING|note|memo|नोट)|(?:record|recording|capture) $OWN(?:voice|audio|sound|आवाज़|आवाज))"""
    private const val NOT_A_CLIP = """(?! (?:recordings|games?|calls?|calling|edit|editing|editor|player|gallery|album|frame|studio|maker|app|store|label|song|quality)(?: |$))"""
    private const val PHOTO = """(?:photos?|fotos?|photographs?|pictures?|pics?|images?|selfies?|snaps?|snapshots?|tasveer|फोटो|फ़ोटो|तस्वीर|सेल्फी)$NOT_A_CLIP"""
    private const val VIDEO = """(?:video|vdo|clip|recording|footage|वीडियो|विडियो|रिकॉर्डिंग|रिकार्डिंग)$NOT_A_CLIP"""

    // Homophones count as "do" only directly in front of a capture noun.
    private const val DO = """(?:do|doing|2|two|to|too|due|du|start|starting|begin|take|taking|make|making|create|capture|click|clicks|clicked|clicking|clicker|clicka|klick|klik|clique|flick|kick|shoot|snap|get|grab|give|record|perform|try|want|need)"""
    private const val OPEN = """(?:open|run|launch|enable|activate|turn on|switch on|use)"""
    private const val DET = """(?:a|an|the|this|one|ek|some|another|new|short|quick|small|little|full|whole|entire|me|for|of|us|now|please|phone|mobile|again|long|minutes?|ki|ka|ke|की|का|के|\d+|एक) """
    private const val MINE = """(?:(?:my|our|your|meri|mera|mere|hamari|apni|मेरी|मेरा|हमारी|अपनी) )"""
    private const val HINDI_DO = """(?:kar|karo|karna|kardo|kijiye|khich\p{L}*|kheench\p{L}*|khinch\p{L}*|kheech\p{L}*|lo|le|lelo|bana\p{L}*|nikal\p{L}*|chalu|chalao|shuru|start|record|click|कर|करो|करना|कीजिए|खींच[\p{L}\p{M}]*|खिंच[\p{L}\p{M}]*|ले|लो|बना[\p{L}\p{M}]*|निकाल[\p{L}\p{M}]*|चालू|शुरू|रिकॉर्ड|क्लिक)"""
    private const val FILLER = """(?:um+|uh+|hmm+|so|and|now|then|just|okay|ok|yes|yeah|no|hey|hi|hello|buddy|body|please|kindly|acha|achha|arre|are bhai|bhai|yaar|sir|actually|alright|quickly|also|again|once|let us|let s|lets|go ahead and|go to|try to|be able to|i want you to|i want to|i want|i wanna|i need you to|i need to|i need|i would like to|i d like to|i would like|can we|we can|you can|you should|you have to|will you|can you|could you|would you|kya aap|kya tum|zara|jara|mere liye|aur|ab|अब|और|ज़रा|जरा|प्लीज|प्लीज़|मेरे लिए|बडी)"""

    private class Kind(val name: String, noun: String, device: Boolean) {
        private val verb = if (device) "(?:$DO|$OPEN)" else DO
        val noun = Regex(" $noun(?= )")
        /** "[please] do a screen recording ...". Whatever follows is ignored unless it cancels. */
        val command = Regex("^ (?:$FILLER )*(?:$verb )+(?:$DET|$MINE)*$noun(?= )")
        /** The verb was clipped: "screen recording ...". */
        val bare = Regex("^ (?:$FILLER )*(?:$DET)*$noun(?= )(?! (?:was|were|looks?|sounds?|has|had|i|you|we|they) )")
        val hindi = Regex("^ (?:$FILLER )*(?:$DET|$MINE)*$noun (?:(?:ko|को|ki|की|ka|का|to|तो|ek|एक) )?$HINDI_DO(?= )")
        val ability = Regex(" (?:(?:$verb|opening|recording) (?:$DET|$MINE)*|(?=(?:record|recording) ))$noun(?: [^ ]+){0,4} $")
    }
    private val kinds = listOf(
        Kind("screen", SCREEN, true), Kind("voice", VOICE, true), Kind("photo", PHOTO, false), Kind("video", VIDEO, false),
    )

    private val screenWord = Regex(""" (?:screen|display|स्क्रीन) """)
    private val openCamera = Regex("""^ (?:$FILLER )*(?:$OPEN|start) (?:the |my |your |phone )*camera |^ (?:$FILLER )*(?:camera|कैमरा) (?:kholo|khol do|chalu karo|on karo|खोलो|खोल दो|चालू करो) """)
    private val recordScene = Regex("""^ (?:$FILLER )*(?:(?:do|start|begin|keep) )?(?:record|recording) (?:(?:this|that|it|now|here|everything|what i|what you|the (?:scene|room|table|desk|view)) .*)?$""")
    private val screenshot = Regex(""" (?:screenshots?|screen shots?|स्क्रीनशॉट) """)
    private const val PLAY_TARGET = """(?:(?:voice|audio|screen|वॉइस|वॉयस|ऑडियो|स्क्रीन) )?(?:recording|voice note|voice memo|clip|रिकॉर्डिंग|रिकार्डिंग)"""
    private const val PLAY_ARTICLE = """(?:(?:the|my|a|that|this|last|latest|previous|saved|meri|pichli|मेरी|पिछली) )*"""
    private val play = Regex(
        """^ (?:$FILLER )*(?:(?:play|replay|chalao|sunao|चलाओ|सुनाओ) (?:back )?(?:$PLAY_ARTICLE$PLAY_TARGET|it back|that back|this back)(?: back| again| you just made| for me| for everyone)?|""" +
            """$PLAY_ARTICLE$PLAY_TARGET (?:ko |को )?(?:play karo|play kar do|sunao|suna do|chalao|chala do|प्ले करो|प्ले कर दो|सुनाओ|सुना दो|चलाओ|चला दो)) $""",
    )
    private val askPlayback = Regex(""" (?:play|played|replay|playing|chalao|sunao|चलाओ|सुनाओ|प्ले) """)

    private val memoryWords = Regex(""" (?:remember|remembered|remind|reminder|forget|forgot|yaad|याद) """)
    private val report = Regex("""^ (?:i said|i say|when|what|who|where|which|did|does|is|was|were|am|if|explain|teach|tell me|do (?:i|you|we|they)|have|has|he|she|they|अगर|क्या) """)
    private val question = Regex("""^ (?:$FILLER )*(?:how|why|can i|could i|should i|may i|can not|could not|are you|is it possible|what if|kaise|kyun|kyu|kyon|कैसे|क्यों) """)
    private val cannot = Regex(""" (?:can not|could not|are not|is not|will not|did not|do not|unable to|not able to|refus\p{L}*) (?:you )?(?:doing |do |be |able to |take |record )*""")
    private val past = Regex(""" (?:play|replay|show|delete|remove|erase|discard|share|send|edit|find|search|last|latest|previous|yesterday|saved|took|made|about|list|describe|say|says|said|told|heard) """)
    private val refuseBefore = Regex(""" (?:do not|dont|not|never|stop|cancel|avoid|without|end|मत|बंद|रोको|कैंसल) (?:[^ ]+ ){0,6}$| no $""")
    // A stray "not" in trailing background speech is not a cancellation.
    private val refuseAfter = Regex(""" (?:do not|dont|no|not now|never mind|nevermind|stop|cancel|wait|without|mat|nahi|nahin|band|roko|ruko|rok do|मत|नहीं|बंद|रोको|रुको|रोक|कैंसल|ना(?= .)) """)
    private val playAfter = Regex(""" (?:(?:play|replay) (?:it|this|that|the recording|back)(?: back| again| for me| also| too)*|(?:sunao|suna do|chalao|chala do|play karo|सुनाओ|सुना दो|चलाओ|चला दो|प्ले करो)) """)

    // Restrict noisy wake-up prefixes. Quoted or reported speech ("the sign says
    // Hey Buddy ...") must never become a direct request by dropping its prefix.
    private val leadIn = Regex("""^ (?:$FILLER )*(?:it is working|this is buddy|it s working) """)
    private val misheardDo = Regex("""(?:^| )(?:2|two|to|too) (?=(?:(?:a|an|the) )?(?:\d+[ -]|screen|voice|audio|sound|photo|picture|video|recording))""")
    private val startsNegative = Regex("""^ (?:$FILLER )*(?:do not|not|never|stop|cancel|avoid|end) """)

    private fun words(text: String) = " " + SpokenDigits.tokens(text).joinToString(" ") + " "

    /** Spell out negatives before splitting into words, or "can't" would become "can" and "t". */
    private fun expand(text: String) = text.replace("can't", "can not").replace("cannot", "can not")
        .replace("won't", "will not").replace("n't", " not").replace(Regex("""(?:^| )dont(?= )"""), " do not")

    fun parse(text: String): Result? {
        val said = expand(VideoCommand.command(text))
        val q = words(VideoCommand.withoutDuration(said)).replaceFirst(leadIn, " ")
        if (memoryWords.containsMatchIn(q)) return null
        // "A voice" can be transcribed as "avoids". Never reinterpret a negative
        // as permission to record, even if another phrase asks to play a clip.
        if ((" avoids " in q || " avoid " in q) && (" recording " in q || " record " in q)) return Declined
        val reported = report.containsMatchIn(q)
        if (screenshot.containsMatchIn(q)) return Screenshot.takeUnless { reported || past.containsMatchIn(q) || startsNegative.containsMatchIn(q) }
        play.find(q)?.takeUnless { " no " in q || refuseAfter.containsMatchIn(q) }?.let {
            return Play(when {
                " screen " in q || " स्क्रीन " in q -> "screen"
                " voice " in q || " audio " in q || " वॉइस " in q || " वॉयस " in q || " ऑडियो " in q -> "voice"
                else -> "latest"
            })
        }
        if (startsNegative.containsMatchIn(q)) return Declined.takeIf {
            kinds.any { it.noun.containsMatchIn(q) } || Regex(" record(?:ing)? ").containsMatchIn(q) }
        // A denial only counts in front of the noun. After it, "is not this going" is background talk.
        val firstNoun = kinds.mapNotNull { it.noun.find(q)?.range?.first }.minOrNull()
        val asks = question.containsMatchIn(q)
        if (asks || firstNoun != null && cannot.containsMatchIn(q.substring(0, firstNoun + 1))) {
            return Help.takeIf { kinds.any { it.ability.containsMatchIn(q) } }
        }
        if (reported || firstNoun != null && past.containsMatchIn(q.substring(0, firstNoun + 1))) return null
        if (SceneCommand.isScreenPhoto(q)) return Screenshot

        val (kind, hit) = kinds.firstNotNullOfOrNull { kind ->
            val short = q.trim().split(' ').size <= 4
            (kind.command.find(q) ?: kind.hindi.find(q)
                ?: kind.bare.find(q)?.takeIf { short || kind.name == "screen" || kind.name == "voice" })
                ?.let { kind.name to it }
        } ?: openCamera.find(q)?.let { "photo" to it } ?: recordScene.find(q)?.let { "video" to it } ?: return null
        // A later "do recording" fragment must never switch an unclear screen
        // request to the rear camera. Ask for the complete command instead.
        if (kind == "video" && screenWord.containsMatchIn(q)) return Help
        val before = q.substring(0, hit.range.first + 1)
        val after = " " + q.substring(hit.range.last + 1).trim() + " "
        if (past.containsMatchIn(before)) return null
        if (refuseBefore.containsMatchIn(before) || refuseAfter.containsMatchIn(after)) return Declined
        if (VideoCommand.unsupportedCapture(said)) return Clarify
        if (askPlayback.containsMatchIn(q) && !playAfter.containsMatchIn(after)) return Clarify
        if (description.containsMatchIn(after)) return null
        // "No, record a video" may reject the last thing Buddy did. Only the screen recorder has
        // Android's own approval step, so ask for the other commands again.
        if (q.startsWith(" no ") && !(kind == "screen" && q.startsWith(" no do "))) return Declined
        return Start(kind, VideoCommand.spokenLength(said.replace(misheardDo, " ").trim()),
            !skipObjects.containsMatchIn(after) && (VisualPacking.requested(after) ||
                (kind == "screen" && allObjects.containsMatchIn(after))), playAfter.containsMatchIn(after))
    }

    // After an explicit request to record the screen, dictation sometimes drops
    // "identify". Keep the object request scoped to this recording only.
    private val allObjects = Regex("""(?:^| )all (?:of )?(?:the |these |visible )?(?:items|objects|things) (?:on (?:the |my )?screen )?(?:please )?$""")
    private val skipObjects = Regex(""" (?:do not|dont|not|no|never|without|skip|hide|ignore|exclude|delete|avoid|except|cancel|mat|nahi|नहीं|मत) """)

    private val description = Regex("""^ (?:is|are|does|did|can|will|needs?|fails?|failed|file|formats?|permissions?|settings?|size|app|software|quality|problems?|issues?|tutorial|tips?|kaise|कैसे) (?!not this going |it working )""")
}

/** What the app can do. Keeps the language model from denying it, or from claiming it did it. */
internal object Capability {
    fun clarify(language: Language): String = when (language) {
        Language.ENGLISH -> "I can start one capture at a time, right now. Would you like a photo, a video, a screen recording or a voice recording?"
        Language.HINDI -> "मैं अभी एक ही काम शुरू कर सकता हूँ। फोटो, वीडियो, स्क्रीन रिकॉर्डिंग या वॉइस रिकॉर्डिंग?"
        Language.HINGLISH -> "Abhi ek hi kaam shuru kar sakta hoon. Photo, video, screen recording ya voice recording?"
    }

    fun help(language: Language): String = when (language) {
        Language.ENGLISH -> "I can do that. Say “click a photo”, “record a 10 second video”, “do a screen recording” or “do a voice recording”."
        Language.HINDI -> "मैं यह कर सकता हूँ। बोलिए “फोटो खींचो”, “10 सेकंड का वीडियो बनाओ”, “स्क्रीन रिकॉर्डिंग करो” या “वॉइस रिकॉर्डिंग करो”।"
        Language.HINGLISH -> "Main yeh kar sakta hoon. Bolo “photo kheecho”, “10 second ka video banao”, “screen recording karo” ya “voice recording karo”."
    }

    private const val MEDIA = """(?:record\w*|photos?|photographs?|pictures?|selfies?|videos?|screen|camera|audio|रिकॉर्ड\S*|फोटो|फ़ोटो|वीडियो|तस्वीर|स्क्रीन|कैमरा|tasveer)"""
    private const val UNABLE = """(?:can'?t|cannot|can not|could not|couldn'?t|unable|not able|not capable|not possible|don'?t have|do not have|do not support|don'?t support|won'?t be able|no way to)"""
    private val denies = listOf(
        Regex("""\b(?:i|i'?m|buddy)\b.*\b$UNABLE\b.*\b$MEDIA""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:need|have) to use (?:a |an |another |your )?.*\b(?:recording|camera|recorder|photo|video|capture)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:separate|different|another|third.party|dedicated) (?:\w+ ){0,3}(?:app|application|device|recorder|tool|software)\b.*|\bonly (?:provide|give|respond|reply|communicate|offer|process)\b.*\btext\b|\btext.based\b.*\b(?:assistant|ai|model)\b""", RegexOption.IGNORE_CASE),
        Regex("""(?:main|mai|mein|मैं).*$MEDIA.*(?:nahi|nahin|नहीं).*(?:sakta|sakti|sakte|सकता|सकती|सकते)""", RegexOption.IGNORE_CASE),
    )
    private val claims = Regex("""\b(?:i'?m|i am|i'?ve|i have|i'?ll|i will|let me)\b(?: \w+){0,3} (?:record|recording|recorded|captur\w+|click\w*|tak\w+ (?:a|the|your) (?:photo|picture|video|selfie)|start\w* (?:a |the |your )?(?:\w+ )?record\w*)\b|^\W*(?:sure|okay|ok)?\W*(?:recording (?:started|now)|photo (?:taken|clicked))""", RegexOption.IGNORE_CASE)

    /** True if a sentence from a model says the app cannot capture, or pretends that it just did. */
    fun wrong(sentence: String): Boolean {
        val plain = sentence.replace('’', '\'')
        return denies.any { it.containsMatchIn(plain) } || claims.containsMatchIn(plain)
    }
}
