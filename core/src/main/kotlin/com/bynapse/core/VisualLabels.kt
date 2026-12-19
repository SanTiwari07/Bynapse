package com.bynapse.core

/** A label seen in several frames is still one observation, never a count. */
fun visualLabels(frames: List<List<String>>): List<String> =
    frames.flatten().map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "???" }.distinct()

/** Only detector labels (or user corrections) are candidates. Never parse the OCR transcript. */
object VisualPacking {
    private val packing = setOf("pack", "packing", "packaging", "checklist", "packlist", "पैक", "पैकिंग", "पैकेजिंग", "चेकलिस्ट")
    private val listing = setOf("list", "identify", "name", "show", "tell", "describe", "detect", "recognise", "recognize",
        "find", "search", "spot", "scan", "found", "detected", "batao", "dikhao", "dhundo", "dhoondo", "khojo",
        "बताओ", "दिखाओ", "लिस्ट", "सूची", "गिनाओ", "ढूंढो", "ढूँढो", "खोजो", "पहचानो", "सर्च")
    private val objects = setOf("item", "items", "object", "objects", "thing", "things", "everything", "samaan", "saman",
        "saaman", "cheezein", "chize", "सामान", "चीजें", "चीज़ें", "आइटम", "आइटम्स", "वस्तुएं", "वस्तुएँ", "ऑब्जेक्ट")
    private val media = setOf("video", "clip", "recording", "photo", "image", "picture", "pic", "snapshot", "वीडियो", "फोटो", "फ़ोटो", "तस्वीर", "रिकॉर्डिंग")
    private val reference = setOf("my", "the", "last", "latest", "previous", "this", "that", "in", "from", "mein", "me", "meri", "mera", "ye", "yeh", "pichli",
        "में", "मेरी", "मेरा", "की", "का", "से", "यह", "ये", "पिछली", "पिछले", "आखिरी")
    private val question = setOf("what", "whats", "which", "see", "saw", "kya", "kaun", "क्या", "कौन", "दिखा", "दिखे")
    private const val NOUNS = """(?:the |these |those )?(?:detected |identified |visible )?(?:items|things|objects)"""
    private const val ALL = """(?:all |all of )?"""
    private const val HINDI_NOUNS = """(?:items|objects|samaan|saaman|saman|cheezein|आइटम|आइटम्स|सामान|चीजें|चीज़ें)"""
    private const val SAB = """(?:sab|sabhi|saare|sare|सभी|सारे|सब)"""
    private val listAlone = Regex("""(?:find|search(?: for)?|list|name|tell me|show(?: me)?|identify|detect|describe|recognize|recognise|spot|scan) $ALL(?:$NOUNS|everything)(?: again)?""")
    private val listHindi = Regex("""(?:$SAB )?$HINDI_NOUNS (?:batao|dikhao|dhundo|dhoondo|khojo|बताओ|दिखाओ|ढूंढो|ढूँढो|खोजो|पहचानो|(?:find|search|detect|सर्च) (?:karo|kar do|करो|कर दो))""")
    private const val SUBJECTS = """(?:the |these |those )?(?:detected |identified |visible )?(?:items?|things?|objects?)"""
    private val followUp = Regex(
        """(?:what|which) (?:all )?(?:$SUBJECTS )?did you (?:see|find|detect|identify|recognize|recognise)(?: in (?:it|that|this))?|""" +
            """(?:find|name|list|identify|show me|tell me) $ALL$SUBJECTS (?:in (?:it|that|this)|(?:that )?you (?:saw|found|detected|identified))|""" +
            """what(?: is|'s| was) in (?:it|that|this)|(?:isme |usme |इसमें |उसमें )?(?:kya (?:kya )?(?:dikha|mila)|क्या (?:क्या )?(?:दिखा|मिला))""",
    )

    // Resolve the whole request. A partial match must never count as consent.
    private const val LIST = """(?:my |the )?(?:(?:packing|packaging|pack|travel) )?(?:check ?)?list"""
    private const val ITEMS = """(?:$ALL(?:these|those|them|it|this|everything|$NOUNS)|all)"""
    private val add = Regex("""(?:(?:save|keep)(?: it| this)? and )?(?:add|put|include) (?:$ITEMS(?: (?:to|on|in|into) $LIST)?|to $LIST)|(?:use|save) $ITEMS (?:to|on|in|for|as) (?:$LIST|(?:my )?(?:packing|packaging))""")
    private const val HINDI_ITEMS = """(?:inhe|inko|ye sab|yeh sab|इन्हें|इनको|ये सब|$SAB(?: $HINDI_NOUNS)?|$HINDI_NOUNS)"""
    private const val HINDI_LIST = """(?:meri |मेरी )?(?:pack |packing |packaging |पैकिंग |पैकेजिंग )?(?:list|लिस्ट|सूची) (?:mein|me|में)"""
    private val hindiAdd = Regex("""(?:$HINDI_ITEMS )?(?:$HINDI_LIST )?(?:(?:add|ऐड) (?:kar do|karo|kar dena|करो|कर दो|कर देना)|daalo|daal do|dal do|jodo|jod do|डालो|डाल दो|जोड़ो|जोड़ दो)""")
    private val background = setOf("person", "chair", "couch", "dining table", "bed", "sink", "toilet", "bench",
        "tv", "refrigerator", "microwave", "oven", "potted plant",
        "traffic light", "stop sign", "parking meter", "fire hydrant", "car", "train", "bus", "airplane", "truck",
        "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "bird")

    fun requested(q: String): Boolean {
        val words = SpokenDigits.tokens(q)
        return words.any { it in packing } || (words.any { it in listing || it in question } && words.any { it in objects })
    }

    fun addRequest(q: String): Boolean {
        val clean = VideoCommand.withoutConfirmation(VideoCommand.command(q))
        return add.matches(clean) || hindiAdd.matches(clean)
    }

    fun asksForList(q: String): Boolean {
        val command = VideoCommand.command(q)
        val words = SpokenDigits.tokens(command)
        return VisualRequest.asksForItems(command) || (words.any { it in media } && words.any { it in listing || it in question } &&
            (words.any { it in objects } || words.any { it in reference })) ||
            SceneCommand.isItemSearch(command) || listAlone.matches(command) || listHindi.matches(command) || followUp.matches(command)
    }

    fun candidates(event: Event): List<String> {
        if (event.isPrivate || event.media.isBlank()) return emptyList()
        return visualLabels(listOf(event.labels)).map(Personal::canonical)
            .filterNot { it.isBlank() || it in background || EgressGuard.mentionsSecret(it) }.distinct()
    }

    fun additions(items: List<String>, events: List<Event>): List<Change> {
        val current = Personal.packing(events)
        return items.map(Personal::canonical).distinct().filterNot { it.isBlank() || it in current || EgressGuard.mentionsSecret(it) }
            .map { Change(it, "add") }
    }
}
