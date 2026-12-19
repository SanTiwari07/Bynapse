package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class EverydayCommandTest {
    private var millis = Instant.parse("2026-12-19T09:23:00Z").toEpochMilli()
    private val memory = Memory(ZoneId.of("Asia/Kolkata")) { millis }
    private val guard = EgressGuard(SecretVault())
    private val gateway = CloudGateway(guard, CostMeter(), emptyMap())
    private var online = false
    private val assistant = Assistant(memory, guard, gateway, { _, prompt, _ -> error("Model called for $prompt") }, { online })

    private fun ask(q: String): Reply {
        val spoken = mutableListOf<String>()
        val reply = assistant.reply(q, "Voice") { spoken += it }
        assertEquals(q, listOf(reply.text), spoken)
        assertFalse(q, reply.usedCloud)
        assertTrue(q, gateway.log.isEmpty())
        return reply
    }

    @Test fun clockUsesCurrentLocalTimeNotPreviousMeetingsOrModelHistory() {
        memory.remember("My meeting is at 5 PM in Juhu", false)
        for (connected in listOf(true, false)) {
            online = connected
            for (q in listOf("Hey, buddy, what is time?", "Hey Buddy what is time now", "What is current time?",
                "Heybuddy what's the time", "what time is it right now", "hello buddy tell me the time",
                "What is the time today?", "is time now", "is the current time", "time", "time now", "abhi kitne baje hain", "अभी कितने बजे हैं")) {
                val reply = ask(q)
                assertTrue("$q -> ${reply.text}", "2:53 PM" in reply.text)
                assertEquals(q, "Phone clock", reply.note)
                assertTrue(reply.evidence.isEmpty())
            }
            for (q in listOf("what is current date", "what is the date today", "today's date",
                "what day is it", "what is today’s date", "what day is today", "date batao")) {
                assertTrue(q, "Saturday, 19 December 2026" in ask(q).text)
            }
        }
        millis = Instant.parse("2026-12-19T18:30:00Z").toEpochMilli()
        val both = ask("tell me the current date and time").text
        assertTrue(both, "12:00 AM" in both && "Sunday, 20 December 2026" in both)
        assertTrue(memory.recentQa().isEmpty())
        assertEquals(1, memory.events().size)
        for (q in listOf("what time is my meeting", "what is the date of my flight", "what time is it in london",
            "what time did I save my keys", "remember the time is 5 pm", "what is the weather right now")) {
            assertNull(q, PhoneClock.answer(q, memory))
        }
    }

    @Test fun savedOverviewIsDirectAndKeepsSecretsHidden() {
        assertEquals(Route.HISTORY, ask("Hey, buddy, what I have store?").route)
        ask("Remember my favourite fruit is mango")
        ask("My PIN is 6372")
        for (q in listOf("i have store", "have i stored", "what i have store", "what have i stored", "what have you saved", "what did I save today",
            "Hey Buddy what do you remember about me", "Show my saved notes", "what is in your memory",
            "what have I told you", "what have you stored for me", "what all have i saved so far")) {
            val reply = ask(q)
            assertEquals(q, Route.HISTORY, reply.route)
            assertTrue(q, "mango" in reply.text)
            assertFalse(q, "6372" in reply.text)
        }
    }

    @Test fun recentMediaCannotCrowdOutNotesOrRevealPrivateContents() {
        ask("Remember my favourite fruit is mango")
        ask("My PIN is 6372")
        repeat(4) { memory.record("Video", "Video", "video", media = "v$it") }
        memory.record("Screen", "Screen recording", "screen", labels = listOf("laptop"), media = "s")
        val history = ask("What have I saved?")
        assertTrue("mango" in history.text)
        assertTrue("4 videos" in history.text && "1 screen recording" in history.text)
        assertFalse("6372" in history.text || "laptop" in history.text)
        assertEquals(7, history.evidence.size)
    }

    @Test fun screenRepeatsNeverOpenRearCamera() {
        for (q in listOf("do screen do recording of following", "Hey Buddy to screen recording",
            "hey, buddy, 2 screen recording", "hey buddy do screen recording", "Hello Buddy start screen recording",
            "screen do recording", "Hey Buddy do screen do recording of 12 seconds and find items")) {
            val reply = ask(q)
            assertEquals(q, "screen", reply.capture)
            assertEquals(q, if ("12" in q) 12 else 10, reply.seconds)
        }
        assertNull(ask("don't do screen do recording").capture)
    }
}
