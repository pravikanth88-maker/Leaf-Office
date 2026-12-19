package org.leafoffice.feature.workspace.comic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.junrar.Archive
import com.github.junrar.exception.UnsupportedRarV5Exception
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

/** Natural sort so `page2.jpg` comes before `page10.jpg`. */
private val NATURAL_COMPARATOR = Comparator<String> { a, b ->
    val re = Regex("""(\d+|\D+)""")
    val pa = re.findAll(a.lowercase()).map { it.value }.toList()
    val pb = re.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(pa.size, pb.size)) {
        val na = pa[i].toLongOrNull()
        val nb = pb[i].toLongOrNull()
        val cmp = if (na != null && nb != null) na.compareTo(nb) else pa[i].compareTo(pb[i])
        if (cmp != 0) return@Comparator cmp
    }
    pa.size.compareTo(pb.size)
}

internal data class ComicPage(val name: String, val bytes: ByteArray)

internal sealed interface ComicLoad {
    data object Loading : ComicLoad
    data class Ready(val pages: List<ComicPage>) : ComicLoad
    data class Error(val message: String) : ComicLoad
}

/**
 * Reader for `.cbr` (RAR) and `.cbz` (ZIP) comic archives.
 * Supports smooth vertical reading mode with pinch-zoom and one-tap **Export to PDF**.
 */
@Composable
internal fun ComicViewer(window: DocWindow, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember(window.id) { mutableStateOf<ComicLoad>(ComicLoad.Loading) }
    var exporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var notice by remember { mutableStateOf<String?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }

    LaunchedEffect(window.doc.uri) {
        state = withContext(Dispatchers.IO) { loadComicArchive(context, Uri.parse(window.doc.uri)) }
    }

    val pdfSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { outUri ->
        val ready = state as? ComicLoad.Ready ?: return@rememberLauncherForActivityResult
        if (outUri == null) return@rememberLauncherForActivityResult
        exporting = true
        exportProgress = 0f
        notice = null
        scope.launch {
            val ok = exportComicToPdf(context, ready.pages, outUri) { exportProgress = it }
            exporting = false
            notice = if (ok) "Exported ${ready.pages.size} pages to PDF." else "PDF export failed."
        }
    }

    val transform = rememberTransformableState { zoomChange, _, _ ->
        zoom = (zoom * zoomChange).coerceIn(1f, 3f)
    }

    Box(modifier.fillMaxSize().background(Color(0xFF141715))) {
        when (val load = state) {
            ComicLoad.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is ComicLoad.Error -> Column(
                Modifier.align(Alignment.Center).padding(LeafSpacing.xl).widthIn(max = 400.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(load.message, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
            }
            is ComicLoad.Ready -> {
                Column(Modifier.fillMaxSize()) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Page $currentPage of ${load.pages.size}",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(
                                enabled = !exporting,
                                onClick = {
                                    val base = window.doc.name.substringBeforeLast('.').ifBlank { "comic" }
                                    pdfSaver.launch("$base.pdf")
                                },
                            ) {
                                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(LeafSpacing.xs))
                                Text(if (exporting) "Exporting…" else "Export PDF")
                            }
                        }
                    }
                    if (exporting) {
                        LinearProgressIndicator(progress = { exportProgress }, modifier = Modifier.fillMaxWidth())
                    }
                    notice?.let {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
                            )
                        }
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .transformable(transform)
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                            },
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        itemsIndexed(load.pages, key = { i, p -> "$i:${p.name}" }) { _, page ->
                            val bitmap = remember(page.name) {
                                BitmapFactory.decodeByteArray(page.bytes, 0, page.bytes.size)?.asImageBitmap()
                            }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap,
                                    contentDescription = page.name,
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().widthIn(max = 920.dp),
                                )
                            } else {
                                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                                    Text("Could not decode ${page.name}", color = Color.LightGray)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun isImageEntry(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in IMAGE_EXTENSIONS && !name.contains("__MACOSX")
}

private fun loadComicArchive(context: Context, uri: Uri): ComicLoad {
    val temp = File(context.cacheDir, "comic_open.bin")
    return try {
        val input = context.contentResolver.openInputStream(uri)
            ?: return ComicLoad.Error("Could not open this comic archive.")
        input.use { src -> temp.outputStream().use { dst -> src.copyTo(dst, 256 * 1024) } }

        val pages = if (looksLikeZip(temp)) {
            readZipImages(temp)
        } else {
            readRarImages(temp)
        }

        if (pages.isEmpty()) {
            ComicLoad.Error("No image pages were found inside this archive.")
        } else {
            ComicLoad.Ready(pages.sortedWith { a, b -> NATURAL_COMPARATOR.compare(a.name, b.name) })
        }
    } catch (_: UnsupportedRarV5Exception) {
        ComicLoad.Error("This .cbr uses RAR5 compression, which isn't supported yet. Repack it as .cbz (ZIP) to read or export it.")
    } catch (e: Exception) {
        ComicLoad.Error("Could not read this comic archive: ${e.message ?: "unsupported format"}")
    } finally {
        temp.delete()
    }
}

private fun looksLikeZip(file: File): Boolean {
    if (file.length() < 4) return false
    val magic = ByteArray(4)
    file.inputStream().use { it.read(magic) }
    return magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
}

private fun readZipImages(file: File): List<ComicPage> {
    val pages = mutableListOf<ComicPage>()
    ZipInputStream(file.inputStream().buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!entry.isDirectory && isImageEntry(entry.name)) {
                val out = ByteArrayOutputStream()
                zip.copyTo(out)
                pages += ComicPage(entry.name, out.toByteArray())
            }
            zip.closeEntry()
        }
    }
    return pages
}

private fun readRarImages(file: File): List<ComicPage> {
    val pages = mutableListOf<ComicPage>()
    Archive(file).use { archive ->
        var header = archive.nextFileHeader()
        while (header != null) {
            if (!header.isDirectory && isImageEntry(header.fileName)) {
                val out = ByteArrayOutputStream()
                archive.extractFile(header, out)
                pages += ComicPage(header.fileName, out.toByteArray())
            }
            header = archive.nextFileHeader()
        }
    }
    return pages
}

private suspend fun exportComicToPdf(
    context: Context,
    pages: List<ComicPage>,
    outUri: Uri,
    onProgress: (Float) -> Unit,
): Boolean = withContext(Dispatchers.IO) {
    val pdf = PdfDocument()
    try {
        pages.forEachIndexed { index, page ->
            val bmp: Bitmap = BitmapFactory.decodeByteArray(page.bytes, 0, page.bytes.size)
                ?: return@forEachIndexed
            val info = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, index + 1).create()
            val pdfPage = pdf.startPage(info)
            pdfPage.canvas.drawBitmap(bmp, 0f, 0f, null)
            pdf.finishPage(pdfPage)
            bmp.recycle()
            onProgress((index + 1).toFloat() / pages.size.coerceAtLeast(1))
        }
        val out = context.contentResolver.openOutputStream(outUri) ?: return@withContext false
        out.use { pdf.writeTo(it) }
        true
    } catch (_: Exception) {
        false
    } finally {
        pdf.close()
    }
}
