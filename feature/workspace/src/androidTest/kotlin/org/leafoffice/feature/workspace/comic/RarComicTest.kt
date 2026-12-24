package org.leafoffice.feature.workspace.comic

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.leafoffice.core.data.FileTooLargeException
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** Unpacks real RAR archives (see assets/rar/README.md) and checks every byte by checksum. */
@RunWith(AndroidJUnit4::class)
class RarComicTest {

    @get:Rule
    val temp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    private fun asset(name: String): File = temp.newFile().also { file ->
        InstrumentationRegistry.getInstrumentation().context.assets.open("rar/$name").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }

    private fun checksums(zip: File): Map<String, Long> = ZipFile(zip).use { z ->
        z.entries().asSequence().associate { e -> e.name to CRC32().apply { update(readEntry(z, e.name)) }.value }
    }

    @Test
    fun unpacksCompressedRar4() {
        val out = temp.newFile()
        assertTrue(repackRar(asset("rar4_normal.rar"), out, 1_000_000, wanted = { it.endsWith(".html") || it.endsWith(".txt") }) {})
        assertEquals(
            mapOf(
                "LibarchiveAddingTest.html" to 1577428579L,
                "testdir/LibarchiveAddingTest.html" to 1577428579L,
                "testdir/test.txt" to 3200819778L,
            ),
            checksums(out),
        )
    }

    @Test
    fun unpacksSolidRar5() {
        val out = temp.newFile()
        assertTrue(repackRar(asset("rar5_solid.rar"), out, 1_000_000, wanted = { it.endsWith(".bin") }) {})
        assertEquals(
            mapOf(
                "test.bin" to 2093641933L,
                "test1.bin" to 2115220166L,
                "test2.bin" to 4050038731L,
                "test3.bin" to 2679186393L,
                "test4.bin" to 281296596L,
                "test5.bin" to 3117503986L,
                "test6.bin" to 916736255L,
            ),
            checksums(out),
        )
    }

    @Test
    fun refusesPasswordProtectedAndOversizedArchives() {
        val error = assertThrows(IOException::class.java) {
            repackRar(asset("rar4_encrypted.rar"), temp.newFile(), 1_000_000, wanted = { true }) {}
        }
        assertTrue(error.message, error.message.orEmpty().contains("password"))
        assertThrows(FileTooLargeException::class.java) {
            repackRar(asset("rar5_solid.rar"), temp.newFile(), 5_000, wanted = { true }) {}
        }
    }

    @Test
    fun keepsThePagesOfADamagedArchive() {
        val whole = asset("rar5_solid.rar")
        val cut = temp.newFile().apply { writeBytes(whole.readBytes().copyOf((whole.length() * 6 / 10).toInt())) }
        val out = temp.newFile()
        assertFalse(repackRar(cut, out, 1_000_000, wanted = { true }) {})
        assertEquals(2093641933L, checksums(out)["test.bin"])
    }
}
