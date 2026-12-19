package com.bynapse.core

/** A label seen in several frames is still one observation, never a count. */
fun visualLabels(frames: List<List<String>>): List<String> =
    frames.flatten().map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "???" }.distinct()

/** Only detector labels (or user corrections) are candidates. Never parse the OCR transcript. */
object VisualPacking {
    private val packing = setOf("pack", "packing", "packaging", "checklist", "packlist", "पैक", "पैकिंग", "पैकेजिंग", "चेकलिस्ट")
    private val listing = setOf("list", "identify", "name", "show", "tell", "describe", "detect", "recognise", "recognize",
        "batao", "dikhao", "बताओ", "दिखाओ", "लिस्ट", "सूची", "गिनाओ")
    private val objects = setOf("item", "items", "object", "objects", "thing", "things", "everything", "samaan", "saman",
        "saaman", "सामान", "चीजें", "चीज़ें", "आइटम", "आइटम्स", "वस्तुएं", "वस्तुएँ")
    private val media = setOf("video", "clip", "recording", "photo", "image", "picture", "pic", "snapshot", "वीडियो", "फोटो", "फ़ोटो", "तस्वीर")
    private val reference = setOf("my", "the", "last", "latest", "previous", "this", "that", "in", "from", "mein", "me", "meri", "mera", "में", "मेरी", "मेरा", "की", "का", "से")
    private val question = setOf("what", "whats", "which", "see", "saw", "kya", "kaun", "क्या", "कौन", "दिखा", "दिखे")
    private val listAlone = Regex("""(?:list|name|tell me|show me) (?:all )?(?:the |these |those )?(?:items|things|objects|everything)(?: again)?|(?:sab|saare|sare|सभी|सारे) (?:items|samaan|saman|आइटम|सामान) (?:batao|बताओ)""")
    private const val LIST = """(?:my |the )?(?:packing|packaging|pack|check|travel) ?(?:check)?list"""
    private const val ITEMS = """(?:(?:all |all of )?(?:these|those|them|it|this|everything|(?:the |these |those |detected )?(?:items|things|objects))|all)"""
    private val add = Regex("""(?:add|put|include) (?:$ITEMS(?: (?:to|on|in|into) $LIST)?|to $LIST)|(?:use|save) $ITEMS (?:to|on|in|for|as) (?:$LIST|(?:my )?(?:packing|packaging))""")
    private val hindiAdd = Regex("""(?:inhe |inko |sab |sabhi |ye sab |saare items |sab items |सभी |इन्हें |इनको |ये सब |सभी आइटम )?(?:(?:meri |मेरी )?(?:pack|packing|packaging|पैकिंग|पैकेजिंग) (?:list|लिस्ट) (?:mein|me|में) )?(?:add kar do|add karo|daalo|डालो|जोड़ो|जोड़ दो|ऐड करो)""")
    private val yes = Regex("""^(?:yes|sure|ok|okay|haan|han|हाँ|हां|जी) (?:please )?""")
    private val background = setOf("person", "chair", "couch", "dining table", "bed", "sink", "toilet", "bench",
        "tv", "refrigerator", "microwave", "oven", "potted plant",
        "traffic light", "stop sign", "parking meter", "fire hydrant", "car", "train", "bus", "airplane", "truck",
        "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "bird")

    fun requested(q: String): Boolean {
        val words = SpokenDigits.tokens(q)
        return words.any { it in packing } || (words.any { it in listing || it in question } && words.any { it in objects })
    }

    fun addRequest(q: String): Boolean {
        val clean = VideoCommand.command(q).replaceFirst(yes, "").removeSuffix(" please")
        return add.matches(clean) || hindiAdd.matches(clean)
    }

    fun asksForList(q: String): Boolean {
        val words = SpokenDigits.tokens(q)
        return (words.any { it in media } && words.any { it in listing || it in question } &&
            (words.any { it in objects } || words.any { it in reference })) ||
            listAlone.matches(VideoCommand.command(q))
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
