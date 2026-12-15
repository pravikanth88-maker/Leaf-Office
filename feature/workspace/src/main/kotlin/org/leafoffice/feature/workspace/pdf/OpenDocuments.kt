package org.leafoffice.feature.workspace.pdf

import android.app.Application
import android.graphics.Bitmap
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.pdf.PdfDocument
import org.leafoffice.core.pdf.PdfEngine
import org.leafoffice.core.pdf.PdfMatch
import org.leafoffice.core.pdf.PdfOpenException
import org.leafoffice.core.pdf.PlatformPdfEngine
import org.leafoffice.feature.workspace.DocWindow

/**
 * Owns the engine handles of open documents, one per tab. They live here rather than in the
 * composition so that switching tabs, minimizing or rotating never reopens a file.
 */
internal class OpenDocuments(app: Application) : AndroidViewModel(app) {

    private val engine: PdfEngine = PlatformPdfEngine(app)
    private val sessions = HashMap<Long, PdfSession>()

    /** Rendered pages of every open PDF, sharing one memory budget (a fifth of the heap). */
    private val pages = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 5).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun pdf(window: DocWindow): PdfSession =
        sessions.getOrPut(window.id) { PdfSession(window.id, window.doc.uri, engine, pages, viewModelScope) }

    /** Closes the documents whose tabs are gone. */
    fun retain(ids: Set<Long>) {
        val gone = sessions.keys.filterNot { it in ids }
        gone.forEach { sessions.remove(it)?.close() }
    }

    override fun onCleared() {
        sessions.values.forEach { it.close() }
        sessions.clear()
    }
}

@Stable
internal class PdfSession(
    private val id: Long,
    uri: String,
    engine: PdfEngine,
    private val pages: LruCache<String, Bitmap>,
    scope: CoroutineScope,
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

    fun close() {
        closed = true
        (load as? Load.Ready)?.doc?.close()
        val prefix = "$id:"
        pages.snapshot().keys.filter { it.startsWith(prefix) }.forEach { pages.remove(it) }
    }
}
