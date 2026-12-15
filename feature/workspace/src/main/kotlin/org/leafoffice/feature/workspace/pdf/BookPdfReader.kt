package org.leafoffice.feature.workspace.pdf

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.viewmodel.compose.viewModel
import org.leafoffice.core.data.LeafData
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.WorkspaceUi
import org.leafoffice.feature.workspace.reader.PageCurlBook
import org.leafoffice.feature.workspace.reader.ReaderChrome
import org.leafoffice.feature.workspace.reader.ReaderTheme

/** Warms white paper towards sepia. */
private val SEPIA_FILTER = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.97f, 0f, 0f, 0f, 0f,
            0f, 0.93f, 0f, 0f, 0f,
            0f, 0f, 0.84f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** Light pages become dark with light text, keeping hues roughly where they were. */
private val NIGHT_PAGE_FILTER = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.82f, 0f, 0f, 0f, 225f,
            0f, -0.82f, 0f, 0f, 225f,
            0f, 0f, -0.82f, 0f, 220f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/**
 * Reading mode for PDFs added to the Library as books: one page at a time, turned like paper.
 * Tap the middle for the page scrubber and paper colour; switch to continuous scrolling there.
 */
@Composable
internal fun BookPdfReader(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    if (window.id in ui.readerScroll) {
        PdfViewer(window, ui, modifier)
        return
    }
    val context = LocalContext.current
    val data = remember(context) { LeafData.get(context) }
    val docs: OpenDocuments = viewModel()
    val session = remember(window.id) { docs.pdf(window) }
    val pager = remember(window.id) { ui.bookPager(window.id) }
    val theme = ReaderTheme.of(ui.nightPages, ui.sepiaPages)
    var chrome by remember { mutableStateOf(false) }
    BackHandler(enabled = chrome) { chrome = false }

    Box(modifier.background(theme.paper), contentAlignment = Alignment.Center) {
        when (val load = session.load) {
            PdfSession.Load.Opening -> CircularProgressIndicator()
            is PdfSession.Load.Failed -> PdfViewer(window, ui, Modifier.fillMaxSize())
            is PdfSession.Load.Ready -> {
                val doc = load.doc
                pager.pageCount = doc.pageCount
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val targetWidthPx = with(LocalDensity.current) { min(maxWidth, 900.dp).roundToPx() }
                    PageCurlBook(
                        state = pager,
                        paper = theme.paper,
                        onCenterTap = { chrome = !chrome },
                        modifier = Modifier.fillMaxSize(),
                    ) { index ->
                        val size = doc.pageSizes.getOrNull(index)
                        val aspect = if (size != null && size.height > 0f) size.width / size.height else 0.707f
                        val image = rememberPageImage(session, index, renderWidth(targetWidthPx, aspect))
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(theme.paper)
                                .padding(horizontal = 12.dp, vertical = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (image != null) {
                                Image(
                                    bitmap = image,
                                    contentDescription = "Page ${index + 1}",
                                    contentScale = ContentScale.Fit,
                                    filterQuality = FilterQuality.Medium,
                                    colorFilter = when (theme) {
                                        ReaderTheme.Night -> NIGHT_PAGE_FILTER
                                        ReaderTheme.Sepia -> SEPIA_FILTER
                                        ReaderTheme.Light -> null
                                    },
                                    modifier = Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true),
                                )
                            } else {
                                CircularProgressIndicator()
                            }
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = theme.ink.copy(alpha = 0.4f),
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                    ReaderChrome(
                        visible = chrome,
                        title = window.doc.name.substringBeforeLast('.'),
                        subtitle = "",
                        page = pager.page,
                        pageCount = doc.pageCount,
                        theme = theme,
                        onSeek = { pager.jumpTo(it) },
                        onTheme = { t ->
                            data.setNightPages(t == ReaderTheme.Night)
                            if (t != ReaderTheme.Night) data.setSepiaPages(t == ReaderTheme.Sepia)
                        },
                        onScrollMode = {
                            chrome = false
                            ui.readerScroll.add(window.id)
                        },
                    )
                }
            }
        }
    }
}
