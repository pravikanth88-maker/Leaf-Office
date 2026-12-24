package org.leafoffice.core.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.engine.ffi.BudgetDto
import org.leafoffice.core.engine.ffi.ChunkDto
import org.leafoffice.core.engine.ffi.ChunkEmbeddingDto
import org.leafoffice.core.engine.ffi.DocumentIndex
import org.leafoffice.core.engine.ffi.IndexStatsDto
import org.leafoffice.core.engine.ffi.IntelException
import org.leafoffice.core.engine.ffi.PackedContextDto
import org.leafoffice.core.engine.ffi.SearchPageDto
import org.leafoffice.core.engine.ffi.documentIdFor
import org.leafoffice.core.engine.ffi.estimateTokens as estimateTokensNative
import org.leafoffice.core.engine.ffi.fingerprintFile
import java.io.File

/** The document model sent from Kotlin was not valid, or the AI cache failed. */
class DocumentIntelException(detail: String) : Exception(detail)

/**
 * How much of a model's context window retrieval may fill. [contextTokens] comes from the model
 * catalog (2048, 4096, …); the rest leaves room for the prompt and the answer.
 */
data class ContextBudget(
    val contextTokens: Int,
    val reservedPrompt: Int = 600,
    val reservedReply: Int = 512,
    val maxSources: Int = 6,
    val maxTableRows: Int = 40,
) {
    internal fun toDto() = BudgetDto(
        contextTokens = contextTokens.toUInt(),
        reservedPrompt = reservedPrompt.toUInt(),
        reservedReply = reservedReply.toUInt(),
        maxSources = maxSources.toUInt(),
        maxTableRows = maxTableRows.toUInt(),
    )
}

/**
 * A searchable, indexed document: keyword search for everyone, and model-sized context with
 * numbered sources for the AI assistant. Backed by the Rust core; all calls run on
 * [Dispatchers.Default]. Close it when the document closes.
 */
