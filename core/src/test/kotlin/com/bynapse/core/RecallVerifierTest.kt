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
}
