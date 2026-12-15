package org.leafoffice.core.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Thrown when a file is bigger than Leaf Office is willing to hold in memory. */
class FileTooLargeException(message: String) : IOException(message)

/**
 * Bounded reading of user files and the zip containers inside office formats (docx, xlsx, ods,
 * epub). A crafted "zip bomb" or a huge file fails with [FileTooLargeException] instead of
 * exhausting the heap.
 */
object SafeZip {
    /** Largest file read fully into memory. */
    const val MAX_FILE_BYTES: Long = 100L * 1024 * 1024

    /** Largest total of all entries we decompress from one container. */
    const val MAX_TOTAL_UNCOMPRESSED: Long = 256L * 1024 * 1024

    /** Largest single decompressed entry. */
    const val MAX_ENTRY_BYTES: Long = 64L * 1024 * 1024

    const val MAX_ENTRIES: Int = 20_000

    /** Reads the whole stream, refusing anything over [limit] bytes. */
    fun readAllBounded(input: InputStream, limit: Long = MAX_FILE_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw FileTooLargeException("This file is too large to open (over ${limit / (1024 * 1024)} MB).")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Names of every entry, without decompressing anything. */
    fun entryNames(bytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (names.size >= MAX_ENTRIES) throw FileTooLargeException("This file has too many parts to open.")
                if (!entry.isDirectory) names.add(entry.name)
                entry = zis.nextEntry
            }
        }
        return names
    }

    /**
     * Decompresses the entries [wanted] selects, enforcing per-entry, total and count limits.
     * Entries that are not wanted are skipped without being decompressed into memory.
     */
    fun readEntries(bytes: ByteArray, wanted: (String) -> Boolean): LinkedHashMap<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var total = 0L
        var count = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (++count > MAX_ENTRIES) throw FileTooLargeException("This file has too many parts to open.")
                if (!entry.isDirectory && wanted(entry.name)) {
                    val data = readAllBounded(zis, minOf(MAX_ENTRY_BYTES, MAX_TOTAL_UNCOMPRESSED - total))
                    total += data.size
                    result[entry.name] = data
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return result
    }
}
