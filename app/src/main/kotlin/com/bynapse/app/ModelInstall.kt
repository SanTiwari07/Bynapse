package com.bynapse.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Optional, user-initiated download for the standalone APK. No chat data or API credentials. */
class ModelInstall(private val file: File, private val installed: () -> Unit) {
    private val part = File(file.parentFile, file.name + ".part")
    private val client = OkHttpClient.Builder().followSslRedirects(false)
        .readTimeout(45, TimeUnit.SECONDS).build()
    var message by mutableStateOf("")
        private set
    var running by mutableStateOf(false)
        private set
    var present by mutableStateOf(file.isFile)
        private set
    var resumable by mutableStateOf(part.length() > 0)
        private set
    @Volatile private var paused = false
    @Volatile private var active: Call? = null

    fun pause() {
        paused = true
        active?.cancel()
    }

    fun start() {
        if (running || present) return
        running = true
        paused = false
        message = "Connecting…"
        thread(name = "Gemma download") {
            try {
                if (part.length() > SIZE) check(part.delete())
                val offset = part.length()
                if (file.parentFile!!.usableSpace < SIZE - offset + 128L * 1024 * 1024) {
                    message = "Free up space for Gemma and try again."
                    return@thread
                }
                if (offset < SIZE) transfer(offset)
                if (paused) return@thread
                message = "Checking the model…"
                val digest = MessageDigest.getInstance("SHA-256")
                part.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (!paused) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                if (paused) return@thread
                if (part.length() != SIZE || digest.digest().joinToString("") { "%02x".format(it) } != SHA256) {
                    part.delete()
                    message = "File verification failed. Please download again."
                    return@thread
                }
                check(part.renameTo(file))
                present = true
                installed()
            } catch (_: Exception) {
                message = "Download interrupted. Check your connection and storage, then retry."
            } finally {
                active = null
                resumable = part.length() > 0
                if (paused) message = "Download paused."
                running = false
            }
        }
    }

    private fun transfer(offset: Long) {
        val request = Request.Builder().url(URL).header("Accept-Encoding", "identity")
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
        val call = client.newCall(request)
        active = call
        if (paused) return
        call.execute().use { response ->
            val append = response.code == 206
            if (append) check(response.header("Content-Range") == "bytes $offset-${SIZE - 1}/$SIZE")
            else check(response.code == 200)
            var size = if (append) offset else 0L
            val body = checkNotNull(response.body)
            check(body.contentLength() in listOf(-1L, SIZE - size))
            val input = body.byteStream()
            java.io.FileOutputStream(part, append).use { output ->
                val buffer = ByteArray(128 * 1024)
                while (!paused && size < SIZE) {
                    val count = input.read(buffer)
                    if (count < 0) throw IOException("Incomplete model")
                    check(size + count <= SIZE)
                    output.write(buffer, 0, count)
                    size += count
                    message = "Downloading Gemma · ${size * 100 / SIZE}%"
                }
            }
        }
    }

    private companion object {
        const val SIZE = 2_481_831_936L
        const val SHA256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"
        const val URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/" +
            "resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm"
    }
}
