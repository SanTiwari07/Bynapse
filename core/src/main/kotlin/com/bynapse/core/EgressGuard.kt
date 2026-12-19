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
    private val shortPasswords = linkedSetOf<String>()

    @Synchronized
    fun add(secret: String) {
        val key = squash(secret)
        if (key.length >= MIN_LENGTH) values += key
    }

    /** A two-letter password must not match the middle of every unrelated word. */
    @Synchronized
    internal fun addPassword(secret: String) {
        val normalized = SpokenDigits.normalize(secret).trim()
        if (normalized.isEmpty()) return
        if (squash(normalized).length < MIN_LENGTH) shortPasswords += normalized else add(normalized)
    }

    /** True if any known secret is in [text] in any spoken or written form. */
    @Synchronized
    fun foundIn(text: String): Boolean {
        if (shortPasswords.isNotEmpty()) {
            val normalized = SpokenDigits.normalize(text)
            val tokens = SpokenDigits.tokens(normalized)
            val pairs = tokens.zipWithNext { a, b -> a + b }
            val numbers = SpokenDigits.runs(normalized)
            if (shortPasswords.any {
                it in tokens || it in pairs || numbers.any { run -> run.digits == it && (run.strong || it.length > 1) } ||
                    Regex("""(?<![\p{L}\p{M}\p{N}])""" + Regex.escape(it) + """(?![\p{L}\p{M}\p{N}])""").containsMatchIn(normalized) ||
                    (it.any { c -> !c.isLetterOrDigit() } && it in normalized)
            }) return true
        }
        if (values.isEmpty()) return false
        val squashed = squash(text)
        val literal = SpokenDigits.literalDigits(text)
        val spoken = SpokenDigits.runs(text).map { it.digits }
        val joined = spoken.joinToString("")
        return values.any { secret -> secret in squashed || secret in literal || secret in joined }
    }

    private fun squash(text: String) = SpokenDigits.tokens(text).joinToString("")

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
    private var recentLiteralDigits = ""
    private var awaitingPassword = false
    private var awaitingPrivateNote = false
    private var recentSecretIsNumber = false
    private var fragments = ""
    private var awaitingDigits = false

    internal fun containsValue(text: String) = vault.foundIn(text)

    /** A pending password can itself sound like a confirmation or a camera command. */
    @Synchronized
    fun permitsReviewCommand(text: String): Boolean =
        !awaitingPassword && !awaitingPrivateNote && !mentionsSecret(text) && !vault.foundIn(text)

    /** Reading a draft in a dialog must not advance the conversation's privacy state. */
    @Synchronized
    fun privateDraft(text: String): Boolean = SceneText(text).looksPrivate || vault.foundIn(text)

    @Synchronized
    fun inspect(turn: String, context: List<String> = emptyList()): Verdict {
        val mentions = mentionsSecret(turn)
        val normalized = SpokenDigits.normalize(turn)
        val marked = mentions && PRIVATE_DIRECTIVE.containsMatchIn(normalized)
        val privateNote = marked || awaitingPrivateNote
        val labels = if (mentions) PASSWORD.findAll(normalized).toList() else emptyList()
        val password = labels.lastOrNull()
        val pendingCode = awaitingDigits && MIXED_TOKEN.containsMatchIn(normalized.trimStart())
        val isPasswordItself = awaitingPassword || pendingCode
        val forNumbers = if (mentions || isPasswordItself) turn else withoutScheduleTime(turn)
        val runs = SpokenDigits.runs(forNumbers)
        val bare = bareCode(turn, runs)
        val fragment = awaitingDigits && !MATH.containsMatchIn(turn) && isNumericFragment(turn, runs)
        val guarded = mentions || privateNote || privateTurnsLeft > 0 || fragment || isPasswordItself
        privateTurnsLeft = if (mentions || fragment) PRIVATE_FOLLOW_UP_TURNS else maxOf(0, privateTurnsLeft - 1)
        // A duration or exact calculation immediately after a PIN is still local work. Check
        // saved values first, and never treat a pending password as a command or calculation.
        if ((guarded || bare) && !mentions && !privateNote && !isPasswordItself && !vault.foundIn(turn) &&
            (VideoCommand.seconds(turn) != null || VideoCommand.recording(turn) != null ||
                Sums.answer(turn, Language.ENGLISH) != null)) {
            return Verdict.Block("local utility")
        }
        if (guarded || bare) {
            if (mentions || isPasswordItself || fragment || bare) {
                recentDigits = ""
                recentLiteralDigits = ""
            }
            val numbers = runs.filter { it.strong || it.digits.length >= 3 || fragment || bare || (mentions && password == null) }
            val digits = numbers.joinToString("") { it.digits }
            numbers.forEach { vault.add(it.digits) }
            vault.add(digits)
            // Do not learn only "44829" when the recognizer wrote "for 4829".
            vault.add(SpokenDigits.literalDigits(forNumbers))
            if (mentions) {
                fragments = digits
                awaitingDigits = password == null && !turn.trim().endsWith("?") && digits.length < 4
            } else if (fragment) {
                fragments += digits
                vault.add(fragments)
                awaitingDigits = fragments.length < 8
            }
        }
        // "Keep this private, find cafés in Pune" applies to the request itself.
        // Only a distinct lookup after a completed disclosure can be split off.
        val noteLookup = if (privateNote) protectNote(turn, marked) else ""
        val outgoing = when {
            isPasswordItself || fragment -> ""
            privateNote -> noteLookup
            password != null -> if (labels.size == 1) requestAfterPassword(turn) else ""
            bare && !mentions -> ""
            !guarded -> turn.trim()
            mentions -> requestAfterCode(turn) ?: publicRequests(turn)
            !recentSecretIsNumber -> publicRequests(turn)
            else -> followUpRequest(turn)
        }
        if (mentions) recentSecretIsNumber = password == null
        if (isPasswordItself) learnPassword(turn)
        if (pendingCode) awaitingDigits = false
        // A verification code can contain letters, so remembering its digit stream
        // alone does not protect it in a later lookup or camera readout.
        if (mentions) for (label in CODE_LABEL.findAll(normalized)) {
            val tail = normalized.substring(label.range.last + 1).trimStart()
            if (wordCode(label, tail)) learnPassword(tail)
            reversedPassword(normalized.take(label.range.first))?.let(::learnPassword)
        }
        for (label in labels) {
            val tail = normalized.substring(label.range.last + 1)
            val before = normalized.take(label.range.first)
            if (hasValue(tail) || ASSIGNMENT.containsMatchIn(label.value)) learnPassword(tail)
            reversedPassword(before)?.let(::learnPassword)
        }
        awaitingPassword = password != null && normalized.substring(password.range.last + 1).trim().trimEnd('.', '!', ',', ':', ';', '।').isBlank() &&
            !turn.trim().endsWith("?") && SpokenDigits.tokens(SpokenCommand.body(turn)).firstOrNull() !in ASK_PASSWORD &&
            reversedPassword(normalized.take(password.range.first)) == null
        val holdsSecret = mentions || privateNote || isPasswordItself || fragment || bare || vault.foundIn(turn) ||
            (guarded && hasUnexplainedNumber(forNumbers))

        if (outgoing.isEmpty()) return Verdict.Block("private turn: no clearly public request to send", holdsSecret)
        if (vault.foundIn(outgoing)) return Verdict.Block("contains a stored private value", holdsSecret = true)
        unlabelledSecret(outgoing)?.let { return Verdict.Block(it, holdsSecret) }

        // A PIN given in pieces, one turn at a time.
        val fresh = SpokenDigits.runs(outgoing).filter { it.strong || it.digits.length >= 2 }.joinToString("") { it.digits }
        val digits = recentDigits + fresh
        // "Search for 48" and "search for 29" produce 448 and 429 with homophones.
        // Keep the literal stream too, so the filler "for" cannot hide a split PIN.
        val freshLiteral = SpokenDigits.literalDigits(outgoing)
        val literal = recentLiteralDigits + freshLiteral
        if ((fresh.isNotEmpty() && vault.foundIn(digits)) || (freshLiteral.isNotEmpty() && vault.foundIn(literal))) {
            return Verdict.Block("completes a stored private value", holdsSecret = true)
        }
        recentDigits = digits.takeLast(24)
        recentLiteralDigits = literal.takeLast(24)

        val dropped = outgoing != turn.trim() && SpokenDigits.tokens(outgoing) != SpokenDigits.tokens(turn)
        return Verdict.Allow(
            RedactedText(outgoing),
            context.filter(::isSafeFact).map(::RedactedText),
            dropped = dropped,
            // Never put the discarded clause back into a later model's conversation history.
            holdsSecret = holdsSecret || dropped,
        )
    }

    /** Relearns saved private facts after a restart. */
    @Synchronized
    fun restore(privateFacts: List<Fact>) {
        privateFacts.forEach { fact ->
            if (fact.previous.isNotBlank()) inspect(fact.previous)
            inspect(fact.text)
        }
        privateTurnsLeft = 0
        recentDigits = ""
        recentLiteralDigits = ""
    }

    /** Second, independent check made by the gateway immediately before sending. */
    internal fun stillSafe(request: CloudRequest): Boolean =
        (request.context + request.text).none { mentionsSecret(it.value) } && !vault.foundIn(request.prompt)

    private fun isSafeFact(fact: String) =
        !mentionsSecret(fact) && !vault.foundIn(fact) && unlabelledSecret(fact) == null

    private fun isNumericFragment(turn: String, runs: List<SpokenDigits.Run>): Boolean {
        if (runs.isEmpty()) return false
        val words = SpokenDigits.tokens(turn)
        return words.all { it in FRAGMENT_WORDS || SpokenDigits.runs(it).isNotEmpty() }
    }

    private fun bareCode(turn: String, runs: List<SpokenDigits.Run>): Boolean {
        if (runs.isEmpty() || MATH.containsMatchIn(turn)) return false
        if (runs.any { it.strong && it.digits.length >= 12 }) return true
        return runs.sumOf { it.digits.length } >= 4 && isNumericFragment(turn, runs)
    }

    /** Right after a PIN is mentioned, any number may be part of it unless it is plainly a time. */
    private fun hasUnexplainedNumber(turn: String): Boolean {
        val numbers = SpokenDigits.runs(turn).filter { it.strong || it.digits.length >= 3 }
        val isTime = (SpokenDigits.tokens(turn).any { it in TIME_WORDS } ||
            DOTTED_CLOCK.containsMatchIn(turn)) && numbers.all { it.digits.length <= 3 }
        return numbers.isNotEmpty() && !isTime
    }

    private fun learnPassword(spoken: String) {
        // Preserve the full password, including “and”, but also protect the prefix if
        // speech recognition appended a second request such as “and find a cafe”.
        fun learn(value: String) {
            val tokens = SpokenDigits.tokens(value)
            vault.addPassword(value)
            val words = tokens.dropWhile { it in FILLERS || it in POSSESSIVES || it == "is" }
                .dropLastWhile { it in FILLERS || it in POSSESSIVES }
            if (words.isNotEmpty()) vault.addPassword(words.joinToString(""))
        }
        learn(spoken)
        CLAUSE.findAll(spoken).take(8).forEach { learn(spoken.take(it.range.first)) }
        // Dictation often omits punctuation between a credential and a lookup. For a
        // password the boundary is ambiguous, so protect both forms and release neither.
        LOOKUP_VERB.find(spoken)?.let { learn(spoken.take(it.range.first)) }
    }

    /** Protect explicitly private facts even if they have no credential label or digits.
     * Replayed by restore(), so the same checks apply to old context and delayed requests. */
    private fun protectNote(turn: String, marked: Boolean): String {
        val body = PRIVATE_DIRECTIVE.replace(SpokenCommand.body(turn), " ").trim(' ', ',', ';', ':', '।')
        awaitingPrivateNote = marked && body.isBlank()
        if (body.isBlank()) return ""

        val boundary = turn.indexOfLast { it in ",;\n।" }
        val prefix = if (boundary < 0) "" else turn.take(boundary)
        val disclosure = PRIVATE_DIRECTIVE.replace(SpokenCommand.body(prefix), " ").trim()
        val lookup = turn.substring(boundary + 1).trim().trimEnd('?', '.', '!', '।')
        val words = SpokenDigits.tokens(lookup)
        val split = marked && PRIVATE_DIRECTIVE.containsMatchIn(SpokenDigits.normalize(prefix)) &&
            NOTE_ASSIGNMENT.containsMatchIn(disclosure) && lookup.isNotBlank() &&
            turn.none { it in "\"'“”‘’\u0060" } && !mentionsSecret(lookup) &&
            words.none { it in POSSESSIVES || it in POINTERS } && !CLAUSE.containsMatchIn(lookup) &&
            (words.firstOrNull() in LOOKUP_START || words.any { it in WEATHER }) && publicRequests(lookup) == lookup
        val note = if (split) disclosure else body
        // Keep the phrase and its significant words. A later query can repeat just a
        // name or a location without repeating "my address is" or the privacy cue.
        // An assigned value can itself be a common request word, e.g. "my alias is Weather".
        NOTE_VALUE.find(note)?.groupValues?.get(1)?.let(vault::addPassword)
        val content = SpokenDigits.tokens(note).filterNot {
            it in NOTE_FILLERS || it in POSSESSIVES || it in POINTERS || it in REQUEST_WORDS ||
                it in LOCATION_WORDS || it in WEATHER || it in SECRET_WORDS
        }
        content.forEach(vault::addPassword)
        if (content.size > 1) vault.add(content.joinToString(""))
        return if (split) lookup else ""
    }

    /** A completed numeric code can end before a distinct lookup even without an ASR comma.
     * Keep a known trailing city in the query, never an arbitrary clause after the comma. */
    private fun requestAfterCode(turn: String): String? {
        val start = LOOKUP_VERB.find(turn)?.range?.first ?: return null
        val prefix = turn.take(start).trimEnd(' ', ',', ';', '.', '।')
        val lastWord = SpokenDigits.tokens(prefix).lastOrNull { it !in AFTER_CODE } ?: return null
        if (SpokenDigits.runs(lastWord).isEmpty() || !mentionsSecret(prefix) ||
            SpokenDigits.runs(prefix).lastOrNull()?.digits?.length !in 4..8) return null
        val lookup = turn.substring(start).trim().trimEnd('?', '.', '!', '।')
        val words = SpokenDigits.tokens(lookup)
        if (words.none { it in LOCATION_WORDS || it in WEATHER } ||
            words.any { it in POSSESSIVES || it in POINTERS } || mentionsSecret(lookup)) return null
        val head = lookup.substringBeforeLast(',').trim()
        if (',' in lookup && (SpokenDigits.normalize(lookup.substringAfterLast(',').trim()) !in CITY_SUFFIXES ||
                words.none { it in LOCATION_WORDS })) return null
        if (CLAUSE.containsMatchIn(head) || publicRequests(head) != head) return null
        return lookup
    }

    // A password can itself sound like a command. Require a completed value, a hard
    // boundary and a separate lookup. Never split on "and" or a pause before the value.
    private fun requestAfterPassword(turn: String): String {
        if (turn.any { it in "\"'“”‘’`" }) return ""
        val sentence = turn.trimEnd().trimEnd('?', '.', '!', '।')
        val boundary = sentence.indexOfLast { it in ",;\n।" }
        if (boundary < 0) return ""
        val prefix = sentence.take(boundary)
        if (!givesPassword(prefix)) return ""
        val lookup = sentence.substring(boundary + 1).trim()
        val words = SpokenDigits.tokens(lookup)
        if (words.any { it in POSSESSIVES || it in POINTERS } || CLAUSE.containsMatchIn(lookup)) return ""
        val isLookup = words.firstOrNull() in LOOKUP_START && words.any { it in LOCATION_WORDS } ||
            words.any { it in WEATHER } && words.any { it in LOOKUP_START || it in WEATHER_QUESTIONS }
        return if (isLookup && publicRequests(lookup) == lookup) lookup else ""
    }

    /** Keep both items in a comparison, but never attach an arbitrary clause after a secret. */
    private fun publicRequests(turn: String): String =
        turn.split(HARD_BOUNDARY).flatMap { sentence ->
            val trimmed = sentence.trim()
            if (COMPARISON.matches(trimmed) && SpokenDigits.tokens(trimmed).none { it in POSSESSIVES || it in POINTERS })
                listOf(trimmed) else trimmed.split(CLAUSE)
        }.map(String::trim).filter { clause ->
            val words = SpokenDigits.tokens(clause)
            words.size >= 3 && !mentionsSecret(clause) &&
                ((words.take(2) + words.takeLast(2)).any { it in REQUEST_WORDS && it !in LINKING_WORDS } ||
                    words.first() in setOf("is", "are") || words.any { it in WEATHER_QUESTIONS }) &&
                // "It is my birth year" is a hint about the secret, not a request.
                !(words.first() in setOf("is", "are") && words.any { it in POINTERS || it in POSSESSIVES }) &&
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

        // Allow uneven spacing inside labels. Newlines elsewhere must still delimit values.
        private val PRIVATE_DIRECTIVE = Regex(
            """(?<![\p{L}\p{M}\p{N}])(?:keep\s+(?:it|this|that)\s+(?:private|secret|confidential)|""" +
                """(?:this\s+is\s+)?confidential|(?:do\s+not|don['’]?t)\s+share\s+(?:this|it)|""" +
                """kisi\s+ko\s+mat\s+batana|किसी\s+को\s+मत\s+बताना|इसे\s+निजी\s+रखो)(?![\p{L}\p{M}\p{N}])""")
        private val NOTE_ASSIGNMENT = Regex("""(?:\s(?:is|was|hai|है)\s+|[:=]\s*)[\p{L}\p{N}]|[\p{L}\p{M}\p{N}] (?:hai|है)$""")
        private val NOTE_VALUE = Regex("""(?:\s(?:is|was|hai|है)\s+|[:=]\s*)([^,;।\n]+)""")
        private val NOTE_FILLERS = setOf("a", "an", "the", "to", "of", "for", "was", "and", "i", "am",
            "remember", "please", "name", "nickname", "address", "hometown", "naam", "नाम", "ka", "का", "hai", "है")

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
        private val DOTTED_CLOCK = Regex("""(?<!\d)(?:1[0-2]|0?[1-9])\s*[ap]\.\s*m\.?(?!\p{L})""", RegexOption.IGNORE_CASE)
        private val TRAVEL_WORDS = setOf("train", "flight", "bus", "metro", "ट्रेन", "फ्लाइट", "बस")
        private val SCHEDULE_WORDS = setOf("meeting", "appointment", "interview", "class", "exam", "मीटिंग", "मुलाकात", "इंटरव्यू", "क्लास", "परीक्षा")

        // "Moved to 5:30 p.m." sounds like 2530 to the PIN detector. Exclude only a
        // well-formed time on a schedule, never a credential or an arbitrary number.
        private fun withoutScheduleTime(text: String, words: List<String> = SpokenDigits.tokens(text)): String {
            if (words.none { it in SCHEDULE_WORDS } || words.any { it in ACCOUNT_WORDS || it in PIN_MISHEARD }) return text
            return RecallVerifier.CLOCK.replace(SpokenDigits.normalize(text)) { match ->
                val time = match.groupValues[1].split(':', '.')
                val hour = time[0].toIntOrNull()
                when {
                    hour != null && hour !in 1..12 -> match.value
                    time.size > 1 && time[1].toInt() !in 0..59 -> match.value
                    else -> " "
                }
            }
        }

        private val PASSWORD = Regex("""(?:pass[\s.-]?(?:words?|code|phrase|key)|pwd\b|secret\b|पास\s?(?:वर्ड|कोड)|सीक्रेट)(?:\s*(?:is\b|hai\b|है|was\b|=|:))?""")
        private const val CODE_ALIAS = """(?:(?:private|security|verification|login|one(?:\s+|-)time|suraksha)(?:\s+|-)code|(?:सुरक्षा|गुप्त|प्राइवेट|वेरिफिकेशन|सिक्योरिटी|लॉगिन|सत्यापन)\s+कोड)"""
        private val CODE_LABEL = Regex(
            """(?<![\p{L}\p{M}\p{N}])(?:$CODE_ALIAS|(?:my|mera|atm|bank|upi)?(?:o[ .-]?t[ .-]?p|p[ .-]?i[ .-]?n)|ओ ?टी ?पी|पिन)""" +
                """(?![\p{L}\p{M}\p{N}])(?: (?:number|कोड|नंबर))?(?:\s*(?:is\b|hai\b|है|was\b|=|:))?""")
        private val MIXED_TOKEN = Regex("""^(?=[\p{L}\p{M}\d]*\d)(?=[\p{L}\p{M}\d]*\p{L})[\p{L}\p{M}\d]+""")
        private fun wordCode(label: MatchResult, tail: String): Boolean {
            if (MIXED_TOKEN.containsMatchIn(tail)) return true
            if (!ASSIGNMENT.containsMatchIn(label.value)) return false
            val token = SpokenDigits.tokens(tail).firstOrNull() ?: return false
            return token.any(Char::isLetter) && SpokenDigits.runs(token).isEmpty() && token !in ASK_PASSWORD
        }
        private val ASSIGNMENT = Regex("""(?:\s(?:is|was|hai|है)|[=:])$""")
        private val MATH = Regex("""[%+×*/÷=]""")
        private val DURATION_FOR = Regex("""\bfor\s+(?=(?:[\p{L}\p{M}\d]+[ -])?[\p{L}\p{M}\d]+[ -]?(?:seconds?|secs?|s|सेकंड|सेकेंड)(?=\s|[.,!?।]|$))""")
        private val FRAGMENT_WORDS = setOf("remember", "please", "save", "note", "for", "me", "it", "is", "its", "s", "and",
            "then", "next", "last", "digits", "are", "double", "triple", "hundred", "thousand", "yaad", "rakhna", "rakho",
            "hai", "aur", "phir", "याद", "रखना", "रखो", "है", "और", "फिर", "डबल", "ट्रिपल", "सौ", "हजार", "हज़ार")
        private val ASK_PASSWORD = setOf("what", "whats", "show", "tell", "say", "kya", "क्या", "dikhao", "दिखाओ", "batao", "बताओ", "again", "dobara", "दोबारा")
        private val REVERSED = Regex("""^(.+?)\s+(?:(?:is|was)\s+(?:my |the )?|(?:mera|meri|मेरा|मेरी)\s+)(?:wifi |bank |वाईफाई |बैंक )?$""")
        private fun reversedPassword(before: String): String? {
            // The wake phrase in "Hey Buddy, what is my password?" is not a value.
            val prefix = SpokenCommand.body(before)
            if (SpokenDigits.tokens(prefix).firstOrNull() in ASK_PASSWORD) return null
            return REVERSED.find("$prefix ")?.groupValues?.get(1)
        }
        private fun hasValue(tail: String) =
            SpokenDigits.tokens(tail).firstOrNull()?.let { it !in ASK_PASSWORD && it !in setOf("hai", "है", "please") } == true

        internal fun givesPassword(text: String): Boolean {
            val normalized = SpokenDigits.normalize(text)
            if (CODE_LABEL.findAll(normalized).any { wordCode(it, normalized.substring(it.range.last + 1).trimStart()) }) return true
            val label = PASSWORD.findAll(normalized).lastOrNull() ?: return false
            val tail = normalized.substring(label.range.last + 1)
            return hasValue(tail) || (ASSIGNMENT.containsMatchIn(label.value) && SpokenDigits.tokens(tail).isNotEmpty())
        }

        private val REQUEST_WORDS = setOf(
            "find", "search", "show", "tell", "what", "whats", "which", "where", "when", "who", "how", "why", "is", "are",
            "suggest", "recommend", "check", "look", "compare", "explain", "weather", "news",
            "kya", "kaun", "kahan", "kab", "kaise", "kitna", "kitne", "kyun", "dhundo", "dhoondo", "dhoondho",
            "batao", "bata", "dikhao", "khojo", "karo", "hai",
            "क्या", "कौन", "कहां", "कहाँ", "कब", "कैसे", "कितना", "कितने", "ढूंढो", "ढूँढो", "खोजो", "बताओ", "दिखाओ", "है",
        )
        /** Request words that also appear in plain statements. */
        private val LINKING_WORDS = setOf("is", "are", "hai", "है", "karo")
        private val LOOKUP_START = setOf("find", "search", "what", "which", "where", "check", "recommend", "suggest", "खोजो", "ढूंढो")
        private val AFTER_CODE = setOf("and", "then", "please", "hai", "aur", "phir", "है", "और", "फिर")
        private val LOOKUP_VERB = Regex("""(?<![\p{L}\p{M}\p{N}])(?:find|search|check|recommend|suggest|dhundo|dhoondo|khojo|खोजो|ढूंढो|ढूँढो)(?=\s)""", RegexOption.IGNORE_CASE)
        private val CITY_SUFFIXES = setOf(
            "bengaluru", "bangalore", "delhi", "new delhi", "mumbai", "chennai", "hyderabad", "kolkata", "pune",
            "jaipur", "lucknow", "ahmedabad", "बेंगलुरु", "बेंगलुरू", "बैंगलोर", "दिल्ली", "मुंबई", "मुम्बई", "पुणे",
        )
        private val LOCATION_WORDS = setOf("in", "near", "nearby", "around", "at", "mein", "paas", "में", "पास")
        private val WEATHER = setOf("weather", "mausam", "मौसम", "तापमान")
        private val WEATHER_QUESTIONS = setOf("kaisa", "kya", "batao", "कैसा", "क्या", "बताओ")
        private val FILLERS = setOf("hai", "है", "ka", "ki", "ko", "का", "की", "को", "the", "to", "set", "for", "wifi")

        private val HARD_BOUNDARY = Regex("""[.?!;,\n।]+""")
        private val COMPARISON = Regex("""compare [\p{L}\p{M}]+ and [\p{L}\p{M}]+(?: (?:prices|rates|fares|costs))?""", RegexOption.IGNORE_CASE)
        private val CLAUSE = Regex(
            """[.?!;,\n।]+|\b(?:and|then|but|aur|phir|lekin)\b|(?<=\s)(?:और|फिर|लेकिन)(?=\s)""",
            RegexOption.IGNORE_CASE,
        )

        // These are whole informational questions, never substrings of a longer disclosure.
        private val PASSWORD_ADVICE = Regex("""how (?:do|can|should) i (?:choose|create|make|pick) a (?:strong|secure|safe) password""")
        private val POSTAL_QUERY = Regex("""(?:what is|whats|find|tell me) (?:the )?pin ?code (?:of|for) ([\p{L}\p{M}]+(?: [\p{L}\p{M}]+){0,2})""")
        internal fun postalQuery(text: String): Boolean {
            val place = POSTAL_QUERY.matchEntire(SpokenDigits.normalize(text).trim().trimEnd('?', '.', '!', '।'))
                ?.groupValues?.get(1) ?: return false
            return SpokenDigits.runs(place).isEmpty() && SpokenDigits.tokens(place).none {
                it in POSSESSIVES || it in POINTERS || it in ACCOUNT_WORDS || it in SECRET_WORDS || it in GLUED ||
                    it in setOf("me", "the", "is", "and", "phone", "wifi", "device", "debit", "credit")
            }
        }

        fun mentionsSecret(text: String): Boolean {
            val words = SpokenDigits.tokens(text)
            if (("pin" in words || "pincode" in words) && postalQuery(text)) return false
            if ("password" in words && PASSWORD_ADVICE.matches(SpokenDigits.normalize(text).trim().trimEnd('?', '.', '!', '।'))) return false
            if (words.any { it in SECRET_WORDS }) return true
            val normalized = SpokenDigits.normalize(text)
            if (words.any { it in GLUED } || PASSWORD.containsMatchIn(normalized) ||
                CODE_LABEL.containsMatchIn(normalized) || PRIVATE_DIRECTIVE.containsMatchIn(normalized)) return true
            val joined = words.joinToString(" ", " ", " ")
            if (SECRET_PHRASES.any { " $it " in joined }) return true
            if (words.none { it in PIN_MISHEARD || it in ACCOUNT_WORDS } &&
                (words.none { it in POSSESSIVES } || words.any { it in TRAVEL_WORDS })) return false
            // Share the recording parser's multilingual duration grammar. On an invalid
            // duration only ignore the preposition "for", never a possible code itself.
            val clip = VideoCommand.recording(text)?.seconds ?: VideoCommand.seconds(text)
            val numericText = when (clip) {
                null -> withoutScheduleTime(text, words)
                0 -> DURATION_FOR.replace(SpokenDigits.normalize(text), " ")
                else -> VideoCommand.withoutDuration(SpokenDigits.normalize(text))
            }
            return SpokenDigits.runs(numericText).any { it.digits.length >= 3 && (it.strong || it.digits.length >= 4) }
        }
        private val GLUED = setOf("mypin", "atmpin", "bankpin", "upipin", "myotp", "merapin", "meraotp", "पिनकोड", "pincode")
    }
}
