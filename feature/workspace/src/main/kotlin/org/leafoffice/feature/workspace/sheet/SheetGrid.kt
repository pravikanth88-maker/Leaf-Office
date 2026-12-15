package org.leafoffice.feature.workspace.sheet

import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.leafoffice.feature.workspace.input.PalmRejectionTracker
import org.leafoffice.feature.workspace.input.isSideButtonPressed
import org.leafoffice.feature.workspace.input.isStylus
import org.leafoffice.feature.workspace.input.leafStylusHandwriting
import org.leafoffice.feature.workspace.input.stylusHover
import org.leafoffice.feature.workspace.sheet.chart.ChartOverlayLayer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DEFAULT_COL_WIDTH_DP = 96f
private const val DEFAULT_ROW_HEIGHT_DP = 34f
private const val ROW_HEADER_WIDTH_DP = 46f
private const val COL_HEADER_HEIGHT_DP = 30f
private const val HANDLE_HIT_RADIUS_DP = 18f

/** Prefix sums of column X offsets in pixels for O(log C) hit-testing and visible range slicing. */
internal class ColumnOffsets(
    val colCount: Int,
    val widthsPx: FloatArray,
    val prefixPx: FloatArray,
) {
    val totalWidthPx: Float get() = prefixPx[colCount]

    fun leftPx(col: Int): Float = prefixPx[col.coerceIn(0, colCount)]
    fun widthPx(col: Int): Float = if (col in 0 until colCount) widthsPx[col] else 0f

    fun colAtPx(xPx: Float): Int {
        if (colCount <= 0) return 0
        val clamped = xPx.coerceIn(0f, max(0f, totalWidthPx - 1f))
        var lo = 0
        var hi = colCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val start = prefixPx[mid]
            val end = prefixPx[mid + 1]
            when {
                clamped < start -> hi = mid - 1
                clamped >= end -> lo = mid + 1
                else -> return mid
            }
        }
        return (colCount - 1).coerceAtLeast(0)
    }
}

private fun buildColumnOffsets(colCount: Int, colWidths: Map<Int, Float>, scalePx: Float): ColumnOffsets {
    val widths = FloatArray(colCount)
    val prefix = FloatArray(colCount + 1)
    var acc = 0f
    for (c in 0 until colCount) {
        val w = (colWidths[c] ?: DEFAULT_COL_WIDTH_DP) * scalePx
        widths[c] = w
        prefix[c] = acc
        acc += w
    }
    prefix[colCount] = acc
    return ColumnOffsets(colCount, widths, prefix)
}

