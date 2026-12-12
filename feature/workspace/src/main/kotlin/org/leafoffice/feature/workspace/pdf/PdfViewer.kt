package org.leafoffice.feature.workspace.pdf

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.pdf.PdfDocument
import org.leafoffice.core.pdf.PdfOpenException
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.WorkspaceUi
import kotlin.math.min
import kotlin.math.sqrt

/** Biggest bitmap one page may use (~24 MB). Deeper zoom is upscaled until tiled rendering lands. */
private const val MAX_PAGE_PIXELS = 6_000_000f

/** While a pinch is still moving, wait this long before re-rendering sharper pages. */
private const val RERENDER_DELAY_MS = 140L

private const val INDICATOR_LINGER_MS = 1200L

/**
 * The PDF viewer: pages in one continuous scroll, as in a desktop reader.
 *
 * - Pinch zooms into the point between the fingers; double-tap toggles 100 % / 200 %.
 * - Pages render off the main thread at the size they are shown. While zooming, the previous
 *   rendering is stretched on the GPU and replaced once the fingers settle.
 * - Scroll position, zoom and pan belong to the tab, so switching tabs never loses your place.
 */
@Composable
internal fun PdfViewer(window: DocWindow, ui: WorkspaceUi, modifier: Modifier = Modifier) {
    val docs: OpenDocuments = viewModel()
    val session = remember(window.id) { docs.pdf(window) }
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        when (val load = session.load) {
            PdfSession.Load.Opening -> CircularProgressIndicator()
            is PdfSession.Load.Failed -> PdfProblem(load.reason)
            is PdfSession.Load.Ready -> PdfPages(load.doc, session, window.id, ui)
        }
    }
}

