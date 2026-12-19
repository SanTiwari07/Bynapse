package com.bynapse.core

/** Strip greetings and polite requests only at the edges. Keep negations, questions,
 * item separators and the original transcript for privacy checks and memory. */
internal object SpokenCommand {
    private val whitespace = Regex("""\s+""")
    private const val WAKE = """buddy|(?:hey|hay|hi|hello|ok|okay|he)[ ,]*(?:buddy|body|buddies|baddy|badi|budi|birdie)|(?:mchaybuddy|hallowuddy)|(?:(?:हे|हाय|हेलो|ओके) )?बडी"""
    private const val POLITE = """please|kindly|pls|plz|प्लीज|प्लीज़|कृपया|zara|jara|ज़रा|जरा"""
    private const val REQUEST = """(?:can|could|would|will) you|i(?:'d like| want| need) you to|go ahead and|kya (?:tum|aap)|mere liye|ek baar|क्या (?:तुम|आप)|मेरे लिए|एक बार"""
    private val prefix = Regex("""^(?:(?:$WAKE|$POLITE|$REQUEST)[ ,.!?।]+)+""")
    private val suffix = Regex("""(?:[ ,]+(?:$POLITE)|, (?:buddy|बडी))+$""")

    fun body(text: String): String = SpokenDigits.normalize(text).replace('’', '\'')
        .replace(whitespace, " ").trim(' ', ',', '?', '.', '!', '।')
        .replaceFirst(prefix, "").replaceFirst(suffix, "").trimEnd(' ', ',', '?', '.', '!', '।')
}
