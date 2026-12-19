package com.bynapse.core

import java.text.Normalizer

/**
 * Turns speech-to-text output into digits the way a person would hear them.
 * "for 8 to 9", "char aath do nau" and "४८२९" all become 4829.
 */
object SpokenDigits {
    data class Run(val digits: String, val strong: Boolean)

    /** Words that can only be numbers. */
    private val strong = mapOf(
        "zero" to "0", "three" to "3", "four" to "4", "five" to "5", "six" to "6",
        "seven" to "7", "eight" to "8", "nine" to "9",
        "ten" to "10", "eleven" to "11", "twelve" to "12", "thirteen" to "13", "fourteen" to "14",
        "fifteen" to "15", "sixteen" to "16", "seventeen" to "17", "eighteen" to "18", "nineteen" to "19",
        "shunya" to "0", "sifar" to "0", "teen" to "3", "char" to "4", "chaar" to "4",
        "paanch" to "5", "panch" to "5", "chhah" to "6", "chhe" to "6", "cheh" to "6",
        "saat" to "7", "aath" to "8", "nau" to "9",
        "शून्य" to "0", "तीन" to "3", "चार" to "4", "पांच" to "5", "पाँच" to "5", "छह" to "6", "छः" to "6", "छे" to "6",
        "सात" to "7", "आठ" to "8", "नौ" to "9",
    )

    /** Everyday words that are also numbers, or that speech-to-text writes instead of one. */
    private val weak = mapOf(
        "one" to "1", "won" to "1", "two" to "2", "to" to "2", "too" to "2", "tree" to "3", "for" to "4",
        "ate" to "8", "oh" to "0", "o" to "0", "ek" to "1", "do" to "2", "che" to "6", "sat" to "7", "no" to "9",
        "एक" to "1", "दो" to "2", "फॉर" to "4", "टू" to "2",
    )

    private val tens = mapOf(
        "twenty" to 2, "thirty" to 3, "forty" to 4, "fourty" to 4, "fifty" to 5,
        "sixty" to 6, "seventy" to 7, "eighty" to 8, "ninety" to 9,
    )
    private val repeats = mapOf("double" to 2, "triple" to 3, "डबल" to 2, "ट्रिपल" to 3)

    fun normalize(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
        val out = StringBuilder(nfkc.length)
        var i = 0
        while (i < nfkc.length) {
            val cp = nfkc.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.getType(cp) == Character.FORMAT.toInt() -> Unit // zero-width characters
                Character.isDigit(cp) -> out.append(Character.digit(cp, 10))
                else -> out.appendCodePoint(cp)
            }
        }
        return out.toString()
    }

    /** Splits letters from digits, so "pin4829" and "4-8-2-9" are both readable. */
    fun tokens(text: String): List<String> = TOKEN.findAll(normalize(text)).map { it.value }.toList()

    /** Every unbroken stretch of number-like words, joined into digits. */
    fun runs(text: String): List<Run> {
        val words = tokens(text)
        val runs = mutableListOf<Run>()
        val digits = StringBuilder()
        var sawStrong = false
        fun flush() {
            if (digits.isNotEmpty()) runs += Run(digits.toString(), sawStrong)
            digits.setLength(0)
            sawStrong = false
        }
        var i = 0
        while (i < words.size) {
            val word = words[i]
            val next = words.getOrNull(i + 1)?.let(::digitOf)?.takeIf { it.length == 1 }
            val repeat = repeats[word]
            val ten = tens[word]
            when {
                word[0] in '0'..'9' -> { digits.append(word); sawStrong = true }
                repeat != null && next != null -> { digits.append(next.repeat(repeat)); sawStrong = true; i++ }
                ten != null -> {
                    val unit = next?.takeIf { it != "0" }
                    digits.append(ten).append(unit ?: "0")
                    sawStrong = true
                    if (unit != null) i++
                }
                strong[word] != null -> { digits.append(strong[word]); sawStrong = true }
                weak[word] != null -> digits.append(weak[word])
                else -> flush()
            }
            i++
        }
        flush()
        return runs
    }

    /** Only characters that are unmistakably digits, across the whole text. */
    fun literalDigits(text: String): String = normalize(text).filter { it in '0'..'9' }

    private fun digitOf(word: String): String? =
        if (word.length == 1 && word[0] in '0'..'9') word else strong[word] ?: weak[word]

    private val TOKEN = Regex("""\d+|[\p{L}\p{M}]+""")
}
