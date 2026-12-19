package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class ScheduleRecallTest {
    private val memory = Memory()
    private val prompts = mutableListOf<String>()
    private val sent = mutableListOf<String>()
    private val spoken = mutableListOf<String>()
    private var answer = "UNKNOWN"

    private fun session(m: Memory): Assistant {
        val guard = EgressGuard(SecretVault())
        val gateway = CloudGateway(guard, CostMeter(), mapOf(CloudKind.TEXT to CloudTransport {
            sent += it.payload
            CloudReply("A comparison.", 0.01, "test")
        }))
        return Assistant(m, guard, gateway, { system, prompt, emit ->
            prompts += system + "\n" + prompt
            emit(answer)
        }, { true })
    }
    private var assistant = session(memory)
    private fun ask(user: String) = assistant.reply(user) { spoken += it }

    @Test fun correctingOneMeetingKeepsOtherPeopleAndPlaces() {
        ask("My meeting with Tara is at 3 PM in Pune")
        ask("My meeting with Riya is at 8 PM in Thane")
        ask("Actually my meeting with Tara moved to 6 PM")
        answer = "Your meeting with Riya is at 8 PM in Thane."
        assertEquals(answer, ask("When is my meeting with Riya?").text)
        val prompt = prompts.last()
        assertTrue(prompt, "8 PM in Thane" in prompt && "Pune" in prompt && "6 PM" in prompt)
        assertFalse(prompt, "3 PM" in prompt)
        assertTrue(ask("When is my meeting with Tara?").text.startsWith("I don't know"))
    }

    @Test fun shortCorrectionHidesStaleRepliesOnPhoneAndInCloud() {
        ask("My meeting is at 4 PM in Jaipur")
        answer = "Your meeting is at 4 PM in Jaipur."
        ask("When is my meeting?")
        ask("Actually make it 5 PM")
        spoken.clear()
        assertTrue(ask("When is my meeting?").text.startsWith("I don't know"))
        assertTrue(prompts.last(), "4 PM" !in prompts.last() && "5 PM" in prompts.last() && "Jaipur" in prompts.last())
        assertTrue(spoken.none { "4 PM" in it })
        ask("Compare tea and coffee in detail")
        assertTrue(sent.single(), "4 PM" !in sent.single() && "5 PM" in sent.single())
    }

    @Test fun earlierAnswersAndArchivedNotesDoNotUndoACorrectionAfterRestart() {
        memory.remember("My meeting is at 4 PM in Jaipur", false)
        memory.recordQa("When is my meeting?", "Your meeting is at 4 PM.")
        memory.remember("Actually my meeting moved to 7 PM", false)
        memory.remember("Actually make it 9 PM", false)
        repeat(24) { memory.remember("I like tea", false) }
        repeat(4) { memory.recordQa("Hello", "Hi") }
        assistant = session(Memory().apply { load(memory.toJson()) })
        answer = "Your meeting is at 9 PM in Jaipur."
        assertEquals(answer, ask("When is my meeting?").text)
        val prompt = prompts.last()
        assertTrue(prompt, "4 PM" !in prompt && "7 PM" !in prompt && "9 PM" in prompt && "Jaipur" in prompt)
    }

    @Test fun unknownFlightCannotBorrowTimeFromTrainOrMeeting() {
        ask("My train leaves at 6 PM")
        ask("My meeting is at 4 PM")
        answer = "Your flight is at 6 PM."
        assertTrue(ask("When is my flight?").text.startsWith("I don't know"))
        assertTrue(ask("Meri flight kab hai?").text.startsWith("Mujhe nahi pata"))
        assertTrue(ask("मेरी फ्लाइट कब है?").text.startsWith("मुझे नहीं पता"))
        assertTrue(prompts.isEmpty() && sent.isEmpty())
    }

    @Test fun clockWordsAndNumbersAgreeAndUnrelatedAnswersSurvive() {
        ask("My meeting is at two PM")
        answer = "That's 2."
        ask("What is 1 plus 1?")
        ask("Actually my meeting moved to five PM")
        answer = "Your meeting is at 5 PM."
        assertEquals(answer, ask("When is my meeting?").text)
        assertTrue(prompts.last(), "That's 2." in prompts.last() && "two PM" !in prompts.last())
        answer = "Your meeting is at two PM."
        assertTrue(ask("When is my meeting?").text.startsWith("I don't know"))
    }

    @Test fun hindiMeetingKeepsTheRightPersonAndTime() {
        ask("मेरी रीना के साथ मीटिंग तीन बजे है")
        ask("मेरी अनिल के साथ मीटिंग सात बजे है")
        answer = "रीना के साथ आपकी मीटिंग ३ बजे है।"
        assertEquals(answer, ask("रीना के साथ मेरी मीटिंग कब है?").text)
        answer = "रीना के साथ आपकी मीटिंग सात बजे है।"
        assertTrue(ask("रीना के साथ मेरी मीटिंग कब है?").text.startsWith("मुझे नहीं पता"))
    }
}
