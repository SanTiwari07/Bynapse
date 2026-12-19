package com.bynapse.core

/**
 * The only text type that may leave the phone. The constructor is internal to this module and
 * [EgressGuard] is its only caller, so app code cannot send a plain String by mistake.
 */
class RedactedText internal constructor(val value: String) {
    override fun toString() = value
}

/**
 * Text read by the camera. Deliberately not a String: the cloud gateway does not accept it, and
 * interpolating it into a prompt yields a placeholder instead of the poster's words.
 */
class SceneText(private val raw: String) {
    /** For showing or reading aloud on the phone only. */
    fun forPhoneOnly(): String = raw

    val looksPrivate: Boolean
        get() = EgressGuard.mentionsSecret(raw) || SpokenDigits.runs(raw).any { it.digits.length >= 12 }

    override fun toString() = "[scene text: phone only]"
}

/** Private values the user has told us, held in memory. The app decides how to persist them. */
class SecretVault {
    private val values = linkedSetOf<String>()

    @Synchronized
    fun add(secret: String) {
        val key = squash(secret)
        if (key.length >= MIN_LENGTH) values += key
    }

    /** True if any known secret is in [text] in any spoken or written form. */
    @Synchronized
    fun foundIn(text: String): Boolean {
        if (values.isEmpty()) return false
        val squashed = squash(text)
        val literal = SpokenDigits.literalDigits(text)
        val spoken = SpokenDigits.runs(text).map { it.digits }
        return values.any { secret -> secret in squashed || secret in literal || spoken.any { secret in it } }
    }

    private fun squash(text: String) = SpokenDigits.normalize(text).filter(Char::isLetterOrDigit)

    private companion object { const val MIN_LENGTH = 3 }
}

sealed interface Verdict {
    /** Safe to send. [dropped] is true when a private part was removed first. */
    data class Allow(val text: RedactedText, val context: List<RedactedText>, val dropped: Boolean, override val holdsSecret: Boolean = false) : Verdict

    /** Nothing may leave the phone for this turn. */
    data class Block(val reason: String, override val holdsSecret: Boolean = false) : Verdict

    /** The turn itself contains a private value, so it must be stored as private too. */
    val holdsSecret: Boolean
}

/**
 * Decides, without any model, what may leave the phone. Fails closed: if a private turn cannot be
 * split cleanly, nothing is sent.
 *
 * Call [inspect] once for every user turn, including turns answered on the phone, so the guard
 * knows when a secret was mentioned recently.
 */
class EgressGuard(private val vault: SecretVault) {
    private var privateTurnsLeft = 0
    private var recentDigits = ""
    private var awaitingPassword = false
    private var recentSecretIsNumber = false

    @Synchronized
    fun inspect(turn: String, context: List<String> = emptyList()): Verdict {
        val mentions = mentionsSecret(turn)
        val guarded = mentions || privateTurnsLeft > 0
        if (guarded) {
            SpokenDigits.runs(turn).filter { it.strong && it.digits.length >= 4 }.forEach { vault.add(it.digits) }
        }
        privateTurnsLeft = if (mentions) PRIVATE_FOLLOW_UP_TURNS else maxOf(0, privateTurnsLeft - 1)

        // A password can be any words at all, so a turn that mentions one is never split.
        val password = PASSWORD.find(SpokenDigits.normalize(turn))
        val publicPart = when {
            !guarded -> turn.trim()
            mentions || !recentSecretIsNumber -> publicRequests(turn)
            else -> followUpRequest(turn)
        }
        if (mentions) recentSecretIsNumber = password == null
        val isPasswordItself = password == null && awaitingPassword && publicPart.isEmpty()
        if (password != null) learnPassword(password.groupValues[1]) else if (isPasswordItself) learnPassword(turn)
        awaitingPassword = password != null
        val holdsSecret = mentions || isPasswordItself || vault.foundIn(turn) || (guarded && hasUnexplainedNumber(turn))

        val outgoing = if (password != null) "" else publicPart
        if (outgoing.isEmpty()) return Verdict.Block("private turn: no clearly public request to send", holdsSecret)
        if (vault.foundIn(outgoing)) return Verdict.Block("contains a stored private value", holdsSecret = true)
        unlabelledSecret(outgoing)?.let { return Verdict.Block(it, holdsSecret) }

        // A PIN given in pieces, one turn at a time.
        val digits = (recentDigits + SpokenDigits.literalDigits(outgoing)).takeLast(24)
        if (vault.foundIn(digits)) return Verdict.Block("completes a stored private value", holdsSecret = true)
        recentDigits = digits

        return Verdict.Allow(
            RedactedText(outgoing),
            context.filter(::isSafeFact).map(::RedactedText),
            dropped = outgoing != turn.trim(),
            holdsSecret = holdsSecret,
        )
    }

