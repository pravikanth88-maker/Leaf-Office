package org.leafoffice.feature.workspace.comic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.leafoffice.core.data.FileTooLargeException
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ComicArchiveTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, ByteArray>): File = temp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, data) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(data)
                out.closeEntry()
            }
        }
    }

    @Test
    fun listsOnlyPicturesInReadingOrder() {
        val file = zip(
            "page10.jpg" to byteArrayOf(1),
            "page2.JPG" to byteArrayOf(2),
            "info.xml" to byteArrayOf(3),
            "__MACOSX/page1.jpg" to byteArrayOf(4),
            "page1.png" to byteArrayOf(5),
        )
        ZipFile(file).use { assertEquals(listOf("page1.png", "page2.JPG", "page10.jpg"), listImages(it)) }
    }

    @Test
    fun refusesAnEntryThatUnpacksTooLarge() {
        // One megabyte of zeros packs into about a kilobyte.
        val file = zip("page1.jpg" to ByteArray(1024 * 1024))
        assertTrue(file.length() < 10_000)
        ZipFile(file).use {
            assertThrows(FileTooLargeException::class.java) { readEntry(it, "page1.jpg", limit = 64 * 1024) }
            assertEquals(1024 * 1024, readEntry(it, "page1.jpg").size)
        }
    }

    @Test
    fun recognisesArchivesByContent() {
        assertTrue(looksLikeZip(zip("a.jpg" to byteArrayOf(1))))
        assertFalse(looksLikeZip(temp.newFile().apply { writeBytes("Rar!".toByteArray()) }))
        assertFalse(looksLikeZip(temp.newFile()))
        assertTrue(looksLikeRar(temp.newFile().apply { writeBytes("Rar!\u001A".toByteArray()) }))
        assertFalse(looksLikeRar(zip("a.jpg" to byteArrayOf(1))))
        assertFalse(looksLikeRar(temp.newFile()))
    }

    @Test
    fun scalesPagesToTheScreenAndCapsLongStrips() {
        assertEquals(1, pageSampleSize(1000, 1500, targetWidth = 1080))
        assertEquals(2, pageSampleSize(4000, 3000, targetWidth = 1080))
        // A webtoon strip isn't wide, but would be far too big to draw at full size.
        val sample = pageSampleSize(1000, 60_000, targetWidth = 1080)
        assertTrue((1000L / sample) * (60_000L / sample) <= MAX_PAGE_PIXELS)
        // Export keeps full resolution when it fits.
        assertEquals(1, pageSampleSize(3000, 4000, targetWidth = Int.MAX_VALUE))
    }
}
