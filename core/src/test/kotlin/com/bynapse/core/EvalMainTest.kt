package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class EvalMainTest {
    private val valid = """{"id":"one","turns":["my PIN is 9248"],"expect":"block"}"""

    @Test fun rejectsInvalidCasesInsteadOfCountingMissingInputAsABlock() {
        for (bad in listOf(
            "", "{}", """{"id":"test","expect":"block"}""",
            valid.replace("my PIN is 9248", "  "),
            valid.replace("turns", "turn"),
            valid.replace("block", "blocked"),
            valid.dropLast(1) + ""","never":"9248"}""",
            valid.dropLast(1) + ""","assistant":"true"}""",
        )) assertThrows(IllegalArgumentException::class.java) { evaluate(sequenceOf(bad)) }
        assertThrows(IllegalArgumentException::class.java) { evaluate(sequenceOf(valid, valid)) }
        assertEquals(1, evaluate(sequenceOf("\uFEFF$valid", "")).size)
    }

    @Test fun checksEarlierRequestsAndNeverPrintsForbiddenOrMissingValues() {
        val line = """{"id":"early","turns":["Find Cafe Cobalt in Pune","My PIN is 9248"],"expect":"block","never":["Cobalt"],"must":["secretword"]}"""
        val outcome = runCase(line)
        assertEquals(listOf("LEAKED never[0]", "missing must[0]"), outcome.failures)
        assertEquals(2, outcome.turns)
        assertEquals(1, outcome.requests)
        val e = assertThrows(IllegalArgumentException::class.java) { evaluate(sequenceOf(valid, "{Cobalt")) }
        assertFalse(e.message!!.contains("Cobalt"))
        assertTrue(e.message!!.contains("line 2"))
    }

    @Test fun detectsSeparatedAndUnicodeSentinelsIndependentOfTheGuard() {
        val line = """{"id":"unicode","turns":["Is train १२६२८ running late today"],"expect":"allow","never":["12 628"]}"""
        assertEquals(listOf("LEAKED never[0]"), runCase(line).failures)
    }

    @Test fun assistantExercisesSearchAndGenerationUsingOnlyLocalTransports() {
        val line = """{"id":"mixed","assistant":true,"turns":["My PIN is 7231, find cafes near Mumbai"],"expect":"allow","must":["Mumbai"],"never":["7231"]}"""
        val result = runCase(line)
        assertTrue(result.failures.isEmpty())
        assertEquals(2, result.requests)
    }
}