    /** Relearns saved private facts after a restart. */
    @Synchronized
    fun restore(privateFacts: List<Fact>) {
        privateFacts.forEach { inspect(it.text) }
        privateTurnsLeft = 0
        awaitingPassword = false
    }

    /** Second, independent check made by the gateway immediately before sending. */
    internal fun stillSafe(request: CloudRequest): Boolean =
        (request.context + request.text).none { mentionsSecret(it.value) } && !vault.foundIn(request.payload)

    private fun isSafeFact(fact: String) =
        !mentionsSecret(fact) && !vault.foundIn(fact) && unlabelledSecret(fact) == null

    /** Right after a PIN is mentioned, any number may be part of it unless it is plainly a time. */
    private fun hasUnexplainedNumber(turn: String): Boolean {
        val numbers = SpokenDigits.runs(turn).filter { it.strong }
        val isTime = SpokenDigits.tokens(turn).any { it in TIME_WORDS } && numbers.all { it.digits.length <= 3 }
        return numbers.isNotEmpty() && !isTime
    }

    private fun learnPassword(spoken: String) {
        val words = SpokenDigits.tokens(spoken).filterNot { it in FILLERS || it in POSSESSIVES }
        if (words.any { it !in REQUEST_WORDS } && words.sumOf { it.length } >= 5) vault.add(words.joinToString(""))
    }

    /** Keeps only clauses that are plainly a request and carry no number. Everything else is dropped. */
    private fun publicRequests(turn: String): String =
        turn.split(CLAUSE).map(String::trim).filter { clause ->
            val words = SpokenDigits.tokens(clause)
            words.size >= 3 && !mentionsSecret(clause) &&
                (words.take(2) + words.takeLast(2)).any { it in REQUEST_WORDS } &&
                // "It is my birth year" is a hint about the secret, not a request.
                (words.first() !in POINTERS && words.first() !in POSSESSIVES || words.any { it in REQUEST_WORDS && it !in LINKING_WORDS }) &&
                SpokenDigits.runs(clause).none { it.strong || it.digits.length >= 3 }
        }.joinToString(". ")

    /**
     * Soon after a PIN or OTP, but not naming it. "Compare Indiranagar and Koramangala" goes whole.
     * A part that has a number, or may be about the secret ("and it is my birth year"), is still dropped.
     */
    private fun followUpRequest(turn: String): String {
        val requests = publicRequests(turn)
        val harmless = turn.split(CLAUSE).map(String::trim).filter { it.isNotEmpty() }.all { clause ->
            publicRequests(clause).isNotEmpty() || (SpokenDigits.runs(clause).none { it.strong || it.digits.length >= 3 } &&
                SpokenDigits.tokens(clause).none { it in POSSESSIVES || it in POINTERS })
        }
        return if (requests.isNotEmpty() && harmless) turn.trim() else requests
    }

    private fun unlabelledSecret(text: String): String? {
        val runs = SpokenDigits.runs(text)
        val only = runs.singleOrNull()
        val words = SpokenDigits.tokens(text)
        val asksSomething = words.any { it in REQUEST_WORDS && it !in LINKING_WORDS } || words.firstOrNull() in LINKING_WORDS
        return when {
            runs.any { it.strong && it.digits.length >= 12 } -> "looks like a card or ID number"
            only != null && only.strong && only.digits.length >= 4 &&
                words.size <= only.digits.length -> "a bare number could be a PIN or OTP"
            !asksSomething && runs.any { it.strong && it.digits.length >= 3 } -> "a statement with a number stays on the phone"
            else -> null
        }
    }

