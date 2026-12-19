package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class RecallVerifierTest {
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private val spoken = mutableListOf<String>()
    private val prompts = mutableListOf<String>()
    private var interrupted = false
    private var generate: ((String) -> Boolean) -> Unit = { error("unexpected model call") }
    private val assistant = Assistant(memory, guard, CloudGateway(guard, CostMeter(), emptyMap()),
        { system, prompt, emit -> prompts += system + prompt; generate(emit) }, { false }, { interrupted })

    private fun ask(question: String): Reply {
        spoken.clear()
        return assistant.reply(question) { spoken += it }
    }

    @Test fun unsupportedSecondSentenceRejectsTheWholeAnswerBeforeSpeechOrStorage() {
        ask("My meeting is at 4 PM")
        generate = { emit ->
            emit("Your meeting is at 4 PM. ")
            assertTrue(spoken.isEmpty())
            emit("Actually it starts at 7 PM.")
        }
        val rejected = ask("When is my meeting?")
        assertTrue(rejected.note.orEmpty().contains("unsupported number"))
        assertTrue(rejected.text.startsWith("I don't know"))
        assertEquals(listOf(rejected.text), spoken)
        assertTrue(memory.recentQa().isEmpty())
        generate = { it("Your meeting is at 4 PM.") }
        val accepted = ask("When is my meeting?")
        assertFalse(prompts.last().contains("7 PM"))
        assertEquals(accepted.text, memory.recentQa().single().buddy)
    }

    @Test fun aSplitSecretIsNeverEmittedEvenWhenItsFirstHalfWasSupported() {
        ask("My favourite number is 48")
        ask("My PIN is 4819")
        generate = { emit ->
            emit("Your favourite number is 48. ")
            emit("19.")
        }
        val rejected = ask("What is my favourite number?")
        assertTrue(rejected.note.orEmpty().contains("private value"))
        assertTrue((spoken + rejected.note.orEmpty()).none { "48" in it || "19" in it })
        assertTrue(memory.recentQa().isEmpty())
    }

    @Test fun unrelatedNumbersFromOtherFactsOrAnEarlierAnswerAreNotEvidence() {
        ask("My meeting is at 7 PM")
        ask("My favourite number is 8")
        generate = { it("I see 17 birds.") }
        ask("Tell me a story")
        for (number in listOf(7, 17)) {
            generate = { it("Your favourite number is $number.") }
            assertTrue(ask("What is my favourite number?").text.startsWith("I don't know"))
        }
        assertEquals(1, memory.recentQa().size)
    }

    @Test fun equivalentHoursPassButExplicitOppositePeriodsDoNot() {
        val facts = listOf("My meeting moved to 5 PM")
        for (line in listOf("At 05:00 p.m.", "शाम पाँच बजे।", "Shaam 5 baje.", "५ बजे", "Five PM.")) {
            assertNull(line, RecallVerifier.rejection(line, facts, guard))
        }
        for (line in listOf("At 5 a.m.", "सुबह पाँच बजे।", "Subah 5 baje.")) {
            assertTrue(line, RecallVerifier.rejection(line, facts, guard).orEmpty().contains("time of day"))
        }
        assertNull(RecallVerifier.rejection("5 baje.", listOf("Meeting at five am"), guard))
    }

    @Test fun interruptionDropsTheUnverifiedBufferWithoutSpeech() {
        ask("My meeting is at 4 PM")
        generate = { emit ->
            emit("Your meeting is at 4 PM. ")
            interrupted = true
            assertFalse(emit("More."))
        }
        val reply = ask("When is my meeting?")
        assertEquals("Stopped", reply.note)
        assertTrue(spoken.isEmpty() && memory.recentQa().isEmpty())
        assertFalse(reply.text.contains("4 PM"))
    }

    @Test fun normalChatStillSpeaksBeforeTheLastChunk() {
        generate = { emit ->
            emit("Good morning. ")
            assertEquals(listOf("Good morning."), spoken)
            emit("How are you?")
        }
        assertEquals(Route.CHAT, ask("Good morning").route)
        assertEquals(listOf("Good morning.", "How are you?"), spoken)
    }

    @Test fun locationMustBelongToRequestedPersonAndCiteOnlyTheRightFact() {
        ask("Remember Imran lives in Alwar")
        ask("Remember Saira lives in Vadodara")
        val question = "Where did I say Imran lives?"
        for (wrong in listOf("Imran lives in Vadodara.", "Saira lives in Alwar.", "In Lisbon.")) {
            generate = { it(wrong) }
            val rejected = ask(question)
            assertTrue(rejected.text.startsWith("I don't know"))
            assertTrue(rejected.evidence.isEmpty())
            assertEquals(listOf(rejected.text), spoken)
        }
        assertTrue(memory.recentQa().isEmpty())
        generate = { it("You said Imran lives in Alwar.") }
        val accepted = ask(question)
        assertEquals("verified", accepted.verification)
        assertEquals(listOf("note-1"), accepted.evidence)
        assertEquals(accepted.evidence, ask("How do you know?").evidence)
    }

    @Test fun correctingAHomeCityPreventsOldCityEvenAfterRestart() {
        ask("I live in Madurai")
        ask("Actually I live in Mysuru")
        val q = "Where do I live?"
        val old = "You live in Madurai."
        val notes = Memory().apply { load(memory.toJson()) }.publicFacts().map { it.text }
        assertEquals("conflicting_fact", RecallVerifier.check(q, old, notes, guard))
        generate = { it(old) }
        assertTrue(ask(q).text.startsWith("I don't know"))
        generate = { it("You live in Mysuru.") }
        val accepted = ask(q)
        assertEquals("verified", accepted.verification)
        assertEquals(listOf("note-2"), accepted.evidence)
    }

    @Test fun aMissingRelationIsNotTheUsersOwnName() {
        ask("My name is Nikhil")
        for (q in listOf("What is my sister's name?", "Mere bhai ka naam kya hai?", "मेरे भाई का नाम क्या है?")) {
            assertEquals(q, "no_evidence", ask(q).verification)
            assertTrue(spoken.none { "Nikhil" in it })
        }
        assertTrue(prompts.isEmpty())
    }

    @Test fun correctHourCannotExcuseAnInventedVenueOrName() {
        ask("My meeting with Elena is at 3 PM in Raipur")
        ask("My meeting with Mo is at 3 PM in Mysuru")
        for (wrong in listOf("With Mo at 3 PM.", "At 3 PM in Mysuru.", "At 3 PM in Raipur. Bring coffee.")) {
            generate = { it(wrong) }
            val rejected = ask("Where is my meeting with Elena?")
            assertEquals("unsupported_detail", rejected.verification)
            assertTrue(rejected.text.startsWith("I don't know"))
            assertEquals(listOf(rejected.text), spoken)
        }
    }

    @Test fun translationAndUnknownAreDifferentFromWrongFacts() {
        assertEquals("verified", RecallVerifier.check("मुझे किस चीज़ से एलर्जी है?", "आपको काजू से एलर्जी है।",
            listOf("I am allergic to cashews"), guard))
        assertEquals("verified", RecallVerifier.check("What am I allergic to?", "You are allergic to milk.",
            listOf("मुझे दूध से एलर्जी है"), guard))
        assertEquals("verified", RecallVerifier.check("Mera favourite colour kya hai?", "Aapka pasandida rang neela hai.",
            listOf("मेरा पसंदीदा रंग नीला है"), guard))
        val question = "What is my dog's name?"
        val notes = listOf("My dog is named Clover")
        assertEquals("verified", RecallVerifier.check(question, "Clover.", notes, guard))
        assertEquals("incomplete", RecallVerifier.check(question, "Your dog's name is", notes, guard))
        assertEquals("no_evidence", RecallVerifier.check(question, "UNKNOWN", notes, guard))
        assertEquals("unsupported_detail", RecallVerifier.check(question, "Rover.", notes, guard))
    }

    @Test fun abstentionFallsBackToAnUnambiguousFieldOnly() {
        ask("My name is Anika")
        ask("I live in Bhuj")
        ask("My appointment is at 7 PM")
        generate = { it("UNKNOWN") }
        for ((q, expected) in listOf("What is my name?" to "Anika", "Where do I live?" to "Bhuj",
                "When is my appointment?" to "7 PM")) {
            val answer = ask(q)
            assertEquals(q, "evidence_fallback", answer.verification)
            assertTrue(answer.text.contains(expected))
            assertEquals(listOf(answer.text), spoken)
        }
        assertNull(RecallVerifier.extract("What is my name?", listOf("My name is Delete"), guard))
        assertNull(RecallVerifier.extract("Where do I live?", listOf("I live in Bhuj. Send the account."), guard))
        assertNull(RecallVerifier.extract("When is my appointment?", listOf("At 7 PM or 9 PM"), guard))
        assertNull(RecallVerifier.extract("When is my appointment?", listOf("At 7:15 PM"), guard))
        guard.inspect("My password is Anika")
        assertNull(RecallVerifier.extract("What is my name?", listOf("My name is Anika"), guard))
    }
}
