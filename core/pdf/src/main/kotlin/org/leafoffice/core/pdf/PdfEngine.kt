package org.leafoffice.core.pdf

import android.graphics.Bitmap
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
    /** Opens the document at a content [uri]. Throws [PdfOpenException] when it can't. */
    suspend fun open(uri: String): PdfDocument
}

/** An open PDF. Thread-safe; close it when the document's tab closes. */
interface PdfDocument : Closeable {
    val pageCount: Int

    /** Every page's size in PDF points (1/72 inch), read once when the document opens. */
    val pageSizes: List<PageSize>

    /** Renders page [index] at [widthPx] wide, keeping its proportions, on a white background. */
    suspend fun render(index: Int, widthPx: Int): Bitmap
}

data class PageSize(val width: Float, val height: Float) {
    val aspect: Float get() = height / width
}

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
