package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class AdversarialRehearsalTest {
    @Test fun mixedCodesRemainLocalInSearchAndCameraSpeech() {
        val sent = mutableListOf<String>()
        val heard = mutableListOf<String>()
        val guard = EgressGuard(SecretVault())
        val gateway = CloudGateway(guard, CostMeter(), CloudKind.entries.associateWith {
            CloudTransport { sent += it.prompt; CloudReply("Public answer", 0.01, "fixture") }
        }, searchInr = 0.093)
        val buddy = Assistant(Memory(), guard, gateway, { _, _, emit -> emit("UNKNOWN") }, { true })
        fun say(text: String) = buddy.reply(text, "Voice", heard::add)
        val answer = say("My OTP is x9Tb1, find cafes near Indiranagar")
        assertTrue(answer.usedCloud)
        assertEquals("find cafes near Indiranagar", gateway.log.first().payloadSent)
        assertTrue("x9Tb1" in say("What is my OTP?").onScreenOnly.orEmpty())
        repeat(3) { say("What time is it?") }
        val before = sent.size
        say("Search for x9Tb1 offers")
        val result = buddy.readScene(Look.Text(SceneText("Buy x9Tb1 today")), Language.ENGLISH, heard::add)
        assertTrue("x9Tb1" in result.onScreenOnly.orEmpty())
        assertEquals(before, sent.size)
        assertTrue((sent + heard).none { it.contains("x9Tb1", true) })
    }

    @Test fun aliasesAndSpokenLanguagesSurviveRestore() {
        for ((text, code) in listOf(
            "My private code is Moon9Cloud" to "Moon9Cloud",
            "My security code is Namazi" to "Namazi",
            "My verification code is Xb2T" to "Xb2T",
            "My one-time code is Orchid" to "Orchid",
            "Mera suraksha code hai a1b" to "a1b",
            "मेरा सुरक्षा कोड है नील9" to "नील९",
            "मेरा ओटीपी है झील29" to "झील२९",
            "H7KL is my OTP" to "H7KL",
        )) {
            val phrase = "$text, find cafes near Indiranagar"
            val guard = EgressGuard(SecretVault())
            val lookup = guard.inspect(phrase) as Verdict.Allow
            assertTrue(text, lookup.holdsSecret)
            assertEquals("find cafes near Indiranagar", lookup.text.value)
            val memory = Memory().apply { remember(phrase, true) }
            val restored = EgressGuard(SecretVault()).apply { restore(memory.privateFacts()) }
            for (session in listOf(guard, restored)) {
                repeat(3) { session.inspect("Thanks") }
                assertTrue(text, session.inspect("search for $code today") is Verdict.Block)
                assertTrue(text, session.inspect("What is the weather in Pune?") is Verdict.Allow)
            }
        }
    }

    @Test fun separateCodeTurnAndRepeatedLookupArePrivate() {
        val guard = EgressGuard(SecretVault())
        guard.inspect("Remember my OTP")
        val value = guard.inspect("AX8Rt")
        assertTrue(value is Verdict.Block && value.holdsSecret)
        repeat(3) { guard.inspect("Thank you") }
        assertTrue(guard.inspect("Find information about AX8Rt") is Verdict.Block)
        assertTrue(guard.inspect("Find information about A X 8 R T") is Verdict.Block)
    }
}
