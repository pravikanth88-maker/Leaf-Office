package org.leafoffice.feature.workspace.pdf

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import org.leafoffice.feature.workspace.ai.LiveAiFab
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import org.leafoffice.feature.workspace.input.PalmRejectionTracker
import org.leafoffice.feature.workspace.input.isEraser
import org.leafoffice.feature.workspace.input.isSideButtonPressed
import org.leafoffice.feature.workspace.input.isStylus
import org.leafoffice.feature.workspace.input.pressureToScale
import org.leafoffice.feature.workspace.input.stylusHover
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
import org.leafoffice.core.pdf.PdfMatch
import org.leafoffice.core.pdf.PdfOpenException
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateListOf
import org.leafoffice.feature.workspace.Cmd
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.LocalWorkspaceCommands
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
 * - Search highlights every hit; thumbnails sit in a side rail on tablets, a grid on phones.
 * - Scroll position, zoom, pan and search belong to the tab, so switching tabs loses nothing.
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
            is PdfSession.Load.Failed -> if (load.reason == PdfOpenException.Reason.Encrypted) {
                PasswordUnlockPrompt(onUnlock = session::unlock)
            } else {
                PdfProblem(load.reason)
            }
            is PdfSession.Load.Ready -> PdfPages(load.doc, session, window.id, ui, window.doc.name, window.doc.uri)
        }
    }
}

