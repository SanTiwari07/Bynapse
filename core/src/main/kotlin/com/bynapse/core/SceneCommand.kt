package com.bynapse.core

/** Only explicit, current-scene requests. Saved media and named items belong to recall. */
internal object SceneCommand {
    private const val PHOTO = """(?:photo|photograph|picture|pic|image|snap|snapshot|tasveer|फोटो|फ़ोटो|तस्वीर)"""
    private const val KAR = """(?:kar(?: do| de| dena| lo)?|karo|kijiye|कर(?: दो| दे| देना| लो)?|करो|कीजिए)"""
    private const val TAKE = """(?:kh?(?:i|ee|e)n?ch(?:o| do| de| lo| lena)?|lo|le(?: lo| lena)?|खींचो|खींच(?: दो| लो| देना)?|लो|ले लो|लेना|(?:click|capture|क्लिक) $KAR)"""
    private const val PHOTO_EN = """(?:take|click|capture|snap|shoot|make|do|record|remember|save) (?:me )?(?:a |an |the |this |one |ek |my )?$PHOTO"""
    private const val PHOTO_HI = """(?:a |ek |ye |yeh |meri |एक |ये |यह |मेरी )?$PHOTO $TAKE"""
    private val rememberScene = Regex("""remember this|yeh? yaad rakho|इसे याद रखो""")
    // Offline speech may render "ek photo kheech" as "a photo cage". Keep this alias narrow.
    private val photoAlias = Regex("""(?:a |ek )?photo cage""")

    private const val HERE = """(?:here|in front of me|before me|around me|near me|on (?:this|the) (?:table|desk)|in view|you (?:can )?see)"""
    private const val OBJECTS = """(?:items?|objects?|things?)"""
    private const val SEARCH = """(?:find|search(?: for)?|identify|list|show|detect|recognize|recognise|name|describe|spot|scan)"""
    private const val FIND_EN = """$SEARCH (?:me )?(?:all (?:of )?)?(?:a |an |the |these |those )?$OBJECTS(?: $HERE)?(?: for (?:my )?packing(?: (?:check)?list)?)?"""
    private const val ITEMS_HI = """(?:items?|objects?|samaan|saman|saaman|cheezein|आइटम|आइटम्स|सामान|चीजें|चीज़ें|वस्तुएं|वस्तुएँ)"""
    private const val FIND_HI = """(?:(?:sab|sabhi|saare|sare|saara|sara|ye|सभी|सब|सारे|सारा|ये) )?$ITEMS_HI(?: ko| को)? (?:dhoo?ndh?o|dhundh?o|khojo|dikhao|batao|pehchano|ढूंढो|ढूँढो|खोजो|दिखाओ|बताओ|पहचानो|(?:search|find|detect|identify|scan|सर्च|स्कैन) $KAR)"""
    // Match the entire request for launch, or just its last clause to classify a photo/video.
    private val itemSearch = Regex("""(?<!\S)(?:$FIND_EN|$FIND_HI)$""")
    internal fun isItemSearch(command: String) = itemSearch.matches(command)
    internal fun withoutItemSearch(command: String) = command.replace(itemSearch, "").trimEnd()
    // Speech recognition often drops the conjunction in "click photo, find items".
    private val photo = Regex(
        """(?:$PHOTO_EN|$PHOTO_HI)(?: now| abhi| अभी)?""" +
            """(?: (?:(?:for|of|and|to|aur|और|with|ke|के|करके) .+|$FIND_EN|$FIND_HI))?""",
    )
    private val liveView = Regex(
        """(?:tell me |show me )?(?:what (?:$OBJECTS )?(?:(?:can|do) you|you can|you) see(?: $HERE)?|""" +
            """(?:what'?s|what (?:is|are)|what $OBJECTS(?: is| are)?) $HERE)|""" +
            """(?:mere )?saa?mne kya(?: kya)? hai|(?:मेरे )?सामने क्या(?: क्या)? है""",
    )

    private val scanList = Regex(
        """(?:scan (?:a |the |this |my )?(?:written |handwritten |paper )?|read (?:a |the |this |my )(?:written|handwritten) )(?:packing )?(?:check)?list|""" +
            """(?:meri |yeh? |मेरी |ये )?(?:packing |पैकिंग )?(?:list|लिस्ट|सूची)(?: ko| को)? (?:scan|स्कैन) $KAR""",
    )
    private const val SIGN = """(?:sign|signboard|board|poster|notice|label|menu|text|page|साइन|बोर्ड|पोस्टर|टेक्स्ट)"""
    private const val TARGET = """(?:(?:this|that)(?: $SIGN)?|(?:a |the )?$SIGN)"""
    private val readSign = Regex(
        """(?:read(?: out| me)?|scan) $TARGET(?: out loud| aloud| out| to me| for me)?|""" +
            """what does $TARGET say|what(?: is|'s|s) written (?:here|there|on $TARGET)|""" +
            """(?:(?:yeh?|is|yahaan?|yaha|isme|यह|ये|इस|इसे|यहाँ|यहां|इसमें) )?(?:$SIGN )?""" +
            """(?:(?:par |pe |mein |पर |पे |में )?(?:kya likha(?: hai)?|क्या लिखा(?: है)?)|""" +
            """padho|padh do|padh (?:ke|kar) (?:sunao|batao)|पढ़ो|पढ़ दो|पढ़ ?कर (?:सुनाओ|बताओ))""",
    )

    fun capture(text: String): String? {
        if (!VideoCommand.permitsCapture(text)) return null
        val q = VideoCommand.command(text)
        return when {
            scanList.matches(q) -> "scan"
            readSign.matches(q) -> "sign"
            (photo.matches(q) && !isScreenPhoto(q)) || photoAlias.matches(q) || rememberScene.matches(q) ||
                liveView.matches(q) || isItemSearch(q) -> "photo"
            else -> null
        }
    }

    private val screenPhoto = Regex("""\b(?:photo|picture|snapshot|image) of (?:my|this|the) (?:phone )?screen\b""")
    internal fun isScreenPhoto(q: String) = screenPhoto.containsMatchIn(q)

    fun wantsItems(text: String): Boolean =
        VisualPacking.requested(text) || itemSearch.containsMatchIn(VideoCommand.command(text))
}
