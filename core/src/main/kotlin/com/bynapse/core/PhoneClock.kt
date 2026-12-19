package com.bynapse.core

import java.time.format.DateTimeFormatter
import java.util.Locale

/** Match the complete request so "what time is my meeting?" still uses saved evidence. */
internal object PhoneClock {
    private const val ASK = """(?:(?:tell|show|give|read) (?:me )?|do you know )?(?:what(?: is| s|s)? |which |is )?"""
    private const val WHEN = """(?:right now|now|today|currently|at the moment|here)"""
    private const val PART = """(?:time|date|day(?: of the week)?)"""
    private val english = Regex(
        """(?:$WHEN )?$ASK(?:the )?(?:current |local |today s |todays |today |present )?""" +
            """$PART(?: (?:and )?(?:the )?(?:current )?$PART)?(?: (?:is it|it is|is|are we on|is today|it is now))?(?: $WHEN)?(?: please)?""",
    )
    private const val TELL = """(?:batao|bata do|bataiye|बताओ|बता दो|बताइए|बताइये)"""
    private val time = Regex(
        """(?:(?:abhi|अभी|is waqt|इस वक्त)(?: ka| का)? )?(?:(?:kya|kitna|क्या|कितना) )?(?:time|samay|टाइम|समय|waqt|वक्त)(?: (?:kya|kitna|क्या|कितना))?(?: (?:hua|ho raha|हुआ|हो रहा))?(?: (?:hai|है|$TELL))?|""" +
            """(?:abhi |अभी )?(?:kitne|कितने) (?:baje|baj rahe|baj gaye|बजे|बज रहे|बज गए)(?: (?:hai|hain|है|हैं))?""",
    )
    private val date = Regex(
        """(?:(?:aaj|आज)(?: ki| ka| की| का)? )?(?:(?:kya|kaunsa|kaun sa|konsi|क्या|कौन सा|कौन सी) )?""" +
            """(?:date|tarikh|tareekh|tarik|din|डेट|तारीख|तारीख़|दिन)(?: (?:kya|kaunsa|kaun sa|kaunsi|kaun si|क्या|कौन सा|कौन सी))?(?: (?:hai|है|$TELL))?""",
    )
    private val clockFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val dayFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)
    private val hindiFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.forLanguageTag("hi-IN"))

    fun answer(command: String, memory: Memory): String? {
        val words = SpokenDigits.tokens(command)
        val q = words.joinToString(" ")
        val en = english.matches(q)
        val wantsTime = if (en) "time" in words else time.matches(q)
        val wantsDate = if (en) "day" in words || "date" in words else date.matches(q)
        if (!wantsTime && !wantsDate) return null
        // One instant for both halves, including requests that cross midnight.
        val now = memory.now()
        val clock = clockFormat.format(now)
        val day = dayFormat.format(now)
        return when {
            wantsTime && wantsDate -> "It’s $clock on $day."
            en -> if (wantsTime) "It’s $clock." else "Today is $day."
            Language.of(q) == Language.HINDI -> if (wantsTime) "अभी $clock है।" else "आज ${hindiFormat.format(now)} है।"
            else -> if (wantsTime) "Abhi $clock hai." else "Aaj $day hai."
        }
    }
}
