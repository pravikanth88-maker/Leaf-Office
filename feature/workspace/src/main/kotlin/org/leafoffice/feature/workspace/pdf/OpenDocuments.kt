package org.leafoffice.feature.workspace.pdf

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.leafoffice.core.engine.AiCache
import org.leafoffice.core.engine.DocumentIntel
import org.leafoffice.core.pdf.PdfDocument
import org.leafoffice.core.pdf.PdfEngine
import org.leafoffice.core.pdf.PdfMatch
import org.leafoffice.core.pdf.PdfOpenException
import org.leafoffice.core.pdf.PlatformPdfEngine
import org.leafoffice.feature.workspace.DocWindow
import java.io.File

/**
 * Owns the engine handles of open documents, one per tab. They live here rather than in the
 * composition so that switching tabs, minimizing or rotating never reopens a file.
 */
internal class OpenDocuments(app: Application) : AndroidViewModel(app) {

    private val engine: PdfEngine = PlatformPdfEngine(app)
    private val aiCache by lazy { AiCache(getApplication()) }
    private val sessions = HashMap<Long, PdfSession>()

    /** Rendered pages of every open PDF, sharing one memory budget (a fifth of the heap). */
    private val pages = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 5).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun pdf(window: DocWindow): PdfSession =
        sessions.getOrPut(window.id) { PdfSession(getApplication(), window.id, window.doc.uri, engine, aiCache, pages, viewModelScope) }

    /** Closes the documents whose tabs are gone. */
    fun retain(ids: Set<Long>) {
        val gone = sessions.keys.filterNot { it in ids }
        gone.forEach { sessions.remove(it)?.close() }
    }

    override fun onCleared() {
        sessions.values.forEach { it.close() }
        sessions.clear()
        runCatching { aiCache.close() }
    }
}

@Stable
internal class PdfSession(
    private val context: Context,
    private val id: Long,
    private val uri: String,
    private val engine: PdfEngine,
    private val aiCache: AiCache,
    private val pages: LruCache<String, Bitmap>,
    private val scope: CoroutineScope,
) {
    sealed interface Load {
        data object Opening : Load
        data class Ready(val doc: PdfDocument) : Load
        data class Failed(val reason: PdfOpenException.Reason) : Load
    }

    var load by mutableStateOf<Load>(Load.Opening)
        private set

    @Volatile
    private var closed = false
    @Volatile
    private var sessionPassword: String? = null
    private val intelLock = Mutex()
    private var intel: DocumentIntel? = null
    private var tempCopy: File? = null

    /** True when the PDF was unlocked with a password; AI stays RAM-only (no disk cache). */
    val isPasswordProtected: Boolean get() = !sessionPassword.isNullOrEmpty()

    /** Reopens an encrypted PDF using an in-memory password (never logged or saved). */
    fun unlock(password: String) {
        if (closed || password.isEmpty()) return
        sessionPassword = password
        load = Load.Opening
        scope.launch {
            val result = try {
                Load.Ready(withContext(NonCancellable) { engine.open(uri, password) })
            } catch (e: PdfOpenException) {
                if (e.reason == PdfOpenException.Reason.Encrypted) {
                    sessionPassword = null
                }
                Load.Failed(e.reason)
            }
            if (closed && result is Load.Ready) result.doc.close() else load = result
        }
    }

    init {
        scope.launch {
            val result = try {
                // Not cancellable: an opened file must always reach close().
                Load.Ready(withContext(NonCancellable) { engine.open(uri) })
            } catch (e: PdfOpenException) {
                Load.Failed(e.reason)
            }
            if (closed && result is Load.Ready) result.doc.close() else load = result
        }
    }

    private fun key(index: Int, width: Int) = "$id:$index:$width"

    fun cached(index: Int, width: Int): ImageBitmap? = pages.get(key(index, width))?.asImageBitmap()

    /** The sharpest rendering of page [index] already in memory, shown while a better one renders. */
    fun best(index: Int): ImageBitmap? {
        val prefix = "$id:$index:"
        return pages.snapshot().entries
            .filter { it.key.startsWith(prefix) }
            .maxByOrNull { it.value.width }
            ?.value?.asImageBitmap()
    }

    suspend fun render(index: Int, width: Int): ImageBitmap? {
        val doc = (load as? Load.Ready)?.doc ?: return null
        val bitmap = try {
            doc.render(index, width)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null // closed while queued, or a damaged page: leave it blank rather than crash
        } catch (e: OutOfMemoryError) {
            pages.evictAll()
            return null
        }
        pages.put(key(index, width), bitmap)
        return bitmap.asImageBitmap()
    }

    val canSearch: Boolean get() = (load as? Load.Ready)?.doc?.canSearch == true

    suspend fun search(index: Int, query: String): List<PdfMatch> {
        val doc = (load as? Load.Ready)?.doc ?: return emptyList()
        return try {
            doc.search(index, query)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    val cache: AiCache get() = aiCache
    val documentId: String get() = DocumentIntel.documentId(uri)

    suspend fun ensureIntel(): DocumentIntel? = ensureIntelInternal()

    /** Keyword search via the Rust BM25 index (works on every Android version, no AI needed). */
    suspend fun keywordSearch(query: String): List<PdfKeywordHit> {
        val idx = ensureIntel() ?: return emptyList()
        return try {
            idx.search(query, limit = 50).results.map { r ->
                PdfKeywordHit(page = r.unitIndex.toInt(), label = r.unitLabel, snippet = r.snippet)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun ensureIntelInternal(): DocumentIntel? = intelLock.withLock {
        if (closed) return@withLock null
        intel?.let { return@withLock it }
        try {
            val docId = DocumentIntel.documentId(uri)
            val copy = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "pdf-search").apply { mkdirs() }
                val target = File(dir, "$docId.pdf")
                val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: return@withContext null
                input.use { i -> target.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
                target
            } ?: return@withLock null
            tempCopy = copy
            val pw = sessionPassword
            val opened = if (!pw.isNullOrEmpty()) {
                DocumentIntel.openPdfWithPassword(copy.absolutePath, docId, pw)
            } else {
                DocumentIntel.openPdf(copy.absolutePath, docId, aiCache)
            }
            if (closed) {
                opened.close()
                return@withLock null
            }
            intel = opened
            opened
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    fun close() {
        closed = true
        sessionPassword = null
        (load as? Load.Ready)?.doc?.close()
        intel?.close()
        intel = null
        tempCopy?.delete()
        tempCopy = null
        val prefix = "$id:"
        pages.snapshot().keys.filter { it.startsWith(prefix) }.forEach { pages.remove(it) }
    }
}
