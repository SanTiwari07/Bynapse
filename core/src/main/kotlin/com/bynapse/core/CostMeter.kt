package com.bynapse.core

/**
 * Published paid prices, checked 19 Dec 2026. Free tiers are ignored on purpose.
 * Gemini: https://ai.google.dev/gemini-api/docs/pricing
 */
object Rates {
    /** Market rate was 92.47 on 19 Dec 2026; rounded up so the meter never flatters us. */
    const val INR_PER_USD = 93.0

    const val TEXT_MODEL = "gemini-3.5-flash-lite"
    private const val TEXT_IN_PER_M = 0.30
    private const val TEXT_OUT_PER_M = 2.50

    const val LIVE_MODEL = "gemini-live-1"
    private const val LIVE_TEXT_IN_PER_M = 0.75
    private const val LIVE_AUDIO_OUT_PER_MIN = 0.018
    private const val LIVE_TEXT_OUT_PER_M = 4.50

    const val SERPER_PER_QUERY = 0.001
    const val BRAVE_PER_QUERY = 0.005
    /** The $49.99 plan for 25,000 searches. */
    const val ZENSERP_PER_QUERY = 0.002

    fun textInr(inputTokens: Int, outputTokens: Int) =
        (inputTokens * TEXT_IN_PER_M + outputTokens * TEXT_OUT_PER_M) / 1_000_000 * INR_PER_USD

    /** The live model always thinks before it speaks, and thinking is billed as text output. */
    fun liveInr(inputTokens: Int, thinkingTokens: Int, spokenSeconds: Double) =
        ((inputTokens * LIVE_TEXT_IN_PER_M + thinkingTokens * LIVE_TEXT_OUT_PER_M) / 1_000_000 + spokenSeconds / 60 * LIVE_AUDIO_OUT_PER_MIN) * INR_PER_USD

    fun searchInr(usdPerQuery: Double) = usdPerQuery * INR_PER_USD
}

/** Reserves the worst case before a call, so a chat cannot drift past the limit and find out later. */
class CostMeter(val limitInr: Double = 0.98) {
    private var settled = 0.0
    private var held = 0.0

    inner class Hold internal constructor(private val amount: Double) {
        private var open = true

        /** Replaces the estimate with the real cost. */
        fun settle(actualInr: Double) = close(actualInr)

        /** The request certainly never left the phone. */
        fun release() = close(0.0)

        /** Sent, but the real cost is unknown: keep charging the estimate. */
        fun keepEstimate() = close(amount)

        private fun close(cost: Double) = synchronized(this@CostMeter) {
            if (open) {
                open = false
                held -= amount
                settled += cost
            }
        }
    }

    /** Null means the chat would go over the limit: answer on the phone instead. */
    @Synchronized
    fun reserve(worstCaseInr: Double): Hold? {
        require(worstCaseInr >= 0)
        if (settled + held + worstCaseInr > limitInr) return null
        held += worstCaseInr
        return Hold(worstCaseInr)
    }

    /** Live voice is the expensive part, so it must leave something for cheaper answers later in the chat. */
    @Synchronized
    fun canAffordLive(worstCaseInr: Double = 0.48) = settled + held + worstCaseInr + KEEP_FOR_LATER_INR <= limitInr

    private companion object { const val KEEP_FOR_LATER_INR = 0.12 }

    @get:Synchronized
    val spentInr: Double get() = settled
}
