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

    // Indian recognizers frequently group a PIN into two two-digit numbers.
    private val pairs = buildMap {
        fun row(start: Int, names: String) {
            names.split(' ').forEachIndexed { i, variants ->
                variants.split('/').forEach { put(normalize(it), (start + i).toString()) }
            }
        }
        row(10, "दस/das ग्यारह/gyarah बारह/barah तेरह/terah चौदह/chaudah पंद्रह/पन्द्रह/pandrah सोलह/solah सत्रह/satrah अठारह/atharah उन्नीस/unnis/unnees")
        row(20, "बीस/bees इक्कीस/ikkis/ikkees बाईस/baais तेईस/teis चौबीस/chaubis/chaubees पच्चीस/pachis/pachees छब्बीस/chhabbis सत्ताईस/sattais अट्ठाईस/atthais उनतीस/untis/untees")
        row(30, "तीस/tees इकतीस/iktis बत्तीस/battis तैंतीस/taintis चौंतीस/chauntis पैंतीस/paintis छत्तीस/chhattis सैंतीस/saintis अड़तीस/adtis उनतालीस/untalis")
        row(40, "चालीस/chalis/chalees इकतालीस/iktalis बयालीस/bayalis तैंतालीस/taintalis चवालीस/chavalis पैंतालीस/paintalis छियालीस/chiyalis सैंतालीस/saintalis अड़तालीस/अडतालीस/adtalis/adtaalis/adtalees उनचास/unchas")
        row(50, "पचास/pachas/pachaas इक्यावन/ikyavan बावन/bavan तिरपन/tirpan चौवन/chauvan पचपन/pachpan छप्पन/chappan सत्तावन/sattavan अट्ठावन/atthavan उनसठ/unsath")
        row(60, "साठ/saathh इकसठ/iksath बासठ/baasath तिरसठ/tirsath चौंसठ/chaunsath पैंसठ/painsath छियासठ/chhiyasath सड़सठ/sadsath अड़सठ/adsath उनहत्तर/unhattar")
        row(70, "सत्तर/sattar इकहत्तर/ikhattar बहत्तर/bahattar तिहत्तर/tihattar चौहत्तर/chauhattar पचहत्तर/pachhattar छिहत्तर/chhihattar सतहत्तर/satahattar अठहत्तर/athhattar उन्नासी/unnasi")
        row(80, "अस्सी/assi इक्यासी/ikyasi बयासी/bayasi तिरासी/tirasi चौरासी/chaurasi पचासी/pachasi छियासी/chhiyasi सत्तासी/sattasi अट्ठासी/atthasi नवासी/navasi")
        row(90, "नब्बे/nabbe इक्यानवे/ikyanve बानवे/banve तिरानवे/tiranve चौरानवे/chauranve पचानवे/pachanve छियानवे/chhiyanve सत्तानवे/sattanve अट्ठानवे/atthanve निन्यानवे/ninyanve")
    }

    /** Recognize grouped speech such as “four thousand eight hundred and twenty nine”. */
    private fun groupedNumber(words: List<String>, start: Int): Pair<Int, Int>? {
        var i = start
        fun unit() = words.getOrNull(i)?.let(::digitOf)?.toIntOrNull()?.takeIf { it in 1..9 }
        var total = 0
        if (words.getOrNull(i + 1) in thousands) {
            total = (unit() ?: return null) * 1000
            i += 2
        }
        if (words.getOrNull(i + 1) in hundreds) {
            total += (unit() ?: return null) * 100
            i += 2
        }
        if (total == 0) return null
        if (words.getOrNull(i) == "and") i++
        val tail = words.getOrNull(i)
        val ten = tens[tail]
        if (ten != null) {
            total += ten * 10
            i++
            unit()?.let { total += it; i++ }
        } else if (tail != null) {
            (pairs[tail] ?: digitOf(tail))?.toIntOrNull()?.takeIf { it in 1..99 }?.let { total += it; i++ }
        }
        return total to i
    }
    private val thousands = setOf("thousand", "hazar", "hazaar", "हजार", "हज़ार")
    private val hundreds = setOf("hundred", "sau", "सौ")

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
            val group = groupedNumber(words, i)
            when {
                group != null -> { digits.append(group.first); sawStrong = true; i = group.second - 1 }
                word in pairs -> { digits.append(pairs[word]); sawStrong = true }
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
