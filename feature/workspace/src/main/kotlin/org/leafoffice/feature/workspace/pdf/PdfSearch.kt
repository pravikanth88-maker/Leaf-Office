package org.leafoffice.feature.workspace.pdf

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.pdf.PdfDocument

/** Wait for typing to pause before searching. */
private const val SEARCH_DEBOUNCE_MS = 250L

/**
 * Searches page by page in the background. Hits appear as they are found, and the first hit
 * at or after the page being read is brought into view straight away.
 */
@Composable
internal fun SearchRunner(doc: PdfDocument, session: PdfSession, viewer: PdfViewerState) {
    val query = viewer.query.trim()
    LaunchedEffect(query, viewer.searchOpen) {
        if (!viewer.searchOpen || !session.canSearch || query == viewer.searchedQuery) return@LaunchedEffect
        delay(SEARCH_DEBOUNCE_MS)
        viewer.matches.clear()
        viewer.currentMatch = -1
        viewer.searchedQuery = null
        if (query.isEmpty()) return@LaunchedEffect

        viewer.searching = true
        try {
            val start = viewer.currentPage
            var jumped = false
            for (page in 0 until doc.pageCount) {
                val found = session.search(page, query)
                if (found.isEmpty()) continue
                val first = viewer.matches.size
                viewer.matches.addAll(found)
                if (!jumped && page >= start) {
                    jumped = true
                    launch { viewer.goToMatch(first) }
                }
            }
            if (!jumped && viewer.matches.isNotEmpty()) launch { viewer.goToMatch(0) }
            viewer.searchedQuery = query
        } finally {
            viewer.searching = false
        }
    }
}

@Composable
internal fun SearchBar(viewer: PdfViewerState, canSearch: Boolean) {
    val scope = rememberCoroutineScope()
    val count = viewer.matches.size
    fun step(by: Int) {
        if (count == 0) return
        val next = ((viewer.currentMatch + by) % count + count) % count
        scope.launch { viewer.goToMatch(next) }
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 6.dp,
        modifier = Modifier
            .padding(LeafSpacing.m)
            .widthIn(max = 640.dp)
            .fillMaxWidth(),
    ) {
        Row(
            Modifier
                .height(56.dp)
                .padding(start = LeafSpacing.l, end = LeafSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (canSearch) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                BasicTextField(
                    value = viewer.query,
                    onValueChange = { viewer.query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { step(1) }),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = LeafSpacing.m)
                        .focusRequester(focus),
                    decorationBox = { field ->
                        if (viewer.query.isEmpty()) {
                            Text(
                                "Find in document",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        field()
                    },
                )
                Text(
                    searchStatus(viewer),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = { step(-1) }, enabled = count > 0) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous match")
                }
                IconButton(onClick = { step(1) }, enabled = count > 0) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next match")
                }
            } else {
                Text(
                    "Search needs Android 15 for now. It comes to every version with Leaf's own PDF engine.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = LeafSpacing.m),
                )
            }
            IconButton(onClick = viewer::closeSearch) {
                Icon(Icons.Rounded.Close, contentDescription = "Close search")
            }
        }
    }
}

private fun searchStatus(viewer: PdfViewerState): String {
    val count = viewer.matches.size
    val query = viewer.query.trim()
    return when {
        query.isEmpty() -> ""
        count > 0 -> "${viewer.currentMatch.coerceAtLeast(0) + 1} of $count" + if (viewer.searching) "…" else ""
        viewer.searching || viewer.searchedQuery != query -> "Searching…"
        else -> "No results"
    }
}
