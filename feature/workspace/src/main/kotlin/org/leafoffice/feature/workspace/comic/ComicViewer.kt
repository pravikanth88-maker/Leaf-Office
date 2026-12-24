package org.leafoffice.feature.workspace.comic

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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import java.io.File
import java.util.UUID

internal sealed interface ComicLoad {
    data object Loading : ComicLoad
    data class Ready(val comic: ComicArchive) : ComicLoad
    data class Error(val message: String) : ComicLoad
}

private sealed interface PageImage {
    data object Loading : PageImage
    data class Ready(val bitmap: ImageBitmap) : PageImage
    data object Failed : PageImage
}

/**
 * Reader for `.cbz` (ZIP) and `.cbr` (RAR) comic archives.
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

    // The archive lives exactly as long as this effect, which closes it and deletes its copy.
    LaunchedEffect(window.doc.uri) {
        val job = coroutineContext
        var comic: ComicArchive? = null
        try {
            state = ComicLoad.Loading
            // NonCancellable, so an archive that finished opening is never lost unclosed;
            // checkActive still stops the copy early.
            state = withContext(NonCancellable + Dispatchers.IO) {
                try {
                    val file = File(context.cacheDir, "comics/${UUID.randomUUID()}.cbz")
                    val opened = ComicArchive.open(context, Uri.parse(window.doc.uri), file) { job.ensureActive() }
                    comic = opened
                    ComicLoad.Ready(opened)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ComicLoad.Error(e.message ?: "Could not read this comic.")
                }
            }
            if (comic?.incomplete == true) notice = "This comic is damaged. Some pages may be missing."
            awaitCancellation()
        } finally {
            comic?.close()
        }
    }

    val pdfSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { outUri ->
        val ready = state as? ComicLoad.Ready ?: return@rememberLauncherForActivityResult
        if (outUri == null) return@rememberLauncherForActivityResult
        exporting = true
        exportProgress = 0f
        notice = null
        scope.launch {
            val written = exportComicToPdf(context, ready.comic, outUri) { exportProgress = it }
            exporting = false
            val skipped = ready.comic.pages.size - written
            notice = when {
                written < 0 -> "PDF export failed."
                skipped > 0 -> "Exported $written pages to PDF. $skipped could not be read."
                else -> "Exported $written pages to PDF."
            }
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
                                "Page $currentPage of ${load.comic.pages.size}",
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
                        itemsIndexed(load.comic.pages, key = { i, p -> "$i:${p.name}" }) { _, page ->
                            ComicPageView(load.comic, page)
                        }
                    }
                }
            }
        }
    }
}

/** One page, decoded in the background and only while it is near the screen. */
@Composable
private fun ComicPageView(comic: ComicArchive, page: ComicPage) {
    val targetWidth = LocalContext.current.resources.displayMetrics.widthPixels.coerceIn(720, 2048)
    val image by produceState<PageImage>(PageImage.Loading, comic, page, targetWidth) {
        value = withContext(Dispatchers.IO) {
            comic.decode(page, targetWidth)?.let { PageImage.Ready(it.asImageBitmap()) } ?: PageImage.Failed
        }
    }
    val current = image
    if (page.width <= 0 || page.height <= 0 || current == PageImage.Failed) {
        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            Text("Could not decode ${page.name}", color = Color.LightGray)
        }
        return
    }
    // The page keeps its real shape while loading, so the list doesn't jump.
    Box(
        Modifier.widthIn(max = 920.dp).fillMaxWidth().aspectRatio(page.width.toFloat() / page.height),
        contentAlignment = Alignment.Center,
    ) {
        if (current is PageImage.Ready) {
            Image(
                bitmap = current.bitmap,
                contentDescription = page.name,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CircularProgressIndicator()
        }
    }
}
