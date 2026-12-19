package com.bynapse.core

import org.json.JSONArray
import org.json.JSONObject

enum class CloudKind { TEXT, SEARCH, LIVE }

/** Built only inside this module, so a transport can never be handed unchecked text. */
class CloudRequest internal constructor(val kind: CloudKind, val text: RedactedText, val context: List<RedactedText>) {
    val payload: String get() = (context.map { "Known fact: ${it.value}" } + text.value).joinToString("\n")
}

class CloudReply(val text: String, val costInr: Double?, val modelVersion: String)

/** Thrown by a transport only when it is certain that no bytes left the phone. */
class NotSentException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** HTTP, search and WebSocket frames all go through an implementation of this. */
fun interface CloudTransport { fun send(request: CloudRequest): CloudReply }

/** One row of the cloud log that is shown to the user, with the exact words sent. */
data class CloudLogEntry(
    val kind: CloudKind,
    val payloadSent: String,
    val costInr: Double,
    val modelVersion: String,
    val latencyMs: Long,
    val outcome: String,
)

sealed interface CloudResult {
    data class Answer(val text: String) : CloudResult

    /** Answer on the phone instead. */
    data class StayLocal(val reason: String) : CloudResult
}

/** The single door between the phone and the internet. */
class CloudGateway(
    private val guard: EgressGuard,
    private val meter: CostMeter,
    private val transports: Map<CloudKind, CloudTransport>,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val entries = mutableListOf<CloudLogEntry>()
    val log: List<CloudLogEntry> get() = synchronized(entries) { entries.toList() }

    fun send(kind: CloudKind, allowed: Verdict.Allow, worstCaseInr: Double): CloudResult {
        val transport = transports[kind] ?: return CloudResult.StayLocal("no $kind service configured")
        val request = CloudRequest(kind, allowed.text, allowed.context)
        if (!guard.stillSafe(request.payload)) return CloudResult.StayLocal("blocked by the final privacy check")
        val hold = meter.reserve(worstCaseInr) ?: return CloudResult.StayLocal("chat budget reached")

        val start = clockMs()
        fun record(cost: Double, version: String, outcome: String) = synchronized(entries) {
            entries += CloudLogEntry(kind, request.payload, cost, version, clockMs() - start, outcome)
        }
        return try {
            val reply = transport.send(request)
            if (reply.costInr != null) hold.settle(reply.costInr) else hold.keepEstimate()
            record(reply.costInr ?: worstCaseInr, reply.modelVersion, "ok")
            CloudResult.Answer(reply.text)
        } catch (e: NotSentException) {
            hold.release()
            CloudResult.StayLocal("offline")
        } catch (e: Exception) {
            hold.keepEstimate() // It may have been billed.
            record(worstCaseInr, "unknown", "failed: ${e.javaClass.simpleName}")
            CloudResult.StayLocal("cloud call failed")
        }
    }
}

/** Request and response format for Gemini generateContent. Kept here so it is tested off-device. */
object GeminiText {
    private const val MAX_OUTPUT_TOKENS = 300
    private const val PERSONA = "You are Buddy, a friendly voice assistant. Reply in the user's language " +
        "(Hindi, English or Hinglish) in at most two short sentences."

    fun body(request: CloudRequest): String = JSONObject()
        .put("systemInstruction", content(PERSONA))
        .put("contents", JSONArray().put(content(request.payload).put("role", "user")))
        .put("generationConfig", JSONObject().put("maxOutputTokens", MAX_OUTPUT_TOKENS))
        .toString()

    fun parse(json: String): CloudReply {
        val root = JSONObject(json)
        val parts = root.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val text = (0 until parts.length()).map(parts::getJSONObject)
            .filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }.trim()
        check(text.isNotEmpty()) { "empty reply" }
        val cost = root.optJSONObject("usageMetadata")?.let {
            // Thinking tokens are billed as output.
            Rates.textInr(it.optInt("promptTokenCount"), it.optInt("candidatesTokenCount") + it.optInt("thoughtsTokenCount"))
        }
        return CloudReply(text, cost, root.optString("modelVersion", "not reported"))
    }

    /** Counts every UTF-8 byte as a token, which overestimates. */
    fun worstCaseInr(allowed: Verdict.Allow): Double {
        val bytes = (allowed.context.map { it.value } + allowed.text.value).sumOf { it.toByteArray().size + 16 }
        return Rates.textInr(bytes + PERSONA.length, MAX_OUTPUT_TOKENS)
    }

    private fun content(text: String) = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))
}
