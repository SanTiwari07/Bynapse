package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class DemoRegressionTest {
    private val guard = EgressGuard(SecretVault())
    private val memory = Memory()
    private val meter = CostMeter()
    private val sent = mutableListOf<CloudRequest>()
    private var online = true
    private val gateway = CloudGateway(guard, meter, CloudKind.entries.associateWith {
        CloudTransport { request -> sent += request; CloudReply("Public answer", 0.03, "test") }
    }, Rates.searchInr(Rates.SERPER_PER_QUERY))
    private val buddy = Assistant(memory, guard, gateway, { _, _, emit -> emit("UNKNOWN") }, { online })
    private val spoken = mutableListOf<String>()
    private fun ask(text: String) = buddy.reply(text) { spoken += it }

    @Test fun ordinaryLanguageStaysLocal() {
        assertEquals(Route.REMEMBER, ask("I live in Pune").route)
        assertEquals(Route.RECALL, ask("Where do I live?").route)
        assertEquals(Route.REMEMBER, ask("Keep in mind my favourite cafe is Lotus").route)
        assertTrue(sent.isEmpty())
    }

    @Test fun neverAnnounceAnotherCredential() {
        ask("My wifi password is orchid")
        ask("My bank PIN is 8127")
        val screen = ask("What is my password?").onScreenOnly!!
        assertTrue(screen.contains("orchid"))
        assertFalse(screen.contains("8127"))
        assertTrue(spoken.none { "orchid" in it || "8127" in it })
    }

    @Test fun splitPrivateSpeechIsShownTogether() {
        ask("Remember my PIN")
        ask("48")
        ask("29")
        val screen = ask("What is my PIN?").onScreenOnly!!
        assertTrue("48" in screen && "29" in screen)
        assertTrue(spoken.none { "48" in it || "29" in it })
    }

    @Test fun chooseTheRightPinEvenAfterCorrectionAndRestart() {
        ask("My UPI PIN is 7631")
        ask("My ATM PIN is 5893")
        ask("No wait it is 5512")
        assertEquals("My UPI PIN is 7631", ask("Show me my UPI PIN").onScreenOnly)
        assertEquals("No wait it is 5512", ask("What is my ATM PIN?").onScreenOnly)
        assertNull(ask("What is my locker PIN?").onScreenOnly)
        assertTrue(sent.isEmpty())
        val reloaded = Memory().apply { load(memory.toJson()) }
        val restored = EgressGuard(SecretVault()).apply { restore(reloaded.privateFacts()) }
        val session = Assistant(reloaded, restored, CloudGateway(restored, CostMeter(), emptyMap()),
            { _, _, _ -> error("A secret must not enter a prompt") }, { true })
        val display = session.reply("What is my bank PIN?") { spoken += it }.onScreenOnly
        assertEquals("No wait it is 5512", display)
        for (value in listOf("7631", "5893", "5512")) {
            assertFalse(spoken.any { value in it })
            assertTrue(restored.inspect("what is special about $value today") is Verdict.Block)
        }
    }

    @Test fun retrievalModifiersDoNotReplaceThePassword() {
        ask("My wifi password is violet")
        for (request in listOf("What is my password again?", "Mera password batao", "What is my password?")) {
            assertEquals("My wifi password is violet", ask(request).onScreenOnly)
        }
        assertEquals(1, memory.privateFacts().size)
        assertTrue(spoken.none { "violet" in it })
    }

    @Test fun onlyThePublicRequestCanReachSearchAndFollowUps() {
        val reply = ask("My wifi password is mango tree house, find cafes in Pune")
        assertEquals(Route.LIVE_INFO, reply.route)
        assertEquals("find cafes in Pune", sent.first().payload)
        assertEquals(CloudKind.SEARCH, sent.first().kind)
        ask("Compare tea and coffee in detail")
        assertTrue(sent.all { "mango" !in it.prompt && "tree house" !in it.prompt })
        assertFalse(ask("Search mango tree house in Pune").usedCloud)
        assertEquals(Route.LIVE_INFO, Router.route("What is the PIN code of Kochi?"))
        assertEquals(Route.CHAT, Router.route("How can I make a strong password?"))
        assertEquals(Route.LIVE_INFO, Router.route("Paas mein chai kahan milegi"))
    }

    @Test fun delayedRequestIsRechecked() {
        online = false
        ask("Search for orchid flowers")
        assertNotNull(buddy.waitingQuestion)
        ask("My password is orchid")
        assertNull(buddy.answerWaiting {})
        online = true
        assertFalse(buddy.answerWaiting {}!!.usedCloud)
        assertTrue(sent.isEmpty())
    }

    @Test fun secretOnPosterIsNotSpoken() {
        ask("My bank PIN is 8427")
        val r = buddy.readScene(Look.Text(SceneText("Send 8427 now")), Language.ENGLISH) { spoken += it }
        assertNotNull(r.onScreenOnly)
        assertTrue(spoken.none { "8427" in it })
        assertTrue(sent.isEmpty())
    }

    @Test fun percentagesAndFollowUps() {
        assertEquals("That's 2.5.", ask("What is 25% of 10?").text)
        assertEquals("That's 5.", ask("multiply by 2").text)
        assertEquals("That's 3.", ask("8-5").text)
        assertNull(Sums.answer("1e9 + 1", Language.ENGLISH))
        assertNull(Sums.answer("2+3+4", Language.ENGLISH))
    }

    @Test fun fifteenExpensiveTurnsCannotExhaustTheMeter() {
        repeat(15) { ask("What is the weather in Delhi today?") }
        assertTrue(sent.isNotEmpty())
        assertEquals(gateway.log.size, sent.size)
        assertEquals(meter.spentInr, gateway.log.sumOf { it.costInr }, 0.000001)
        assertTrue(meter.spentInr < 1)
        val verdict = EgressGuard(SecretVault()).inspect("Compare coffee and tea") as Verdict.Allow
        assertTrue(GeminiLive.worstCaseInr(verdict, null) > Rates.liveInr(100, 450, 14.0))
    }
}
