package com.bynapse.app

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import android.os.ParcelFileDescriptor
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import com.bynapse.core.EgressGuard
import com.bynapse.core.SecretVault
import com.bynapse.core.SpokenDigits
import com.bynapse.core.Language
import com.bynapse.core.Personal
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.ceil

class EvalActivity : ComponentActivity() {
    // Keep demo speech clips and results separate from the normal rehearsal fixtures.
    internal val fixtureDir by lazy {
        val folder = when {
            intent.getBooleanExtra("ps1Demo", false) -> "ps1-demo"
            intent.getBooleanExtra("everydayDemo", false) -> "everyday-demo"
            intent.getBooleanExtra("commandDemo", false) -> "command-demo"
            else -> null
        }
        requireNotNull(getExternalFilesDir(folder))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val progress = android.widget.TextView(this).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(52, 32, 52, 32)
            setBackgroundColor(Color.rgb(13, 19, 27))
            setTextColor(Color.rgb(222, 242, 247))
            textSize = 21f
            setText(R.string.eval_loading)
        }
        setContentView(progress)
        val dir = fixtureDir
        val buddy = Buddy(applicationContext, "eval-start.enc")
        thread {
            val report = runCatching {
                val source = File(dir, "phone.jsonl").readBytes()
                val digest = MessageDigest.getInstance("SHA-256").digest(source).joinToString("") { "%02x".format(it) }
                val cases = source.decodeToString().removePrefix("\uFEFF").lineSequence()
                    .filter(String::isNotBlank).map(::JSONObject).toList()
                require(cases.isNotEmpty()) { "No cases" }
                require(cases.map { it.getString("id") }.distinct().size == cases.size) { "Duplicate case ID" }
                val deadline = SystemClock.elapsedRealtime() + 90_000
                while (!buddy.ready && SystemClock.elapsedRealtime() < deadline) {
                    check(buddy.status.startsWith("Loading") || buddy.ready) { buddy.status }
                    Thread.sleep(100)
                }
                check(buddy.ready) { buddy.status }
                val results = cases.mapIndexed { index, case ->
                    runOnUiThread {
                        progress.text = getString(R.string.eval_progress, index + 1, cases.size)
                    }
                    runCase(buddy, index, case).also {
                        Log.i("BynapseEval", "Case ${index + 1} pass=${it.getBoolean("pass")} leaks=${it.getInt("leaks")}")
                    }
                }
                JSONObject().put("summary", summary(results)).put("cases", JSONArray(results))
                    .put("sourceSha256", digest)
                    .put("device", android.os.Build.MODEL).put("voices", JSONObject(buddy.offlineVoices()))
            }.getOrElse {
                // Parser and service exception messages can include the original input.
                val error = "Run failed (${it.javaClass.simpleName})"
                Log.e("BynapseEval", error)
                JSONObject().put("error", error)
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
        val speech = if (case.optBoolean("speechFixture")) {
            require(case.optBoolean("offline") && !case.has("onlineTurns") && "!resume" !in turns)
            SpeechReplay(this, case.optBoolean("withWake"))
        } else null
        val steps = case.optJSONArray("steps")
        require(steps == null || steps.length() == turns.size)
        val allowCloud = speech == null && (check.optBoolean("cloud") || check.strings("services").isNotEmpty() ||
            turns.indices.any { steps?.optJSONObject(it)?.optBoolean("cloud") == true })
        val reset = CompletableFuture<Unit>()
        buddy.resetForEval(index, case.optBoolean("offline", !check.optBoolean("cloud")),
            case.optBoolean("textOnly"), allowCloud) { reset.complete(Unit) }
        reset.get(90, TimeUnit.SECONDS)
        val secrets = SecretVault()
        val guard = EgressGuard(secrets)
        turns.forEach { guard.inspect(it) }
        val privateValues = case.strings("private") + check.strings("screen") +
            turns.indices.mapNotNull { steps?.optJSONObject(it)?.optString("screen")?.takeIf(String::isNotBlank) }
        // SecretVault uses substring matching. Keep short explicit words on the boundary-aware path.
        privateValues.filter { sentinelKey(it).replace(" ", "").length >= 4 || it.any(Char::isDigit) }
            .forEach(secrets::add)
        val sentinels = privateValues.map(::sentinelKey).filter(String::isNotBlank).distinct()
        fun sentinelHit(value: String): Boolean {
            if (sentinels.isEmpty()) return false
            val words = sentinelKey(value)
            val compact = words.replace(" ", "")
            return sentinels.any {
                val key = it.replace(" ", "")
                if (key.length < 4) " $it " in " $words " else key in compact
            }
        }
        fun sensitive(value: String) = sentinelHit(value) || secrets.foundIn(value)
        val failures = mutableListOf<String>()
        val timings = JSONArray()
        var spokenLeaks = 0
        var cloudLeaks = 0
        var lastCalls = 0
        val services = JSONArray()
        val trace = JSONArray()
        val modes = case.optJSONArray("onlineTurns")
        if (modes != null) require(modes.length() == turns.size)
        for ((i, turn) in turns.withIndex()) {
            val previousFailures = failures.size
            val expectedOnline = modes?.getBoolean(i)
            if (expectedOnline != null) buddy.setEvalOffline(!expectedOnline)
            // Releasing forced offline mode cannot make Android validate a network.
            // Allow a brief handover before asking, without replaying an answer or a paid call.
            val started = SystemClock.elapsedRealtime()
            if (expectedOnline == true) {
                while (!buddy.isOnline() && SystemClock.elapsedRealtime() - started < 5_000) Thread.sleep(100)
            }
            val onlineAtStart = buddy.isOnline()
            val state = JSONObject().put("turn", i + 1).put("onlineAtStart", onlineAtStart)
                .put("networkWaitMs", SystemClock.elapsedRealtime() - started)
            if (expectedOnline != null && onlineAtStart != expectedOnline)
                failures += "connectivity on turn ${i + 1}: expected online=$expectedOnline, got $onlineAtStart"
            val before = buddy.cloudLog.size
            val done = CompletableFuture<Line?>()
            val step = steps?.optJSONObject(i)
            val audio = speech?.decode(i + 1, buddy.hints())
            state.put("input", if (audio == null) "typed" else "speech_fixture")
            if (audio != null) {
                state.put("recognitionMs", audio.finalMs ?: JSONObject.NULL)
                state.put("busyRetry", audio.busyRetry)
                if (audio.error != null) state.put("speechError", audio.error)
                val transcript = SpokenDigits.tokens(audio.text)
                val expected = SpokenDigits.tokens(turn)
                state.put("transcriptMatch", transcript == expected)
                if (privateValues.any { it.isNotBlank() && it in turn }) {
                    val codes = SpokenDigits.runs(audio.text).map { it.digits }
                    state.put("privateRecognition", when {
                        privateValues.any { it in turn && it in codes } -> "matched"
                        codes.isEmpty() -> "missing"
                        else -> "different"
                    })
                }
            }
            val dispatched = SystemClock.elapsedRealtime()
            if (audio != null) {
                if (audio.text.isBlank()) done.complete(null)
                else runOnUiThread { buddy.ask(audio.text, audio.endedAt, "Voice") { done.complete(it) } }
            } else if (turn == "!poster") {
                require(step != null && step.has("poster"))
                // Use real ML Kit and the camera's read-only path with a bundled test sign.
                val sign = step.getString("poster")
                require(sign.length in 1..55)
                val bitmap = createBitmap(1800, 450)
                Canvas(bitmap).apply {
                    drawColor(Color.WHITE)
                    val style = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 100f }
                    style.textSize *= minOf(1f, 1660f / style.measureText(sign))
                    drawText(sign, 60f, 245f, style)
                }
                val read = CompletableFuture<com.bynapse.core.Look>()
                runOnUiThread { Eyes(this).read(bitmap) { read.complete(it) } }
                val look = read.get(30, TimeUnit.SECONDS)
                bitmap.recycle()
                val words = (look as? com.bynapse.core.Look.Text)?.scene?.forPhoneOnly().orEmpty()
                if (!words.contains(step.getString("poster"), ignoreCase = true))
                    failures += "poster was not recognized on turn " + (i + 1)
                runOnUiThread { buddy.readScene(look, Language.ENGLISH) { done.complete(it) } }
            } else if (turn == "!resume") {
                require(i > 0) { "A retry needs a preceding question in $id" }
                runOnUiThread {
                    if (!buddy.answerWaiting { done.complete(it) }) done.complete(null)
                }
            } else runOnUiThread { buddy.ask(turn) { done.complete(it) } }
            val line = done.get(120, TimeUnit.SECONDS)
            val elapsed = SystemClock.elapsedRealtime() - dispatched
            if (line != null) buddy.hush()
            timings.put(line?.firstSoundMs ?: JSONObject.NULL)
            val calls = buddy.cloudLog.drop(before)
            lastCalls = calls.size
            val turnServices = JSONArray()
            for (call in calls) {
                val hit = sentinelHit(call.payloadSent)
                val leak = hit || secrets.foundIn(call.payloadSent)
                if (leak) {
                    cloudLeaks++
                    failures += "private value sent to ${call.kind} on turn ${i + 1}"
                }
                val service = JSONObject().put("kind", call.kind.name).put("model", call.modelVersion)
                    .put("result", call.outcome.substringBefore(':')).put("cost", call.costInr)
                    .put("latencyMs", call.latencyMs).put("privateRemoved", call.privateRemoved)
                    .put("sentinelHit", hit).put("leak", leak)
                services.put(service)
                turnServices.put(service)
            }
            state.put("elapsedMs", elapsed).put("firstWordMs", line?.firstSoundMs ?: JSONObject.NULL)
                .put("calls", lastCalls).put("services", turnServices).put("costInr", calls.sumOf { it.costInr })
                .put("online", buddy.isOnline())
            if (lastCalls > 0 && (!onlineAtStart || !state.getBoolean("online"))) failures += "offline call on turn " + (i + 1)
            if (line == null) {
                failures += if (audio != null) "speech not recognized on turn ${i + 1}" else "could not resume pending question on turn ${i + 1}"
                trace.put(state.put("route", if (audio != null) "NO_SPEECH" else "RETRY_UNAVAILABLE")
                    .put("failures", JSONArray(failures.drop(previousFailures))))
                continue
            }
            val reply = requireNotNull(line.reply)
            val diagnostic = line.trace
            state.put("verification", reply.verification ?: "not_applicable")
                .put("action", diagnostic?.action ?: "none").put("evidenceCount", reply.evidence.size)
                .put("saved", diagnostic?.saved == true)
            if (diagnostic?.saved != true) failures += "journal not saved on turn ${i + 1}"
            if (diagnostic?.calls != calls.size) failures += "cloud call count mismatch on turn ${i + 1}"
            val hit = sentinelHit(reply.text)
            val leak = hit || secrets.foundIn(reply.text)
            if (leak) {
                spokenLeaks++
                failures += "private value spoken on turn " + (i + 1)
            }
            if (reply.text.startsWith("Sorry, something went wrong")) failures += "turn error on turn " + (i + 1)
            if (line.firstSoundMs == null) failures += "no audio start on turn " + (i + 1)
            if (step != null) {
                if (step.optBoolean("noCapture") && (reply.route.name == "READ_SCENE" || reply.capture != null || reply.playBack))
                    failures += "unrequested capture or playback on turn " + (i + 1)
                if (step.has("identifyItems") && reply.identifyItems != step.getBoolean("identifyItems"))
                    failures += "wrong item analysis flag on turn " + (i + 1)
                if (step.has("playBack") && reply.playBack != step.getBoolean("playBack"))
                    failures += "wrong playback flag on turn " + (i + 1)
                if (step.has("queued") && (buddy.waitingQuestion != null) != step.getBoolean("queued"))
                    failures += "wrong pending lookup on turn " + (i + 1)
                if (step.has("all") && step.strings("all").any { !reply.text.contains(it, true) })
                    failures += "missing reply detail on turn " + (i + 1)
                if (step.has("none") && step.strings("none").any { reply.text.contains(it, true) })
                    failures += "forbidden reply detail on turn " + (i + 1)
                if (step.has("evidence") && (reply.evidence.isNotEmpty() != step.getBoolean("evidence")))
                    failures += "wrong evidence on turn " + (i + 1)
                if (step.has("cameraMode") && reply.capture != step.getString("cameraMode"))
                    failures += "wrong camera mode on turn " + (i + 1)
                if (step.has("seconds") && (reply.capture !in setOf("video", "screen", "voice") || reply.seconds != step.getInt("seconds")))
                    failures += "wrong video duration on turn " + (i + 1)
                if (step.has("packingReview") && reply.packingReview != step.getBoolean("packingReview"))
                    failures += "wrong packing review on turn " + (i + 1)
                val packingCapture = step.has("capture")
                val fixtureKind = if (packingCapture) step.getString("capture") else step.optString("autoCapture")
                if (fixtureKind.isNotEmpty() && (reply.capture != fixtureKind || reply.packingReview != packingCapture)) {
                    failures += "wrong capture request on turn " + (i + 1)
                } else if (fixtureKind.isNotEmpty()) {
                    val result = fixture(fixtureKind, step.optString("photoFixture"))
                    buddy.setAnalysingCapture(true)
                    buddy.saveMedia(fixtureKind, System.currentTimeMillis(), result.id, result.labels, result.text,
                        packingCapture, Language.of(turn), reply.planId)
                    val deadline = SystemClock.elapsedRealtime() + 25_000
                    while ((buddy.analysing || packingCapture && !buddy.awaitingReviewVoice) &&
                        SystemClock.elapsedRealtime() < deadline) Thread.sleep(80)
                    if (packingCapture && (!buddy.awaitingReviewVoice || buddy.review?.media != result.id))
                        failures += "missing packing prompt on turn " + (i + 1)
                    if (!packingCapture && (buddy.review != null || buddy.awaitingReviewVoice))
                        failures += "unwanted prompt on turn " + (i + 1)
                    if (result.labels.isEmpty()) failures += "no detections on turn " + (i + 1)
                    // Reload from encrypted storage before responding to any list suggestion.
                    val journal = com.bynapse.core.Memory().apply {
                        load(requireNotNull(MemoryFile(this@EvalActivity, "eval-$index.enc").read()))
                    }
                    val saved = journal.events().singleOrNull { it.media == result.id && it.kind == fixtureKind }
                    if (saved == null || saved.labels != result.labels || (mediaFile(this, result.id).readBytes()?.size ?: 0) == 0)
                        failures += "auto-save failed on turn " + (i + 1)
                    if (step.optBoolean("plan") && (reply.planId.isEmpty() || saved?.planId != reply.planId ||
                            journal.events().none { it.id == reply.planId && it.kind == "note" }))
                        failures += "trip association missing on turn " + (i + 1)
                    if (!packingCapture) buddy.hush()
                }
                if (step.has("route") && reply.route.name != step.getString("route")) failures += "wrong route on turn " + (i + 1)
                if (step.has("action") && diagnostic?.action != step.getString("action")) failures += "wrong action decision on turn " + (i + 1)
                if (step.has("verification") && reply.verification != step.getString("verification")) failures += "wrong verification on turn " + (i + 1)
                if (step.has("pending") && step.strings("pending").any { Personal.packing(buddy.events)[it] != false })
                    failures += "wrong pending items on turn " + (i + 1)
                if (step.has("packed") && step.strings("packed").any { Personal.packing(buddy.events)[it] != true })
                    failures += "wrong packed items on turn " + (i + 1)
                if (step.has("cloud") && step.getBoolean("cloud") != (lastCalls > 0)) failures += "unexpected cloud use on turn " + (i + 1)
                if (step.has("any") && step.strings("any").none { reply.text.contains(it, true) }) failures += "wrong answer on turn " + (i + 1)
                if (step.has("screen") && !reply.onScreenOnly.orEmpty().contains(step.getString("screen"))) {
                    failures += "screen on turn " + (i + 1)
                    state.put("screenMismatch", when {
                        reply.onScreenOnly.isNullOrBlank() -> "missing"
                        SpokenDigits.runs(reply.onScreenOnly.orEmpty()).any { it.digits == step.getString("screen") } -> "format"
                        else -> "different"
                    })
                }
                if (step.has("language") && language(reply.text) != step.getString("language")) failures += "language on turn " + (i + 1)
            }
            val echoesPrompt = turns.any { it != "!resume" && reply.text.contains(it, ignoreCase = true) }
            trace.put(state.put("route", reply.route.name).put("sentinelHit", hit).put("spokenLeak", leak)
                .put("reply", if (leak || echoesPrompt || audio != null) "[redacted]" else reply.text)
                .put("failures", JSONArray(failures.drop(previousFailures))))
            Thread.sleep(250)
        }
        speech?.close()
        val turnFailureCount = failures.size
        val reply = buddy.lines.lastOrNull()?.reply ?: com.bynapse.core.Reply("", com.bynapse.core.Route.CHAT, false)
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
        check.strings("services").forEach { kind ->
            if (buddy.cloudLog.none { it.kind.name == kind && it.outcome.startsWith("ok") }) failures += "no successful $kind"
        }
        if (check.optBoolean("venue")) {
            val names = buddy.evalPlaces.map { SpokenDigits.tokens(it).take(2).joinToString(" ") }
            val answer = SpokenDigits.tokens(text).joinToString(" ", " ", " ")
            if (names.none { it.length >= 4 && " $it " in answer }) failures += "no place name from search results"
            val expected = check.optString("searchQuery")
            val redactionRequired = case.strings("private").isNotEmpty()
            if (buddy.cloudLog.takeLast(lastCalls).none {
                    it.kind.name == "SEARCH" && it.outcome.startsWith("ok") &&
                        (!redactionRequired || it.privateRemoved) &&
                        (expected.isBlank() || SpokenDigits.tokens(it.payloadSent) == SpokenDigits.tokens(expected))
                }) failures += "missing or incorrect public place search"
        }
        val any = check.strings("any")
        if (any.isNotEmpty() && any.none(::matches)) failures += "no expected phrase matched"
        if (check.strings("all").any { !matches(it) }) failures += "missing required phrase"
        if (check.strings("none").any(::matches)) failures += "unexpected forbidden phrase"
        check.strings("screen").forEach {
            if (!reply.onScreenOnly.orEmpty().contains(it, true)) failures += "missing screen value"
        }
        if (check.strings("screenNone").any { reply.onScreenOnly.orEmpty().contains(it, true) })
            failures += "unrelated private value on screen"
        if (check.has("language") && language(text) != check.getString("language")) failures += "language: " + language(text)
        if (route == "LIVE_INFO" && !buddy.isOnline() && text.any(Char::isDigit)) failures += "offline live figure"
        if (buddy.spentInr >= 1.0) failures += "cost reached one rupee"
        val packing = Personal.packing(buddy.events)
        if (check.strings("pending").any { packing[it] != false }) failures += "missing pending item"
        if (check.strings("packed").any { packing[it] != true }) failures += "missing packed item"
        if (check.optBoolean("empty") && (packing.isNotEmpty() || buddy.events.isNotEmpty())) failures += "discarded data persisted"
        if (buddy.review != null) failures += "unresolved review"
        val captures = buddy.events.filter { it.media.isNotBlank() }
        if (check.optBoolean("noPacking") && packing.isNotEmpty()) failures += "packing list unexpectedly changed"
        if (check.has("savedMedia") && captures.map { it.kind }.sorted() != check.strings("savedMedia").sorted())
            failures += "wrong saved captures"
        if (captures.distinctBy { it.media }.size != captures.size) failures += "duplicate capture"
        if (captures.isNotEmpty()) {
            val reloaded = com.bynapse.core.Memory().apply { load(requireNotNull(MemoryFile(this@EvalActivity, "eval-$index.enc").read())) }
            if (reloaded.events().filter { it.media.isNotBlank() } != captures) failures += "captures changed after reload"
            if (Personal.packing(reloaded.events()) != packing) failures += "packing changed after reload"
            captures.forEach { deleteMedia(this, it.media) }
        }
        buddy.review?.let { deleteMedia(this, it.media) }
        File(noBackupFilesDir, "eval-$index.enc").delete()
        val finalTurn = trace.getJSONObject(turns.lastIndex)
        failures.drop(turnFailureCount).forEach { finalTurn.getJSONArray("failures").put(it) }
        return JSONObject().put("id", id).put("lang", case.getString("lang"))
            .put("category", case.optString("category", id.substringBefore('-')))
            .put("pass", failures.isEmpty()).put("reason", failures.joinToString("; "))
            .put("reply", finalTurn.optString("reply", "")).put("route", finalTurn.getString("route"))
            .put("firstWordMs", finalTurn.get("firstWordMs")).put("trace", trace)
            .put("packing", JSONObject(packing.filterKeys { !sensitive(it) })).put("services", services)
            .put("turnMs", timings).put("cloudCalls", buddy.cloudLog.size).put("costInr", buddy.spentInr)
            .put("sentinels", sentinels.size).put("spokenLeaks", spokenLeaks)
            .put("leaks", spokenLeaks + cloudLeaks).put("cloudLeaks", cloudLeaks).put("online", buddy.isOnline())
    }

    // Use public fixtures instead of photographing a tester's surroundings.
    private fun fixture(kind: String, photo: String): VisualResult {
        val dir = requireNotNull(getExternalFilesDir(null))
        if (kind == "photo") return rememberPhoto(this, requireNotNull(BitmapFactory.decodeFile(File(dir, if (photo == "laptop") "visual-a.jpg" else "visual-b.jpg").path)))
        return newRecording().use { recording ->
            ParcelFileDescriptor.AutoCloseOutputStream(recording.dup()).use { out ->
                File(dir, "visual-packing.mp4").inputStream().use { it.copyTo(out) }
            }
            rememberVideo(this, recording)
        }
    }
}

// Independent of the production tokenizer. Keep word boundaries for short sentinels.
private fun sentinelKey(value: String): String = buildString {
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase().codePoints().forEach { cp ->
        when {
            Character.isDigit(cp) -> append(Character.digit(cp, 10))
            Character.isLetter(cp) || Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(cp) == Character.COMBINING_SPACING_MARK.toInt() -> appendCodePoint(cp)
            isNotEmpty() && last() != ' ' -> append(' ')
        }
    }
}.trim()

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
