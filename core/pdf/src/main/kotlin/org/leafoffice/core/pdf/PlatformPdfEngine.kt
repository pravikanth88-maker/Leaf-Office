package org.leafoffice.core.pdf

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.ext.SdkExtensions
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException

/** [PdfEngine] on Android's own [PdfRenderer], which is PDFium underneath. */
class PlatformPdfEngine(context: Context) : PdfEngine {

    private val resolver = context.applicationContext.contentResolver

    @SuppressLint("NewApi")
    override suspend fun open(uri: String, password: String?): PdfDocument = withContext(Dispatchers.IO) {
        val fd = try {
            resolver.openFileDescriptor(Uri.parse(uri), "r")
        } catch (e: FileNotFoundException) {
            throw PdfOpenException(PdfOpenException.Reason.NoAccess, e)
        } catch (e: SecurityException) {
            throw PdfOpenException(PdfOpenException.Reason.NoAccess, e)
        } ?: throw PdfOpenException(PdfOpenException.Reason.NoAccess)

        val renderer = try {
            if (!password.isNullOrEmpty() && platformTextAvailable()) {
                val params = LoadParams.Builder().setPassword(password).build()
                PdfRenderer(fd, params)
            } else {
                PdfRenderer(fd)
            }
        } catch (e: SecurityException) {
            fd.close()
            throw PdfOpenException(PdfOpenException.Reason.Encrypted, e)
        } catch (e: IOException) {
            fd.close()
            throw PdfOpenException(PdfOpenException.Reason.Damaged, e)
        }
        try {
            val sizes = List(renderer.pageCount) { i ->
                renderer.openPage(i).use { PageSize(it.width.toFloat(), it.height.toFloat()) }
            }
            if (sizes.isEmpty()) throw IOException("No pages")
            PlatformPdfDocument(fd, renderer, sizes)
        } catch (e: Exception) {
            renderer.close()
            fd.close()
            throw PdfOpenException(PdfOpenException.Reason.Damaged, e)
        }
    }
}

/** Text APIs arrived in Android 15 through SDK extension S-13 (also delivered by system updates). */
private fun platformTextAvailable(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13

private class PlatformPdfDocument(
    private val fd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    override val pageSizes: List<PageSize>,
) : PdfDocument {

    /** PdfRenderer allows one open page at a time and is not thread-safe. */
    private val lock = Any()
    private var closed = false

    @OptIn(ExperimentalCoroutinesApi::class)
    private val thread = Dispatchers.IO.limitedParallelism(1)

    override val pageCount: Int get() = pageSizes.size

    override suspend fun render(index: Int, widthPx: Int): Bitmap = withContext(thread) {
        val size = pageSizes[index]
        val width = widthPx.coerceAtLeast(1)
        val height = (width * size.aspect).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE) // PDF pages are transparent; paper is white
        synchronized(lock) {
            check(!closed) { "Document closed" }
            renderer.openPage(index).use { page ->
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
        bitmap
    }

    override suspend fun renderRegion(index: Int, scale: Float, srcRect: Rect, into: Bitmap) = withContext(thread) {
        into.eraseColor(Color.WHITE)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(-srcRect.left.toFloat(), -srcRect.top.toFloat())
        }
        synchronized(lock) {
            check(!closed) { "Document closed" }
            renderer.openPage(index).use { page ->
                page.render(into, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    override val canSearch: Boolean = platformTextAvailable()

    @SuppressLint("NewApi") // guarded by canSearch, which checks the SDK extension
    override suspend fun search(index: Int, query: String): List<PdfMatch> {
        if (!canSearch || query.isBlank()) return emptyList()
        return withContext(thread) {
            synchronized(lock) {
                check(!closed) { "Document closed" }
                renderer.openPage(index).use { page ->
                    page.searchText(query).map { match ->
                        PdfMatch(index, match.bounds.map { PdfRect(it.left, it.top, it.right, it.bottom) })
                    }
                }
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            renderer.close()
            fd.close()
        }
    }
}
