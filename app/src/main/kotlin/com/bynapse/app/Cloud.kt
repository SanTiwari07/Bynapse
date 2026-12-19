package com.bynapse.app

import android.content.Context
import android.util.Base64
import com.bynapse.core.CloudKind
import com.bynapse.core.CloudReply
import com.bynapse.core.CloudRequest
import com.bynapse.core.CloudTransport
import com.bynapse.core.CutOffException
import com.bynapse.core.GeminiLive
import com.bynapse.core.GeminiText
import com.bynapse.core.NotSentException
import com.bynapse.core.Rates
import com.bynapse.core.RefusedException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/** The real network calls. Only CloudGateway can reach these, because only it can build a CloudRequest. */
class Cloud(context: Context, private val onFirstSound: () -> Unit, private val onSpeaking: (Boolean) -> Unit) {
    @Volatile private var player: PcmPlayer? = null
    @Volatile private var stopped = false
    @Volatile private var answer: CompletableFuture<CloudReply>? = null
    @Volatile private var opening: LiveSession? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).build()

    private val access = DemoAccess(context)
    private val configured = access.configured()
    val transports: Map<CloudKind, CloudTransport> = buildMap {
        if ("GEMINI_API_KEY" in configured) {
            put(CloudKind.LIVE, CloudTransport { unlessRefused(CloudKind.LIVE) { live(it) } })
            put(CloudKind.TEXT, CloudTransport { unlessRefused(CloudKind.TEXT) { text(it) } })
        }
        val free = FreeSources { call(Request.Builder().url(it).build()) }
        put(CloudKind.SEARCH, CloudTransport { request ->
            if (free.isWeather(request)) free.weather(request)
            else unlessRefused(CloudKind.SEARCH) { when {
                "SERPER_API_KEY" in configured -> serper(request)
                "ZENSERP_API_KEY" in configured -> zenserp(request)
                "BRAVE_API_KEY" in configured -> brave(request)
                NEARBY.containsMatchIn(request.text.value) ->
                    throw NotSentException("Place search is unavailable")
                else -> free.news(request)
            } }
        })
    }
    val searchInr = Rates.searchInr(when {
        "SERPER_API_KEY" in configured -> Rates.SERPER_PER_QUERY
        "ZENSERP_API_KEY" in configured -> Rates.ZENSERP_PER_QUERY
        "BRAVE_API_KEY" in configured -> Rates.BRAVE_PER_QUERY
        else -> 0.0
    })

    /** Stops the sound and the wait, so the next question is not held up. */
    fun hush() {
        stopped = true
        player?.hush()
        opening?.cancel()
        answer?.completeExceptionally(IOException("stopped by the user"))
        // Search, text and WebSocket setup can all be in flight before a player exists.
        // This client belongs exclusively to this Buddy's single, serial worker.
        http.dispatcher.cancelAll()
    }

    private fun text(request: CloudRequest) = GeminiText.parse(
        post("https://generativelanguage.googleapis.com/v1beta/models/${Rates.TEXT_MODEL}:generateContent",
            "x-goog-api-key", access.take("GEMINI_API_KEY", CloudKind.TEXT), GeminiText.body(request)),
    )

    private fun brave(request: CloudRequest): CloudReply {
        val url = "https://api.search.brave.com/res/v1/web/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", request.text.value).addQueryParameter("country", "IN").addQueryParameter("count", "4").build()
        val json = call(Request.Builder().url(url).header("X-Subscription-Token", access.take("BRAVE_API_KEY", CloudKind.SEARCH)).build())
        return results(JSONObject(json).optJSONObject("web")?.optJSONArray("results"), "description", "Brave Search")
    }

    private fun zenserp(request: CloudRequest): CloudReply {
        val url = "https://app.zenserp.com/api/v2/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", request.text.value).addQueryParameter("gl", "in").addQueryParameter("num", "5").build()
        val json = call(Request.Builder().url(url).header("apikey", access.take("ZENSERP_API_KEY", CloudKind.SEARCH)).build())
        return results(JSONObject(json).optJSONArray("organic"), "description", "Zenserp")
    }

    private fun serper(request: CloudRequest): CloudReply {
        val body = JSONObject().put("q", request.text.value).put("gl", "in").put("num", 4).toString()
        if (NEARBY.containsMatchIn(request.text.value)) {
            val places = JSONObject(post("https://google.serper.dev/places", "X-API-KEY", access.take("SERPER_API_KEY", CloudKind.SEARCH), body)).optJSONArray("places")
            return placeResults(places, searchInr)
        }
        val root = JSONObject(post("https://google.serper.dev/search", "X-API-KEY", access.take("SERPER_API_KEY", CloudKind.SEARCH), body))
        val quick = root.optJSONObject("answerBox")?.let { it.optString("answer").ifEmpty { it.optString("snippet") } }.orEmpty()
        val found = results(root.optJSONArray("organic"), "snippet", "Serper")
        return if (quick.isBlank()) found else CloudReply(
            listOf(quick, found.text).filterNot { it == NO_RESULTS }.joinToString("\n").trim(), searchInr, "Serper")
    }

    private fun results(array: org.json.JSONArray?, field: String, source: String): CloudReply {
        val lines = (0 until (array?.length() ?: 0)).mapNotNull { index ->
            val item = array?.optJSONObject(index) ?: return@mapNotNull null
            listOf(item.fieldText("title"), item.fieldText(field)).filter { it.isNotEmpty() }
                .joinToString(": ").take(220).ifEmpty { null }
        }
        return CloudReply(lines.joinToString("\n").ifEmpty { NO_RESULTS }, searchInr, source)
    }

    /** One connection to the live voice. Setup carries no user data, so it can be opened before there is a question. */
    private inner class LiveSession : WebSocketListener() {
        val ready = CompletableFuture<Unit>()
        @Volatile var onMessage: (JSONObject) -> Unit = {}
        @Volatile var onEnd: (Throwable) -> Unit = {}
        private val socket = http.newWebSocket(
            Request.Builder().url(LIVE_URL).header("x-goog-api-key", access.take("GEMINI_API_KEY", CloudKind.LIVE)).build(), this)
        @Volatile var ended = false
            private set

        fun send(text: String) = socket.send(text)
        fun close() { socket.close(1000, null) }
        fun cancel() {
            ready.completeExceptionally(IOException("setup cancelled"))
            socket.cancel()
        }

        override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(GeminiLive.setup(LIVE_VOICE)) }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
        override fun onMessage(webSocket: WebSocket, text: String) {
            try {
                val message = JSONObject(text)
                if (message.has("setupComplete")) ready.complete(Unit) else onMessage(message)
            } catch (e: Exception) { end(e) }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            end(if (response?.code in 400..499) RefusedException("HTTP ${response?.code}") else t)
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            end(when {
                reason.contains("quota", true) || reason.contains("rate limit", true) -> RefusedException("quota exhausted")
                code == 1000 || code == 1011 -> IOException("closed")
                else -> RefusedException("WebSocket $code")
            })
        }

        private fun end(cause: Throwable) {
            ended = true
            ready.completeExceptionally(cause)
            onEnd(cause)
        }
    }

    fun coolDown() {
        http.connectionPool.evictAll()
    }

    /** After a refusal, such as a used-up quota, stop asking for a while instead of slowing every answer down. */
    private val refusedUntil = java.util.concurrent.ConcurrentHashMap<CloudKind, Long>()

    private fun isRefused(kind: CloudKind) = System.currentTimeMillis() < (refusedUntil[kind] ?: 0L)

    /** Each model has its own quota, so the text model can still answer when the live voice has run out. */
    private fun <T> unlessRefused(kind: CloudKind, send: () -> T): T {
        if (isRefused(kind)) throw NotSentException("the cloud model refused a call recently")
        return try { send() } catch (e: RefusedException) {
            val quota = e.message == "quota exhausted" || e.message == "HTTP 429"
            refusedUntil[kind] = System.currentTimeMillis() + if (quota) QUOTA_BACKOFF_MS else REFUSED_MS
            throw e
        }
    }

    /** Text in, speech out. The microphone is never streamed. */
    private fun live(request: CloudRequest): CloudReply {
        stopped = false
        val session = LiveSession()
        opening = session
        try {
            if (stopped) session.cancel()
            session.ready.get(NO_ANSWER_MS, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            session.cancel()
            val refusal = e.cause as? RefusedException
            if (refusal != null) throw RefusedException(refusal.message.orEmpty(), payloadSent = false)
            throw NotSentException("live voice did not connect", e)
        } finally {
            opening = null
        }
        val sound = try {
            PcmPlayer(onFirstSound, onSpeaking).also { player = it }
        } catch (e: Exception) {
            session.cancel()
            throw NotSentException("live audio unavailable", e)
        }
        val done = CompletableFuture<CloudReply>().also { answer = it }
        val transcript = StringBuilder()
        var inputTokens: Int? = null
        var thinkingTokens: Int? = null
        val started = System.nanoTime()
        val lastMessage = AtomicLong(started)

        session.onEnd = { done.completeExceptionally(it) }
        session.onMessage = onMessage@{ message ->
            if (done.isDone || stopped) return@onMessage
            lastMessage.set(System.nanoTime())
            message.optJSONObject("usageMetadata")?.let {
                inputTokens = it.optInt("promptTokenCount").takeIf { count -> count > 0 } ?: inputTokens
                thinkingTokens = it.optInt("thoughtsTokenCount").takeIf { count -> count > 0 } ?: thinkingTokens
            }
            message.optJSONObject("serverContent")?.let { content ->
                content.optJSONObject("outputTranscription")?.let { transcript.append(it.optString("text")) }
                val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts")
                for (i in 0 until (parts?.length() ?: 0)) {
                    parts!!.getJSONObject(i).optJSONObject("inlineData")?.let { sound.write(Base64.decode(it.getString("data"), Base64.DEFAULT)) }
                }
                if (content.optBoolean("turnComplete") || sound.seconds > GeminiLive.MAX_SECONDS) {
                    if (sound.seconds == 0.0) error("no audio")
                    done.complete(CloudReply(
                        transcript.toString().trim(), GeminiLive.costInr(request, inputTokens, thinkingTokens, sound.seconds), Rates.LIVE_MODEL, alreadySpoken = true))
                }
            }
        }
        try {
            if (stopped || session.ended || !session.send(GeminiLive.turn(request))) throw NotSentException("live voice did not connect")
            while (true) try {
                return done.get(200, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                // In a tunnel a socket often goes quiet instead of failing.
                val limit = if (sound.seconds > 0) STALLED_MS else NO_ANSWER_MS
                // Metadata and heartbeats must not keep a silent session open indefinitely.
                val now = System.nanoTime()
                val elapsed = TimeUnit.NANOSECONDS.toMillis(now - started)
                val maximum = NO_ANSWER_MS + (GeminiLive.MAX_SECONDS * 1000).toLong() + STALLED_MS
                if (TimeUnit.NANOSECONDS.toMillis(now - lastMessage.get()) > limit ||
                    elapsed > maximum || (sound.seconds == 0.0 && elapsed > NO_ANSWER_MS))
                    throw ExecutionException(IOException("no answer"))
            }
        } catch (e: ExecutionException) {
            // Let the words that did arrive play out, then the phone says the rest.
            if (!stopped && sound.seconds > 0 && transcript.isNotBlank()) throw CutOffException(transcript.toString().trim())
            sound.hush()
            throw e.cause ?: e
        } catch (e: Exception) {
            sound.hush()
            throw e
        } finally {
            answer = null
            sound.finish()
            session.close()
        }
    }

    private fun post(url: String, header: String, key: String, body: String) =
        call(Request.Builder().url(url).header(header, key).post(body.toRequestBody("application/json".toMediaType())).build())

    private fun call(request: Request): String = try {
        http.newCall(request).execute().use { response ->
            if (response.code in 400..499) throw RefusedException("HTTP ${response.code}")
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body!!.string()
        }
    } catch (e: UnknownHostException) { throw NotSentException("no network", e)
    } catch (e: ConnectException) { throw NotSentException("no network", e)
    } catch (e: NoRouteToHostException) { throw NotSentException("no network", e) }

    private companion object {
        const val LIVE_URL = "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val NEARBY = Regex("""\b(?:near|nearby|restaurants?|caf[eé]s?|lunch|dinner|paas)\b|पास|रेस्टोरेंट|कैफे""", RegexOption.IGNORE_CASE)
        const val REFUSED_MS = 60_000L
        const val QUOTA_BACKOFF_MS = 15 * 60_000L
        const val STALLED_MS = 1_500L
        const val NO_ANSWER_MS = 4_000L
        const val LIVE_VOICE = "Charon" // male, like the offline voice
    }
}

private const val NO_RESULTS = "No results found."
private val htmlTag = Regex("<[^>]+>")
private val spaces = Regex("""\s+""")

private fun JSONObject.fieldText(name: String): String =
    if (isNull(name)) "" else optString(name).replace(htmlTag, "").replace(spaces, " ").trim()

/** Keep names and rows together. Empty or malformed provider entries are not evidence. */
internal fun placeResults(places: org.json.JSONArray?, cost: Double): CloudReply {
    val entries = linkedMapOf<String, String>()
    if (places != null) for (i in 0 until places.length()) {
        val item = places.optJSONObject(i) ?: continue
        if (item.opt("title") !is String) continue
        val title = item.fieldText("title").take(130)
        if (title.none(Char::isLetterOrDigit) || title.equals("null", true)) continue
        val rating = item.optDouble("rating").takeIf { it in 0.0..5.0 }?.toString() ?: "unknown"
        val details = listOf(title, item.fieldText("category"), "rated $rating", item.fieldText("address"))
        entries.putIfAbsent(title, details.filter { it.isNotEmpty() }.joinToString(", ").take(220))
        if (entries.size == 4) break
    }
    return CloudReply(entries.values.joinToString("\n").ifEmpty { NO_RESULTS }, cost, "Serper places",
        verifiedPlaces = entries.keys.toList())
}
