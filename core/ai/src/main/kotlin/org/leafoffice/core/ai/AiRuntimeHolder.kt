package org.leafoffice.core.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process-wide owner of the single [LiteRtLmRuntime] instance.
 *
 * Prevents two models (e.g. Gemma 4 E2B + Qwen3 0.6B) from ever living in RAM at the same time
 * when switching models or moving between PDF/Word/Excel sheets, which triggers Android's
 * Low-Memory Killer on 6–8 GB devices.
 */
object AiRuntimeHolder {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val runtime: LiteRtLmRuntime = LiteRtLmRuntime()

    /** Unloads the active model on an app-scoped coroutine so sheet disposal cannot cancel it. */
    fun unloadAsync() {
        appScope.launch { runtime.unload() }
    }

    /** Unloads immediately if [modelId] is the model currently loaded (e.g. before deleting it). */
    fun unloadIfActiveAsync(modelId: String) {
        if (runtime.activeModel?.id == modelId) {
            appScope.launch { runtime.unload() }
        }
    }
}
