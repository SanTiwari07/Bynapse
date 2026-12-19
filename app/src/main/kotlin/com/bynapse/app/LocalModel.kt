package com.bynapse.app

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** Gemma running fully on the phone. Copy the model over with scripts/install-model.sh. */
class LocalModel(context: Context, model: File = modelFile(context), gpu: Boolean = false) : AutoCloseable {
    private val engine = Engine(
        EngineConfig(
            modelPath = model.path,
            backend = if (gpu) Backend.GPU() else Backend.CPU(),
            maxNumTokens = 2048,
            cacheDir = context.cacheDir.path,
        ),
    )

    /** Slow (seconds): call off the main thread. */
    fun load() = engine.initialize()

    fun conversation(system: String): Conversation = engine.createConversation(
        ConversationConfig(
            systemInstruction = Contents.of(system),
            prefillPrefaceOnInit = true,
            samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.3),
        ),
    )

    override fun close() = engine.close()

    companion object {
        fun modelFile(context: Context) = File(context.getExternalFilesDir(null), "model.litertlm")
        fun Conversation.stream(text: String): Flow<String> = sendMessageStream(text).map { it.toString() }
    }
}
