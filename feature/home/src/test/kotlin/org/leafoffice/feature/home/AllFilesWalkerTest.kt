package org.leafoffice.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AllFilesWalkerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun respectsDepthLimitAndSkipsHiddenAndAndroidDirs() {
        val root = tmp.newFolder("Download")
        File(root, "top.pdf").writeText("top")
        File(root, ".secret.pdf").writeText("hidden file")
        File(root, ".hiddenDir").apply {
            mkdirs()
            File(this, "nope.pdf").writeText("inside hidden")
        }
        File(root, "Android").apply {
            mkdirs()
            File(this, "data.pdf").writeText("android dir")
        }

        // Depth 8 subfolder should be included; depth 9 should be excluded.
        var dir = root
        for (i in 1..8) {
            dir = File(dir, "d$i").apply { mkdirs() }
        }
        File(dir, "depth8.pdf").writeText("ok")
        val depth9 = File(dir, "d9").apply { mkdirs() }
        File(depth9, "depth9.pdf").writeText("too deep")

        val walked = walkDocumentFiles(listOf("Download" to root), maxDepth = 8, maxFiles = 5000)
        val names = walked.map { it.file.name }.toSet()

        assertTrue(names.contains("top.pdf"))
        assertTrue(names.contains("depth8.pdf"))
        assertFalse(names.contains("depth9.pdf"))
        assertFalse(names.contains(".secret.pdf"))
        assertFalse(names.contains("nope.pdf"))
        assertFalse(names.contains("data.pdf"))

        val depth8Entry = walked.first { it.file.name == "depth8.pdf" }
        assertEquals("Download/d1/d2/d3/d4/d5/d6/d7/d8", depth8Entry.folder)
    }

    @Test
    fun respectsMaxFilesLimit() {
        val root = tmp.newFolder("Documents")
        for (i in 1..15) {
            File(root, "doc_$i.pdf").writeText("x")
        }

        val walked = walkDocumentFiles(listOf("Documents" to root), maxDepth = 8, maxFiles = 5)
        assertEquals(5, walked.size)
    }

    @Test
    fun deduplicatesAndSortsNewestFirst() {
        val items = listOf(
            RawDownloadItem("content://1", "a.pdf", 100L, 1000L, "Download"),
            RawDownloadItem("content://2", "a.pdf", 100L, 1000L, "Download"),
            RawDownloadItem("content://3", "b.xlsx", 200L, 3000L, "Documents"),
            RawDownloadItem("content://4", "c.docx", 150L, 2000L, "Download/Work"),
        )
        val result = deduplicateAndSort(items, limit = 10)
        assertEquals(listOf("b.xlsx", "c.docx", "a.pdf"), result.map { it.name })
    }
}
