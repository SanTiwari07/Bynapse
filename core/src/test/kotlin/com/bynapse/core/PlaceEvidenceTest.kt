package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class PlaceEvidenceTest {
    private val sent = mutableListOf<CloudRequest>()
    private val spoken = mutableListOf<String>()
    private val meter = CostMeter()
    private val guard = EgressGuard(SecretVault())
    private val listings = CloudReply(
        "Banyan Coffee, café, rated 4.2\nOlive Bakery, bakery, rated 4.6",
        0.093, "Serper places", verifiedPlaces = listOf("Banyan Coffee", "Olive Bakery", "Missing Place"),
    )

    private fun run(search: CloudReply, text: String? = null, query: String = "My PIN is 4829, find cafés near Indiranagar, Bengaluru."): Reply {
        val transports = buildMap {
            put(CloudKind.SEARCH, CloudTransport { sent += it; search })
            put(CloudKind.LIVE, CloudTransport { sent += it; error("Never stream an unverified place") })
            if (text != null) put(CloudKind.TEXT, CloudTransport {
                sent += it
                CloudReply(text, 0.012, "fixture")
            })
        }
        val gateway = CloudGateway(guard, meter, transports, searchInr = 0.093)
        val assistant = Assistant(Memory(), guard, gateway, { _, _, _ -> fail("Missing results must not be guessed") }, { true })
        val reply = assistant.reply(query) { spoken += it }
        assertTrue(sent.none { "4829" in it.prompt || "PIN" in it.prompt })
        assertTrue(spoken.none { "4829" in it })
        return reply
    }

    @Test fun namesComeFromTheRowsEvenIfTheModelInventsMore() {
        val reply = run(listings, "Try Olive Bakery or Missing Place, open 24 hours.")
        assertEquals(Route.LIVE_INFO, reply.route)
        assertTrue("Olive Bakery" in reply.text)
        assertFalse("Missing Place" in reply.text || "24" in reply.text)
        assertEquals(listOf(CloudKind.SEARCH, CloudKind.TEXT), sent.map { it.kind })
        assertEquals(0.105, meter.spentInr, 0.00001)
    }

    @Test fun onlyConfirmedNamesSurviveACompletelyWrongAnswer() {
        val reply = run(listings, "The Moon is my favourite.")
        assertTrue("Banyan Coffee" in reply.text && "Olive Bakery" in reply.text)
        assertFalse("Moon" in reply.text)
    }

    @Test fun searchAloneCanGiveGroundedResults() {
        val reply = run(listings)
        assertTrue("Olive Bakery" in reply.text)
        assertEquals(listOf(CloudKind.SEARCH), sent.map { it.kind })
        assertEquals(0.093, meter.spentInr, 0.00001)
    }

    @Test fun emptyResultsDoNotBuyAnInventedAnswer() {
        val reply = run(CloudReply("No results found.", 0.093, "Serper places"), "Try an invented restaurant.")
        assertTrue("verify" in reply.text)
        assertEquals(1, sent.size)
        assertEquals(0.093, meter.spentInr, 0.00001)
    }

    @Test fun unknownWeatherPlaceDoesNotGuessATemperature() {
        val reply = run(CloudReply("Could not locate the requested city.", 0.0, "weather"),
            "It's 34 degrees.", "Aaj KisiCity ka weather kya hai?")
        assertEquals(1, sent.size)
        assertFalse("34" in reply.text)
        assertTrue("result" in reply.text)
    }
}