@Composable
private fun PdfPages(doc: PdfDocument, session: PdfSession, id: Long, ui: WorkspaceUi) {
    val viewer = remember(id) { ui.pdfViewer(id) }
    val zoom = ui.zoomOf(id)
    val night = ui.nightPages
    val scope = rememberCoroutineScope()
    val zoomAnim = remember { Animatable(1f) }

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { viewer.viewport = it }
            // Pinch: watched before the list sees the pointers, so two fingers zoom instead of scroll.
            .pointerInput(id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            val change = event.calculateZoom()
                            if (change != 1f) ui.setZoom(id, ui.zoomOf(id) * change, event.calculateCentroid())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(id) {
                detectTapGestures(
                    onDoubleTap = { at ->
                        val target = if (ui.zoomOf(id) < 1.5f) 2f else 1f
                        scope.launch {
                            zoomAnim.snapTo(ui.zoomOf(id))
                            zoomAnim.animateTo(target, LeafMotion.standard()) { ui.setZoom(id, value, at) }
                        }
                    },
                )
            }
            // Sideways pan once a page is wider than the screen.
            .scrollable(
                state = remember(viewer) {
                    ScrollableState { delta ->
                        val old = viewer.panX
                        viewer.panX = (old - delta).coerceIn(0f, viewer.maxPan)
                        old - viewer.panX
                    }
                },
                orientation = Orientation.Horizontal,
            ),
    ) {
        val viewport = viewer.viewport
        if (viewport.width > 0) PageList(doc, session, viewer, ui, zoom, night)
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PageList(
    doc: PdfDocument,
    session: PdfSession,
    viewer: PdfViewerState,
    ui: WorkspaceUi,
    zoom: Float,
    night: Boolean,
) {
    val density = LocalDensity.current
    val viewport = viewer.viewport
    run {
        val layout = remember(doc, viewport.width, zoom, density) {
            with(density) {
                val side = (if (viewport.width > 600.dp.roundToPx()) 32.dp else 12.dp).toPx()
                val fit = min(viewport.width - 2 * side, 840.dp.toPx())
                PdfLayout(doc.pageSizes, fit, zoom, 12.dp.roundToPx().toFloat(), side, viewport.width.toFloat())
            }
        }
        SideEffect { viewer.layout = layout }

        val contentWidth = layout.contentWidth.toInt()
        LazyColumn(
            state = viewer.list,
            modifier = Modifier
                .fillMaxHeight()
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .exactWidth(contentWidth)
                .graphicsLayer { translationX = -viewer.panX.coerceIn(0f, viewer.maxPan) },
        ) {
            items(layout.pageCount, key = { it }) { index ->
                Box(Modifier.exactSize(contentWidth, layout.itemHeight(index).toInt())) {
                    PdfPage(
                        session = session,
                        index = index,
                        widthPx = layout.pageWidth.toInt(),
                        heightPx = layout.pageHeight(index).toInt(),
                        aspect = doc.pageSizes[index].aspect,
                        night = night,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = with(density) { layout.gapPx.toDp() }),
                    )
                }
            }
        }

        PageIndicator(viewer, layout.pageCount, Modifier.align(Alignment.BottomEnd))
    }
}

@Composable
private fun PdfPage(
    session: PdfSession,
    index: Int,
    widthPx: Int,
    heightPx: Int,
    aspect: Float,
    night: Boolean,
    modifier: Modifier,
) {
    val target = renderWidth(widthPx, aspect)
    var image by remember(session, index) { mutableStateOf<ImageBitmap?>(session.best(index)) }
    LaunchedEffect(session, index, target) {
        session.cached(index, target)?.let {
            image = it
            return@LaunchedEffect
        }
        if (image != null) delay(RERENDER_DELAY_MS)
        session.render(index, target)?.let { image = it }
    }
    Box(
        modifier
            .exactSize(widthPx, heightPx)
            .shadow(3.dp, RoundedCornerShape(2.dp))
            .background(if (night) NIGHT_PAPER else Color.White),
    ) {
        image?.let {
            Image(
                it,
                contentDescription = "Page ${index + 1}",
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.Medium,
                colorFilter = if (night) NIGHT_FILTER else null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Render widths step in 128 px buckets, so a pinch re-renders a few times rather than every frame. */
private fun renderWidth(widthPx: Int, aspect: Float): Int {
    val bucket = (widthPx + 127) / 128 * 128
    val maxByPixels = sqrt(MAX_PAGE_PIXELS / aspect).toInt()
    return min(bucket, maxByPixels).coerceAtLeast(64)
}

/** "3 / 12", shown while scrolling and for a moment after. */
@Composable
private fun PageIndicator(viewer: PdfViewerState, pageCount: Int, modifier: Modifier) {
    var visible by remember { mutableStateOf(false) }
    val scrolling = viewer.list.isScrollInProgress
    LaunchedEffect(scrolling) {
        if (scrolling) visible = true else {
            delay(INDICATOR_LINGER_MS)
            visible = false
        }
    }
    AnimatedVisibility(
        visible,
        enter = fadeIn(LeafMotion.quick()) + scaleIn(LeafMotion.emphasized(), initialScale = 0.8f),
        exit = fadeOut(LeafMotion.standard()),
        modifier = modifier.padding(LeafSpacing.l),
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Text(
                "${viewer.currentPage + 1} / $pageCount",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
            )
        }
    }
}

@Composable
private fun PdfProblem(reason: PdfOpenException.Reason) {
    val (icon, title, body) = when (reason) {
        PdfOpenException.Reason.Encrypted -> Triple(
            Icons.Outlined.Lock,
            "This PDF is password-protected",
            "Opening protected PDFs is coming in a later version.",
        )
        PdfOpenException.Reason.Damaged -> Triple(
            Icons.Outlined.ErrorOutline,
            "This PDF can't be read",
            "The file may be damaged, or it isn't really a PDF.",
        )
        PdfOpenException.Reason.NoAccess -> Triple(
            Icons.Outlined.FolderOff,
            "Leaf Office can't reach this file anymore",
            "It may have been moved or deleted. Open it again from your files.",
        )
    }
    Column(
        Modifier
            .widthIn(max = 360.dp)
            .padding(LeafSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = LeafSpacing.m),
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = LeafSpacing.xs),
        )
    }
}

private val NIGHT_PAPER = Color(0xFF1E1F1E)

/** Night pages: inverts ink and paper, landing on soft grey-on-charcoal rather than harsh white-on-black. */
private val NIGHT_FILTER = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.84f, 0f, 0f, 0f, 245f,
            0f, -0.84f, 0f, 0f, 245f,
            0f, 0f, -0.84f, 0f, 245f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** Exact pixel sizes, so the list's items match [PdfLayout]'s arithmetic to the pixel. */
private fun Modifier.exactSize(width: Int, height: Int) = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixed(width.coerceAtLeast(0), height.coerceAtLeast(0)))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

private fun Modifier.exactWidth(width: Int) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