@Composable
private fun PdfPages(doc: PdfDocument, session: PdfSession, id: Long, ui: WorkspaceUi, fileName: String, uri: String) {
    val viewer = remember(id) { ui.pdfViewer(id) }
    val scope = rememberCoroutineScope()
    val night = ui.nightPages

    SearchRunner(doc, session, viewer)
    LaunchedEffect(viewer.citationHighlight) {
        if (viewer.citationHighlight != null) {
            delay(4000)
            viewer.citationHighlight = null
        }
    }
    if (viewer.exportPagesOpen) {
        val base = fileName.substringBeforeLast('.').ifBlank { "Page" }
        PdfImageExportDialog(
            doc = doc,
            baseName = base,
            currentPage = viewer.currentPage,
            onDone = { ui.notice = it },
            onDismiss = { viewer.exportPagesOpen = false },
        )
    }
    if (viewer.extractTablesOpen) {
        PdfTableExtractDialog(
            uri = uri,
            baseName = fileName.substringBeforeLast('.').ifBlank { "PDF" },
            pageCount = doc.pageCount,
            currentPage = viewer.currentPage,
            onOpen = ui.openDocument,
            onDone = { ui.notice = it },
            onDismiss = { viewer.extractTablesOpen = false },
        )
    }
    if (viewer.extractPicturesOpen) {
        PdfPictureExtractDialog(
            uri = uri,
            baseName = fileName.substringBeforeLast('.').ifBlank { "PDF" },
            pageCount = doc.pageCount,
            currentPage = viewer.currentPage,
            onDone = { ui.notice = it },
            onDismiss = { viewer.extractPicturesOpen = false },
        )
    }
    if (viewer.aiOpen) {
        PdfAiSheet(
            session = session,
            viewer = viewer,
            onDismiss = { viewer.aiOpen = false },
            onOpenModels = {
                viewer.aiOpen = false
                viewer.modelCatalogOpen = true
            },
            onCitation = { page, nodeId -> scope.launch { goToCitation(session, viewer, page, nodeId) } },
        )
    }
    if (viewer.modelCatalogOpen) {
        ModelCatalogSheet(onDismiss = { viewer.modelCatalogOpen = false })
    }
    // Back closes an open panel before it minimizes the window.
    BackHandler(enabled = viewer.searchOpen || viewer.thumbnailsOpen || viewer.activeTool != PdfTool.None) {
        when {
            viewer.searchOpen -> viewer.closeSearch()
            viewer.activeTool != PdfTool.None -> viewer.activeTool = PdfTool.None
            else -> viewer.thumbnailsOpen = false
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                AnimatedVisibility(
                    viewer.thumbnailsOpen,
                    enter = expandHorizontally(LeafMotion.standard()) + fadeIn(LeafMotion.standard()),
                    exit = shrinkHorizontally(LeafMotion.standard()) + fadeOut(LeafMotion.quick()),
                ) {
                    ThumbnailRail(doc, session, viewer, night, onPick = { scope.launch { viewer.goToPage(it) } })
                }
            }
            PageArea(
                doc,
                session,
                viewer,
                id,
                ui,
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
        if (!wide) {
            // On a phone the grid covers the pages, so searching puts it away.
            AnimatedVisibility(
                viewer.thumbnailsOpen && !viewer.searchOpen,
                enter = fadeIn(LeafMotion.standard()) + scaleIn(LeafMotion.emphasized(), initialScale = 0.94f),
                exit = fadeOut(LeafMotion.quick()) + scaleOut(LeafMotion.standard(), targetScale = 0.94f),
            ) {
                ThumbnailGrid(
                    doc,
                    session,
                    viewer,
                    night,
                    onPick = {
                        viewer.thumbnailsOpen = false
                        scope.launch { viewer.goToPage(it) }
                    },
                    onClose = { viewer.thumbnailsOpen = false },
                )
            }
        }
        AnimatedVisibility(
            viewer.searchOpen,
            enter = slideInVertically(LeafMotion.emphasized()) { -it } + fadeIn(LeafMotion.standard()),
            exit = slideOutVertically(LeafMotion.standard()) { -it } + fadeOut(LeafMotion.quick()),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            SearchBar(viewer, session.canSearch)
        }
        AnimatedVisibility(
            !viewer.searchOpen && viewer.activeTool == PdfTool.None,
            enter = fadeIn(LeafMotion.standard()) + scaleIn(LeafMotion.emphasized(), initialScale = 0.9f),
            exit = fadeOut(LeafMotion.quick()) + scaleOut(LeafMotion.standard(), targetScale = 0.9f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(LeafSpacing.l),
        ) {
            LiveAiFab(onClick = { viewer.aiOpen = true })
        }
        AnimatedVisibility(
            (viewer.activeTool != PdfTool.None || viewer.hasMarkup || viewer.exporting) && !viewer.searchOpen,
            enter = slideInVertically(LeafMotion.emphasized()) { -it } + fadeIn(LeafMotion.standard()),
            exit = slideOutVertically(LeafMotion.standard()) { -it } + fadeOut(LeafMotion.quick()),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = LeafSpacing.s),
        ) {
            AnnotationToolBar(viewer, id)
        }
        viewer.pendingNote?.let { (pageIdx, at) ->
            var noteText by remember(pageIdx, at) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { viewer.pendingNote = null },
                title = { Text("Add note (Page ${pageIdx + 1})") },
                text = {
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        placeholder = { Text("Write a note...") },
                        singleLine = false,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (noteText.isNotBlank()) viewer.addNote(PdfNote(pageIdx, at, noteText.trim()))
                        viewer.pendingNote = null
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { viewer.pendingNote = null }) { Text("Cancel") }
                },
            )
        }
    }
}

/** The scrolling pages plus their gestures. */
@Composable
private fun PageArea(
    doc: PdfDocument,
    session: PdfSession,
    viewer: PdfViewerState,
    id: Long,
    ui: WorkspaceUi,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val zoomAnim = remember { Animatable(1f) }
    Box(
        modifier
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
        if (viewer.viewport.width > 0) PageList(doc, session, viewer, ui.zoomOf(id), ui.nightPages)
    }
}

