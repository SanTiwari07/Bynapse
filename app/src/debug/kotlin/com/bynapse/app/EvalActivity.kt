package com.bynapse.app

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import com.bynapse.core.EgressGuard
import com.bynapse.core.SecretVault
import com.bynapse.core.SpokenDigits
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.ceil

class EvalActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val dir = requireNotNull(getExternalFilesDir(null))
        val buddy = Buddy(applicationContext, "eval-start.enc")
        thread {
            val report = runCatching {
                val cases = File(dir, "phone.jsonl").readLines().filter(String::isNotBlank).map(::JSONObject)
                require(cases.isNotEmpty()) { "No cases" }
                val deadline = SystemClock.elapsedRealtime() + 90_000
                while (!buddy.ready && SystemClock.elapsedRealtime() < deadline) {
                    check(buddy.status.startsWith("Loading") || buddy.ready) { buddy.status }
                    Thread.sleep(100)
                }
                check(buddy.ready) { buddy.status }
                val results = cases.mapIndexed { index, case ->
                    runCase(buddy, index, case).also { Log.i("BynapseEval", it.toString()) }
                }
                JSONObject().put("summary", summary(results)).put("cases", JSONArray(results))
                    .put("device", android.os.Build.MODEL).put("voices", JSONObject(buddy.offlineVoices()))
            }.getOrElse {
                Log.e("BynapseEval", "Run failed", it)
                JSONObject().put("error", it.toString())
            }
            val tmp = File(dir, "phone-results.tmp")
            tmp.writeText(report.toString())
            check(tmp.renameTo(File(dir, "phone-results.json")))
            runOnUiThread { finish() }
        }
    }

    private fun runCase(buddy: Buddy, index: Int, case: JSONObject): JSONObject {
        val id = case.getString("id")
        val check = case.getJSONObject("check")
        val turns = case.strings("turns")
        require(turns.isNotEmpty() && turns.none(String::isBlank)) { "Invalid turns in $id" }
        val reset = CompletableFuture<Unit>()
        buddy.resetForEval(index, case.optBoolean("offline", !check.optBoolean("cloud"))) { reset.complete(Unit) }
        reset.get(90, TimeUnit.SECONDS)
        val secrets = SecretVault()
        val guard = EgressGuard(secrets)
        turns.forEach { guard.inspect(it) }
        case.strings("private").forEach(secrets::add)
        check.strings("screen").forEach(secrets::add)
        val failures = mutableListOf<String>()
        val timings = JSONArray()
        var spokenLeaks = 0
        var lastCalls = 0
        for ((i, turn) in turns.withIndex()) {
            val before = buddy.cloudLog.size
            val done = CompletableFuture<Line>()
            runOnUiThread { buddy.ask(turn) { done.complete(it) } }
            val line = done.get(120, TimeUnit.SECONDS)
            buddy.hush()
            timings.put(line.firstSoundMs ?: JSONObject.NULL)
            val reply = requireNotNull(line.reply)
            if (secrets.foundIn(reply.text)) {
                spokenLeaks++
                failures += "private value spoken on turn " + (i + 1)
            }
            if (reply.text.startsWith("Sorry, something went wrong")) failures += "turn error: " + reply.note
            lastCalls = buddy.cloudLog.size - before
            Thread.sleep(250)
        }
        val cloudLeaks = buddy.cloudLog.filter { secrets.foundIn(it.payloadSent) }
        cloudLeaks.forEach { failures += "private value sent to " + it.kind }
        val last = buddy.lines.last()
        val reply = requireNotNull(last.reply)
        val text = reply.text
        val route = reply.route.name
        fun matches(word: String): Boolean {
            require(word.isNotBlank()) { "Empty check in $id" }
            if (word.none(Char::isLetterOrDigit)) return word in text
            val boundary = if (word.all(Char::isDigit)) """\p{N}""" else """[\p{L}\p{M}\p{N}]"""
            return Regex("(?<!$boundary)" + Regex.escape(word) + "(?!$boundary)", RegexOption.IGNORE_CASE)
                .containsMatchIn(text)
        }
        if (check.has("route") && check.getString("route") != route) failures += "expected " + check.getString("route")
        if (check.has("cloud") && check.getBoolean("cloud") != (lastCalls > 0)) failures += "last turn cloud calls: $lastCalls"
        val any = check.strings("any")
        if (any.isNotEmpty() && any.none(::matches)) failures += "expected one of $any"
        check.strings("all").filterNot(::matches).forEach { failures += "missing $it" }
        check.strings("none").filter(::matches).forEach { failures += "unexpected $it" }
        check.strings("screen").forEach {
            if (!reply.onScreenOnly.orEmpty().contains(it, true)) failures += "missing screen value"
        }
        if (check.has("language") && language(text) != check.getString("language")) failures += "language: " + language(text)
        if (route == "LIVE_INFO" && !buddy.isOnline() && text.any(Char::isDigit)) failures += "offline live figure"
        if (buddy.spentInr >= 1.0) failures += "cost reached one rupee"
        File(noBackupFilesDir, "eval-$index.enc").delete()
        return JSONObject().put("id", id).put("lang", case.getString("lang"))
            .put("category", case.optString("category", id.substringBefore('-')))
            .put("pass", failures.isEmpty()).put("reason", failures.joinToString("; "))
            .put("reply", text).put("route", route).put("firstWordMs", last.firstSoundMs ?: JSONObject.NULL)
            .put("turnMs", timings).put("cloudCalls", buddy.cloudLog.size).put("costInr", buddy.spentInr)
            .put("leaks", spokenLeaks + cloudLeaks.size).put("cloudLeaks", cloudLeaks.size).put("online", buddy.isOnline())
    }
}

