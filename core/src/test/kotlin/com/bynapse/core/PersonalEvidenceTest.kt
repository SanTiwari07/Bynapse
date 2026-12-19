package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class PersonalEvidenceTest {
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private val gateway = CloudGateway(guard, CostMeter(), emptyMap())
    private var online = true
    private var inference = 0
    private fun session(journal: Memory) = Assistant(journal, guard, gateway, { _, _, emit ->
        inference++
        emit("You are 27 and flew to Dubai at 5 PM.")
    }, { online })
    private var buddy = session(memory)

    private fun ask(q: String): Reply {
        val spoken = mutableListOf<String>()
        val answer = buddy.reply(q, "Voice") { spoken += it }
        assertEquals(q, listOf(answer.text), spoken)
        assertFalse(q, answer.usedCloud)
        return answer
    }

    @Test fun aQuestionCannotBecomeAnInventedFactOrANewMemory() {
        ask("My sister is 27 years old")
        ask("My brother went to Dubai")
        ask("My meeting is at 5 PM in Mumbai")
        ask("My sister's flight is at 6 PM")
        memory.recordQa("What time is the flight?", "At 8 PM.")
        val count = memory.events().size
        val questions = listOf(
            "Hey Buddy, how old am I?", "Tell me my age", "How many years old am I?",
            "Did I go to Dubai?", "Have I been to Dubai?", "Have I ever visited Dubai?",
            "When am I going to Mumbai?", "When will I travel to Mumbai?", "When do I leave for Mumbai?",
            "What time do I fly?", "When do I fly?", "What time is the flight?", "When does the flight leave?",
            "Meri umar kya hai", "Main kitne saal ka hoon", "Kya main Dubai gaya tha", "Main Mumbai kab ja raha hoon",
            "Flight kab hai", "Flight kitne baje hai", "मेरी उम्र कितनी है", "मैं कितने साल का हूँ",
            "क्या मैं दुबई गया था", "मैं मुंबई कब जा रहा हूँ", "फ्लाइट कितने बजे है", "उड़ान कब है"
        )
        for (connected in listOf(true, false)) {
            online = connected
            for (q in questions) {
                assertEquals(q, Route.RECALL, Router.route(q))
                val answer = ask(q)
                assertEquals("$q -> $answer", "no_evidence", answer.verification)
                assertTrue(q, answer.evidence.isEmpty())
                assertTrue(q, listOf("I don't know", "Mujhe nahi pata", "मुझे नहीं पता").any { answer.text.startsWith(it) })
            }
        }
        assertEquals(count, memory.events().size)
        assertEquals(0, inference)
        assertTrue(gateway.log.isEmpty())
    }

    @Test fun recentAgeAndExplicitTravelSurviveRestartAndComeWithSourceIds() {
        ask("I am 21 years old")
        val age = ask("I am 22 years old").evidence.single()
        val trip = ask("I am going to Mumbai on Friday").evidence.single()
        val visit = ask("I went to Dubai last year").evidence.single()
        val flight = ask("My flight to Dubai is at 6 PM").evidence.single()
        online = false
        buddy = session(Memory().apply { load(memory.toJson()) })
        for ((q, id, value) in listOf(
            Triple("How old am I?", age, "22"), Triple("मेरी उम्र कितनी है", age, "22"),
            Triple("When am I going to Mumbai?", trip, "Friday"), Triple("Did I go to Dubai?", visit, "Dubai"),
            Triple("What time do I fly?", flight, "6 PM"), Triple("What time is the flight to Dubai?", flight, "6 PM"),
            Triple("Flight kab hai?", flight, "6 PM")
        )) {
            val answer = ask(q)
            assertTrue("$q -> $answer", answer.text.contains(value, ignoreCase = true))
            assertEquals(q, listOf(id), answer.evidence)
            assertEquals(q, answer.evidence, ask("How do you know?").evidence)
        }
        for (q in listOf("Did I go to Mumbai?", "When am I going to Dubai?", "What time is the flight to Delhi?"))
            assertEquals(q, "no_evidence", ask(q).verification)
        ask("Actually I did not go to Dubai")
        assertEquals("no_evidence", ask("Did I go to Dubai?").verification)
        assertEquals(0, inference)
    }

    @Test fun cancelledTripsAndFlightsCannotComeBackAsUpcomingPlans() {
        ask("I am going to Mumbai at 6 PM")
        assertTrue("6 PM" in ask("When am I going to Mumbai?").text)
        ask("I am no longer going to Mumbai")
        assertEquals("no_evidence", ask("When am I going to Mumbai?").verification)
        ask("My flight leaves at 8 PM tomorrow")
        assertTrue("8 PM" in ask("What time do I fly?").text)
        ask("My flight is cancelled")
        buddy = session(Memory().apply { load(memory.toJson()) })
        assertEquals("no_evidence", ask("What time is the flight?").verification)
        assertEquals(0, inference)
    }

    @Test fun hindiStatementsSupportOnlyTheMatchingRelation() {
        val age = ask("मैं २९ साल का हूँ").evidence.single()
        val visit = ask("मैं दुबई गया था").evidence.single()
        val trip = ask("मैं कल मुंबई जा रहा हूँ").evidence.single()
        assertEquals(listOf(age), ask("How old am I?").evidence)
        assertEquals(listOf(visit), ask("क्या मैं दुबई गया था").evidence)
        assertEquals(listOf(trip), ask("मैं मुंबई कब जा रहा हूँ").evidence)
        assertEquals("no_evidence", ask("क्या मैं मुंबई गया था").verification)
        ask("मैं मुंबई नहीं जा रहा हूँ")
        assertEquals("no_evidence", ask("मैं मुंबई कब जा रहा हूँ").verification)
        assertEquals(0, inference)
    }

    @Test fun adviceAndPublicFactsAreStillAvailable() {
        for (q in listOf("How can I learn Hindi?", "How do I book a flight?", "How can I improve my English?",
            "How old is the moon?", "How do planes fly?", "How do I make a paper airplane?",
            "मैं अंग्रेजी कैसे सीखूँ", "Main yoga kaise karun"))
            assertEquals(q, Route.CHAT, Router.route(q))
        assertEquals(Route.LIVE_INFO, Router.route("What is my flight status?"))
        assertEquals(Route.LIVE_INFO, Router.route("What is the weather in Dubai?"))
        assertEquals(Route.RECALL, Router.route("What am I allergic to?"))
        assertEquals(Route.RECALL, Router.route("Meri meeting kab aur kahan hai?"))
    }
}
