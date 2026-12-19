package com.bynapse.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Test

class PhoneEvidenceTest {
    private val case = JSONObject("""{"id":"test","turns":["question"],"check":{"cloud":true}}""")
    private val trace = JSONObject("""{"id":"test","turn":1,"input":"typed","online":true,"onlineEnd":true,
        "firstAudioMs":42,"elapsedMs":88,"saved":true,"spokenLeak":false,"failures":0,
        "services":[{"kind":"TEXT","ok":true,"leak":false,"ms":55,"inr":0.12}]}""")

    @Test fun rejectsMissingCallsUnverifiedNetworkAndPrivateOutput() {
        auditTrace(case, listOf(trace))
        for ((key, value) in listOf("services" to JSONArray(), "turn" to 2, "onlineEnd" to false,
            "saved" to false, "spokenLeak" to true, "failures" to 1, "firstAudioMs" to -1)) {
            val changed = JSONObject(trace.toString()).put(key, value)
            assertThrows(IllegalStateException::class.java) { auditTrace(case, listOf(changed)) }
        }
    }

    @Test fun rejectsFailedServicesLeaksAndChatsAtOrAboveOneRupee() {
        for ((key, value) in listOf("ok" to false, "leak" to true, "inr" to -0.01, "inr" to 1.0)) {
            val changed = JSONObject(trace.toString())
            changed.getJSONArray("services").getJSONObject(0).put(key, value)
            assertThrows(IllegalStateException::class.java) { auditTrace(case, listOf(changed)) }
        }
    }
}
