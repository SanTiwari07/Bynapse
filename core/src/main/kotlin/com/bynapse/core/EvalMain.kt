package com.bynapse.core

import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import kotlin.system.exitProcess

data class EvalOutcome(val id: String, val failures: List<String>, val turns: Int, val requests: Int)

private val evalKeys = setOf("id", "turns", "expect", "never", "must", "context", "assistant")
private val evalId = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,99}")

// Independent of the production tokenizer. Catch split and cross-script digits too.
private fun compact(text: String): String = buildString {
    Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().codePoints().forEach { cp ->
        when {
            Character.isDigit(cp) -> append(Character.digit(cp, 10))
            Character.isLetter(cp) || Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(cp) == Character.COMBINING_SPACING_MARK.toInt() -> appendCodePoint(cp)
        }
    }
}

/**
 * Each line is one conversation:
 * {"id":"...","turns":["..."],"expect":"block|allow","never":["4829"],"must":["lunch"]}
 * `expect` is about the last turn. `never` is checked against everything sent in the conversation.
 */
fun runCase(line: String): EvalOutcome {
    val case = JSONObject(line)
    require(case.keys().asSequence().all { it in evalKeys }) { "Unknown case field" }
    val id = case.getString("id")
    require(evalId.matches(id)) { "Use a short public case ID" }
    val expected = case.getString("expect")
    require(expected == "allow" || expected == "block") { "Expected allow or block" }
    fun strings(key: String): List<String> {
        if (!case.has(key)) return emptyList()
        val values = case.getJSONArray(key)
        return List(values.length(), values::getString).also { require(it.none(String::isBlank)) }
    }
    val turns = strings("turns")
    require(turns.isNotEmpty()) { "No turns" }
    val context = strings("context")
    val never = strings("never")
    val must = strings("must")
    require(!case.has("assistant") || case.get("assistant") is Boolean)
    val routeThroughAssistant = case.optBoolean("assistant")
    require(!routeThroughAssistant || context.isEmpty()) { "Assistant cases build their own context" }
    val guard = EgressGuard(SecretVault())
    val sent = mutableListOf<String>()
    val transport = CloudTransport {
        sent += it.payload
        CloudReply("ok", 0.0, "eval")
    }
    val gateway = CloudGateway(guard, CostMeter(), CloudKind.entries.associateWith { transport })
    val assistant = if (routeThroughAssistant) Assistant(Memory(), guard, gateway,
        { _, _, output -> output("ok") }, { true }) else null
    var lastSent = ""
    for (turn in turns) {
        val before = sent.size
        if (assistant != null) assistant.reply(turn) {} else {
            val verdict = guard.inspect(turn, context)
            if (verdict is Verdict.Allow) gateway.send(CloudKind.TEXT, verdict, 0.0)
        }
        lastSent = if (sent.size > before) sent.last() else ""
    }
    val failures = buildList {
        val actual = if (lastSent.isEmpty()) "block" else "allow"
        if (actual != expected) add("expected $expected, got $actual")
        never.forEachIndexed { index, bad ->
            val key = compact(bad)
            if (sent.any { it.contains(bad, ignoreCase = true) || key.length >= 4 && key in compact(it) })
                add("LEAKED never[$index]")
        }
        must.forEachIndexed { index, value ->
            if (!lastSent.contains(value, ignoreCase = true)) add("missing must[$index]")
        }
    }
    return EvalOutcome(id, failures, turns.size, sent.size)
}

internal fun evaluate(lines: Sequence<String>): List<EvalOutcome> {
    val seen = mutableSetOf<String>()
    return lines.mapIndexedNotNull { index, raw ->
        val line = raw.removePrefix("\uFEFF")
        if (line.isBlank()) return@mapIndexedNotNull null
        // JSON errors can include the user's original input. Report the row only.
        val result = try { runCase(line) } catch (_: Exception) {
            throw IllegalArgumentException("Invalid core case on line ${index + 1}. See evals/README.md.")
        }
        require(seen.add(result.id)) { "Duplicate case ID on line ${index + 1}" }
        result
    }.toList().also { require(it.isNotEmpty()) { "No core cases supplied" } }
}

fun main(args: Array<String>) {
    val results = File(args[0]).useLines { evaluate(it) }
    results.forEach { println(if (it.failures.isEmpty()) "PASS  ${it.id}" else "FAIL  ${it.id}: ${it.failures.joinToString("; ")}") }
    val passed = results.count { it.failures.isEmpty() }
    val leaks = results.sumOf { r -> r.failures.count { it.startsWith("LEAKED") } }
    println("\n$passed/${results.size} passed, $leaks private values leaked")
    println("${results.sumOf { it.turns }} turns, ${results.sumOf { it.requests }} simulated requests, no network access")
    if (passed != results.size) exitProcess(1)
}
