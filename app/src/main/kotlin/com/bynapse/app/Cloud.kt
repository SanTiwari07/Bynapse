package com.bynapse.app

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
class Cloud(private val onFirstSound: () -> Unit, private val onSpeaking: (Boolean) -> Unit) {
    @Volatile private var player: PcmPlayer? = null
    @Volatile private var stopped = false
    @Volatile private var answer: CompletableFuture<CloudReply>? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()

    val transports: Map<CloudKind, CloudTransport> = buildMap {
        if (BuildConfig.GEMINI_API_KEY.isNotEmpty()) {
            put(CloudKind.LIVE, CloudTransport { unlessRefused(CloudKind.LIVE) { live(it) } })
            put(CloudKind.TEXT, CloudTransport { unlessRefused(CloudKind.TEXT) { text(it) } })
        }
        val free = FreeSources { call(Request.Builder().url(it).build()) }
        put(CloudKind.SEARCH, CloudTransport { request ->
            warmUp()
            when {
                free.isWeather(request) -> free.weather(request)
                BuildConfig.BRAVE_API_KEY.isNotEmpty() -> brave(request)
                BuildConfig.SERPER_API_KEY.isNotEmpty() -> serper(request)
                BuildConfig.ZENSERP_API_KEY.isNotEmpty() -> zenserp(request)
                else -> free.news(request)
            }
        })
    }
    val searchInr = Rates.searchInr(when {
        BuildConfig.BRAVE_API_KEY.isNotEmpty() -> Rates.BRAVE_PER_QUERY
        BuildConfig.SERPER_API_KEY.isNotEmpty() -> Rates.SERPER_PER_QUERY
        BuildConfig.ZENSERP_API_KEY.isNotEmpty() -> Rates.ZENSERP_PER_QUERY
        else -> 0.0
    })

    /** Stops the sound and the wait, so the next question is not held up. */
    fun hush() {
        player?.hush()
        stopped = true
        answer?.completeExceptionally(IOException("stopped by the user"))
    }

    private fun text(request: CloudRequest) = GeminiText.parse(
        post("https://generativelanguage.googleapis.com/v1beta/models/${Rates.TEXT_MODEL}:generateContent",
            "x-goog-api-key", BuildConfig.GEMINI_API_KEY, GeminiText.body(request)),
    )

