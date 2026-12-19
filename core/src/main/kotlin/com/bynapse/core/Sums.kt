package com.bynapse.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Simple sums in all three languages, worked out in code because a small model guesses them. */
internal object Sums {
    private val FILLER = Regex(
        """what is|what's|whats|how much is|calculate|equals|kitna|kitne|kitni|hota|hote|hoga|hai|hain|kya|batao|buddy|कितना|कितने|होता|होते|होगा|है|हैं|क्या|बताओ|[?=।,]"""
            .split('|').joinToString("|") { if (it.startsWith("[")) it else "(?<![\\p{L}\\p{M}])$it(?![\\p{L}\\p{M}])" },
    )
    private val PERCENT_OF = Regex("""(.+?)\s*(?:%|percent|per cent|प्रतिशत)\s*(?:of)\s+(.+)""")
    private val OF_PERCENT = Regex("""(.+?)\s+(?:ka|का)\s+(.+?)\s*(?:%|percent|pratishat|प्रतिशत|परसेंट)""")
    private val OPERATORS = listOf(
        '*' to Regex("""(.+?)(?:\s*[×*]\s*|(?<=\d)\s*x\s*(?=\d)|\s+(?:times|multiplied by|into|guna|गुना|गुणा)\s+)(.+)"""),
        '/' to Regex("""(.+?)(?:\s*[÷/]\s*|\s+(?:divided by|bhaag|भाग)\s+)(.+)"""),
        '+' to Regex("""(.+?)(?:\s*\+\s*|\s+(?:plus|jod|प्लस|जोड़)\s+)(.+)"""),
        '-' to Regex("""(.+?)(?:\s*[-−]\s*|\s+(?:minus|माइनस)\s+)(.+)"""),
    )
    private val MORE = mapOf(
        "das" to 10, "bees" to 20, "pachees" to 25, "pachaas" to 50, "sau" to 100, "hundred" to 100,
        "दस" to 10, "बीस" to 20, "पच्चीस" to 25, "पचास" to 50, "सौ" to 100,
    )

    private val PREV_REF = Regex(
        """\b(?:(?:the |my )?(?:previous|last|earlier) (?:answer|result|number|value)|the (?:answer|result)|that|it|usko|usme|usmein|pichla jawab|pichle jawab)\b|पिछला जवाब|उसमें|उसको""",
        RegexOption.IGNORE_CASE,
    )
    private val LEADING_OP = Regex("""^(?:[×*÷/+−]|-(?=\s)|(?:times|multiplied by|multiply by|into|divided by|divide by|plus|add|minus|subtract|guna|bhaag|jod|गुना|गुणा|भाग|प्लस|जोड़|माइनस)\b)""", RegexOption.IGNORE_CASE)
    private val NUMBER_TOKEN = Regex("""-?\d+(?:\.\d+)?""")

    /** Null unless the whole question is one sum. Resolves follow-ups using [previousAnswer] when present. */
    fun answer(question: String, language: Language, previousAnswer: String? = null): String? {
        var prepared = SpokenDigits.normalize(question).replace(Regex("""(?<=\d),(?=\d)"""), "")
        val prevNum = previousAnswer?.let { NUMBER_TOKEN.findAll(it).lastOrNull()?.value }
        if (prevNum != null) {
            if (PREV_REF.containsMatchIn(prepared)) {
                prepared = prepared.replace(PREV_REF, prevNum)
            }
        }
        var sum = prepared
            .replace(FILLER, " ").trim().trimEnd('.').replace(Regex("\\s+"), " ")
        if (prevNum != null && LEADING_OP.containsMatchIn(sum)) {
            sum = "$prevNum $sum"
        }
        sum = sum.replace(Regex("""\bmultiply\s+by\b""", RegexOption.IGNORE_CASE), "multiplied by")
            .replace(Regex("""\bdivide\s+by\b""", RegexOption.IGNORE_CASE), "divided by")
            .replace(Regex("""\badd\b""", RegexOption.IGNORE_CASE), "plus")
            .replace(Regex("""\bsubtract\b""", RegexOption.IGNORE_CASE), "minus")
        val value = solve(sum) ?: return null
        val shown = value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return when (language) {
            Language.ENGLISH -> "That's $shown."
            Language.HINDI -> "$shown होता है।"
            Language.HINGLISH -> "$shown hota hai."
        }
    }

    private fun solve(sum: String): BigDecimal? {
        (PERCENT_OF.matchEntire(sum) ?: OF_PERCENT.matchEntire(sum))?.let { return apply('%', it) }
        return OPERATORS.firstNotNullOfOrNull { (sign, pattern) -> pattern.matchEntire(sum)?.let { apply(sign, it) } }
    }

    private fun apply(sign: Char, match: MatchResult): BigDecimal? {
        val a = number(match.groupValues[1]) ?: return null
        val b = number(match.groupValues[2]) ?: return null
        return when (sign) {
            '*' -> a * b
            '+' -> a + b
            '-' -> a - b
            '%' -> (a * b).movePointLeft(2)
            else -> if (b.signum() == 0) null else a.divide(b, MathContext.DECIMAL64)
        }
    }

    private fun number(text: String): BigDecimal? {
        val word = text.trim()
        if (word.length > 24) return null
        if (word.matches(Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)"""))) return word.toBigDecimalOrNull()
        if (word.any { it.isDigit() } || word.contains(Regex("""[^ \p{L}\p{M}]"""))) return null
        MORE[word]?.let { return BigDecimal(it) }
        if (SpokenDigits.tokens(word).any { SpokenDigits.runs(it).isEmpty() }) return null
        return SpokenDigits.runs(word).singleOrNull()?.digits?.toBigDecimalOrNull()
    }
}
