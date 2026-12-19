package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class PrivateCodeRecallTest {
    private val journal = Memory()
    private val guard = EgressGuard(SecretVault())
    private val assistant = Assistant(journal, guard, CloudGateway(guard, CostMeter(), emptyMap()),
        { _, _, _ -> fail("A private request reached the model") }, { true })
    private val spoken = mutableListOf<String>()
    private fun ask(query: String) = assistant.reply(query) { spoken += it }

    @Test fun labelsStaySeparateAcrossEnglishAndHindi() {
        val secrets = listOf("security code" to "q8Ab", "login code" to "41Xm", "private code" to "nx37",
            "verification code" to "9gRb", "OTP" to "77Xj")
        secrets.forEach { (name, value) -> assertEquals(Route.SAVE_PRIVATE, ask("My $name is $value").route) }
        val questions = listOf("मेरा सुरक्षा कोड क्या है?", "What is my login code?", "What is my private code?",
            "What is my verification code?", "What is my one time code?")
        questions.zip(secrets).forEach { (q, pair) ->
            val answer = ask(q)
            assertEquals(q, Route.SHOW_PRIVATE, answer.route)
            val display = answer.onScreenOnly.orEmpty()
            assertTrue(q, pair.second in display)
            assertFalse(q, secrets.any { it != pair && it.second in display })
            assertFalse(spoken.any { sentence -> secrets.any { it.second in sentence } })
        }
    }

    @Test fun unknownSecurityCodeNeverRevealsAnOtp() {
        ask("My OTP is 854118")
        assertNull(ask("What is my security code?").onScreenOnly)
        assertFalse(spoken.any { "854118" in it })
    }
}
