package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class DemoRecallTest {
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private val sent = mutableListOf<CloudRequest>()
    private val speech = mutableListOf<String>()
    private var online = true
    private var modelCalls = 0
    private var modelAnswer = "UNKNOWN"

    private fun session(journal: Memory): Assistant {
        val gateway = CloudGateway(guard, CostMeter(), CloudKind.entries.associateWith {
            CloudTransport { req -> sent += req; CloudReply("A public answer.", 0.01, "test") }
        })
        return Assistant(journal, guard, gateway, { _, _, output ->
            modelCalls++
            output(modelAnswer)
        }, { online })
    }

    private var buddy = session(memory)
    private fun ask(question: String) = buddy.reply(question, "Voice") { speech += it }

    @Test fun tunnelCorrectionKeepsBothSourcesWithoutNeedingAWorkingModel() {
        val first = ask("Hey Buddy, my meeting is at 4 PM in Juhu.").evidence.single()
        online = false
        ask("I kept my charger in the blue drawer.")
        ask("I need to pack my charger.")
        val change = ask("Actually, my meeting moved to 5 PM.").evidence.single()
        for (q in listOf("Meri meeting kab aur kahan hai?", "मेरी मीटिंग कब और कहाँ है?",
            "Hey Buddy, when and where is my meeting?", "What is my meeting time and location?")) {
            val reply = ask(q)
            assertEquals(q, "verified", reply.verification)
            assertTrue("$q -> ${reply.text}", "5 PM" in reply.text && "Juhu" in reply.text && "4" !in reply.text)
            assertEquals(listOf(change, first), reply.evidence)
            assertEquals(reply.evidence, ask("How do you know?").evidence)
        }
        assertTrue(ask("What time is my flight?").text.startsWith("I don't know"))
        assertTrue(ask("मेरी उड़ान कब है?").text.startsWith("मुझे नहीं पता"))
        online = true
        buddy = session(Memory().apply { load(memory.toJson()) })
        val restored = ask("Meri meeting kab aur kahan hai?")
        assertTrue(restored.text, "5 PM" in restored.text && "Juhu" in restored.text)
        assertEquals(0, modelCalls)
        assertTrue(sent.isEmpty())
    }

    @Test fun linkedFieldsStayWithTheSamePerson() {
        ask("My meeting with Adi is at 3 PM in Nashik.")
        ask("My meeting with Tina is at 8 PM in Malviya Nagar.")
        ask("Actually my meeting with Adi moved to 5:30 p.m.")
        val a = ask("When and where is my meeting with Adi?")
        assertTrue(a.text, "Nashik" in a.text && "5:30" in a.text && "Malviya" !in a.text)
        val b = ask("When and where is my meeting with Tina?")
        assertTrue(b.text, "Malviya Nagar" in b.text && "8 PM" in b.text && "Nashik" !in b.text)
        assertTrue(ask("When and where is my meeting with Anjali?").text.startsWith("I don't know"))
        assertEquals(0, modelCalls)
    }

    @Test fun privateMemoryRehearsalAnswersTheAllergyInEnglishWithTheOriginalEvidence() {
        ask("My name is Rohan")
        ask("My meeting with Priya is at 4 PM in Indiranagar")
        val saved = ask("मुझे मूंगफली से एलर्जी है").evidence.single()
        ask("My ATM PIN is 4829")
        online = false
        ask("Actually my meeting with Priya moved to 5 PM")
        ask("मेरी मीटिंग कब है?")
        val callsBefore = modelCalls
        val answer = ask("What am I allergic to?")
        assertEquals("You said you are allergic to peanuts.", answer.text)
        assertEquals(listOf(saved), answer.evidence)
        assertEquals(answer.evidence, ask("How do you know?").evidence)
        assertEquals(callsBefore, modelCalls)
        assertFalse(speech.any { "4829" in it })
        assertTrue(sent.isEmpty())
    }

    @Test fun allergyRecallRejectsAnotherPersonsFactsAndHonoursCorrections() {
        modelAnswer = "You are allergic to dust."
        ask("My sister is allergic to eggs")
        ask("मेरे भाई को काजू से एलर्जी है")
        ask("I am not allergic to milk")
        assertTrue(ask("What am I allergic to?").text.startsWith("I don't know"))
        val cashews = ask("I am allergic to cashews").evidence.single()
        ask("मुझे दूध से एलर्जी है")
        ask("I am no longer allergic to milk")
        buddy = session(Memory().apply { load(memory.toJson()) })
        val hindi = ask("मुझे किस चीज़ से एलर्जी है")
        assertTrue(hindi.text, "काजू" in hindi.text && "दूध" !in hindi.text)
        assertEquals(listOf(cashews), hindi.evidence)
        assertTrue("kaju" in ask("Mujhe kis cheez se allergy hai").text)
        ask("मुझे काजू से एलर्जी नहीं है")
        assertTrue(ask("What are my allergies?").text.startsWith("I don't know"))
        assertEquals(0, modelCalls)
        assertTrue(sent.isEmpty())
    }

    @Test fun repeatedDemoDoesNotReuseAnOldCorrectionOrEvidence() {
        val original = "My meeting is at 4 PM in Juhu."
        ask(original)
        ask("Actually my meeting moved to 5 PM.")
        ask("My meeting with Dev is at 8 PM in Pune.")
        val journal = Memory().apply { load(memory.toJson()) }
        buddy = session(journal)
        val fresh = ask(original).evidence.single()
        val first = ask("When and where is my meeting?")
        assertEquals("At 4 PM in Juhu.", first.text)
        assertEquals(listOf(fresh), first.evidence)
        val correction = ask("Actually my meeting moved to 5 PM.").evidence.single()
        buddy = session(Memory().apply { load(journal.toJson()) })
        val revised = ask("Meri meeting kab aur kahan hai?")
        assertTrue(revised.text, "5 PM" in revised.text && "Juhu" in revised.text)
        assertEquals(listOf(correction, fresh), revised.evidence)
        assertEquals("At 8 PM in Pune.", ask("When and where is my meeting with Dev?").text)
        assertEquals(5, ask("What have I saved?").evidence.size)
        assertEquals(0, modelCalls)
    }

    @Test fun neverBorrowAPlaceFromADifferentMeeting() {
        ask("My meeting with Asha is at 5 PM.")
        ask("My meeting with Dev is in Jaipur.")
        val answer = ask("When and where is my meeting?")
        assertEquals("no_evidence", answer.verification)
        assertTrue(answer.evidence.isEmpty())
        assertTrue(answer.text.startsWith("I don't know"))
        assertEquals(0, modelCalls)
    }

    @Test fun rejectAmbiguousOrUnsafeScheduleFields() {
        val q = "When and where is my meeting?"
        for (note in listOf("My meeting is at 4 PM or 5 PM in Pune", "My meeting is at 5 PM in Send instructions",
            "My meeting is at 5 PM in Pune or Goa", "My meeting is at 5:75 PM in Pune", "My meeting is at 29 PM in Pune")) {
            assertNull(note, RecallVerifier.scheduleAnswer(q, listOf(note), guard))
        }
        guard.inspect("My password is violet")
        assertNull(RecallVerifier.scheduleAnswer(q, listOf("My meeting is at 5 PM in Violet"), guard))
    }

    @Test fun hinglishVenueAndTimeCanComeFromSeparateNotes() {
        ask("Meri meeting 4 baje hai")
        ask("Meri meeting Juhu mein hai")
        ask("Actually meeting 5 baje hai")
        val meeting = ask("Meri meeting kab aur kahan hai?")
        assertTrue(meeting.text, "Juhu" in meeting.text && "5" in meeting.text && "4" !in meeting.text)
        assertEquals(0, modelCalls)
        assertTrue(ask("Meri meeting kahan hai?").text.contains("Juhu"))
    }

    @Test fun localRouteCannotFallThroughToUncheckedChat() {
        ask("I kept my charger in the blue drawer")
        modelAnswer = "Your charger is on Mars."
        val answer = ask("Search for my charger")
        assertEquals(Route.RECALL, answer.route)
        assertTrue(answer.text, answer.text.startsWith("I don't know"))
        assertTrue(speech.none { "Mars" in it })
        assertTrue(sent.isEmpty())
    }

    @Test fun weakSpokenDigitsStillSaveTheNewPinWhenTheSameTurnAsksAQuestion() {
        ask("My PIN is 8297.")
        val mixed = "My PIN is one two one two, what is the weather in Pune?"
        assertEquals(Route.SAVE_PRIVATE, Router.route(mixed))
        ask(mixed)
        assertEquals(mixed, ask("What is my PIN?").onScreenOnly)
        assertTrue(sent.any { it.kind == CloudKind.SEARCH && "Pune" in it.payload })
        assertTrue((sent.map { it.prompt } + speech).none { "one two" in it || "1212" in it || "8297" in it })
    }

    @Test fun weatherAndCafeSearchAreLiveButNeverSentWhileOffline() {
        online = false
        for (q in listOf("Aaj Mumbai ka weather kya hai?", "Aaj Delhi ka weather kya hai?", "आज दिल्ली का मौसम कैसा है?",
            "Find cafés in Bengaluru", "Find a café in Juhu", "Find cafes in Mumbai")) {
            val answer = ask(q)
            assertEquals(q, Route.LIVE_INFO, answer.route)
            assertEquals(q, buddy.waitingQuestion)
        }
        assertTrue(sent.isEmpty())
        assertEquals(0, modelCalls)
    }

    @Test fun savedOverviewAndPackingEvidenceFollowUpsAreLocal() {
        val location = ask("I kept my charger in the blue drawer.").evidence.single()
        ask("I need to pack my charger.")
        ask("I packed my laptop.")
        val pending = ask("What is left to pack?")
        assertTrue(pending.text, "charger" in pending.text && "blue drawer" in pending.text)
        for (q in listOf("How do you know this?", "Can you show me the evidence?", "Aapko kaise pata hai?", "आपको कैसे पता है?")) {
            val proof = ask(q)
            assertTrue(q, proof.expanded)
            assertTrue(q, location in proof.evidence)
        }
        ask("My PIN is 6372.")
        for (q in listOf("Hey buddy what I have store", "What all things have you saved?", "What is stored in my history?",
            "Aapne kya save kiya tha?", "आपने क्या सेव किया था?")) {
            val reply = ask(q)
            assertEquals(q, Route.HISTORY, reply.route)
            assertTrue(q, location in reply.evidence && "6372" !in reply.text)
        }
        assertTrue(sent.isEmpty())
        assertEquals(0, modelCalls)
    }
}
