package org.leafoffice.core.ai

/**
 * Pluggable interface for Phase 5 local text embeddings (e.g. EmbeddingGemma 270M).
 *
 * Per the v2.0 gate, a full embedding runtime only ships by default once evals prove
 * >= 10 points better answer accuracy than keyword (BM25) search alone.
 */
interface EmbeddingRuntime {
    val modelId: String
    val dimension: Int
    val isLoaded: Boolean
    suspend fun embed(texts: List<String>): Result<List<FloatArray>>
    suspend fun unload()
}