@Composable
internal fun SheetGrid(
    session: SheetSession,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()
    val decay = remember(density) { splineBasedDecay<Float>(density) }
    val textMeasurer = rememberTextMeasurer()
    val textCache = remember { LruCache<String, TextLayoutResult>(512) }

    val table = session.sheet
    val rows = table.rows
    val rowCount = max(rows.size + 12, 40)
    val colCount = max(table.columnCount + session.extraCols + 4, 12)

    val zoomClamped = zoom.coerceIn(0.5f, 2.0f)
    val dpToPx = density.density
    val rowNumWidthPx = ROW_HEADER_WIDTH_DP * dpToPx
    val colHeaderHeightPx = COL_HEADER_HEIGHT_DP * dpToPx
    val rowHeightPx = DEFAULT_ROW_HEIGHT_DP * dpToPx * zoomClamped
    val colOffsets = remember(colCount, table.colWidths, dpToPx, zoomClamped) {
        buildColumnOffsets(colCount, table.colWidths, dpToPx * zoomClamped)
    }

    val scrollX = remember { Animatable(0f) }
    val scrollY = remember { Animatable(0f) }

    var contextMenuAnchor by remember { mutableStateOf<DpOffset?>(null) }
    var lastTapTimeMs by remember { mutableStateOf(0L) }
    var lastTapCell by remember { mutableStateOf<CellRef?>(null) }
    var lastHeaderEdgeTapMs by remember { mutableStateOf(0L) }
    var lastHeaderEdgeCol by remember { mutableStateOf(-1) }
    var resizingCol by remember { mutableStateOf(-1) }
    var resizingWidthDp by remember { mutableFloatStateOf(0f) }
    var filterTarget by remember { mutableStateOf<Pair<CellRange, Int>?>(null) }

    val visibleRows = remember(rowCount, table.hiddenRows) {
        if (table.hiddenRows.isEmpty()) null else (0 until rowCount).filter { it !in table.hiddenRows }
    }
    val visRowCount = visibleRows?.size ?: rowCount
    fun actualRowAt(visIdx: Int): Int = visibleRows?.getOrNull(visIdx) ?: visIdx

    val mergedAnchors = remember(table.merged) {
        buildMap<CellRef, CellRange> {
            table.merged.forEach { m ->
                val n = m.normalized()
                put(CellRef(n.top, n.left), n)
            }
        }
    }
    val mergedCovered = remember(table.merged) {
        buildSet<CellRef> {
            table.merged.forEach { m ->
                val n = m.normalized()
                for (r in n.top..n.bottom) {
                    for (c in n.left..n.right) {
                        if (r != n.top || c != n.left) add(CellRef(r, c))
                    }
                }
            }
        }
    }

    val editorFocusRequester = remember { FocusRequester() }
    val palmRejection = remember { PalmRejectionTracker() }
    var hoverEdgeDir by remember { mutableStateOf(0) }
    LaunchedEffect(session.editingInPlace) {
        if (session.editingInPlace) {
            editorFocusRequester.requestFocus()
        }
    }

    val colorScheme = MaterialTheme.colorScheme
    val gridLineColor = colorScheme.outlineVariant.copy(alpha = 0.55f)
    val headerBgColor = colorScheme.surfaceContainerHigh
    val headerTextColor = colorScheme.onSurfaceVariant
    val cellBgColor = colorScheme.surface
    val altBgColor = colorScheme.surfaceContainerLowest
    val activeBorderColor = colorScheme.primary
    val selectionFillColor = colorScheme.primary.copy(alpha = 0.14f)
    val headerHighlightColor = colorScheme.primary.copy(alpha = 0.16f)
    val defaultTextColor = colorScheme.onSurface

    val baseFontSp = 13f * zoomClamped
    val headerFontSp = 11.5f * zoomClamped

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (session.editingInPlace) {
                    when (event.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            session.commitEditing(moveRowDelta = 1)
                            true
                        }
                        Key.Tab -> {
                            session.commitEditing(moveColDelta = if (event.isShiftPressed) -1 else 1)
                            true
                        }
                        Key.Escape -> {
                            session.cancelEditing()
                            true
                        }
                        else -> false
                    }
                } else {
                    when {
                        event.isCtrlPressed && event.key == Key.C -> { session.copySelection(context); true }
                        event.isCtrlPressed && event.key == Key.X -> { session.cutSelection(context); true }
                        event.isCtrlPressed && event.key == Key.V -> { session.pasteFromClipboard(context); true }
                        event.isCtrlPressed && event.key == Key.Z -> { session.undo(); true }
                        event.isCtrlPressed && event.key == Key.Y -> { session.redo(); true }
                        event.key == Key.DirectionUp -> { session.moveActive(-1, 0, event.isShiftPressed); true }
                        event.key == Key.DirectionDown -> { session.moveActive(1, 0, event.isShiftPressed); true }
                        event.key == Key.DirectionLeft -> { session.moveActive(0, -1, event.isShiftPressed); true }
                        event.key == Key.DirectionRight -> { session.moveActive(0, 1, event.isShiftPressed); true }
                        event.key == Key.Enter || event.key == Key.NumPadEnter -> { session.moveActive(1, 0, false); true }
                        event.key == Key.Tab -> { session.moveActive(0, if (event.isShiftPressed) -1 else 1, false); true }
                        event.key == Key.Delete || event.key == Key.Backspace -> { session.clearSelection(); true }
                        event.key == Key.F2 -> { session.startEditing(); true }
                        else -> false
                    }
                }
            },
    ) {
        val viewportW = constraints.maxWidth.toFloat()
        val viewportH = constraints.maxHeight.toFloat()
        val maxScrollX = max(0f, colOffsets.totalWidthPx - (viewportW - rowNumWidthPx))
        val maxScrollY = max(0f, visRowCount * rowHeightPx - (viewportH - colHeaderHeightPx))

        LaunchedEffect(hoverEdgeDir) {
            while (hoverEdgeDir != 0) {
                scrollY.snapTo((scrollY.value + hoverEdgeDir * 14f).coerceIn(0f, maxScrollY))
                kotlinx.coroutines.delay(16L)
            }
        }

        LaunchedEffect(maxScrollX, maxScrollY) {
            if (scrollX.value > maxScrollX) scrollX.snapTo(maxScrollX)
            if (scrollY.value > maxScrollY) scrollY.snapTo(maxScrollY)
        }

        val frozenRows = table.frozenRows.coerceIn(0, 10)
        val frozenCols = table.frozenCols.coerceIn(0, 6)
        val frozenWidthPx = if (frozenCols > 0) colOffsets.leftPx(min(frozenCols, colCount)) else 0f
        val frozenHeightPx = frozenRows * rowHeightPx

        fun screenToGridCol(screenX: Float): Int {
            val contentX = screenX - rowNumWidthPx
            if (contentX < frozenWidthPx) return colOffsets.colAtPx(contentX)
            return colOffsets.colAtPx(contentX + scrollX.value)
        }

        fun screenToGridRow(screenY: Float): Int {
            val contentY = screenY - colHeaderHeightPx
            val visIdx = if (contentY < frozenHeightPx) {
                (contentY / rowHeightPx).toInt().coerceIn(0, (visRowCount - 1).coerceAtLeast(0))
            } else {
                ((contentY + scrollY.value) / rowHeightPx).toInt().coerceIn(0, (visRowCount - 1).coerceAtLeast(0))
            }
            return actualRowAt(visIdx)
        }

        fun colScreenRight(col: Int): Float {
            val rightContent = colOffsets.leftPx(col) + colOffsets.widthPx(col)
            return if (col < frozenCols) rowNumWidthPx + rightContent else rowNumWidthPx + rightContent - scrollX.value
        }

        fun headerEdgeColAt(x: Float, y: Float): Int {
            if (y > colHeaderHeightPx || x < rowNumWidthPx) return -1
            val hitPx = 12f * dpToPx
            val approxCol = screenToGridCol(x)
            for (c in max(0, approxCol - 1)..min(colCount - 1, approxCol + 1)) {
                if (abs(x - colScreenRight(c)) <= hitPx) return c
            }
            return -1
        }

        fun handleCornerHit(pos: Offset): Int {
            // 1 = top-left handle, 2 = bottom-right handle, 0 = none
            val norm = session.selection.normalized()
            val hitPx = HANDLE_HIT_RADIUS_DP * dpToPx
            val leftX = rowNumWidthPx + colOffsets.leftPx(norm.left) - (if (norm.left < frozenCols) 0f else scrollX.value)
            val topY = colHeaderHeightPx + norm.top * rowHeightPx - (if (norm.top < frozenRows) 0f else scrollY.value)
            val rightX = rowNumWidthPx + colOffsets.leftPx(norm.right) + colOffsets.widthPx(norm.right) - (if (norm.right < frozenCols) 0f else scrollX.value)
            val bottomY = colHeaderHeightPx + (norm.bottom + 1) * rowHeightPx - (if (norm.bottom < frozenRows) 0f else scrollY.value)
            if (norm.rowCount > 1 || norm.colCount > 1) {
                if ((pos - Offset(leftX, topY)).getDistance() <= hitPx) return 1
                if ((pos - Offset(rightX, bottomY)).getDistance() <= hitPx) return 2
            } else {
                if ((pos - Offset(rightX, bottomY)).getDistance() <= hitPx) return 3 // fill handle
            }
            return 0
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .leafStylusHandwriting { session.startEditing() }
                .stylusHover { pos ->
                    if (pos == null) {
                        hoverEdgeDir = 0
                    } else {
                        palmRejection.recordStylus()
                        val edgePx = 48f * dpToPx
                        hoverEdgeDir = when {
                            pos.y in colHeaderHeightPx..(colHeaderHeightPx + edgePx) -> -1
                            pos.y >= viewportH - edgePx -> 1
                            else -> 0
                        }
                    }
                }
                .pointerInput(colCount, rowCount, maxScrollX, maxScrollY, zoomClamped) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPos = down.position
                        val downTime = System.currentTimeMillis()
                        val isStylus = down.isStylus
                        if (isStylus) {
                            palmRejection.recordStylus()
                        } else if (palmRejection.shouldRejectTouch()) {
                            return@awaitEachGesture
                        }
                        val rightClick = currentEvent.buttons.isSecondaryPressed || (isStylus && currentEvent.isSideButtonPressed())
                        if (rightClick) {
                            if (downPos.x >= rowNumWidthPx && downPos.y >= colHeaderHeightPx) {
                                val r = screenToGridRow(downPos.y)
                                val c = screenToGridCol(downPos.x)
                                if (!session.selection.contains(r, c)) session.select(r, c)
                            }
                            contextMenuAnchor = with(density) { DpOffset(downPos.x.toDp(), downPos.y.toDp()) }
                            return@awaitEachGesture
                        }
                        if (isStylus && downPos.x >= rowNumWidthPx && downPos.y >= colHeaderHeightPx) {
                            val anchor = CellRef(screenToGridRow(downPos.y), screenToGridCol(downPos.x))
                            session.select(anchor.row, anchor.col)
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                palmRejection.recordStylus()
                                if (ch.positionChanged()) {
                                    val r = screenToGridRow(ch.position.y.coerceAtLeast(colHeaderHeightPx))
                                    val c = screenToGridCol(ch.position.x.coerceAtLeast(rowNumWidthPx))
                                    session.selectRange(anchor, CellRef(r, c))
                                    ch.consume()
                                }
                            }
                            return@awaitEachGesture
                        }

                        val edgeCol = headerEdgeColAt(downPos.x, downPos.y)
                        if (edgeCol >= 0) {
                            if (downTime - lastHeaderEdgeTapMs < viewConfig.doubleTapTimeoutMillis && lastHeaderEdgeCol == edgeCol) {
                                // Double-tap edge: auto-fit widest of first 200 rows.
                                val style = TextStyle(fontSize = baseFontSp.sp)
                                var maxW = 64f
                                val sampleLimit = min(rows.size, 200)
                                for (r in 0 until sampleLimit) {
                                    val raw = rows.getOrNull(r)?.getOrNull(edgeCol).orEmpty()
                                    if (raw.isEmpty()) continue
                                    val disp = FormulaEngine.evaluate(raw, rows)
                                    val measured = textMeasurer.measure(disp, style = style, maxLines = 1).size.width / (dpToPx * zoomClamped) + 20f
                                    if (measured > maxW) maxW = measured
                                }
                                session.setColumnWidth(edgeCol, maxW)
                                lastHeaderEdgeTapMs = 0L
                                return@awaitEachGesture
                            }
                            lastHeaderEdgeTapMs = downTime
                            lastHeaderEdgeCol = edgeCol
                            val startWidthDp = table.colWidths[edgeCol] ?: DEFAULT_COL_WIDTH_DP
                            var totalDx = 0f
                            resizingCol = edgeCol
                            resizingWidthDp = startWidthDp
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    session.setColumnWidth(edgeCol, resizingWidthDp)
                                    resizingCol = -1
                                    break
                                }
                                totalDx += ch.position.x - ch.previousPosition.x
                                resizingWidthDp = (startWidthDp + totalDx / (dpToPx * zoomClamped)).coerceIn(48f, 360f)
                                ch.consume()
                            }
                            return@awaitEachGesture
                        }

                        val handleHit = handleCornerHit(downPos)
                        if (handleHit == 3) {
                            var target = session.active
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    session.fillSelectionTo(target)
                                    break
                                }
                                if (ch.positionChanged()) {
                                    val r = screenToGridRow(ch.position.y.coerceAtLeast(colHeaderHeightPx))
                                    val c = screenToGridCol(ch.position.x.coerceAtLeast(rowNumWidthPx))
                                    target = CellRef(r, c)
                                    ch.consume()
                                }
                            }
                            return@awaitEachGesture
                        }
                        if (handleHit != 0) {
                            val norm = session.selection.normalized()
                            val fixedCorner = if (handleHit == 1) CellRef(norm.bottom, norm.right) else CellRef(norm.top, norm.left)
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                if (ch.positionChanged()) {
                                    val r = screenToGridRow(ch.position.y.coerceAtLeast(colHeaderHeightPx))
                                    val c = screenToGridCol(ch.position.x.coerceAtLeast(rowNumWidthPx))
                                    session.selectRange(fixedCorner, CellRef(r, c))
                                    ch.consume()
                                }
                            }
                            return@awaitEachGesture
                        }

                        // Header drag/tap selection
                        if (downPos.x < rowNumWidthPx && downPos.y < colHeaderHeightPx) {
                            session.selectRange(CellRef(0, 0), CellRef(rowCount - 1, colCount - 1))
                            return@awaitEachGesture
                        }
                        if (downPos.y < colHeaderHeightPx && downPos.x >= rowNumWidthPx) {
                            val startCol = screenToGridCol(downPos.x)
                            session.selectRange(CellRef(0, startCol), CellRef(rowCount - 1, startCol))
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                if (ch.positionChanged()) {
                                    val curCol = screenToGridCol(ch.position.x.coerceAtLeast(rowNumWidthPx))
                                    session.selectRange(CellRef(0, startCol), CellRef(rowCount - 1, curCol))
                                    ch.consume()
                                }
                            }
                            return@awaitEachGesture
                        }
                        if (downPos.x < rowNumWidthPx && downPos.y >= colHeaderHeightPx) {
                            val startRow = screenToGridRow(downPos.y)
                            session.selectRange(CellRef(startRow, 0), CellRef(startRow, colCount - 1))
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                if (ch.positionChanged()) {
                                    val curRow = screenToGridRow(ch.position.y.coerceAtLeast(colHeaderHeightPx))
                                    session.selectRange(CellRef(startRow, 0), CellRef(curRow, colCount - 1))
                                    ch.consume()
                                }
                            }
                            return@awaitEachGesture
                        }

                        // Body: tap, double-tap, long-press+drag or menu, 2D pan/fling, pinch zoom, wheel.
                        val velocityTracker = VelocityTracker()
                        var moved = false
                        var longPressed = false
                        var dragSelectMode = false
                        var anchorCell: CellRef? = null

                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Scroll) {
                                val delta = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                                scope.launch {
                                    scrollX.snapTo((scrollX.value + delta.x * 48f).coerceIn(0f, maxScrollX))
                                    scrollY.snapTo((scrollY.value + delta.y * 48f).coerceIn(0f, maxScrollY))
                                }
                                ev.changes.forEach { it.consume() }
                                break
                            }
                            val pressedCount = ev.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                val zoomChange = ev.calculateZoom()
                                val pan = ev.calculatePan()
                                val centroid = ev.calculateCentroid()
                                if (zoomChange != 1f) {
                                    val oldZoom = zoomClamped
                                    val newZoom = (oldZoom * zoomChange).coerceIn(0.5f, 2.0f)
                                    if (newZoom != oldZoom) {
                                        val ratio = newZoom / oldZoom
                                        val cx = (centroid.x - rowNumWidthPx).coerceAtLeast(0f)
                                        val cy = (centroid.y - colHeaderHeightPx).coerceAtLeast(0f)
                                        onZoomChange(newZoom)
                                        scope.launch {
                                            scrollX.snapTo(((scrollX.value + cx) * ratio - cx).coerceIn(0f, maxScrollX))
                                            scrollY.snapTo(((scrollY.value + cy) * ratio - cy).coerceIn(0f, maxScrollY))
                                        }
                                    }
                                }
                                if (pan != Offset.Zero) {
                                    scope.launch {
                                        scrollX.snapTo((scrollX.value - pan.x).coerceIn(0f, maxScrollX))
                                        scrollY.snapTo((scrollY.value - pan.y).coerceIn(0f, maxScrollY))
                                    }
                                }
                                moved = true
                                ev.changes.forEach { it.consume() }
                                continue
                            }

                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!longPressed && !moved && System.currentTimeMillis() - downTime >= viewConfig.longPressTimeoutMillis) {
                                longPressed = true
                                val r = screenToGridRow(downPos.y)
                                val c = screenToGridCol(downPos.x)
                                anchorCell = CellRef(r, c)
                                session.select(r, c)
                            }

                            if (!ch.pressed) {
                                if (longPressed && !dragSelectMode) {
                                    contextMenuAnchor = with(density) { DpOffset(downPos.x.toDp(), downPos.y.toDp()) }
                                } else if (!moved && !longPressed) {
                                    val r = screenToGridRow(downPos.y)
                                    val c = screenToGridCol(downPos.x)
                                    val tapped = CellRef(r, c)
                                    if (session.editingInPlace && session.formulaText.startsWith("=")) {
                                        session.insertPointRef(a1(tapped))
                                    } else {
                                        val tableHdr = table.tables.firstOrNull { tbl ->
                                            val n = tbl.range.normalized()
                                            tbl.headerRow && r == n.top && c in n.left..n.right
                                        }
                                        val cellRight = colScreenRight(c)
                                        if (tableHdr != null && downPos.x >= cellRight - 22f * dpToPx) {
                                            filterTarget = tableHdr.range to c
                                        } else if (downTime - lastTapTimeMs < viewConfig.doubleTapTimeoutMillis && lastTapCell == tapped) {
                                            session.select(r, c)
                                            session.startEditing()
                                            lastTapTimeMs = 0L
                                            lastTapCell = null
                                        } else {
                                            session.select(r, c)
                                            lastTapTimeMs = downTime
                                            lastTapCell = tapped
                                        }
                                    }
                                } else if (moved && !dragSelectMode) {
                                    val vel = velocityTracker.calculateVelocity()
                                    scope.launch {
                                        if (abs(vel.x) > 120f) scrollX.animateDecay(-vel.x, decay) {
                                            if (value < 0f || value > maxScrollX) {
                                                scope.launch { scrollX.snapTo(value.coerceIn(0f, maxScrollX)) }
                                            }
                                        }
                                    }
                                    scope.launch {
                                        if (abs(vel.y) > 120f) scrollY.animateDecay(-vel.y, decay) {
                                            if (value < 0f || value > maxScrollY) {
                                                scope.launch { scrollY.snapTo(value.coerceIn(0f, maxScrollY)) }
                                            }
                                        }
                                    }
                                }
                                break
                            }

                            val dist = (ch.position - downPos).getDistance()
                            if (longPressed) {
                                if (dist > viewConfig.touchSlop) {
                                    dragSelectMode = true
                                    val anchor = anchorCell ?: CellRef(screenToGridRow(downPos.y), screenToGridCol(downPos.x))
                                    val end = CellRef(
                                        screenToGridRow(ch.position.y.coerceAtLeast(colHeaderHeightPx)),
                                        screenToGridCol(ch.position.x.coerceAtLeast(rowNumWidthPx)),
                                    )
                                    session.selectRange(anchor, end)
                                    ch.consume()
                                }
                            } else if (dist > viewConfig.touchSlop || moved) {
                                moved = true
                                val delta = ch.position - ch.previousPosition
                                velocityTracker.addPosition(ch.uptimeMillis, ch.position)
                                scope.launch {
                                    scrollX.snapTo((scrollX.value - delta.x).coerceIn(0f, maxScrollX))
                                    scrollY.snapTo((scrollY.value - delta.y).coerceIn(0f, maxScrollY))
                                }
                                ch.consume()
                            }
                        }
                    }
                },
        ) {
            val sx = scrollX.value
            val sy = scrollY.value
            val normSel = session.selection.normalized()

            val firstVisRow = max(frozenRows, floor((sy + frozenHeightPx) / rowHeightPx).toInt())
            val lastVisRow = min(visRowCount - 1, ceil((sy + size.height - colHeaderHeightPx) / rowHeightPx).toInt())
            val firstVisCol = max(frozenCols, colOffsets.colAtPx(sx + frozenWidthPx))
            val lastVisCol = min(colCount - 1, colOffsets.colAtPx(sx + size.width - rowNumWidthPx))

            // Helper to draw a region of cells (handles normal, frozen rows, frozen cols, and top-left frozen corner).
            fun DrawScope.drawCellRegion(
                rStart: Int, rEnd: Int, cStart: Int, cEnd: Int,
                offsetX: Float, offsetY: Float,
                clipLeft: Float, clipTop: Float, clipRight: Float, clipBottom: Float,
            ) {
                if (rStart > rEnd || cStart > cEnd || clipRight <= clipLeft || clipBottom <= clipTop) return
                clipRect(clipLeft, clipTop, clipRight, clipBottom) {
                    for (visR in rStart..rEnd) {
                        val r = actualRowAt(visR)
                        val y = colHeaderHeightPx + visR * rowHeightPx - offsetY
                        val row = rows.getOrNull(r)
                        val rowBg = if (visR % 2 == 1) altBgColor else cellBgColor
                        for (c in cStart..cEnd) {
                            val cellRef = CellRef(r, c)
                            if (cellRef in mergedCovered) continue
                            val mergeSpan = mergedAnchors[cellRef]
                            val w = if (mergeSpan != null) {
                                (mergeSpan.left..mergeSpan.right).sumOf { mc ->
                                    (if (mc == resizingCol) resizingWidthDp * dpToPx * zoomClamped else colOffsets.widthPx(mc)).toDouble()
                                }.toFloat()
                            } else if (c == resizingCol) {
                                resizingWidthDp * dpToPx * zoomClamped
                            } else {
                                colOffsets.widthPx(c)
                            }
                            val h = if (mergeSpan != null) mergeSpan.rowCount * rowHeightPx else rowHeightPx
                            val x = rowNumWidthPx + colOffsets.leftPx(c) - offsetX
                            val style = table.styles[cellRef]
                            val bg = style?.fillColor?.let(::Color) ?: rowBg
                            drawRect(bg, Offset(x, y), Size(w, h))
                            if (normSel.contains(r, c)) {
                                drawRect(selectionFillColor, Offset(x, y), Size(w, h))
                            }
                            drawRect(gridLineColor, Offset(x, y), Size(w, h), style = Stroke(width = 1f))
                            if (style?.border == true) {
                                drawRect(defaultTextColor.copy(alpha = 0.75f), Offset(x, y), Size(w, h), style = Stroke(width = 2f))
                            }

                            val raw = row?.getOrNull(c).orEmpty()
                            if (raw.isNotEmpty()) {
                                val display = XlsxStyles.formatDisplay(session.displayValue(r, c), style)
                                val isNum = display.toDoubleOrNull() != null
                                val align = style?.hAlign ?: HAlign.Auto
                                val rightAlign = align == HAlign.Right || (align == HAlign.Auto && isNum)
                                val centerAlign = align == HAlign.Center
                                val textColor = style?.textColor?.let(::Color) ?: defaultTextColor
                                val cacheKey = "${display}|${style?.bold}|${style?.italic}|${style?.underline}|${textColor.value}|${w.roundToInt()}|${baseFontSp}"
                                val layout = textCache.get(cacheKey) ?: textMeasurer.measure(
                                    text = display,
                                    style = TextStyle(
                                        color = textColor,
                                        fontSize = baseFontSp.sp,
                                        fontWeight = if (style?.bold == true) FontWeight.Bold else FontWeight.Normal,
                                        fontStyle = if (style?.italic == true) FontStyle.Italic else FontStyle.Normal,
                                        textDecoration = if (style?.underline == true) TextDecoration.Underline else TextDecoration.None,
                                    ),
                                    maxLines = if (style?.wrap == true) 3 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                    constraints = Constraints(maxWidth = max(4, (w - 14f * dpToPx).roundToInt())),
                                ).also { textCache.put(cacheKey, it) }

                                val pad = 7f * dpToPx
                                val tx = when {
                                    centerAlign -> x + (w - layout.size.width) / 2f
                                    rightAlign -> x + w - pad - layout.size.width
                                    else -> x + pad
                                }
                                val ty = y + (h - layout.size.height) / 2f
                                drawText(layout, topLeft = Offset(tx, ty))
                            }
                            val isTableHdr = table.tables.any { tbl ->
                                val n = tbl.range.normalized()
                                tbl.headerRow && r == n.top && c in n.left..n.right
                            }
                            if (isTableHdr) {
                                val arrowLayout = textCache.get("FLT|$headerFontSp") ?: textMeasurer.measure(
                                    "▼",
                                    style = TextStyle(color = Color.White.copy(alpha = 0.85f), fontSize = (9f * zoomClamped).sp),
                                    maxLines = 1,
                                ).also { textCache.put("FLT|$headerFontSp", it) }
                                drawText(arrowLayout, topLeft = Offset(x + w - arrowLayout.size.width - 4f * dpToPx, y + (h - arrowLayout.size.height) / 2f))
                            }
                        }
                    }

                    // Active selection border + handles inside this region
                    val selLeft = rowNumWidthPx + colOffsets.leftPx(normSel.left) - offsetX
                    val selTop = colHeaderHeightPx + normSel.top * rowHeightPx - offsetY
                    val selRight = rowNumWidthPx + colOffsets.leftPx(normSel.right) + colOffsets.widthPx(normSel.right) - offsetX
                    val selBottom = colHeaderHeightPx + (normSel.bottom + 1) * rowHeightPx - offsetY
                    drawRect(
                        color = activeBorderColor,
                        topLeft = Offset(selLeft, selTop),
                        size = Size(selRight - selLeft, selBottom - selTop),
                        style = Stroke(width = 2.2f * dpToPx),
                    )
                }
            }

            // 1. Main scrollable body
            drawCellRegion(
                firstVisRow, lastVisRow, firstVisCol, lastVisCol,
                sx, sy,
                rowNumWidthPx + frozenWidthPx, colHeaderHeightPx + frozenHeightPx, size.width, size.height,
            )
            // 2. Frozen top rows
            if (frozenRows > 0) {
                drawCellRegion(
                    0, frozenRows - 1, firstVisCol, lastVisCol,
                    sx, 0f,
                    rowNumWidthPx + frozenWidthPx, colHeaderHeightPx, size.width, colHeaderHeightPx + frozenHeightPx,
                )
            }
            // 3. Frozen left columns
            if (frozenCols > 0) {
                drawCellRegion(
                    firstVisRow, lastVisRow, 0, frozenCols - 1,
                    0f, sy,
                    rowNumWidthPx, colHeaderHeightPx + frozenHeightPx, rowNumWidthPx + frozenWidthPx, size.height,
                )
            }
            // 4. Top-left frozen corner
            if (frozenRows > 0 && frozenCols > 0) {
                drawCellRegion(
                    0, frozenRows - 1, 0, frozenCols - 1,
                    0f, 0f,
                    rowNumWidthPx, colHeaderHeightPx, rowNumWidthPx + frozenWidthPx, colHeaderHeightPx + frozenHeightPx,
                )
            }

            // 5. Column headers (A, B, C...)
            fun DrawScope.drawColHeaders(cStart: Int, cEnd: Int, offX: Float, cLeft: Float, cRight: Float) {
                if (cStart > cEnd || cRight <= cLeft) return
                clipRect(cLeft, 0f, cRight, colHeaderHeightPx) {
                    for (c in cStart..cEnd) {
                        val w = if (c == resizingCol) resizingWidthDp * dpToPx * zoomClamped else colOffsets.widthPx(c)
                        val x = rowNumWidthPx + colOffsets.leftPx(c) - offX
                        val selected = c in normSel.left..normSel.right
                        drawRect(if (selected) headerHighlightColor else headerBgColor, Offset(x, 0f), Size(w, colHeaderHeightPx))
                        drawRect(gridLineColor, Offset(x, 0f), Size(w, colHeaderHeightPx), style = Stroke(width = 1f))
                        val label = SheetWriter.columnLabel(c)
                        val layout = textCache.get("CH|$label|$headerFontSp") ?: textMeasurer.measure(
                            label,
                            style = TextStyle(color = headerTextColor, fontSize = headerFontSp.sp, fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        ).also { textCache.put("CH|$label|$headerFontSp", it) }
                        drawText(layout, topLeft = Offset(x + (w - layout.size.width) / 2f, (colHeaderHeightPx - layout.size.height) / 2f))
                    }
                }
            }
            drawColHeaders(firstVisCol, lastVisCol, sx, rowNumWidthPx + frozenWidthPx, size.width)
            if (frozenCols > 0) drawColHeaders(0, frozenCols - 1, 0f, rowNumWidthPx, rowNumWidthPx + frozenWidthPx)

            // 6. Row headers (1, 2, 3...)
            fun DrawScope.drawRowHeaders(rStart: Int, rEnd: Int, offY: Float, cTop: Float, cBottom: Float) {
                if (rStart > rEnd || cBottom <= cTop) return
                clipRect(0f, cTop, rowNumWidthPx, cBottom) {
                    for (visR in rStart..rEnd) {
                        val r = actualRowAt(visR)
                        val y = colHeaderHeightPx + visR * rowHeightPx - offY
                        val selected = r in normSel.top..normSel.bottom
                        drawRect(if (selected) headerHighlightColor else headerBgColor, Offset(0f, y), Size(rowNumWidthPx, rowHeightPx))
                        drawRect(gridLineColor, Offset(0f, y), Size(rowNumWidthPx, rowHeightPx), style = Stroke(width = 1f))
                        val label = "${r + 1}"
                        val layout = textCache.get("RH|$label|$headerFontSp") ?: textMeasurer.measure(
                            label,
                            style = TextStyle(color = headerTextColor, fontSize = headerFontSp.sp),
                            maxLines = 1,
                        ).also { textCache.put("RH|$label|$headerFontSp", it) }
                        drawText(layout, topLeft = Offset((rowNumWidthPx - layout.size.width) / 2f, y + (rowHeightPx - layout.size.height) / 2f))
                    }
                }
            }
            drawRowHeaders(firstVisRow, lastVisRow, sy, colHeaderHeightPx + frozenHeightPx, size.height)
            if (frozenRows > 0) drawRowHeaders(0, frozenRows - 1, 0f, colHeaderHeightPx, colHeaderHeightPx + frozenHeightPx)

            // 7. Top-left select-all corner
            drawRect(headerBgColor, Offset.Zero, Size(rowNumWidthPx, colHeaderHeightPx))
            drawRect(gridLineColor, Offset.Zero, Size(rowNumWidthPx, colHeaderHeightPx), style = Stroke(width = 1f))

            // 8. Point-mode formula reference outlines & selection/fill handles
            if (session.editingInPlace && session.formulaText.startsWith("=")) {
                val refs = extractFormulaRefs(session.formulaText)
                refs.forEachIndexed { idx, ref ->
                    val nRef = ref.normalized()
                    val color = formulaRefPalette[idx % formulaRefPalette.size]
                    val rLeft = rowNumWidthPx + colOffsets.leftPx(nRef.left) - (if (nRef.left < frozenCols) 0f else sx)
                    val rTop = colHeaderHeightPx + nRef.top * rowHeightPx - (if (nRef.top < frozenRows) 0f else sy)
                    val rRight = rowNumWidthPx + colOffsets.leftPx(nRef.right) + colOffsets.widthPx(nRef.right) - (if (nRef.right < frozenCols) 0f else sx)
                    val rBottom = colHeaderHeightPx + (nRef.bottom + 1) * rowHeightPx - (if (nRef.bottom < frozenRows) 0f else sy)
                    drawRect(
                        color = color,
                        topLeft = Offset(rLeft, rTop),
                        size = Size(rRight - rLeft, rBottom - rTop),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }

            val leftX = rowNumWidthPx + colOffsets.leftPx(normSel.left) - (if (normSel.left < frozenCols) 0f else sx)
            val topY = colHeaderHeightPx + normSel.top * rowHeightPx - (if (normSel.top < frozenRows) 0f else sy)
            val rightX = rowNumWidthPx + colOffsets.leftPx(normSel.right) + colOffsets.widthPx(normSel.right) - (if (normSel.right < frozenCols) 0f else sx)
            val bottomY = colHeaderHeightPx + (normSel.bottom + 1) * rowHeightPx - (if (normSel.bottom < frozenRows) 0f else sy)
            if (normSel.rowCount > 1 || normSel.colCount > 1) {
                val rPx = 6f * dpToPx
                drawCircle(activeBorderColor, radius = rPx, center = Offset(leftX, topY))
                drawCircle(activeBorderColor, radius = rPx, center = Offset(rightX, bottomY))
            } else {
                val sq = 8f * dpToPx
                drawRect(activeBorderColor, topLeft = Offset(rightX - sq / 2f, bottomY - sq / 2f), size = Size(sq, sq))
            }
        }

        ChartOverlayLayer(
            session = session,
            colOffsets = colOffsets,
            rowNumWidthPx = rowNumWidthPx,
            colHeaderHeightPx = colHeaderHeightPx,
            rowHeightPx = rowHeightPx,
            scrollX = scrollX.value,
            scrollY = scrollY.value,
        )

        // In-place cell editor overlay
        if (session.editingInPlace) {
            val act = session.active
            val cellLeftPx = rowNumWidthPx + colOffsets.leftPx(act.col) - (if (act.col < frozenCols) 0f else scrollX.value)
            val cellTopPx = colHeaderHeightPx + act.row * rowHeightPx - (if (act.row < frozenRows) 0f else scrollY.value)
            val cellWidthDp = with(density) { colOffsets.widthPx(act.col).toDp() }
            val cellHeightDp = with(density) { rowHeightPx.toDp() }
            var tfv by remember(act) {
                mutableStateOf(TextFieldValue(session.formulaText, TextRange(session.formulaText.length)))
            }
            if (tfv.text != session.formulaText) {
                tfv = TextFieldValue(session.formulaText, TextRange(session.formulaText.length))
            }
            BasicTextField(
                value = tfv,
                onValueChange = {
                    tfv = it
                    session.formulaText = it.text
                },
                singleLine = true,
                textStyle = TextStyle(color = defaultTextColor, fontSize = baseFontSp.sp),
                cursorBrush = SolidColor(activeBorderColor),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { session.commitEditing(moveRowDelta = 1) }),
                modifier = Modifier
                    .offset { IntOffset(cellLeftPx.roundToInt(), cellTopPx.roundToInt()) }
                    .sizeIn(minWidth = cellWidthDp, minHeight = cellHeightDp)
                    .widthIn(min = cellWidthDp, max = 320.dp)
                    .background(cellBgColor)
                    .border(2.dp, activeBorderColor)
                    .padding(horizontal = 7.dp, vertical = 6.dp)
                    .focusRequester(editorFocusRequester)
                    .leafStylusHandwriting { },
            )
        }

        // Context menu (long-press without drag or right-click)
        contextMenuAnchor?.let { anchor ->
            DropdownMenu(
                expanded = true,
                onDismissRequest = { contextMenuAnchor = null },
                offset = anchor,
            ) {
                DropdownMenuItem(text = { Text("Cut") }, onClick = { contextMenuAnchor = null; session.cutSelection(context) })
                DropdownMenuItem(text = { Text("Copy") }, onClick = { contextMenuAnchor = null; session.copySelection(context) })
                DropdownMenuItem(text = { Text("Paste") }, onClick = { contextMenuAnchor = null; session.pasteFromClipboard(context) })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Insert row above") }, onClick = { contextMenuAnchor = null; session.insertRowAbove() })
                DropdownMenuItem(text = { Text("Insert row below") }, onClick = { contextMenuAnchor = null; session.insertRowBelow() })
                DropdownMenuItem(text = { Text("Insert column left") }, onClick = { contextMenuAnchor = null; session.insertColLeft() })
                DropdownMenuItem(text = { Text("Insert column right") }, onClick = { contextMenuAnchor = null; session.insertColRight() })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Delete row") }, onClick = { contextMenuAnchor = null; session.deleteSelectedRow() })
                DropdownMenuItem(text = { Text("Delete column") }, onClick = { contextMenuAnchor = null; session.deleteSelectedCol() })
                DropdownMenuItem(text = { Text("Clear contents") }, onClick = { contextMenuAnchor = null; session.clearSelection() })
                DropdownMenuItem(text = { Text("Format cells…") }, onClick = { contextMenuAnchor = null; session.formatPanelOpen = true })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Sort A → Z") }, onClick = { contextMenuAnchor = null; session.sortColumn(true) })
                DropdownMenuItem(text = { Text("Sort Z → A") }, onClick = { contextMenuAnchor = null; session.sortColumn(false) })
            }
        }

        filterTarget?.let { (tRange, col) ->
            TableFilterDialog(
                session = session,
                tableRange = tRange,
                col = col,
                onDismiss = { filterTarget = null },
            )
        }
    }
}
