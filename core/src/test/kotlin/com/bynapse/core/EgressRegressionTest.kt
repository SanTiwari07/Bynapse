package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class EgressRegressionTest {
    private fun restored(vararg privateTurns: String): EgressGuard {
        val memory = Memory()
        privateTurns.forEach { memory.remember(it, true) }
        val reloaded = Memory().apply { load(memory.toJson()) }
        return EgressGuard(SecretVault()).apply { restore(reloaded.privateFacts()) }
    }

    @Test fun restoreProtectsNumericAndSpokenFragments() {
        for (turns in listOf(
            arrayOf("Remember my PIN", "48", "29"),
            arrayOf("Remember my PIN", "four", "eight", "two", "nine"),
            arrayOf("My PIN is ४८ and २९"),
            arrayOf("Mera PIN adtaalis untees hai"),
            arrayOf("My pin is four thousand eight hundred and twenty nine"),
        )) {
            val guard = restored(*turns)
            assertTrue(turns.joinToString(), guard.inspect("search for details about 4829 today") is Verdict.Block)
            assertTrue(guard.inspect("search for details about four eight two nine today") is Verdict.Block)
            assertTrue(guard.inspect("what is the weather in Delhi today") is Verdict.Allow)
        }
    }

    @Test fun restoreBetweenLabelAndValue() {
        val guard = restored("Remember my password")
        val value = guard.inspect("search purple tiger today")
        assertTrue(value is Verdict.Block && value.holdsSecret)
        val pin = restored("Remember my PIN", "one two")
        assertTrue(pin.inspect("one two").holdsSecret)
        assertTrue(pin.inspect("what is the meaning of 1212 in numerology") is Verdict.Block)
    }

    @Test fun requestShapedPasswordCannotTriggerCameraOrMath() {
        for (value in listOf("record a video for 15 seconds", "what is 12 times 5", "take a photo and list items")) {
            val result = restored("Remember my password").inspect(value)
            assertTrue(value, result is Verdict.Block && result.holdsSecret)
        }
    }

    @Test fun passwordQuestionsDoNotMakeQuestionWordsSecret() {
        val guard = restored("My password is velvetpeach")
        assertTrue(guard.inspect("What is my password?") is Verdict.Block)
        assertTrue(guard.inspect("What is the weather in Pune?") is Verdict.Allow)
        assertTrue(guard.inspect("search velvetpeach") is Verdict.Block)
    }

    @Test fun guardsContextAndDelayedRequestsEvenAfterEdit() {
        val guard = EgressGuard(SecretVault())
        val public = guard.inspect("search for purple mango") as Verdict.Allow
        guard.restore(listOf(Fact(1, "My password is rosefox", 0, true, previous = "My password is purple mango")))
        val pending = CloudRequest(CloudKind.SEARCH, public.text, public.context, null)
        assertFalse(guard.stillSafe(pending))
        val current = guard.inspect("find lunch near me", listOf("rosefox", "purple mango", "peanuts")) as Verdict.Allow
        assertEquals(listOf("peanuts"), current.context.map { it.value })
    }

    @Test fun afterAPinRealUtilityCommandsStayLocal() {
        for (command in listOf("What is 12 times 5?", "record a video for 5 seconds",
            "Record a video for 15 seconds for my packing list", "record a 5-second video and show me all the items")) {
            val memory = Memory()
            val guard = EgressGuard(SecretVault())
            val assistant = Assistant(memory, guard, CloudGateway(guard, CostMeter(), emptyMap()),
                { _, _, _ -> error("unexpected model call") }, { true })
            assistant.reply("My PIN is 9284") {}
            assistant.reply("What is my PIN?") {}
            val result = assistant.reply(command) {}
            if ("times" in command) assertTrue(result.text.contains("60"))
            else assertEquals(command, "video", result.capture)
            assertEquals(1, memory.privateFacts().size)
            assertFalse(result.usedCloud)
        }
    }

    @Test fun localUtilityExceptionCannotOverrideKnownPrivateValues() {
        for (command in listOf("what is 4829 plus 1", "my PIN is 4829, record a video for 5 seconds")) {
            val guard = restored("My PIN is 4829")
            assertTrue(guard.inspect(command).holdsSecret)
        }
    }
}
