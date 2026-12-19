package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TripRecallTest {
    private var now = Instant.parse("2026-12-19T18:29:00Z").toEpochMilli()
    private val zone = ZoneId.of("Asia/Kolkata")
    private var journal = Memory(zone) { now }
    private val guard = EgressGuard(SecretVault())
    private val gateway = CloudGateway(guard, CostMeter(), emptyMap())
    private var online = true
    private var buddy = session()

    private fun session() = Assistant(journal, guard, gateway, { _, prompt, _ -> error("Unexpected model call: $prompt") }, { online })
    private fun ask(text: String): Reply {
        val speech = mutableListOf<String>()
        val reply = buddy.reply(text, "Voice") { speech += it }
        assertNull(text, reply.capture)
        assertEquals(text, listOf(reply.text), speech)
        assertFalse(text, reply.usedCloud)
        assertTrue(text, gateway.log.isEmpty())
        return reply
    }

    @Test fun standaloneTravelStatementKeepsTheExactEvidenceAcrossModes() {
        for (text in listOf("today i am going to juhu", "i am going to juhu today", "Today, I’m going to Juhu.",
            "Hey Buddy, today I'm going to Juhu", "Main aaj Juhu ja raha hoon", "Aaj main Juhu jaa rahi hun")) {
            assertTrue(text, RecallPersonal.tells(text))
            assertEquals(text, "juhu", RecallPersonal.tripDestination(text))
        }
        val note = ask("Hey Buddy, today I am going to Juhu.").evidence.single()
        online = false
        val questions = listOf("Where am I going today?", "Today where am I headed?", "Where am I going?",
            "What is my destination today?", "Aaj main kahan ja raha hoon?", "मैं आज कहाँ जा रहा हूँ?",
            "When am I going to Juhu?", "Main Juhu kab ja raha hoon?", "मैं जुहू कब जा रहा हूँ?")
        for (q in questions) {
            val result = ask(q)
            assertTrue("$q -> $result", "Juhu" in result.text)
            assertEquals(q, listOf(note), result.evidence)
            assertEquals(q, "verified", result.verification)
            assertEquals(result.evidence, ask("How do you know?").evidence)
        }
        assertEquals("no_evidence", ask("Where am I going tomorrow?").verification)
        assertEquals("no_evidence", ask("When am I going to Mumbai?").verification)
    }

    @Test fun datedPlansAdvanceAtLocalMidnightAndSurviveRestart() {
        ask("Today I am going to Juhu")
        val bandra = ask("Tomorrow I am going to Bandra at 6 PM").evidence.single()
        assertTrue("Juhu" in ask("Where am I going today?").text)
        assertTrue("tomorrow" in ask("When am I going to Bandra?").text)
        now += 60_000
        val saved = journal.toJson()
        journal = Memory(zone) { now }.apply { load(saved) }
        buddy = session()
        val answer = ask("Where am I going today?")
        assertEquals(listOf(bandra), answer.evidence)
        assertTrue(answer.text, "Bandra" in answer.text && "today" in answer.text && "6 pm" in answer.text.lowercase())
        assertEquals("no_evidence", ask("When am I going to Juhu?").verification)
        assertEquals("no_evidence", ask("Where am I going tomorrow?").verification)
    }

    @Test fun cancelledOrCorrectedPlansDoNotComeBackAsActiveDestinations() {
        ask("I am going to Juhu today")
        ask("Actually I am going to New Delhi today")
        assertEquals("no_evidence", ask("When am I going to Juhu?").verification)
        assertTrue("New Delhi" in ask("Where am I going today?").text)
        ask("I cancelled my trip to New Delhi")
        assertEquals("no_evidence", ask("Where am I going today?").verification)
        ask("मैं आज जुहू जा रही हूं")
        assertTrue("जुहू" in ask("आज मैं कहाँ जा रही हूं?").text)
        ask("मैं आज जुहू नहीं जा रही हूं")
        assertEquals("no_evidence", ask("आज मैं कहाँ जा रही हूं?").verification)
    }

    @Test fun noDestinationCanBeInferredFromObjectsMeetingsOrOtherPeople() {
        ask("My meeting is at 4 PM in Juhu")
        ask("My sister is going to Mumbai today")
        ask("I kept my phone in a red bag")
        for (q in listOf("Where am I going today?", "When am I going to Juhu?", "When am I going to Mumbai?")) {
            val reply = ask(q)
            assertEquals(q, "no_evidence", reply.verification)
            assertTrue(q, reply.evidence.isEmpty())
        }
    }

    @Test fun ambiguousOrCommandLikeTextCannotLabelCaptureAsATrip() {
        for (input in listOf("I am going to Juhu or Pune today", "I am going to Juhu he said", "I am going to Juhu don't",
            "I am going to there today", "I am going to Juhu and Mumbai", "I'm going to take a photo", "I am going to record video",
            "I am going to click a picture today", "I am going to call someone", "I am going to eat dinner today",
            "Today I am going to Juhu?", "I am not going to Juhu today", "Main Juhu nahi ja raha hoon",
            "Today I am going to Juhu tomorrow", "I'm going to Juhu, click a photo", "I am going to TBD")) {
            assertNull(input, RecallPersonal.tripDestination(input))
            assertFalse(input, RecallPersonal.tripStatement(input))
        }
    }
}