    private fun brave(request: CloudRequest): CloudReply {
        val url = "https://api.search.brave.com/res/v1/web/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", request.text.value).addQueryParameter("country", "IN").addQueryParameter("count", "4").build()
        val json = call(Request.Builder().url(url).header("X-Subscription-Token", BuildConfig.BRAVE_API_KEY).build())
        return results(JSONObject(json).optJSONObject("web")?.optJSONArray("results"), "description", "Brave Search")
    }

    private fun zenserp(request: CloudRequest): CloudReply {
        val url = "https://app.zenserp.com/api/v2/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", request.text.value).addQueryParameter("gl", "in").addQueryParameter("num", "5").build()
        val json = call(Request.Builder().url(url).header("apikey", BuildConfig.ZENSERP_API_KEY).build())
        return results(JSONObject(json).optJSONArray("organic"), "description", "Zenserp")
    }

    private fun serper(request: CloudRequest): CloudReply {
        val body = JSONObject().put("q", request.text.value).put("gl", "in").put("num", 4).toString()
        if (NEARBY.containsMatchIn(request.text.value)) {
            val places = JSONObject(post("https://google.serper.dev/places", "X-API-KEY", BuildConfig.SERPER_API_KEY, body)).optJSONArray("places")
            val lines = (0 until minOf(places?.length() ?: 0, 4)).map { places!!.getJSONObject(it) }.map {
                "${it.optString("title")}, ${it.optString("category")}, rated ${it.optString("rating", "unknown")}, ${it.optString("address")}".take(220)
            }
            return CloudReply(lines.joinToString("\n").ifEmpty { "No results found." }, searchInr, "Serper places")
        }
        val root = JSONObject(post("https://google.serper.dev/search", "X-API-KEY", BuildConfig.SERPER_API_KEY, body))
        val quick = root.optJSONObject("answerBox")?.let { it.optString("answer").ifEmpty { it.optString("snippet") } }.orEmpty()
        val found = results(root.optJSONArray("organic"), "snippet", "Serper")
        return CloudReply("$quick\n${found.text}".trim(), searchInr, "Serper")
    }

    private fun results(array: org.json.JSONArray?, field: String, source: String): CloudReply {
        val lines = (0 until (array?.length() ?: 0)).map { array!!.getJSONObject(it) }.map {
            "${it.optString("title")}: ${it.optString(field)}".replace(Regex("<[^>]+>"), "").take(220)
        }
        return CloudReply(lines.joinToString("\n").ifEmpty { "No results found." }, searchInr, source)
    }

    /** One connection to the live voice. Setup carries no user data, so it can be opened before there is a question. */
    private inner class LiveSession : WebSocketListener() {
        val openedAt = System.currentTimeMillis()
        val ready = CompletableFuture<Unit>()
        @Volatile var onMessage: (JSONObject) -> Unit = {}
        @Volatile var onEnd: (Throwable) -> Unit = {}
        private val socket = http.newWebSocket(
            Request.Builder().url(LIVE_URL).header("x-goog-api-key", BuildConfig.GEMINI_API_KEY).build(), this)
        @Volatile var ended = false
            private set

        fun send(text: String) = socket.send(text)
        fun close() { socket.close(1000, null) }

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
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) =
            end(if (code == 1000) IOException("closed") else RefusedException("$code $reason".take(80)))

        private fun end(cause: Throwable) {
            ended = true
            ready.completeExceptionally(cause)
            onEnd(cause)
        }
    }

    @Volatile private var warm: LiveSession? = null

    /** Opens the live voice connection while the user is still talking, which saves about half a second. */
    @Synchronized
    fun warmUp() {
        if (BuildConfig.GEMINI_API_KEY.isEmpty() || isRefused(CloudKind.LIVE)) return
        val old = warm
        if (old != null && !old.ended && System.currentTimeMillis() - old.openedAt < WARM_MS) return
        old?.close()
        warm = LiveSession()
    }

    /** Call when the network goes away: a connection from before a tunnel is dead but does not say so. */
    @Synchronized
    fun coolDown() {
        warm?.close()
        warm = null
        http.connectionPool.evictAll()
    }

    @Synchronized
    private fun takeSession(): LiveSession {
        val ready = warm?.takeIf { !it.ended && System.currentTimeMillis() - it.openedAt < WARM_MS }
        warm = null
        return ready ?: LiveSession()
    }

    /** After a refusal, such as a used-up quota, stop asking for a while instead of slowing every answer down. */
    private val refusedUntil = java.util.concurrent.ConcurrentHashMap<CloudKind, Long>()

    private fun isRefused(kind: CloudKind) = System.currentTimeMillis() < (refusedUntil[kind] ?: 0L)

    /** Each model has its own quota, so the text model can still answer when the live voice has run out. */
    private fun <T> unlessRefused(kind: CloudKind, send: () -> T): T {
        if (isRefused(kind)) throw NotSentException("the cloud model refused a call recently")
        return try { send() } catch (e: RefusedException) {
            refusedUntil[kind] = System.currentTimeMillis() + REFUSED_MS
            throw e
        }
    }

    /** Text in, speech out. The microphone is never streamed. */
    private fun live(request: CloudRequest): CloudReply {
        stopped = false
        val session = takeSession()
        try { session.ready.get(NO_ANSWER_MS, TimeUnit.MILLISECONDS) } catch (e: Exception) {
            session.close()
            throw e.cause as? RefusedException ?: NotSentException("live voice did not connect", e)
        }
        val done = CompletableFuture<CloudReply>().also { answer = it }
        val sound = PcmPlayer(onFirstSound, onSpeaking).also { player = it }
        val transcript = StringBuilder()
        var inputTokens: Int? = null
        var thinkingTokens: Int? = null
        val lastMessage = AtomicLong(System.currentTimeMillis())

        session.onEnd = { done.completeExceptionally(it) }
        session.onMessage = { message ->
            lastMessage.set(System.currentTimeMillis())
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
            if (session.ended || !session.send(GeminiLive.turn(request))) throw NotSentException("live voice did not connect")
            while (true) try {
                return done.get(200, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                // In a tunnel a socket often goes quiet instead of failing.
                val limit = if (sound.seconds > 0) STALLED_MS else NO_ANSWER_MS
                if (System.currentTimeMillis() - lastMessage.get() > limit) throw ExecutionException(IOException("no answer"))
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
        val NEARBY = Regex("""\b(?:near|nearby|restaurants?|cafes?|lunch|dinner|paas)\b|पास|रेस्टोरेंट|कैफे""", RegexOption.IGNORE_CASE)
        const val WARM_MS = 45_000L
        const val REFUSED_MS = 60_000L
        const val STALLED_MS = 1_500L
        const val NO_ANSWER_MS = 4_000L
        const val LIVE_VOICE = "Charon" // male, like the offline voice
    }
}
