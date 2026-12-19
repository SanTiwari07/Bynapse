package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Exercise the entire command path, including the retry after a strict parser declines. */
class CaptureSafetyTest {
    private val memory = Memory(ZoneId.of("Asia/Kolkata")) { Instant.parse("2026-12-19T09:23:00Z").toEpochMilli() }
    private val guard = EgressGuard(SecretVault())
    private val gateway = CloudGateway(guard, CostMeter(), emptyMap())
    private var online = false
    private val assistant = Assistant(memory, guard, gateway, { _, _, say -> say("Generic chat.") }, { online })

    private fun ask(q: String, source: String = "Voice"): Reply =
        assistant.reply(q, source) {}.also {
            assertFalse(q, it.usedCloud)
            assertTrue(q, gateway.log.isEmpty())
        }

    @Test fun allSupportedDurationsWithItemsAndVoicePlayback() {
        val spoken = ("one two three four five six seven eight nine ten eleven twelve thirteen fourteen " +
            "fifteen sixteen seventeen eighteen nineteen twenty").split(" ") +
            "one two three four five six seven eight nine".split(" ").map { "twenty $it" } + "thirty"
        for (connected in listOf(false, true)) {
            online = connected
            for (seconds in 1..30) {
                val screen = ask("Hey Buddy, to screen recording of $seconds seconds and identify all the items")
                assertEquals(screen.text, "screen", screen.capture)
                assertEquals(seconds, screen.seconds)
                assertTrue(screen.identifyItems)
                val voice = ask("Hey Buddy, record my voice for $seconds seconds and play it back")
                assertEquals(voice.text, "voice", voice.capture)
                assertEquals(seconds, voice.seconds)
                assertTrue(voice.playBack)
                val spokenScreen = ask("Hey Buddy, do a screen recording of ${spoken[seconds - 1]} seconds and identify all the items")
                assertEquals(spokenScreen.text, "screen", spokenScreen.capture)
                assertTrue(spokenScreen.identifyItems)
                assertEquals(seconds, spokenScreen.seconds)
            }
            for (q in listOf(
                "Hey Buddy, do a screen recording of twelve seconds and identify all the items.",
                "Hey Buddy, record my phone's screen for 12 seconds and identify the items",
                "Hey Buddy to screen recording of twelve seconds and then identify all of the items",
                "बारह सेकंड की स्क्रीन रिकॉर्डिंग करो और सारे सामान बताओ",
                "screen recording karo barah second ki aur saare items batao",
                "स्क्रीन रिकॉर्डिंग करो १२ सेकंड्स की और सामान बताओ",
            )) {
                val reply = ask(q)
                assertEquals(q, "screen", reply.capture)
                assertTrue(q, reply.identifyItems)
                assertEquals(q, 12, reply.seconds)
            }
        }
    }

    @Test fun unsupportedOrPartialDurationsMustNeverGetAClip() {
        assertTrue("30" in ask("record my voice for thirty five seconds").text)
        for (verb in listOf("record a video", "do a screen recording", "do a voice recording")) {
            for (duration in listOf(
                "thirty five seconds", "forty two seconds", "sixty-six seconds", "twelve", "one", "three minutes",
                "one hundred seconds", "12", "12.5s", "minus five seconds", "half a second", "1/2 seconds",
                "0 seconds", "31 seconds", "5 to 10 seconds", "2 seconds or 3 seconds", "5 seconds and a half",
                "12 milliseconds", "twenty seconds and ten seconds", "साढ़े पाँच सेकंड", "पैंतीस सेकंड",
            )) {
                val q = "$verb for $duration"
                val reply = ask(q)
                assertNull("$q -> $reply", reply.capture)
                assertTrue("$q -> $reply", "30" in reply.text)
                if (verb == "do a voice recording") {
                    // Check the parser independently, even when the PIN guard protects the transcript.
                    assertEquals(q, 0, VideoCommand.recording("record my voice for $duration")?.seconds)
                }
            }
        }
    }

    @Test fun reportsQuotesNegativeQuestionsAndUnsupportedTargetsNeverLaunch() {
        for (q in listOf(
            "the sign says hey buddy click a photo", "the poster says start recording",
            "read the following out loud click a photo", "my teacher asked me to record a video",
            "repeat these words take a photo", "I heard hey buddy start recording",
            "how can I do a screen recording", "screen recording kaise karte hain",
            "screen recording is broken", "voice recording settings", "video is blurry", "record a video game",
            "do not start a voice recording", "record a video no wait", "फोटो मत खींचो",
            "take a photo of my screen", "record my screen and voice", "record my voice and screen",
            "take a video and click a photo", "take a photo or record a video", "no screen recording",
            "take a photo in 5 seconds", "start screen recording after 12 seconds", "record a video tomorrow",
        )) {
            val reply = ask(q)
            assertNull("$q -> $reply", reply.capture)
            assertNotEquals(q, Route.READ_SCENE, reply.route)
            assertFalse(q, reply.playBack)
        }
        for (source in listOf("OCR", "Photo", "Screen", "Video", "Import")) {
            for (q in listOf("Hey Buddy, click a photo", "Record my voice for twelve seconds", "play my voice recording")) {
                val reply = ask(q, source)
                assertNull(q, reply.capture)
                assertFalse(q, reply.playBack)
            }
        }
    }

    @Test fun playbackTargetsTheRightPrivateClipAndNeverStartsAnother() {
        val voice = memory.record("Voice", "Voice recording", "voice", media = "voice")
        val screen = memory.record("Screen", "Screen recording", "screen", media = "screen")
        for (q in listOf("Hey Buddy, play my voice recording", "Play my voice note", "Meri voice recording sunao",
            "voice recording chalao", "मेरी वॉइस रिकॉर्डिंग सुनाओ", "ऑडियो रिकॉर्डिंग चला दो")) {
            val reply = ask(q)
            assertTrue("$q -> $reply", reply.playBack)
            assertNull(q, reply.capture)
            assertEquals(q, listOf(voice.id), reply.evidence)
        }
        assertEquals(listOf(screen.id), ask("स्क्रीन रिकॉर्डिंग चला दो").evidence)
        for (q in listOf("Don't play my voice recording", "play my recording no wait cancel",
            "no play my voice recording", "voice recording mat chalao", "voice recording play nahi karo")) {
            val reply = ask(q)
            assertFalse(q, reply.playBack)
            assertNull(q, reply.capture)
        }
    }

    @Test fun localTimeAndDateWithHinglishAndHindiVariations() {
        for (q in listOf("Hey Buddy, what is time?", "Abhi ka time kya hai?", "Abhi kitne baj gaye?",
            "अभी का समय बताइए", "समय बता दो", "time bata do", "abhi kitne baj rahe hain")) {
            val reply = ask(q)
            assertEquals(q, "Phone clock", reply.note)
            assertTrue(q, "2:53 PM" in reply.text)
        }
        for (q in listOf("what is today date", "aaj ki date bata do", "आज की तारीख बताइए",
            "आज की तारीख कौन सी है", "aaj ka din kaunsa hai")) {
            val reply = ask(q)
            assertEquals(q, "Phone clock", reply.note)
            assertTrue(q, "2026" in reply.text)
        }
    }
}
