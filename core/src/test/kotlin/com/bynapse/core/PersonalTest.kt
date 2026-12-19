package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class PersonalTest {
    private val events = mutableListOf<Event>()
    private fun say(text: String): PersonalResult {
        val result = checkNotNull(Personal.parse(text, events)) { "Not handled: $text" }
        if (result.changes.isNotEmpty()) {
            val kind = if (result.changes.first().action in listOf("place", "give", "clear")) "object" else "packing"
            events += Event(events.size.toString(), 1L, "Voice", text, kind, result.changes)
        }
        return result
    }

    @Test fun followsTheLatestEvidenceAndKeepsHistory() {
        say("Remember I kept my phone under the table.")
        assertEquals("Your phone is under the table.", say("Where is my mobile?").answer)
        assertTrue(say("What did I keep under the table?").answer.contains("phone"))
        val update = say("Actually I moved my phone to the sofa.")
        assertEquals(listOf("0"), update.evidence)
        assertEquals(listOf("1"), say("Where did I keep my phone?").evidence)
        assertTrue(say("Where is my phone?").answer.contains("sofa"))
        assertEquals("I don't know.", say("What did I keep under the table?").answer)
        say("My phone is no longer at the sofa.")
        assertEquals("I don't know.", say("Where is my phone?").answer)
        assertEquals("I don't know.", say("Where is my violin?").answer)
        assertEquals(3, events.size)
    }

    @Test fun multilingualLocationsAndTransfers() {
        say("Maine apni keys blue drawer mein rakhi hain.")
        assertTrue(say("Meri chabi kahan hai?").answer.contains("blue drawer"))
        say("मैंने अपनी चाबी मेज के नीचे रखी है।")
        assertTrue(say("मेरी चाबी कहाँ है?").answer.contains("मेज के नीचे"))
        say("My wallet is inside my backpack.")
        assertTrue(say("Where did I keep my wallet?").answer.contains("inside my backpack"))
        say("I gave my laptop to Rahul.")
        assertTrue(say("Who has my laptop?").answer.contains("Rahul"))
        say("I took my laptop back.")
        assertEquals("I don't know.", say("Who has my laptop?").answer)
    }

    @Test fun connectedDemoAndCorrections() {
        say("Remember my phone is under the table.")
        say("Remember I need to pack my laptop, charger, wallet, phone and keys.")
        assertEquals(listOf("laptop", "charger", "wallet", "phone", "keys"), Personal.packing(events).keys.toList())
        say("Laptop, charger, wallet aur chabi pack kar liye.")
        assertEquals(4, Personal.packing(events).count { it.value })
        val result = say("What is left to pack?")
        assertEquals("Only your phone is left. You told me you kept it under the table.", result.answer)
        assertEquals(setOf("0","1","2"), result.evidence.toSet())
        say("Charger wapas nikaal liya.")
        assertEquals(false, Personal.packing(events)["charger"])
        say("I packed my charger and mobile.")
        assertEquals("Everything is packed.", say("Have I packed everything?").answer)
        say("I haven't packed my phone.")
        assertEquals(false, Personal.packing(events)["phone"])
        assertTrue(say("Kya baaki hai?").answer.contains("phone"))
        say("Remove wallet from my packing list.")
        assertEquals(4, Personal.packing(events).size)
        say("Start a new packing list.")
        assertTrue(Personal.packing(events).isEmpty())
        assertEquals("Your phone is under the table.", say("Where is my phone?").answer)
    }

    @Test fun voiceWithoutCommasAndHindiNegation() {
        say("Remember I need to pack my laptop charger wallet phone and keys")
        say("लैपटॉप और चार्जर पैक कर लिए")
        say("I packed my wallet and keys.")
        assertEquals(4, Personal.packing(events).count { it.value })
        say("मैंने चार्जर पैक नहीं किया")
        assertEquals(false, Personal.packing(events)["charger"])
        assertTrue(say("क्या बाकी है?").answer.contains("phone"))
    }

    @Test fun negationOnlyAffectsTheNamedItems() {
        say("I packed my charger and keys, but not my phone.")
        assertEquals(mapOf("charger" to true, "keys" to true, "phone" to false), Personal.packing(events))
        say("My keys aren't packed yet.")
        assertEquals("Your keys are still pending.", say("Are my keys packed?").answer)
        assertEquals(true, Personal.packing(events)["charger"])
    }

    @Test fun ignoresUntrustedAndPrivateEvents() {
        say("Pack a laptop")
        events += Event("image", 2L, "Photo", "I packed a laptop", "photo",
            labels = listOf("laptop"), ocr = "I packed a laptop")
        events += Event("secret", 3L, "Typed", "my laptop is inside my bag", "object",
            listOf(Change("laptop", "place", "inside my bag")), isPrivate = true)
        assertEquals(false, Personal.packing(events)["laptop"])
        assertEquals("I don't know.", say("Where is my laptop?").answer)
    }

    @Test fun encryptedStorePayloadReplaysAndEraseDropsEvidence() {
        val original = Memory()
        val phone = original.record("Voice", "I left my mobile on the desk", "object",
            listOf(Change("phone", "place", "on the desk")))
        original.record("Typed", "Pack phone", "packing", listOf(Change("phone", "add")))
        val afterRestart = Memory().apply { load(original.toJson()) }
        val answer = Personal.parse("What's left to pack?", afterRestart.events())!!
        assertTrue(answer.answer.contains("on the desk"))
        assertTrue(phone.id in answer.evidence)
        afterRestart.erase(setOf(phone.id))
        val afterErase = Memory().apply { load(afterRestart.toJson()) }
        val updated = Personal.parse("What's left to pack?", afterErase.events())!!
        assertFalse(updated.answer.contains("desk"))
        assertFalse(phone.id in updated.evidence)
        assertTrue(afterErase.publicFacts().isEmpty())
    }

    @Test fun negativeOrRetractedStatementsNeverCreateAPosition() {
        say("I left my wallet in the kitchen")
        say("I moved my wallet from the kitchen to my bag")
        assertTrue(say("Where is my wallet?").answer.contains("my bag"))
        say("I moved my wallet from my bag")
        assertEquals("I don't know.", say("Where is my wallet?").answer)
        say("I did not put my wallet on the chair")
        assertEquals("I don't know.", say("Where is my wallet?").answer)
    }

    @Test fun unrelatedQuestionsAndNotesKeepTheirExistingRoutes() {
        for (text in listOf("My meeting with Priya is at 4 PM in Indiranagar", "My flight is at 11",
            "What time is my flight?", "What is the weather in Pune", "Who has won the match today?",
            "Where is Bengaluru?", "My name is Rahul", "My meeting is at 4 PM", "Meri meeting kab hai?",
            "Find a peanut free lunch near Indiranagar", "aaj Delhi mein AQI kitna hai")) {
            assertNull(text, Personal.parse(text, events))
            assertFalse(text, Personal.isPersonal(text))
        }
        assertTrue(Personal.isPersonal("Actually I kept my keys in a drawer and how is the weather?"))
        assertTrue(Personal.isPersonal("Can you tell me where my wallet is now and the packing status?"))
    }
}
