package org.leafoffice.feature.workspace.pdf

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.leafoffice.core.pdf.PdfMatch
import org.leafoffice.core.pdf.PdfRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal enum class PdfTool { None, Highlight, Draw, Note, Sign }

internal data class PdfStroke(
    val page: Int,
    val points: List<Offset>,
    val isHighlight: Boolean,
    val widthScale: Float = 1f,
)

internal data class PdfNote(
    val page: Int,
    val at: Offset,
    val text: String,
)

internal data class PdfKeywordHit(
    val page: Int,
    val label: String,
    val snippet: String,
)

/** A temporary highlight box drawn when the user jumps from an AI citation chip. */
internal data class CitationHighlight(
    val page: Int,
    val rect: PdfRect,
)

/** Jumps further than this many screens cut rather than scroll past every page in between. */
private const val MAX_ANIMATED_SCREENS = 3

/**
 * Per-tab viewer state: position, zoom layout, search and panels.
 * Kept outside the composition so a tab comes back exactly where it was left.
 */
@Stable
internal class PdfViewerState {
    val list = LazyListState()
    var panX by mutableFloatStateOf(0f)
    var layout by mutableStateOf<PdfLayout?>(null)
    var viewport by mutableStateOf(IntSize.Zero)

    var thumbnailsOpen by mutableStateOf(false)

    /** The "Export pages as PNG" dialog is showing. */
    var exportPagesOpen by mutableStateOf(false)

    /** The "Extract tables" and "Extract pictures" dialogs. */
    var extractTablesOpen by mutableStateOf(false)
    var extractPicturesOpen by mutableStateOf(false)
    var searchOpen by mutableStateOf(false)
    var aiOpen by mutableStateOf(false)
    var modelCatalogOpen by mutableStateOf(false)
    var activeTool by mutableStateOf(PdfTool.None)
    val strokes = mutableStateListOf<PdfStroke>()
    val notes = mutableStateListOf<PdfNote>()

    /** Order markup was added in (true = stroke), so undo removes the newest of either kind. */
    private val markupOrder = ArrayList<Boolean>()

    /** Markup added since the last saved copy. */
    var markupDirty by mutableStateOf(false)
        private set
    var exporting by mutableStateOf(false)

    val hasMarkup: Boolean get() = markupDirty && (strokes.isNotEmpty() || notes.isNotEmpty())

    fun addStroke(stroke: PdfStroke) {
        strokes.add(stroke)
        markupOrder.add(true)
        markupDirty = true
    }

    fun eraseStrokesNear(page: Int, normPoint: Offset, radius: Float = 0.035f) {
        val removed = strokes.removeAll { s ->
            s.page == page && s.points.any { pt -> (pt - normPoint).getDistance() <= radius }
        }
        if (removed) markupDirty = true
    }

    fun addNote(note: PdfNote) {
        notes.add(note)
        markupOrder.add(false)
        markupDirty = true
    }

    fun markupSaved() {
        markupDirty = false
    }

    fun toggleTool(tool: PdfTool) {
        activeTool = if (activeTool == tool) PdfTool.None else tool
        if (activeTool != PdfTool.None) {
            searchOpen = false
            aiOpen = false
        }
    }
    var pendingNote by mutableStateOf<Pair<Int, Offset>?>(null)
    var query by mutableStateOf("")
    val matches = mutableStateListOf<PdfMatch>()
    val keywordHits = mutableStateListOf<PdfKeywordHit>()
    var citationHighlight by mutableStateOf<CitationHighlight?>(null)
    var currentMatch by mutableIntStateOf(-1)
    var searching by mutableStateOf(false)

    /** The query [matches] are complete for; null while a search is unfinished. */
    var searchedQuery: String? = null

    val matchesByPage: Map<Int, List<PdfMatch>> by derivedStateOf { matches.groupBy { it.page } }

    val maxPan: Float get() = max(0f, (layout?.contentWidth ?: 0f) - viewport.width)

    /** The page that fills the upper third of the screen: what a reader is looking at. */
    val currentPage: Int by derivedStateOf {
        val l = layout ?: return@derivedStateOf 0
        l.itemAt(scrollTop(l) + viewport.height / 3f)
    }

