package org.leafoffice.feature.workspace.comic

import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import org.leafoffice.core.data.FileTooLargeException
import org.leafoffice.core.data.SafeZip
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun looksLikeRar(file: File): Boolean {
    val magic = ByteArray(4)
    val n = file.inputStream().use { it.read(magic) }
    return n == 4 && String(magic, Charsets.US_ASCII) == "Rar!"
}

/**
 * Copies the pictures in the RAR archive [rar] (RAR 4 or 5) into an uncompressed zip at [zip], so
 * pages can then be read in any order. RAR files often have to be unpacked from the start, which
 * would make every page turn slower than the last.
 *
 * Returns false when the archive is damaged and some pages may be missing.
 */
internal fun repackRar(
    rar: File,
    zip: File,
    maxTotal: Long,
    wanted: (String) -> Boolean = ::isImageEntry,
    checkActive: () -> Unit,
): Boolean {
    var complete = true
    val archive = Archive.readNew()
    try {
        Archive.setCharset(archive, "UTF-8".toByteArray())
        Archive.readSupportFormatRar(archive)
        Archive.readSupportFormatRar5(archive)
        Archive.readOpenFileName(archive, rar.path.toByteArray(), 64 * 1024)

        val buffer = ByteBuffer.allocateDirect(256 * 1024)
        val bytes = ByteArray(buffer.capacity())
        val seen = HashSet<String>()
        var entries = 0
        var total = 0L
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            out.setLevel(Deflater.NO_COMPRESSION)
            while (true) {
                checkActive()
                val entry = try {
                    Archive.readNextHeader(archive)
                } catch (e: ArchiveException) {
                    // Nothing after this point can be read. Keep the pages that could be.
                    if (seen.isEmpty()) throw e
                    complete = false
                    break
                }
                if (entry == 0L) break
                if (++entries > SafeZip.MAX_ENTRIES) throw FileTooLargeException("This comic has too many parts to open.")
                val name = ArchiveEntry.pathnameUtf8(entry)
                    ?: ArchiveEntry.pathname(entry)?.let { String(it, Charsets.UTF_8) }
                if (name == null) {
                    complete = false // unreadable name: it may have been a page
                    continue
                }
                if (!wanted(name)) continue
                if (ArchiveEntry.isEncrypted(entry)) throw IOException("This comic is password protected, which isn't supported.")
                if (!seen.add(name)) continue

                out.putNextEntry(ZipEntry(name))
                var size = 0L
                try {
                    while (true) {
                        checkActive()
                        buffer.clear()
                        Archive.readData(archive, buffer)
                        buffer.flip()
                        val n = buffer.remaining()
                        if (n == 0) break
                        size += n
                        total += n
                        if (size > SafeZip.MAX_ENTRY_BYTES || total > maxTotal) {
                            throw FileTooLargeException("This comic is too large to open.")
                        }
                        buffer.get(bytes, 0, n)
                        out.write(bytes, 0, n)
                    }
                } catch (_: ArchiveException) {
                    complete = false // this page is damaged; the next ones may be fine
                }
                out.closeEntry()
            }
        }
    } finally {
        runCatching { Archive.free(archive) }
    }
    return complete
}
