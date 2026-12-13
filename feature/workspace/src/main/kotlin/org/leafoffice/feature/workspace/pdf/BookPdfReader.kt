package org.leafoffice.feature.workspace.pdf

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.WorkspaceUi
import kotlin.math.absoluteValue

private val SEPIA_FILTER = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.96f, 0f, 0f, 0f, 8f,
            0f, 0.92f, 0f, 0f, 4f,
            0f, 0f, 0.82f, 0f, -6f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/**
 * Horizontal 3D page-turn book reader for PDFs added to the Library in Book Reading Mode.
 * Allows switching back to standard continuous-scroll PDF mode anytime.
 */
@Composable
internal fun BookPdfReader(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    var scrollFallback by remember(window.id) { mutableStateOf(false) }
    var controlsVisible by remember(window.id) { mutableStateOf(false) }
    if (scrollFallback) {
        PdfViewer(window, ui, modifier)
        return
    }

    val docs: OpenDocuments = viewModel()
    val session = remember(window.id) { docs.pdf(window) }
    val scope = rememberCoroutineScope()

    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        when (val load = session.load) {
            PdfSession.Load.Opening -> CircularProgressIndicator()
            is PdfSession.Load.Failed -> PdfViewer(window, ui, Modifier.fillMaxSize())
            is PdfSession.Load.Ready -> {
                val doc = load.doc
                val pagerState = rememberPagerState { doc.pageCount }
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    BoxWithConstraints(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.m),
                        contentAlignment = Alignment.Center,
                    ) {
                        val targetWidthPx = with(LocalDensity.current) { maxWidth.coerceAtMost(780.dp).roundToPx() }
                        HorizontalPager(
                            state = pagerState,
                            beyondViewportPageCount = 1,
                            modifier = Modifier
                                .widthIn(max = 780.dp)
                                .fillMaxSize(),
                        ) { index ->
                            val pageSize = doc.pageSizes.getOrNull(index)
                            val aspect = if (pageSize != null && pageSize.height > 0f) {
                                pageSize.width / pageSize.height
                            } else 0.707f
                            val image = rememberPageImage(session, index, targetWidthPx.coerceIn(400, 1600))
                            val pageOffset = (pagerState.currentPage - index) + pagerState.currentPageOffsetFraction

                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .zIndex(-pageOffset.absoluteValue)
                                    .graphicsLayer {
                                        cameraDistance = 16f * density
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                        rotationY = (pageOffset * -75f).coerceIn(-90f, 90f)
                                        alpha = (1f - pageOffset.absoluteValue * 0.3f).coerceIn(0f, 1f)
                                    }
                                    .pointerInput(index) {
                                        detectTapGestures { offset ->
                                            when {
                                                offset.x > size.width * 0.68f && index < doc.pageCount - 1 -> {
                                                    controlsVisible = false
                                                    scope.launch { pagerState.animateScrollToPage(index + 1) }
                                                }
                                                offset.x < size.width * 0.32f && index > 0 -> {
                                                    controlsVisible = false
                                                    scope.launch { pagerState.animateScrollToPage(index - 1) }
                                                }
                                                else -> controlsVisible = !controlsVisible
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (ui.nightPages) Color(0xFF141815) else Color(0xFFFBF8F1),
                                    shadowElevation = 10.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(aspect, matchHeightConstraintsFirst = true),
                                ) {
                                    if (image != null) {
                                        Image(
                                            bitmap = image,
                                            contentDescription = "Page ${index + 1}",
                                            contentScale = ContentScale.Fit,
                                            colorFilter = if (ui.nightPages) null else SEPIA_FILTER,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator()
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (controlsVisible) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            shadowElevation = 12.dp,
                            modifier = Modifier.padding(bottom = LeafSpacing.m),
                        ) {
                            Row(
                                Modifier.padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.m),
                            ) {
                                Text(
                                    "Book Mode · Page ${pagerState.currentPage + 1} / ${doc.pageCount}",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                IconButton(onClick = { scrollFallback = true }) {
                                    Icon(Icons.Rounded.ViewDay, contentDescription = "Switch to scroll PDF mode")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