@Composable
private fun PageList(doc: PdfDocument, session: PdfSession, viewer: PdfViewerState, zoom: Float, night: Boolean) {
    val density = LocalDensity.current
    val viewport = viewer.viewport
    val layout = remember(doc, viewport.width, zoom, density) {
        with(density) {
            val side = (if (viewport.width > 600.dp.roundToPx()) 32.dp else 12.dp).toPx()
            val fit = min(viewport.width - 2 * side, 840.dp.toPx())
            PdfLayout(doc.pageSizes, fit, zoom, 12.dp.roundToPx().toFloat(), side, viewport.width.toFloat())
        }
    }
    SideEffect { viewer.layout = layout }

    val contentWidth = layout.contentWidth.toInt()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = viewer.list,
            modifier = Modifier
                .fillMaxHeight()
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .exactWidth(contentWidth)
                .graphicsLayer { translationX = -viewer.panX.coerceIn(0f, viewer.maxPan) },
        ) {
            items(layout.pageCount, key = { it }) { index ->
                val hits = if (viewer.searchOpen) viewer.matchesByPage[index].orEmpty() else emptyList()
                Box(Modifier.exactSize(contentWidth, layout.itemHeight(index).toInt())) {
                    PdfPage(
                        session = session,
                        index = index,
                        widthPx = layout.pageWidth.toInt(),
                        heightPx = layout.pageHeight(index).toInt(),
                        aspect = doc.pageSizes[index].aspect,
                        scale = layout.pageScale(index),
                        hits = hits,
                        current = viewer.matches.getOrNull(viewer.currentMatch)?.takeIf { it.page == index },
                        night = night,
                        viewer = viewer,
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
    scale: Float,
    hits: List<PdfMatch>,
    current: PdfMatch?,
    night: Boolean,
    viewer: PdfViewerState,
    modifier: Modifier,
) {
    val image = rememberPageImage(session, index, renderWidth(widthPx, aspect))
    val activePoints = remember { mutableStateListOf<Offset>() }
    var activeScale by remember { mutableFloatStateOf(1f) }
    var hoverPos by remember { mutableStateOf<Offset?>(null) }
    val palmRejection = remember { PalmRejectionTracker() }
    val pageStrokes = viewer.strokes.filter { it.page == index }
    val pageNotes = viewer.notes.filter { it.page == index }
    val tool = viewer.activeTool

    Box(
        modifier
            .exactSize(widthPx, heightPx)
            .shadow(3.dp, RoundedCornerShape(2.dp))
            .background(if (night) NIGHT_PAPER else Color.White)
            .stylusHover { pos ->
                hoverPos = pos
                if (pos != null) palmRejection.recordStylus()
            }
            .then(
                if (tool == PdfTool.Note) {
                    Modifier.pointerInput(index, tool) {
                        detectTapGestures { offset ->
                            val norm = Offset(
                                (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                            )
                            viewer.pendingNote = index to norm
                        }
                    }
                } else {
                    Modifier.pointerInput(index, tool) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val stylus = down.isStylus
                            if (stylus) {
                                palmRejection.recordStylus()
                            } else if (tool == PdfTool.None || palmRejection.shouldRejectTouch()) {
                                return@awaitEachGesture
                            }
                            val w = size.width.coerceAtLeast(1)
                            val h = size.height.coerceAtLeast(1)
                            fun toNorm(p: Offset) = Offset((p.x / w).coerceIn(0f, 1f), (p.y / h).coerceIn(0f, 1f))

                            var erasing = down.isEraser || currentEvent.isSideButtonPressed()
                            activeScale = if (stylus) pressureToScale(down.pressure) else 1f
                            activePoints.clear()
                            if (erasing) {
                                viewer.eraseStrokesNear(index, toNorm(down.position))
                            } else {
                                activePoints.add(toNorm(down.position))
                            }
                            down.consume()

                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    if (!erasing && activePoints.size >= 2) {
                                        viewer.addStroke(
                                            PdfStroke(
                                                page = index,
                                                points = activePoints.toList(),
                                                isHighlight = tool == PdfTool.Highlight,
                                                widthScale = activeScale,
                                            ),
                                        )
                                    }
                                    activePoints.clear()
                                    break
                                }
                                if (ch.isStylus) palmRejection.recordStylus()
                                erasing = erasing || ch.isEraser || ev.isSideButtonPressed()
                                val norm = toNorm(ch.position)
                                if (erasing) {
                                    activePoints.clear()
                                    viewer.eraseStrokesNear(index, norm)
                                } else {
                                    activeScale = if (ch.isStylus) pressureToScale(ch.pressure) else 1f
                                    activePoints.add(norm)
                                }
                                ch.consume()
                            }
                        }
                    }
                },
            )
            .drawWithContent {
                drawContent()
                val blend = if (night) BlendMode.SrcOver else BlendMode.Multiply
                if (hits.isNotEmpty()) {
                    val pad = 1.5f * scale
                    for (hit in hits) {
                        val color = when {
                            hit == current -> if (night) CURRENT_HIT.copy(alpha = 0.55f) else CURRENT_HIT
                            night -> HIT.copy(alpha = 0.4f)
                            else -> HIT
                        }
                        for (r in hit.rects) {
                            drawRect(
                                color,
                                topLeft = Offset(r.left * scale - pad, r.top * scale - pad),
                                size = Size((r.right - r.left) * scale + 2 * pad, (r.bottom - r.top) * scale + 2 * pad),
                                blendMode = blend,
                            )
                        }
                    }
                }
                viewer.citationHighlight?.takeIf { it.page == index }?.let { ch ->
                    val r = ch.rect
                    val pad = 4.dp.toPx()
                    val tl = Offset(r.left * scale - pad, r.top * scale - pad)
                    val sz = Size((r.right - r.left) * scale + 2 * pad, (r.bottom - r.top) * scale + 2 * pad)
                    drawRect(Color(0xFF00BFA5).copy(alpha = 0.20f), topLeft = tl, size = sz)
                    drawRect(
                        Color(0xFF00897B),
                        topLeft = tl,
                        size = sz,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
                fun drawNormalizedStroke(pts: List<Offset>, isHighlight: Boolean, widthScale: Float) {
                    if (pts.size < 2) return
                    val path = Path().apply {
                        moveTo(pts.first().x * size.width, pts.first().y * size.height)
                        for (i in 1 until pts.size) {
                            lineTo(pts[i].x * size.width, pts[i].y * size.height)
                        }
                    }
                    drawPath(
                        path = path,
                        color = if (isHighlight) Color(0xFFFFEB3B).copy(alpha = 0.45f) else Color(0xFF1B6B47),
                        style = Stroke(
                            width = (if (isHighlight) 16.dp.toPx() else 2.5.dp.toPx()) * widthScale,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                        blendMode = if (isHighlight && !night) BlendMode.Multiply else BlendMode.SrcOver,
                    )
                }
                pageStrokes.forEach { drawNormalizedStroke(it.points, it.isHighlight, it.widthScale) }
                if (activePoints.isNotEmpty()) drawNormalizedStroke(activePoints, tool == PdfTool.Highlight, activeScale)
                hoverPos?.let { hp ->
                    drawCircle(
                        color = if (tool == PdfTool.Highlight) Color(0xFFFFEB3B).copy(alpha = 0.65f) else Color(0xFF1B6B47),
                        radius = if (tool == PdfTool.Highlight) 8.dp.toPx() else 3.dp.toPx(),
                        center = hp,
                    )
                }
                pageNotes.forEach { note ->
                    val cx = note.at.x * size.width
                    val cy = note.at.y * size.height
                    drawCircle(Color(0xFFFFB868), radius = 10.dp.toPx(), center = Offset(cx, cy))
                    drawCircle(Color(0xFF693C00), radius = 10.dp.toPx(), center = Offset(cx, cy), style = Stroke(width = 1.5.dp.toPx()))
                }
            },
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

/**
 * The best rendering of a page for [targetWidth]: whatever is already in memory at once, then a
 * fresh one at the right size. When something is already shown, waits a beat first, so a
 * moving pinch doesn't queue a render for every frame.
 */
@Composable
internal fun rememberPageImage(session: PdfSession, index: Int, targetWidth: Int): ImageBitmap? {
    var image by remember(session, index) { mutableStateOf(session.best(index)) }
    LaunchedEffect(session, index, targetWidth) {
        session.cached(index, targetWidth)?.let {
            image = it
            return@LaunchedEffect
        }
        if (image != null) delay(RERENDER_DELAY_MS)
        session.render(index, targetWidth)?.let { image = it }
    }
    return image
}

/** Render widths step in 128 px buckets, so a pinch re-renders a few times rather than every frame. */
internal fun renderWidth(widthPx: Int, aspect: Float): Int {
    val bucket = (widthPx + 127) / 128 * 128
    val maxByPixels = sqrt(MAX_PAGE_PIXELS / aspect).toInt()
    return min(bucket, maxByPixels).coerceAtLeast(64)
}

/** The markup pill: what the tool does, undo, saving a copy with the markup, and done. */
@Composable
private fun AnnotationToolBar(viewer: PdfViewerState, id: Long) {
    val command = LocalWorkspaceCommands.current
    val label = when (viewer.activeTool) {
        PdfTool.Highlight -> "Highlight: drag over text"
        PdfTool.Draw -> "Pen: drag on the page"
        PdfTool.Sign -> "Sign: draw your signature"
        PdfTool.Note -> "Note: tap where it goes"
        PdfTool.None -> "Markup isn't saved yet"
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 8.dp,
    ) {
        Row(
            Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            if (viewer.canUndoAnnotation) {
                TextButton(onClick = { viewer.undoAnnotation() }) {
                    Text("Undo", color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
            if (viewer.exporting) {
                CircularProgressIndicator(
                    Modifier.padding(horizontal = LeafSpacing.m).size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.inversePrimary,
                )
            } else if (viewer.hasMarkup) {
                TextButton(onClick = { command(id, Cmd.SaveMarkup) }) {
                    Text("Save copy", color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
            if (viewer.activeTool != PdfTool.None) {
                TextButton(onClick = { viewer.activeTool = PdfTool.None }) {
                    Text("Done", color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }
    }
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
private fun PasswordUnlockPrompt(onUnlock: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = Modifier.padding(LeafSpacing.xl).widthIn(max = 380.dp),
    ) {
        Column(Modifier.padding(LeafSpacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Password protected PDF", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = LeafSpacing.m))
            Text(
                "Enter the password to unlock in memory. It is never saved, and AI indexing stays RAM-only.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = LeafSpacing.xs, bottom = LeafSpacing.m),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
            TextButton(
                onClick = { onUnlock(password) },
                enabled = password.isNotEmpty(),
                modifier = Modifier.padding(top = LeafSpacing.s),
            ) {
                Text("Unlock")
            }
        }
    }
}

@Composable
private fun PdfProblem(reason: PdfOpenException.Reason) {
    val (icon, title, body) = when (reason) {
        PdfOpenException.Reason.Encrypted -> Triple(
            Icons.Outlined.Lock,
            "This PDF is password-protected",
            "Leaf Office can't open password-protected PDFs. Remove the password in another app, then open it here.",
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

private val HIT = Color(0xFFFFE066)
private val CURRENT_HIT = Color(0xFFFFA94D)

internal val NIGHT_PAPER = Color(0xFF1E1F1E)

/**
 * Night pages: inverts brightness but keeps hue (inversion followed by a 180° hue rotation), so
 * green headings stay green and charts keep their colours. Paper lands on charcoal, ink on soft
 * grey, rather than harsh white-on-black.
 */
internal val NIGHT_FILTER = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.482f, -1.201f, -0.121f, 0f, 245f,
            -0.358f, -0.361f, -0.121f, 0f, 245f,
            -0.358f, -1.201f, 0.719f, 0f, 245f,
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
