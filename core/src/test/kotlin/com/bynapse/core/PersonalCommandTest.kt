package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class PersonalCommandTest {
    private val events = mutableListOf<Event>()

    private fun say(text: String): PersonalResult {
        val result = requireNotNull(Personal.parse(text, events)) { text }
        if (result.changes.isNotEmpty()) {
            val kind = if (result.changes.first().action in setOf("place", "give", "clear")) "object" else "packing"
            events += Event(events.size.toString(), 1L, "Voice", text, kind, result.changes)
        }
        return result
    }

    @Test fun politeListCommandsPreserveNamesAndSupportFollowUps() {
        say("Hey Buddy, could you please add my phone, laptop and wallet to my packing list?")
        say("Put my passport on the checklist please")
        say("Zara packing list mein bottle add kar do")
        say("Charger ko meri packing list mein daal do")
        say("मेरी पैकिंग लिस्ट में चाबी जोड़ दो")
        say("Hey Buddy, could you kindly mark my laptop and wallet as packed?")
        say("Mark wallet as not packed")
        assertEquals(mapOf("phone" to false, "laptop" to true, "wallet" to false, "passport" to false,
            "bottle" to false, "charger" to false, "keys" to false), Personal.packing(events))

        val size = events.size
        for (question in listOf("Can you show me my checklist?", "What is still missing from my packing list?",
            "Hey Buddy, have I packed everything?", "Meri packing list dikhao", "पैकिंग लिस्ट में क्या बाकी है?")) {
            val result = say(question)
            assertTrue(question, "charger" in result.answer && "laptop" !in result.answer)
        }
        for (question in listOf("What did I pack?", "What have I packed so far?", "Show my packed items",
            "Maine kya pack kiya?", "मैंने क्या पैक किया है?")) {
            val result = say(question)
            assertTrue(question, "laptop" in result.answer && "wallet" !in result.answer)
        }
        for (question in listOf("Is my laptop packed yet?", "Did I pack my laptop?", "Laptop pack hua hai kya?",
            "Maine laptop pack kiya?", "I packed my laptop?", "My laptop is packed?",
            "क्या मेरा लैपटॉप पैक हो गया?", "क्या मैंने लैपटॉप पैक किया है?")) {
            assertEquals(question, listOf("5"), say(question).evidence)
        }
        assertEquals(size, events.size)
    }

    @Test fun findUsesTheMostRecentLocationAndAvoidsPublicSearch() {
        say("Hey Buddy, would you please remember I put my keys on the desk?")
        for (question in listOf("Find my keys", "Could you locate my keys?", "Where did I last put my keys?",
            "Meri chabi kahan hai?", "कृपया मेरी चाबी कहाँ है?")) {
            assertTrue(question, "desk" in say(question).answer)
        }
        say("Zara yaad rakho maine chabi drawer mein rakhi hai")
        assertTrue("drawer" in say("Where can I find my keys?").answer)
        say("मैंने चाबी मेज पर रखी है")
        assertTrue("मेज पर" in say("Hey Buddy, look for my keys").answer)
        assertNull(Personal.parse("Find a coffee shop near me", events))
    }

    @Test fun questionsNegativesAndReviewChoicesDoNotEditTheList() {
        assertEquals(listOf(Change("phone", "unpack")), say("Mark phone as pending").changes)
        for (text in listOf("No, remove my phone from my packing list", "Can I mark phone as packed?",
            "Hey Buddy, don't mark my phone packed", "Did I add my phone to the packing list?",
            "Packing list mein phone mat daalo", "Packing list scan kar do",
            "Add them to my packing list", "Sab packing list mein add karo", "Please discard it")) {
            assertTrue(text, Personal.parse(text, events)?.changes.isNullOrEmpty())
        }
    }
}