    private fun scrollTop(l: PdfLayout): Float =
        l.itemTop(list.firstVisibleItemIndex.coerceAtMost(l.pageCount - 1)) + list.firstVisibleItemScrollOffset

    /**
     * Moves to [zoom] keeping the document point under [focal] (viewport coordinates) still,
     * so pinching zooms into what is between the fingers. Without a focal point: the centre.
     * The scroll is requested in the same frame as the new zoom, so nothing jumps.
     */
    fun rezoom(zoom: Float, focal: Offset?) {
        val from = layout ?: return
        if (zoom == from.zoom) return
        val f = focal ?: Offset(viewport.width / 2f, viewport.height / 2f)
        val to = from.withZoom(zoom)

        val y = scrollTop(from) + f.y
        val top = (from.mapY(y, to) - f.y).coerceIn(0f, max(0f, to.totalHeight - viewport.height))
        val index = to.itemAt(top)
        list.requestScrollToItem(index, (top - to.itemTop(index)).roundToInt())

        val x = panX + f.x
        panX = (from.mapX(x, to) - f.x).coerceIn(0f, max(0f, to.contentWidth - viewport.width))
        layout = to
    }

    suspend fun goToPage(page: Int) {
        val l = layout ?: return
        scrollTo(l, l.itemTop(page.coerceIn(0, l.pageCount - 1)))
    }

    /** Brings a search hit into the upper third of the screen, centred sideways when zoomed. */
    suspend fun goToMatch(index: Int) {
        val l = layout ?: return
        val match = matches.getOrNull(index) ?: return
        currentMatch = index
        val rect = match.rects.firstOrNull() ?: return
        val scale = l.pageScale(match.page)
        val centreX = l.pageLeft + (rect.left + rect.right) / 2 * scale
        panX = (centreX - viewport.width / 2f).coerceIn(0f, maxPan)
        val y = l.itemTop(match.page) + l.gapPx + rect.top * scale
        scrollTo(l, y - viewport.height / 3f)
    }

    /** Jumps to the page of a Rust keyword search hit (used on Android 14 and older). */
    suspend fun goToKeywordHit(index: Int) {
        val hit = keywordHits.getOrNull(index) ?: return
        currentMatch = index
        goToPage(hit.page)
    }

    /** Jumps directly to an AI citation's paragraph/table [rect] and highlights it briefly. */
    suspend fun goToBlock(page: Int, rect: PdfRect?) {
        val l = layout ?: return
        if (rect == null) {
            citationHighlight = null
            goToPage(page)
            return
        }
        val safePage = page.coerceIn(0, l.pageCount - 1)
        citationHighlight = CitationHighlight(safePage, rect)
        val scale = l.pageScale(safePage)
        val centreX = l.pageLeft + (rect.left + rect.right) / 2 * scale
        panX = (centreX - viewport.width / 2f).coerceIn(0f, maxPan)
        val y = l.itemTop(safePage) + l.gapPx + rect.top * scale
        scrollTo(l, y - viewport.height / 3f)
    }

    /** Smooth for nearby targets; for far ones, cut most of the way and glide the rest. */
    private suspend fun scrollTo(l: PdfLayout, target: Float) {
        val top = target.coerceIn(0f, max(0f, l.totalHeight - viewport.height))
        val distance = top - scrollTop(l)
        val screens = MAX_ANIMATED_SCREENS * viewport.height.coerceAtLeast(1)
        if (abs(distance) > screens) {
            val landing = top - screens / 3f * Math.signum(distance)
            val index = l.itemAt(landing)
            list.scrollToItem(index, (landing - l.itemTop(index)).roundToInt())
        }
        list.animateScrollBy(top - scrollTop(l), tween(380))
    }

    val canUndoAnnotation: Boolean get() = strokes.isNotEmpty() || notes.isNotEmpty()

    fun undoAnnotation() {
        val stroke = markupOrder.removeLastOrNull() ?: (strokes.isNotEmpty())
        if (stroke && strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
        else if (notes.isNotEmpty()) notes.removeAt(notes.lastIndex)
        else if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
        markupDirty = strokes.isNotEmpty() || notes.isNotEmpty()
    }

    fun closeSearch() {
        searchOpen = false
        query = ""
        matches.clear()
        keywordHits.clear()
        currentMatch = -1
        searchedQuery = null
    }
}
