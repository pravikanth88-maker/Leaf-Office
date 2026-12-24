package org.leafoffice.core.ai

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Events emitted while generating an answer on device. */
sealed interface GenerationEvent {
    data class Token(val text: String) : GenerationEvent
    data class Done(val durationMs: Long, val chars: Int) : GenerationEvent
    data class Error(val message: String) : GenerationEvent
}

interface LocalModelRuntime {
    val activeModel: ModelSpec?
    val isLoaded: Boolean

    /** Tokens the loaded model has for prompt and answer together; 0 when none is loaded. */
    val contextTokens: Int
    suspend fun load(spec: ModelSpec, modelFile: File): Result<Unit>
    fun generate(prompt: String): Flow<GenerationEvent>
    suspend fun unload()
}

/**
 * On-device LLM inference powered by Google's LiteRT-LM Kotlin API.
 * Lazy-loads one model at a time (GPU -> CPU, retrying with a smaller context window if needed)
 * and surfaces exact failure reasons so device issues are easy to diagnose.
 *
 * Loading, generating and unloading take turns on one lock, so the model's memory is never freed
 * while an answer is still being generated from it.
 */
class LiteRtLmRuntime : LocalModelRuntime {
    private val lock = Mutex()
    private var engine: Engine? = null

    @Volatile
    override var activeModel: ModelSpec? = null
        private set

    override val isLoaded: Boolean get() = engine != null

    /** May be less than the model's own [ModelSpec.contextTokens]: see the attempts in [load]. */
    @Volatile
    override var contextTokens: Int = 0
        private set

    override suspend fun load(spec: ModelSpec, modelFile: File): Result<Unit> = lock.withLock {
        withContext(Dispatchers.Default) {
            if (activeModel?.id == spec.id && engine != null) return@withContext Result.success(Unit)
            // Always release the previous model completely before allocating the next one.
            closeEngine()
            System.gc()
            runCatching {
                val attempts = listOf(
                    "GPU/${spec.contextTokens}" to (Backend.GPU() to spec.contextTokens),
                    "CPU/${spec.contextTokens}" to (Backend.CPU() to spec.contextTokens),
                    "CPU/2048" to (Backend.CPU() to 2048),
                ).distinctBy { it.first }

                val errors = mutableListOf<String>()
                var created: Engine? = null
                for ((label, cfg) in attempts) {
                    val (backend, maxTokens) = cfg
                    try {
                        created = Engine(
                            EngineConfig(
                                modelPath = modelFile.absolutePath,
                                backend = backend,
                                maxNumTokens = maxTokens,
                            ),
                        ).apply { initialize() }
                        contextTokens = maxTokens
                        break
                    } catch (e: Throwable) {
                        val msg = e.message?.take(400) ?: e::class.java.simpleName
                        errors += "$label: $msg"
                    }
                }
                engine = created ?: error(
                    "Could not initialize ${spec.name} (${modelFile.length() / (1024 * 1024)} MB):\n" +
                        errors.joinToString("\n"),
                )
                activeModel = spec
            }
        }
    }

    override fun generate(prompt: String): Flow<GenerationEvent> = flow {
        lock.withLock {
            val current = engine
            if (current == null) {
                emit(GenerationEvent.Error("No local model is loaded yet."))
                return@withLock
            }
            val start = System.currentTimeMillis()
            var totalChars = 0
            try {
                LiteRtGeneration(current.createConversation(), prompt).collectChunks { text ->
                    if (text.isNotEmpty()) {
                        totalChars += text.length
                        emit(GenerationEvent.Token(text))
                    }
                }
                emit(GenerationEvent.Done(System.currentTimeMillis() - start, totalChars))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                emit(GenerationEvent.Error(e.message ?: "Local inference failed."))
            }
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun unload() = lock.withLock {
        withContext(Dispatchers.Default) { closeEngine() }
    }

    private fun closeEngine() {
        runCatching { engine?.close() }
        engine = null
        activeModel = null
        contextTokens = 0
    }
}

private class LiteRtGeneration(
    private val conversation: Conversation,
    private val prompt: String,
) : NativeGeneration {
    override fun start(onChunk: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit) {
        conversation.sendMessageAsync(
            prompt,
            object : MessageCallback {
                override fun onMessage(message: Message) = onChunk(message.toString())
                override fun onDone() = onDone.invoke()
                override fun onError(throwable: Throwable) = onError.invoke(throwable)
            },
        )
    }

    override fun cancel() = conversation.cancelProcess()

    override fun close() = conversation.close()
}
