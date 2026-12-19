package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class SpeechAccuracyTest {
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private val gateway = CloudGateway(guard, CostMeter(), CloudKind.entries.associateWith {
        CloudTransport { error("Unexpected external call") }
    })
    private val spoken = mutableListOf<String>()
    private val assistant = Assistant(memory, guard, gateway, { _, _, _ -> error("Unexpected inference") }, { true })
    private fun ask(text: String) = assistant.reply(text, "Voice") { spoken += it }

    @Test fun pendingPasswordWinsOverReviewAndDraftChecks() {
        guard.inspect("Remember my password.")
        assertFalse(guard.permitsReviewCommand("yes"))
        assertFalse(guard.privateDraft("blue charger"))
        assertFalse(guard.permitsReviewCommand("yes"))
        assertTrue(guard.inspect("yes").holdsSecret)
        assertTrue(guard.privateDraft("yes"))
    }

    @Test fun splitAcronymAndGroupsStayOnScreenAndDoNotHideAnUnrelatedTime() {
        assertEquals(Route.SAVE_PRIVATE, ask("My A T M PIN is 51 69").route)
        assertTrue(ask("What is my ATM PIN?").onScreenOnly.orEmpty().contains("5169"))
        assertNull(ask("What is my UPI PIN?").onScreenOnly)
        assertTrue(ask("What is 12 times 5?").text.contains("60"))
        assertEquals(Route.REMEMBER, ask("Actually my meeting with Dev move to 6 p.m.").route)
        assertFalse(spoken.any { "5169" in SpokenDigits.literalDigits(it) })
        assertTrue(gateway.log.isEmpty())
    }

    @Test fun spokenAtmAliasOnlyMatchesThePinLabel() {
        ask("My 80 m pin is 8012")
        ask("My UPI pin is 9423")
        assertTrue(ask("What is my ATM pin?").onScreenOnly.orEmpty().endsWith("8012"))
        assertTrue(ask("What is my eighty m pin?").onScreenOnly.orEmpty().endsWith("8012"))
        assertTrue(ask("What is my UPI pin?").onScreenOnly.orEmpty().endsWith("9423"))
        assertTrue(gateway.log.isEmpty())
        assertFalse(spoken.any { "8012" in it || "9423" in it })
    }

    @Test fun ambiguousStatusOnlyChangesKnownItems() {
        assertTrue(Personal.parse("I on pack my bottle", memory.events())?.changes.isNullOrEmpty())
        ask("I need to pack my laptop and bottle")
        ask("I pack my laptop and bottle")
        assertEquals(mapOf("laptop" to true, "bottle" to true), Personal.packing(memory.events()))
        ask("I on pack my bottle")
        assertEquals(mapOf("laptop" to true, "bottle" to false), Personal.packing(memory.events()))
        assertTrue(Personal.parse("I on pack my laptop and watch", memory.events())?.changes.isNullOrEmpty())
    }
}
