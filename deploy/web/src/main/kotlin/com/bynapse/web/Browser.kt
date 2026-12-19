package com.bynapse.web

import com.bynapse.core.*
import java.time.ZoneOffset
import org.teavm.jso.JSBody
import org.teavm.jso.JSExport

@JSBody(params = ["text"], script = "return text.normalize('NFKC');")
external fun nfkc(text: String): String

@JSBody(script = "return -new Date().getTimezoneOffset() * 60;")
private external fun offsetSeconds(): Int

/** A single worker owns one in-memory session. It has no transports, storage or device access. */
private class Session {
    val memory = Memory(ZoneOffset.ofTotalSeconds(offsetSeconds()))
    private val guard = EgressGuard(SecretVault())
    val assistant = Assistant(memory, guard, CloudGateway(guard, CostMeter(), emptyMap()),
        object : PhoneModel {
            override fun available() = false
            override fun generate(system: String, prompt: String, onText: (String) -> Boolean) { onText("UNKNOWN") }
        }, { false })
}
private var session = Session()
private val assistant get() = session.assistant
private val memory get() = session.memory
private var last: Reply? = null
private var hideUser = false

@JSExport
fun resetBuddy() {
    session = Session()
    last = null
    hideUser = false
}

@JSExport
fun askBuddy(text: String): String {
    require(text.length in 1..240)
    val reply = assistant.reply(text) {}
    last = reply
    hideUser = reply.route == Route.SAVE_PRIVATE || assistant.isPrivateScene(text)
    return when {
        reply.onScreenOnly != null -> "I found a private note. This browser demo keeps it hidden."
        reply.route == Route.SAVE_PRIVATE -> "Saved privately for this tab. Reset the demo to clear it."
        reply.route == Route.READ_SCENE || reply.playBack -> "Open the Android app to use the camera or recordings."
        reply.route == Route.LIVE_INFO -> "Live lookups need the Android app. This demo stays offline."
        reply.note == "Quick mode" || reply.route == Route.COMPLEX ->
            "Try a meeting time, a packing list or a sum. The Android app also supports open-ended questions with Gemma."
        else -> reply.text
    }
}

@JSExport
fun hideInput(): Boolean = hideUser

@JSExport
fun evidence(): String {
    val answer = last ?: return ""
    if (hideUser || answer.route != Route.RECALL) return ""
    return memory.events().filter { it.id in answer.evidence && !it.isPrivate && !assistant.isPrivateScene(it.text) }
        .takeLast(3).joinToString("\n") { it.text }
}
