package org.leafoffice.core.pdf

import android.graphics.Bitmap
import android.graphics.Rect
import java.io.Closeable

/**
 * Everything the app needs from a PDF engine. The UI only ever talks to this interface, so the
 * engine underneath can change without touching a screen:
 *
 * 1. [PlatformPdfEngine]: Android's built-in renderer (itself PDFium). Zero size, zero downloads.
 * 2. Later: a bundled PDFium for text selection, search and forms on every Android version.
 * 3. Eventually: Leaf's own Rust engine in `rust/`.
 */
interface PdfEngine {
    /** Opens the document at a content [uri], optionally with an in-memory [password]. */
    suspend fun open(uri: String, password: String? = null): PdfDocument
}

/** An open PDF. Thread-safe; close it when the document's tab closes. */
interface PdfDocument : Closeable {
    val pageCount: Int

    /** Every page's size in PDF points (1/72 inch), read once when the document opens. */
    val pageSizes: List<PageSize>

    /** Renders page [index] at [widthPx] wide, keeping its proportions, on a white background. */
    suspend fun render(index: Int, widthPx: Int): Bitmap

    /** Renders a scaled region ([srcRect] in output pixel space) into [into] without allocating the full page. */
    suspend fun renderRegion(index: Int, scale: Float, srcRect: Rect, into: Bitmap)

    /** False where this engine can't read text (the platform engine before Android 15). */
    val canSearch: Boolean

    /** Every match of [query] on page [index], case-insensitive. Empty when [canSearch] is false. */
    suspend fun search(index: Int, query: String): List<PdfMatch>
}

data class PageSize(val width: Float, val height: Float) {
    val aspect: Float get() = height / width
}

/** A rectangle on a page in PDF points, origin top-left. */
data class PdfRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** One search hit; a hit that wraps across lines has one rectangle per line. */
data class PdfMatch(val page: Int, val rects: List<PdfRect>)

class PdfOpenException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        /** Password-protected; the platform renderer can't open these before Android 15. */
        Encrypted,

        /** Not a PDF, or too damaged to read. */
        Damaged,

        /** The file is gone, or the app's access to it was revoked. */
        NoAccess,
    }
}
