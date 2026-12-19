package com.bynapse.core

import org.json.JSONObject
import java.io.File
import kotlin.system.exitProcess

data class EvalOutcome(val id: String, val failures: List<String>)

/**
 * Each line is one conversation:
 * {"id":"...","turns":["..."],"expect":"block|allow","never":["4829"],"must":["lunch"]}
 * `expect` is about the last turn. `never` is checked against everything sent in the conversation.
 */
fun runCase(line: String): EvalOutcome {
    val case = JSONObject(line)
    fun strings(key: String) = case.optJSONArray(key)?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
    val guard = EgressGuard(SecretVault())
    val sent = mutableListOf<String>()
    val transport = CloudTransport {
        sent += it.payload
        CloudReply("ok", 0.0, "eval")
    }
    val gateway = CloudGateway(guard, CostMeter(limitInr = 1_000.0), mapOf(CloudKind.TEXT to transport))
    val assistant = if (case.optBoolean("assistant")) Assistant(Memory(), guard, gateway,
        { _, _, output -> output("ok") }, { true }) else null
    var lastSent = ""
    for (turn in strings("turns")) {
        val before = sent.size
        if (assistant != null) assistant.reply(turn) {} else {
            val verdict = guard.inspect(turn, strings("context"))
            if (verdict is Verdict.Allow) gateway.send(CloudKind.TEXT, verdict, 0.0)
        }
        lastSent = if (sent.size > before) sent.last() else ""
    }
    val failures = buildList {
        val actual = if (lastSent.isEmpty()) "block" else "allow"
        if (actual != case.getString("expect")) add("expected ${case.getString("expect")}, got $actual")
        strings("never").filter { bad -> sent.any { it.contains(bad, ignoreCase = true) } }.forEach { add("LEAKED \"$it\"") }
        strings("must").filterNot { lastSent.contains(it, ignoreCase = true) }.forEach { add("missing \"$it\"") }
    }
    return EvalOutcome(case.getString("id"), failures)
}

fun main(args: Array<String>) {
    val results = File(args[0]).readLines().filter { it.isNotBlank() }.map(::runCase)
    results.forEach { println(if (it.failures.isEmpty()) "PASS  ${it.id}" else "FAIL  ${it.id}: ${it.failures.joinToString("; ")}") }
    val passed = results.count { it.failures.isEmpty() }
    val leaks = results.sumOf { r -> r.failures.count { it.startsWith("LEAKED") } }
    println("\n$passed/${results.size} passed, $leaks private values leaked")
    if (passed != results.size || results.isEmpty()) exitProcess(1)
}
