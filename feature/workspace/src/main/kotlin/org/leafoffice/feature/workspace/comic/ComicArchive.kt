package org.leafoffice.feature.workspace.comic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.FileTooLargeException
import org.leafoffice.core.data.SafeZip
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Largest comic file copied into the cache for reading. */
private const val MAX_COMIC_BYTES = 1024L * 1024 * 1024

/** Largest decoded page: 16 megapixels is 64 MB, safely under what Android can draw. */
internal const val MAX_PAGE_PIXELS = 16_000_000L

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
private val NAME_PARTS = Regex("""\d+|\D+""")

/** Natural sort so `page2.jpg` comes before `page10.jpg`. */
internal val NATURAL_COMPARATOR = Comparator<String> { a, b ->
    val pa = NAME_PARTS.findAll(a.lowercase()).map { it.value }.toList()
    val pb = NAME_PARTS.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(pa.size, pb.size)) {
        val na = pa[i].toBigIntegerOrNull()
        val nb = pb[i].toBigIntegerOrNull()
        val cmp = if (na != null && nb != null) na.compareTo(nb) else pa[i].compareTo(pb[i])
        if (cmp != 0) return@Comparator cmp
    }
    pa.size.compareTo(pb.size)
}

internal fun isImageEntry(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS && !name.contains("__MACOSX")

/**
 * The power-of-two reduction for decoding a [width]×[height] picture: as small as possible while
 * staying at least [targetWidth] wide, and never over [maxPixels] pixels.
 */
internal fun pageSampleSize(width: Int, height: Int, targetWidth: Int, maxPixels: Long = MAX_PAGE_PIXELS): Int {
    var sample = 1
    while (width / (sample * 2) >= targetWidth) sample *= 2
    while ((width / sample).toLong() * (height / sample) > maxPixels) sample *= 2
    return sample
}

/** One picture in the archive. [width] and [height] are 0 when it can't be decoded. */
internal data class ComicPage(val name: String, val width: Int, val height: Int)

/**
 * An open `.cbz` or `.cbr` comic. Pages stay on disk in [file] and are decoded one at a time, so a
 * long comic never has to fit in memory. Closing it deletes the copy.
 */
internal class ComicArchive private constructor(
    private val file: File,
    private val zip: ZipFile,
    val pages: List<ComicPage>,
    /** The archive is damaged and some pages may be missing. */
    val incomplete: Boolean,
) : Closeable {

    /** Decodes a page scaled down for [targetWidth], or null when it can't be decoded. */
    fun decode(page: ComicPage, targetWidth: Int): Bitmap? {
        if (page.width <= 0 || page.height <= 0) return null
        return try {
            val bytes = readEntry(zip, page.name)
            val options = BitmapFactory.Options().apply {
                inSampleSize = pageSampleSize(page.width, page.height, targetWidth)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null // closed while decoding
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    override fun close() {
        runCatching { zip.close() }
        file.delete()
    }

    companion object {
        /**
         * Copies the comic at [uri] to [file] and lists its pages. [checkActive] is called often
         * and may throw to stop early. Throws [IOException] with a readable message.
         */
        fun open(context: Context, uri: Uri, file: File, checkActive: () -> Unit): ComicArchive {
            var zip: ZipFile? = null
            val rar = File("${file.path}.rar")
            var incomplete = false
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Could not open this comic.")
                file.parentFile?.mkdirs()
                input.use { src ->
                    file.outputStream().use { dst ->
                        val buf = ByteArray(256 * 1024)
                        var total = 0L
                        while (true) {
                            checkActive()
                            val n = src.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_COMIC_BYTES) throw FileTooLargeException("This comic is too large to open (over 1 GB).")
                            dst.write(buf, 0, n)
                        }
                    }
                }
                // The extension isn't reliable: many .cbr files are really zips, and the reverse.
                if (looksLikeRar(file)) {
                    if (!file.renameTo(rar)) throw IOException("Could not open this comic.")
                    incomplete = !repackRar(rar, file, MAX_COMIC_BYTES, checkActive = checkActive)
                    rar.delete()
                } else if (!looksLikeZip(file)) {
                    throw IOException("This file isn't a comic archive Leaf Office can read (CBZ or CBR).")
                }
                val opened = ZipFile(file)
                zip = opened
                val names = listImages(opened)
                if (names.isEmpty()) throw IOException("No pictures were found inside this comic.")
                val pages = names.map { name ->
                    checkActive()
                    measure(opened, name)
                }
                return ComicArchive(file, opened, pages, incomplete)
            } catch (e: Throwable) {
                runCatching { zip?.close() }
                file.delete()
                rar.delete()
                throw e
            }
        }

        private fun measure(zip: ZipFile, name: String): ComicPage {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { zip.getInputStream(zip.getEntry(name)).use { BitmapFactory.decodeStream(it, null, bounds) } }
            return ComicPage(name, bounds.outWidth.coerceAtLeast(0), bounds.outHeight.coerceAtLeast(0))
        }
    }
}

/** Names of the pictures in [zip], in reading order. */
internal fun listImages(zip: ZipFile): List<String> {
    if (zip.size() > SafeZip.MAX_ENTRIES) throw FileTooLargeException("This comic has too many parts to open.")
    return zip.entries().asSequence()
        .filter { !it.isDirectory && isImageEntry(it.name) }
        .map { it.name }
        .distinct()
        .toList()
        .sortedWith(NATURAL_COMPARATOR)
}

/** One entry's bytes, refusing anything a crafted archive could use to fill memory. */
internal fun readEntry(zip: ZipFile, name: String, limit: Long = SafeZip.MAX_ENTRY_BYTES): ByteArray {
    val entry = zip.getEntry(name) ?: throw IOException("Missing page.")
    return zip.getInputStream(entry).use { SafeZip.readAllBounded(it, limit) }
}

internal fun looksLikeZip(file: File): Boolean = file.inputStream().use { it.read() == 0x50 && it.read() == 0x4B }

/** Writes every page to a PDF at [outUri]. Returns how many pages were written, or -1 on failure. */
internal suspend fun exportComicToPdf(
    context: Context,
    comic: ComicArchive,
    outUri: Uri,
    onProgress: (Float) -> Unit,
): Int = withContext(Dispatchers.IO) {
    val pdf = PdfDocument()
    try {
        var written = 0
        comic.pages.forEachIndexed { index, page ->
            ensureActive()
            val bitmap = comic.decode(page, targetWidth = Int.MAX_VALUE)
            if (bitmap != null) {
                val info = PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, written + 1).create()
                val pdfPage = pdf.startPage(info)
                pdfPage.canvas.drawBitmap(bitmap, 0f, 0f, null)
                pdf.finishPage(pdfPage)
                bitmap.recycle()
                written++
            }
            onProgress((index + 1).toFloat() / comic.pages.size)
        }
        if (written == 0) return@withContext -1
        val out = context.contentResolver.openOutputStream(outUri) ?: return@withContext -1
        out.use { pdf.writeTo(it) }
        written
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        -1
    } catch (_: OutOfMemoryError) {
        -1
    } finally {
        pdf.close()
    }
}
