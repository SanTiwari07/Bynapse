package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class StagePrivacyTest {
    private val guard = EgressGuard(SecretVault())
    private val memory = Memory()
    private val meter = CostMeter()
    private val requests = mutableListOf<CloudRequest>()
    private val spoken = mutableListOf<String>()
    private var online = true
    private val gateway = CloudGateway(guard, meter, CloudKind.entries.associateWith {
        CloudTransport { request ->
            requests += request
            CloudReply("Public answer.", 0.02, "fixture")
        }
    }, Rates.searchInr(Rates.SERPER_PER_QUERY))
    private val assistant = Assistant(memory, guard, gateway, { _, _, emit -> emit("UNKNOWN") }, { online })
    private fun ask(text: String) = assistant.reply(text, "Voice") { spoken += it }

    @Test fun pitchLookupKeepsTheCityAndNeverSpeaksTheCode() {
        val query = "find cafés near Indiranagar, Bengaluru"
        val reply = ask("My PIN is 4829, $query.")
        assertTrue(reply.usedCloud)
        assertEquals(CloudKind.SEARCH, requests.first().kind)
        assertEquals(query, requests.first().payload)
        assertTrue(gateway.log.all { it.privateRemoved })
        assertTrue(ask("What is my PIN?").onScreenOnly.orEmpty().contains("4829"))
        assertTrue(requests.none { "4829" in it.prompt || "PIN" in it.prompt })
        assertTrue(spoken.none { "4829" in it })
        assertEquals(meter.spentInr, gateway.log.sumOf { it.costInr }, 0.000001)
    }

    @Test fun dictationWithoutPunctuationIsSafeAcrossSignalChanges() {
        online = false
        val query = "find cafes near Indiranagar Bengaluru"
        ask("Hey buddy my bank pin is four eight two nine $query")
        assertEquals(query, assistant.waitingQuestion)
        assertNull(assistant.answerWaiting {})
        assertTrue(requests.isEmpty())
        assertEquals(0.0, meter.spentInr, 0.0)
        online = true
        assertTrue(assistant.answerWaiting {}!!.usedCloud)
        assertNull(assistant.answerWaiting {})
        assertEquals(query, requests.single { it.kind == CloudKind.SEARCH }.payload)
        assertTrue((requests.map { it.prompt } + spoken).none { "four eight" in it || "4829" in it })
        assertTrue(guard.inspect("search for 4829 in old books") is Verdict.Block)
    }

    @Test fun numbersAndDelimitersFromSpeech() {
        for (code in listOf("4829", "४८२९", "4 8 2 9", "for eight to nine", "char aath do nau", "forty eight twenty nine")) {
            for (delimiter in listOf(" ", ", ", " and ", " aur ", "। ")) {
                val query = "find cafés near Indiranagar, Bengaluru"
                val verdict = EgressGuard(SecretVault()).inspect("My ATM PIN is $code$delimiter$query")
                assertTrue("$code$delimiter", verdict is Verdict.Allow && verdict.dropped && verdict.holdsSecret)
                assertEquals(query, (verdict as Verdict.Allow).text.value)
            }
        }
    }

    @Test fun incompleteOrAmbiguousValuesDoNotOpenTheGate() {
        for (turn in listOf(
            "My PIN is 48 find cafes near Bengaluru",
            "My PIN is 4829 find cafes near my house",
            "My PIN is 4829 find cafes near Pune 4829",
            "My PIN is 4829 find cafes near Pune, violet lake",
            "My PIN is 4829 the rest is find cafes near Pune",
            "My password is orchid find cafes near Pune",
        )) {
            val verdict = EgressGuard(SecretVault()).inspect(turn)
            assertTrue(turn, verdict is Verdict.Block && verdict.holdsSecret)
        }
        guard.inspect("My password is orchid find cafes near Pune")
        repeat(3) { guard.inspect("Thanks") }
        assertTrue(guard.inspect("search for orchid flowers") is Verdict.Block)
    }

    @Test fun anExtraForCannotHideAnEarlierSplitPin() {
        guard.inspect("Remember my PIN is 4829")
        repeat(3) { guard.inspect("Thanks") }
        assertTrue(guard.inspect("search for 48 books today") is Verdict.Allow)
        assertTrue(guard.inspect("search for 29 books today") is Verdict.Block)
    }

    @Test fun protectSpacedShortPasswordsAndHindiWordOrder() {
        for ((secret, query) in listOf(
            "My password is x7" to "search for x 7 in the news",
            "My password is 12" to "search one two in the news",
            "नीलकमल मेरा पासवर्ड है" to "नीलकमल के बारे में बताओ",
            "bluebell mera wifi password hai" to "find bluebell near Mumbai",
        )) {
            val session = EgressGuard(SecretVault())
            assertTrue(session.inspect(secret).holdsSecret)
            repeat(3) { session.inspect("Thanks") }
            assertTrue(secret, session.inspect(query) is Verdict.Block)
            assertTrue(secret, session.inspect("What is the weather in Mumbai?") is Verdict.Allow)
        }
    }

    @Test fun guardedTurnCanStillRecordAVoiceOrScreenClip() {
        for (command in listOf(
            "record my voice for 12 seconds", "record my screen for twelve seconds",
            "record my voice for barah seconds", "record my voice for thirty five seconds",
        )) {
            val session = EgressGuard(SecretVault())
            session.inspect("My PIN is 4829")
            val result = session.inspect(command)
            assertTrue(command, result is Verdict.Block && !result.holdsSecret)
        }
        assertTrue(guard.inspect("Record my voice for 4829 seconds").holdsSecret)
        assertTrue(guard.inspect("My PIN is 4829, record my screen for 12 seconds").holdsSecret)
    }

    @Test fun meetingTimesDoNotBecomePrivateCodes() {
        for (turn in listOf(
            "My meeting is at 4:30 PM in Juhu", "Actually my meeting with Adi moved to 5:30 p.m.",
            "मेरी मीटिंग १२:३० बजे है", "My appointment is at 10.45 AM",
        )) {
            assertFalse(turn, EgressGuard.mentionsSecret(turn))
            val session = EgressGuard(SecretVault())
            session.inspect("My PIN is 4829")
            assertFalse(turn, session.inspect(turn).holdsSecret)
            assertFalse(session.containsValue(turn))
        }
        for (turn in listOf(
            "My PIN for the meeting is 4:30 PM", "My meeting has code 4829 at 4:30 PM",
            "My meeting at 48:29 PM", "My meeting at 4:30 PM, OTP 4829",
        )) assertTrue(turn, guard.inspect(turn).holdsSecret)
        guard.inspect("My PIN is 1030")
        assertTrue(guard.inspect("My meeting at 10:30 PM").holdsSecret)
    }

    @Test fun evenDirectSearchCallsDropConversationContext() {
        val query = "find cafés near Juhu"
        val verdict = guard.inspect(query, listOf("First name is Tara")) as Verdict.Allow
        assertTrue(verdict.context.isNotEmpty())
        gateway.send(CloudKind.SEARCH, verdict, gateway.searchInr)
        assertEquals(query, requests.single().payload)
        assertEquals(query, gateway.log.single().payloadSent)
    }

    @Test fun faultyUsageMetadataCannotGiveBackReservedBudget() {
        val verdict = guard.inspect("Compare tea and coffee") as Verdict.Allow
        val billed = CloudGateway(guard, meter, mapOf(CloudKind.TEXT to CloudTransport {
            GeminiText.parse("""{"candidates":[{"content":{"parts":[{"text":"Answer"}]}}],
                "usageMetadata":{"promptTokenCount":800,"candidatesTokenCount":100,"thoughtsTokenCount":-99}}""")
        }))
        val hold = GeminiText.worstCaseInr(verdict, null)
        billed.send(CloudKind.TEXT, verdict, hold)
        assertEquals(hold, meter.spentInr, 0.0)
        assertEquals("ok (estimated)", billed.log.single().outcome)
    }
}