class DocumentIntel private constructor(
    private val index: DocumentIndex,
    private val cache: AiCache? = null,
    private val fingerprint: String? = null,
) : AutoCloseable {

    val documentId: String get() = index.documentId()

    val revision: Long get() = index.revision().toLong()

    suspend fun stats(): IndexStatsDto = onEngine { index.stats() }

    /** Kind, metadata and counts as JSON. */
    suspend fun infoJson(): String = onEngine { index.infoJson() }

    /** Heading outline as JSON. */
    suspend fun outlineJson(): String = onEngine { index.outlineJson() }

    /** One block (paragraph, table, …) as JSON, or null if [nodeId] is unknown. */
    suspend fun blockJson(nodeId: String): String? = onEngine { index.blockJson(nodeId) }

    /** Ids of the tables on one page (0-based), in reading order, for [blockJson]. */
    suspend fun tableIds(unitIndex: Int): List<String> = onEngine { index.tableIds(unitIndex.toUInt()) }

    /** Plain text of one page or sheet (0-based). */
    suspend fun unitText(unitIndex: Int): String? = onEngine { index.unitText(unitIndex.toUInt()) }

    /** Keyword search; pass the previous page's `nextCursor` for more. */
    suspend fun search(query: String, limit: Int = 20, cursor: String? = null): SearchPageDto =
        onEngine { index.search(query, limit.toUInt(), cursor) }

    /**
     * Sources for answering [question], best first, fitted to [budget]. [focusUnit] is the page or
     * sheet on screen; [queryVector] the question's embedding, when an embedding model is in use.
     */
    suspend fun context(
        question: String,
        budget: ContextBudget,
        focusUnit: Int? = null,
        queryVector: FloatArray? = null,
    ): PackedContextDto = onEngine {
        index.getContext(question, budget.toDto(), focusUnit?.toUInt(), queryVector?.toList())
    }

    /**
     * The whole document for a summary: every page, or an even spread of page openings when it is
     * too long for [budget] (`truncated` is then true).
     */
    suspend fun overview(budget: ContextBudget): PackedContextDto = onEngine { index.getOverview(budget.toDto()) }

    /** Replaces the document after an edit (Word and spreadsheet sessions). Older revisions are ignored. */
    suspend fun update(irJson: String) = onEngine {
        index.updateIrJson(irJson)
        saveCache()
    }

    /** Loads cached embeddings from [modelId]; returns how many chunks have one. */
    suspend fun useEmbeddingModel(modelId: String, dim: Int): Int = onEngine {
        val cached = cache?.loadEmbeddings(documentId, modelId).orEmpty()
        index.loadEmbeddings(modelId, dim.toUInt(), cached).toInt()
    }

    suspend fun chunksNeedingEmbeddings(modelId: String, limit: Int): List<ChunkDto> =
        onEngine { index.chunksNeedingEmbeddings(modelId, limit.toUInt()) }

    suspend fun storeEmbeddings(modelId: String, dim: Int, embeddings: Map<String, FloatArray>) = onEngine {
        val entries = embeddings.map { (id, v) -> ChunkEmbeddingDto(id, v.toList()) }
        cache?.saveEmbeddings(documentId, modelId, entries)
        index.storeEmbeddings(modelId, dim.toUInt(), entries)
    }

    private fun saveCache() {
        val c = cache ?: return
        try {
            val snap = index.exportCache()
            c.saveIndex(fingerprint ?: "rev${snap.revision}", snap)
        } catch (_: Exception) {
            // A cache write failure must never stop the document from being searchable.
        }
    }

    override fun close() = index.close()

    companion object {
        /** The AI cache database inside the app's private files. */
        fun storageFile(filesDir: File): File = File(filesDir, "ai/leaf_ai.db").also { it.parentFile?.mkdirs() }

        /** How many model tokens [text] takes, whatever its script; errs on the high side. */
        fun estimateTokens(text: String): Int = estimateTokensNative(text).toInt()

        /** A stable id for a document from its content URI; the URI itself is never stored. */
        fun documentId(uri: String): String = documentIdFor(uri)

        /**
         * Indexes the PDF at [path] (a local copy), reusing the cached index when the file content
         * is unchanged. Throws [PdfPasswordException] or [PdfUnreadableException].
         */
        suspend fun openPdf(path: String, documentId: String, cache: AiCache? = null): DocumentIntel = onEngine {
            val fp = if (cache != null) runCatching { fingerprintFile(path) }.getOrNull() else null
            if (cache != null && fp != null) {
                val cached = runCatching { cache.loadIndex(documentId, fp) }.getOrNull()
                if (cached != null) {
                    val idx = runCatching { DocumentIndex.fromCache(cached) }.getOrNull()
                    if (idx != null) return@onEngine DocumentIntel(idx, cache, fp)
                }
            }
            val idx = DocumentIndex.openPdf(path, documentId)
            val intel = DocumentIntel(idx, cache, fp)
            intel.saveCache()
            intel
        }

        /**
         * Indexes a password-protected PDF strictly in RAM (`cache = null`): no decrypted text,
         * chunks, embeddings, or chat messages are ever written to disk.
         */
        suspend fun openPdfWithPassword(path: String, documentId: String, password: String): DocumentIntel = onEngine {
            DocumentIntel(DocumentIndex.openPdfWithPassword(path, documentId, password), cache = null, fingerprint = null)
        }

        /** Indexes a document model built in Kotlin (Word, spreadsheet, EPUB, text). */
        suspend fun fromIrJson(irJson: String, cache: AiCache? = null): DocumentIntel = onEngine {
            val intel = DocumentIntel(DocumentIndex.fromIrJson(irJson), cache, null)
            intel.saveCache()
            intel
        }

        private suspend fun <T> onEngine(block: () -> T): T = withContext(Dispatchers.Default) {
            try {
                block()
            } catch (e: IntelException.Password) {
                throw PdfPasswordException()
            } catch (e: IntelException.Unreadable) {
                throw PdfUnreadableException(e.detail)
            } catch (e: IntelException) {
                throw DocumentIntelException(e.message ?: "document intelligence error")
            }
        }
    }
}
