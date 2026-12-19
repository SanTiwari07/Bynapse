package com.bynapse.core

/** One bounded demo window per installation. Attempts count even when the service refuses. */
data class DemoBudget(val startMs: Long, val gemini: Int = 0, val live: Int = 0, val search: Int = 0) {
    fun active(nowMs: Long) = nowMs >= startMs && nowMs - startMs < WINDOW_MS

    fun reserve(kind: CloudKind, nowMs: Long): DemoBudget? {
        if (!active(nowMs)) return null
        return when (kind) {
            CloudKind.SEARCH -> if (search < 8) copy(search = search + 1) else null
            CloudKind.TEXT -> if (gemini < 6) copy(gemini = gemini + 1) else null
            CloudKind.LIVE -> if (gemini < 6 && live < 2) copy(gemini = gemini + 1, live = live + 1) else null
        }
    }

    companion object { const val WINDOW_MS = 5 * 60 * 60 * 1000L }
}
