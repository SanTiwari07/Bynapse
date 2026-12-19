package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class PrivateNoteTest {
    private var online = true
    private val requests = mutableListOf<CloudRequest>()
    private val heard = mutableListOf<String>()
    private val memory = Memory()
    private val guard = EgressGuard(SecretVault())
    private val gateway = CloudGateway(guard, CostMeter(), CloudKind.entries.associateWith {
        CloudTransport { requests += it; CloudReply("Public answer", 0.01, "fixture") }
    })
    private val assistant = Assistant(memory, guard, gateway, { _, _, emit -> emit("UNKNOWN") }, { online })
    private fun say(text: String) = assistant.reply(text, "Voice", heard::add)

    @Test fun irregularSpacingCannotTurnAPrivateRequestIntoAPublicLookup() {
        for (cue in listOf("Keep  this private", "Do\tnot share this", "Don't share\nit",
            "Kisi ko  mat batana", "किसी को\tमत बताना", "इसे  निजी रखो")) {
            val query = "$cue, check the weather in Pune"
            assertTrue(cue, EgressGuard.mentionsSecret(query))
            assertFalse(cue, say(query).usedCloud)
        }
        assertTrue(requests.isEmpty())
        assertNull(assistant.waitingQuestion)
        assertTrue(memory.publicFacts().isEmpty())
    }

    @Test fun irregularLabelsKeepPrivateValuesAcrossTurnsAndPreserveTheSeparateLookup() {
        say("Keep\tthis  private, my hometown is Madikeri\nFind cafes near Delhi")
        assertEquals("Find cafes near Delhi", requests.first().payload)
        val sent = requests.size
        say("Orchid is my security  code")
        repeat(3) { say("Thanks") }
        assertFalse(say("Find cafes near Madikeri").usedCloud)
        assertFalse(say("What is the price of Orchid?").usedCloud)
        assertEquals(sent, requests.size)
    }

    @Test fun aLineBreakAfterAPasswordStillEndsItsValue() {
        guard.inspect("My password is Tulip\nThanks")
        repeat(3) { guard.inspect("Okay") }
        assertTrue(guard.inspect("Find cafes near Tulip") is Verdict.Block)
    }

    @Test fun aPrivateDirectiveCoversTheRequestItselfAndTheNextTurnWhenSpokenAlone() {
        say("Keep this private, check the weather in Pune")
        say("Keep this private")
        assertFalse(guard.permitsReviewCommand("yes"))
        val second = say("Find restaurants near Indore")
        assertFalse(second.usedCloud)
        assertNull(assistant.waitingQuestion)
        assertTrue(requests.isEmpty())
        assertTrue(memory.publicFacts().isEmpty())
        assertTrue(guard.permitsReviewCommand("yes"))
        assertTrue(say("Check the weather in Mumbai").usedCloud)
        assertTrue((heard + requests.map { it.prompt }).none { "Pune" in it || "Indore" in it })
    }

    @Test fun aLatePrivacyDeclarationCancelsAnEarlierLookupBeforeItLeavesThePhone() {
        online = false
        say("Find cafes near Willowbrook")
        assertNotNull(assistant.waitingQuestion)
        say("Keep this private, my address is Willowbrook")
        online = true
        assertFalse(assistant.answerWaiting(heard::add)!!.usedCloud)
        assertNull(assistant.waitingQuestion)
        assertTrue(requests.isEmpty())
        assertTrue(gateway.log.isEmpty())
        assertTrue(heard.none { it.contains("Willowbrook", ignoreCase = true) })
    }

    @Test fun aSeparatePublicSearchKeepsOnlyItsOwnWordsAcrossARestart() {
        val answer = say("Keep this private, my nickname is Rowan, find cafes in Delhi")
        assertTrue(answer.usedCloud)
        assertEquals("find cafes in Delhi", requests.first().payload)
        assertTrue(gateway.log.all { it.privateRemoved })
        assertTrue((heard + requests.map { it.prompt }).none { "Rowan" in it })
        val reloaded = Memory().apply { load(memory.toJson()) }
        val restored = EgressGuard(SecretVault()).apply { restore(reloaded.privateFacts()) }
        val clean = restored.inspect("Find cafes in Delhi", listOf("Rowan travels", "Sunny day")) as Verdict.Allow
        assertEquals(listOf("Sunny day"), clean.context.map { it.value })
        assertTrue(restored.inspect("What is the price of R o w a n?") is Verdict.Block)
    }

    @Test fun aQuotedCommandOrAnAssignedCommonWordCannotBecomeAPublicQuery() {
        assertTrue(guard.inspect("Keep this private, my phrase is “red, find cafes near Jaipur”") is Verdict.Block)
        val other = EgressGuard(SecretVault())
        other.inspect("Keep this private, my alias is Weather")
        repeat(3) { other.inspect("Thanks") }
        assertTrue(other.inspect("Check the weather in Pune") is Verdict.Block)
        assertTrue(other.inspect("Find private schools in Jaipur") is Verdict.Allow)
    }
}
