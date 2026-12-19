package com.bynapse.core

import org.junit.Assert.*
import org.junit.Test

class DemoBudgetTest {
    @Test fun noThirdLiveAndNoSeventhGeminiAttemptEvenAcrossNewChats() {
        var b = DemoBudget(100)
        repeat(2) { b = b.reserve(CloudKind.LIVE, 200)!! }
        assertNull(b.reserve(CloudKind.LIVE, 201))
        repeat(4) { b = b.reserve(CloudKind.TEXT, 201)!! }
        val restored = DemoBudget(b.startMs, b.gemini, b.live, b.search)
        assertNull(restored.reserve(CloudKind.TEXT, 202))
        assertNull(restored.reserve(CloudKind.LIVE, 202))
        assertNotNull(restored.reserve(CloudKind.SEARCH, 202))
    }

    @Test fun searchCountsSeparatelyAndAllCredentialsExpire() {
        var b = DemoBudget(100)
        repeat(8) { b = b.reserve(CloudKind.SEARCH, 101)!! }
        assertNull(b.reserve(CloudKind.SEARCH, 101))
        assertNotNull(b.reserve(CloudKind.TEXT, 101))
        for (kind in CloudKind.entries) {
            assertNull(DemoBudget(100).reserve(kind, 99))
            assertNull(DemoBudget(100).reserve(kind, 100 + DemoBudget.WINDOW_MS))
        }
    }
}