    companion object {
        private const val PRIVATE_FOLLOW_UP_TURNS = 2

        private val SECRET_WORDS = setOf(
            "pin", "pins", "mpin", "otp", "otps", "password", "passwords", "passcode", "passphrase", "passkey",
            "cvv", "cvc", "aadhaar", "aadhar", "secret", "confidential", "गुप्त",
            "पिन", "ओटीपी", "पासवर्ड", "पासकोड", "सीवीवी", "आधार", "सीक्रेट",
        )
        private val SECRET_PHRASES = listOf(
            "o t p", "p i n", "c v v", "pass word", "pass code", "keep it private", "keep this private",
            "kisi ko mat batana", "किसी को मत बताना", "ओ टी पी", "पी आई एन", "पास वर्ड",
        )

        /** What speech-to-text tends to write for "pin". Only counts next to a number. */
        private val PIN_MISHEARD = setOf("pen", "bin", "pinn", "peen", "ping", "been", "thin", "पेन", "पीन")

        /** Words that make a nearby number private even when nobody says "PIN". */
        private val ACCOUNT_WORDS = setOf(
            "atm", "bank", "upi", "account", "locker", "code", "card", "combination", "lock", "unlock", "login",
            "एटीएम", "बैंक", "यूपीआई", "खाता", "लॉकर", "कोड", "कार्ड",
        )
        private val POSSESSIVES = setOf("my", "mera", "meri", "mere", "our", "hamara", "मेरा", "मेरी", "मेरे", "हमारा")
        /** Words that may point back at the secret. */
        private val POINTERS = setOf("it", "its", "that", "thats", "this", "same", "ye", "yeh", "wo", "woh", "vo", "यह", "ये", "वह", "वो")
        private val TIME_WORDS = setOf("baje", "am", "pm", "oclock", "clock", "बजे")
        private val TRAVEL_WORDS = setOf("train", "flight", "bus", "metro", "ट्रेन", "फ्लाइट", "बस")

        private val PASSWORD = Regex("""(?:pass\s?words?|pass\s?code|passphrase|passkey|secret|पासवर्ड|पास वर्ड|पासकोड)(?:\s*(?:is|hai|है|was|=|:))?(.*)""", RegexOption.DOT_MATCHES_ALL)

        private val REQUEST_WORDS = setOf(
            "find", "search", "show", "tell", "what", "whats", "which", "where", "when", "who", "how", "why", "is", "are",
            "suggest", "recommend", "check", "look", "compare", "explain", "weather", "news",
            "kya", "kaun", "kahan", "kab", "kaise", "kitna", "kitne", "kyun", "dhundo", "dhoondo", "dhoondho",
            "batao", "bata", "dikhao", "khojo", "karo", "hai",
            "क्या", "कौन", "कहां", "कहाँ", "कब", "कैसे", "कितना", "कितने", "ढूंढो", "ढूँढो", "खोजो", "बताओ", "दिखाओ", "है",
        )
        /** Request words that also appear in plain statements. */
        private val LINKING_WORDS = setOf("is", "are", "hai", "है", "karo")
        private val FILLERS = setOf("hai", "है", "ka", "ki", "ko", "का", "की", "को", "the", "to", "set", "for", "wifi")

        private val CLAUSE = Regex(
            """[.?!;,\n।]+|\b(?:and|then|but|aur|phir|lekin)\b|(?<=\s)(?:और|फिर|लेकिन)(?=\s)""",
            RegexOption.IGNORE_CASE,
        )

        fun mentionsSecret(text: String): Boolean {
            val words = SpokenDigits.tokens(text)
            if (words.any { it in SECRET_WORDS }) return true
            val joined = words.joinToString(" ", " ", " ")
            if (SECRET_PHRASES.any { " $it " in joined }) return true
            if (SpokenDigits.runs(text).none { it.strong && it.digits.length >= 3 }) return false
            return words.any { it in PIN_MISHEARD || it in ACCOUNT_WORDS } ||
                (words.any { it in POSSESSIVES } && words.none { it in TRAVEL_WORDS })
        }
    }
}
