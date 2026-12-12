package org.leafoffice.feature.workspace.pdf

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.pdf.PdfDocument
import kotlin.math.max

/** Tablets: a rail of pages beside the document, like a desktop reader's sidebar. */
@Composable
internal fun ThumbnailRail(
    doc: PdfDocument,
    session: PdfSession,
    viewer: PdfViewerState,
    night: Boolean,
    onPick: (Int) -> Unit,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = max(0, viewer.currentPage - 1))
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .width(168.dp)
            .fillMaxHeight(),
    ) {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(LeafSpacing.m),
            verticalArrangement = Arrangement.spacedBy(LeafSpacing.m),
        ) {
            items(doc.pageCount, key = { it }) { page ->
                Thumbnail(session, page, doc.pageSizes[page].aspect, page == viewer.currentPage, night, onPick)
            }
        }
    }
}

/** Phones: every page in a grid over the document; tap one to go there. */
@Composable
internal fun ThumbnailGrid(
    doc: PdfDocument,
    session: PdfSession,
    viewer: PdfViewerState,
    night: Boolean,
    onPick: (Int) -> Unit,
    onClose: () -> Unit,
) {
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = viewer.currentPage)
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxSize()) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = LeafSpacing.l, end = LeafSpacing.xs, top = LeafSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${doc.pageCount} pages",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close pages")
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                state = state,
                contentPadding = PaddingValues(LeafSpacing.l),
                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.l),
                verticalArrangement = Arrangement.spacedBy(LeafSpacing.l),
            ) {
                items(doc.pageCount, key = { it }) { page ->
                    Thumbnail(session, page, doc.pageSizes[page].aspect, page == viewer.currentPage, night, onPick)
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(
    session: PdfSession,
    page: Int,
    aspect: Float,
    selected: Boolean,
    night: Boolean,
    onPick: (Int) -> Unit,
) {
    val outline by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        LeafMotion.standard(),
        label = "thumbnailOutline",
    )
    val shape = RoundedCornerShape(4.dp)
    Column(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable { onPick(page) }
            .padding(LeafSpacing.xxs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f / aspect)
                .border(if (selected) 2.dp else 1.dp, outline, shape)
                .padding(if (selected) 2.dp else 1.dp)
                .clip(shape)
                .background(if (night) NIGHT_PAPER else Color.White),
        ) {
            val image = rememberPageImage(session, page, renderWidth(constraints.maxWidth, aspect))
            image?.let {
                Image(
                    it,
                    contentDescription = "Page ${page + 1}",
                    contentScale = ContentScale.FillBounds,
                    filterQuality = FilterQuality.Medium,
                    colorFilter = if (night) NIGHT_FILTER else null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            "${page + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = LeafSpacing.xs),
        )
    }
}
