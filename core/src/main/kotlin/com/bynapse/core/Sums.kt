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
        '-' to Regex("""(.+?)\s+(?:-|−|minus|माइनस)\s+(.+)"""),
    )
    private val MORE = mapOf(
        "das" to 10, "bees" to 20, "pachees" to 25, "pachaas" to 50, "sau" to 100, "hundred" to 100,
        "दस" to 10, "बीस" to 20, "पच्चीस" to 25, "पचास" to 50, "सौ" to 100,
    )

    /** Null unless the whole question is one sum. */
    fun answer(question: String, language: Language): String? {
        val sum = SpokenDigits.normalize(question).replace(Regex("""(?<=\d),(?=\d)"""), "")
            .replace(FILLER, " ").trim().trimEnd('.').replace(Regex("\\s+"), " ")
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
            '%' -> a * b / BigDecimal(100).setScale(4)
            else -> if (b.signum() == 0) null else a.divide(b, MathContext.DECIMAL64)
        }
    }

    private fun number(text: String): BigDecimal? {
        val word = text.trim()
        if (word.length > 24) return null
        word.toBigDecimalOrNull()?.let { return it }
        MORE[word]?.let { return BigDecimal(it) }
        if (SpokenDigits.tokens(word).any { SpokenDigits.runs(it).isEmpty() }) return null
        return SpokenDigits.runs(word).singleOrNull()?.digits?.toBigDecimalOrNull()
    }
}
