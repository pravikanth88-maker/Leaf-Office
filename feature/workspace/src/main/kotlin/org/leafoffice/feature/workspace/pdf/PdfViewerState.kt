package org.leafoffice.feature.workspace.pdf

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Per-tab viewer position: vertical scroll, sideways pan and the layout for the current zoom.
 * Kept outside the composition so a tab comes back exactly where it was left.
 */
@Stable
internal class PdfViewerState {
    val list = LazyListState()
    var panX by mutableFloatStateOf(0f)
    var layout by mutableStateOf<PdfLayout?>(null)
    var viewport by mutableStateOf(IntSize.Zero)

    val maxPan: Float get() = max(0f, (layout?.contentWidth ?: 0f) - viewport.width)

    /** The page that fills the upper third of the screen: what a reader is looking at. */
    val currentPage: Int by derivedStateOf {
        val l = layout ?: return@derivedStateOf 0
        val top = l.itemTop(list.firstVisibleItemIndex.coerceAtMost(l.pageCount - 1)) + list.firstVisibleItemScrollOffset
        l.itemAt(top + viewport.height / 3f)
    }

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

        val y = from.itemTop(list.firstVisibleItemIndex.coerceAtMost(from.pageCount - 1)) +
            list.firstVisibleItemScrollOffset + f.y
        val top = (from.mapY(y, to) - f.y).coerceIn(0f, max(0f, to.totalHeight - viewport.height))
        val index = to.itemAt(top)
        list.requestScrollToItem(index, (top - to.itemTop(index)).roundToInt())

        val x = panX + f.x
        panX = (from.mapX(x, to) - f.x).coerceIn(0f, max(0f, to.contentWidth - viewport.width))
        layout = to
    }
}