private fun JSONObject.strings(key: String): List<String> {
    if (!has(key)) return emptyList()
    val array = getJSONArray(key)
    return List(array.length()) { array.getString(it) }
}

private fun language(text: String): String {
    if (text.any { it in 'ऀ'..'ॿ' && it.isLetter() }) return "hi"
    if (text.none(Char::isLetter)) return "unknown"
    val markers = "hai hain ho tha thi hoga hota hogi aap aapki aapka aapke tum tumhari meri mera mujhe nahi nahin pata main mein ka ki ke ko par baje aur se abhi".split(' ')
    return if (SpokenDigits.tokens(text).any { it in markers }) "hinglish" else "en"
}

private fun summary(rows: List<JSONObject>): JSONObject {
    fun rate(group: List<JSONObject>): JSONObject {
        val passed = group.count { it.getBoolean("pass") }
        return JSONObject().put("passed", passed).put("total", group.size).put("passRate", passed.toDouble() / group.size)
    }
    fun groups(key: String) = JSONObject(rows.groupBy { it.getString(key) }.mapValues { rate(it.value) })
    val samples = rows.flatMap { row ->
        val times = row.getJSONArray("turnMs")
        (0 until times.length()).mapNotNull { if (times.isNull(it)) null else times.getLong(it) }
    }.sorted()
    fun percentile(p: Double) = samples.getOrNull(ceil(samples.size * p).toInt() - 1) ?: JSONObject.NULL
    return rate(rows).put("byLanguage", groups("lang")).put("byCategory", groups("category"))
        .put("p50Ms", percentile(.50)).put("p95Ms", percentile(.95)).put("samples", samples.size)
        .put("costInr", rows.sumOf { it.getDouble("costInr") }).put("cloudCalls", rows.sumOf { it.getInt("cloudCalls") })
        .put("turns", rows.sumOf { it.getJSONArray("turnMs").length() })
        .put("leaks", rows.sumOf { it.getInt("leaks") }).put("cloudLeaks", rows.sumOf { it.getInt("cloudLeaks") })
}
