package org.leafoffice.core.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.engine.ffi.PageImages
import org.leafoffice.core.engine.ffi.PageText
import org.leafoffice.core.engine.ffi.PdfDoc
import org.leafoffice.core.engine.ffi.PdfException

/** The PDF needs a password, which Leaf Office can't ask for yet. */
class PdfPasswordException : Exception("This PDF is password protected.")

/** The file couldn't be read as a PDF. */
class PdfUnreadableException(detail: String) : Exception(detail)

/**
 * What a PDF holds inside its pages: embedded pictures and positioned text. Backed by the Rust
 * core; close it when done to free the parsed document.
 */
class PdfContents private constructor(private val doc: PdfDoc) : AutoCloseable {

    val pageCount: Int = doc.pageCount().toInt()

    /** Pictures on [page] (0-based), skipping any smaller than [minSide] pixels on a side. */
    suspend fun images(page: Int, minSide: Int): PageImages =
        withContext(Dispatchers.Default) { mapErrors { doc.pageImages(page.toUInt(), minSide.toUInt()) } }

    /** Text runs on [page] (0-based), in points with a top-left origin. */
    suspend fun text(page: Int): PageText =
        withContext(Dispatchers.Default) { mapErrors { doc.pageText(page.toUInt()) } }

    override fun close() = doc.close()

    companion object {
        /** Parses the PDF file at [path]. Throws [PdfPasswordException] or [PdfUnreadableException]. */
        suspend fun open(path: String): PdfContents =
            withContext(Dispatchers.Default) { PdfContents(mapErrors { PdfDoc.open(path) }) }

        private inline fun <T> mapErrors(block: () -> T): T = try {
            block()
        } catch (e: PdfException.Password) {
            throw PdfPasswordException()
        } catch (e: PdfException) {
            throw PdfUnreadableException(e.message ?: "unreadable PDF")
        }
    }
}
