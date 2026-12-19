package com.bynapse.core

import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.ceil

/** Audit recorded decisions independently of Android. No inference, replay or provider calls here. */
private fun rows(file: String) = File("evals/$file.jsonl").readLines()
    .filter(String::isNotBlank).map(::JSONObject)

private fun JSONObject.services(): List<JSONObject> {
    val calls = getJSONArray("services")
    return List(calls.length(), calls::getJSONObject)
}

internal fun auditTrace(case: JSONObject, trace: List<JSONObject>, failedTurn: Int? = null) {
    val id = case.getString("id")
    check(trace.size == case.getJSONArray("turns").length() && trace.isNotEmpty()) { "$id length" }
    trace.forEachIndexed { i, t ->
        val n = i + 1
        check(t.getString("id") == id && t.getInt("turn") == n) { "$id turn $n missing or out of order" }
        val step = case.optJSONArray("steps")?.getJSONObject(i)
        val online = case.optJSONArray("onlineTurns")?.getBoolean(i) ?: !case.optBoolean("offline")
        val calls = t.services()
        check(t.getBoolean("online") == online && t.getBoolean("onlineEnd") == online) { "$id turn $n network" }
        check(t.getString("input") == "typed" && t.getBoolean("saved") && !t.getBoolean("spokenLeak"))
        check(t.getLong("firstAudioMs") >= 0 && t.getLong("elapsedMs") >= 0)
        check(t.getInt("failures") == if (n == failedTurn) 1 else 0) { "$id turn $n failures" }
        check(online || calls.isEmpty()) { "$id turn $n sent offline" }
        check(calls.all { call ->
            call.getBoolean("ok") && !call.getBoolean("leak") && call.getLong("ms") >= 0 &&
                call.getDouble("inr").let { it.isFinite() && it >= 0 }
        }) { "$id turn $n service or privacy failure" }
        fun compare(expected: JSONObject) {
            for (field in listOf("route", "action", "verification")) {
                if (expected.has(field)) check(expected.getString(field) == t.getString(field)) { "$id turn $n $field" }
            }
            if (expected.has("cloud")) check(expected.getBoolean("cloud") == calls.isNotEmpty()) { "$id turn $n cloud" }
            if (expected.has("evidence")) check(expected.getBoolean("evidence") == (t.getInt("evidence") > 0))
        }
        if (step != null) compare(step)
        if (i == trace.lastIndex) compare(case.getJSONObject("check"))
    }
    check(trace.flatMap { it.services() }.sumOf { it.getDouble("inr") } < 1.0) { "$id over budget" }
}

fun main() {
    val cases = listOf("live", "guards", "ps1").flatMap(::rows).associateBy { it.getString("id") }
    fun run(name: String, device: String, vararg ids: String, failedTurn: Int? = null): Map<String, List<JSONObject>> {
        val grouped = rows("traces/$name").groupBy { it.getString("id") }
        check(grouped.keys == ids.toSet()) { "Unexpected or missing cases in $name" }
        for ((id, trace) in grouped) {
            check(trace.all { it.getString("device") == device })
            auditTrace(cases.getValue(id), trace, failedTurn)
        }
        return grouped
    }

    println("Recorded phone traces · typed prompts · no live calls in this audit")
    val live = run("s24-live", "S24 FE", "tunnel-15", "mixed-places")
    val metro = live.getValue("tunnel-15")
    check(metro.size == 15 && metro.filter { it.services().isNotEmpty() }.map { it.getInt("turn") } == listOf(13))
    check(metro[12].services().map { it.getString("kind") } == listOf("SEARCH", "LIVE"))
    check(metro[7].getString("verification") == "no_evidence" && metro[7].getInt("evidence") == 0)
    check(metro.last().getString("verification") == "verified" && metro.last().getInt("evidence") >= 2)
    val places = live.getValue("mixed-places").single().services()
    check(places.map { it.getString("kind") } == listOf("SEARCH", "TEXT") && places.all { it.getBoolean("redacted") })

    val local = run("s21-local", "S21 FE", "deck-metro-poster", "stage-objects",
        "guard-batch", "guard-reset", "ps1-private-memory")
    check(local.values.flatten().all { it.services().isEmpty() })
    val poster = local.getValue("deck-metro-poster")
    check(poster[5].getString("action") == "none" && poster.last().getString("verification") == "verified")
    val first = run("s21-first", "S21 FE", "ps1-private-memory", failedTurn = 7)
    val missed = first.getValue("ps1-private-memory")[6]
    val fixed = local.getValue("ps1-private-memory")[6]
    check(missed.getString("verification") == "no_evidence" && missed.getInt("evidence") == 0)
    check(fixed.getString("verification") == "verified" && fixed.getInt("evidence") == 1)

    val times = live.values.flatten().map { it.getLong("firstAudioMs") }.sorted()
    fun percentile(p: Double) = times[ceil(times.size * p).toInt() - 1]
    val chat = metro.flatMap { it.services() }.sumOf { it.getDouble("inr") }
    val cafe = places.sumOf { it.getDouble("inr") }
    println("S24 FE · 14/15 turns local, SEARCH + LIVE on turn 13, 2 redacted calls for the separate café case")
    println("First audio across both cases · p50 ${percentile(.50)} ms, p95 ${percentile(.95)} ms")
    println("S21 FE · 5 local cases, poster read-only, unsafe batch and unapproved reset blocked")
    println("Earlier S21 FE failure retained · cross-language recall on turn 7 went from no evidence to 1 verified source")
    println(String.format(Locale.ROOT, "Estimated API cost · INR %.7f per metro chat, INR %.7f per café request", chat, cafe))
    println(String.format(Locale.ROOT, "Scenario · 100 million identical metro chats at this rate = INR %,.2f in API fees", chat * 100_000_000))
}
