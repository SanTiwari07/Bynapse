package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class QuickModeTest {
    private val guard = EgressGuard(SecretVault())
    private val memory = Memory()
    private val requests = mutableListOf<String>()
    private val gateway = CloudGateway(guard, CostMeter(), mapOf(CloudKind.SEARCH to CloudTransport {
        requests += it.payload
        CloudReply("Weather in Delhi now: 23 degrees, clear sky.", 0.0, "fixture")
    }), 0.0)
    private var online = false
    private val assistant = Assistant(memory, guard, gateway, object : PhoneModel {
        override fun available() = false
        override fun generate(system: String, prompt: String, onText: (String) -> Boolean) {
            onText("UNKNOWN")
        }
    }, { online })
    private fun ask(text: String) = assistant.reply(text) {}

    @Test fun firstInstallHandlesTheMetroDemoWithoutWeights() {
        ask("My meeting is at 4 PM in Juhu")
        ask("Actually, my meeting moved to 5 PM")
        val reply = ask("Meri meeting kab aur kahan hai?")
        assertTrue(reply.text, "5" in reply.text && "Juhu" in reply.text && "4" !in reply.text)
        assertEquals("verified", reply.verification)
        assertTrue(reply.evidence.isNotEmpty())
        assertFalse(ask("When is my flight?").text.contains("5"))
        ask("I need to pack my laptop and charger")
        ask("I packed my laptop")
        val left = ask("What is left to pack?")
        assertTrue(left.text, "charger" in left.text && "laptop" !in left.text)
        assertTrue(requests.isEmpty())
    }

    @Test fun basicChatExplainsItsLimitsAndLiveAnswersUseCheckedResults() {
        assertTrue(ask("Tell me a story").text.contains("Gemma"))
        ask("My PIN is 4829")
        val privateReply = ask("What is my PIN?")
        assertFalse("4829" in privateReply.text)
        assertTrue("4829" in privateReply.onScreenOnly.orEmpty())
        ask("What is the weather in Delhi today?")
        assertTrue(requests.isEmpty())
        online = true
        val resumed = assistant.answerWaiting {}!!
        assertTrue(resumed.usedCloud)
        assertTrue(resumed.text, "23 degrees" in resumed.text)
        assertEquals(listOf("What is the weather in Delhi today?"), requests)
    }
}
