package org.leafoffice.feature.workspace.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import kotlin.math.roundToInt

/** Paper and ink for reading mode. */
internal enum class ReaderTheme(val label: String, val paper: Color, val ink: Color) {
    Light("White", Color(0xFFFFFFFF), Color(0xFF202124)),
    Sepia("Sepia", Color(0xFFF6EEDC), Color(0xFF3B2F20)),
    Night("Night", Color(0xFF121212), Color(0xFFD7D7D2)),
    ;

    companion object {
        fun of(night: Boolean, sepia: Boolean) = when {
            night -> Night
            sepia -> Sepia
            else -> Light
        }
    }
}

/** A chapter entry in the contents list: its title and the page it starts on. */
internal data class TocEntry(val title: String, val page: Int)

/**
 * Reading-mode controls, shown by tapping the middle of a page: title on top; at the bottom a
 * page scrubber and the reader's settings. Everything else is the page.
 */
@Composable
internal fun BoxScope.ReaderChrome(
    visible: Boolean,
    title: String,
    subtitle: String,
    page: Int,
    pageCount: Int,
    theme: ReaderTheme,
    onSeek: (Int) -> Unit,
    onTheme: (ReaderTheme) -> Unit,
    onScrollMode: () -> Unit,
    toc: List<TocEntry> = emptyList(),
    fontScale: Float? = null,
    onFontScale: (Float) -> Unit = {},
) {
    val bar = if (theme == ReaderTheme.Night) Color(0xFF1E1E1E) else theme.paper
    val ink = theme.ink
    var showToc by remember { mutableStateOf(false) }
    AnimatedVisibility(
        visible,
        enter = slideInVertically(LeafMotion.emphasized()) { -it } + fadeIn(LeafMotion.standard()),
        exit = slideOutVertically(LeafMotion.standard()) { -it } + fadeOut(LeafMotion.quick()),
        modifier = Modifier.align(Alignment.TopCenter),
    ) {
        Surface(color = bar, contentColor = ink, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = ink.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (toc.isNotEmpty()) {
                    IconButton(onClick = { showToc = true }) {
                        Icon(Icons.AutoMirrored.Rounded.ViewList, contentDescription = "Contents")
                    }
                }
                IconButton(onClick = onScrollMode) {
                    Icon(Icons.Rounded.ViewDay, contentDescription = "Scroll instead of turning pages")
                }
            }
        }
    }
    AnimatedVisibility(
        visible,
        enter = slideInVertically(LeafMotion.emphasized()) { it } + fadeIn(LeafMotion.standard()),
        exit = slideOutVertically(LeafMotion.standard()) { it } + fadeOut(LeafMotion.quick()),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        Surface(color = bar, contentColor = ink, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Box(contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.s),
            ) {
                // The scrubber moves a preview number while dragging and jumps on release.
                var dragging by remember { mutableStateOf(false) }
                var preview by remember { mutableFloatStateOf(0f) }
                val shown = if (dragging) preview.roundToInt() else page
                Text(
                    "Page ${shown + 1} of $pageCount",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                if (pageCount > 1) {
                    @Suppress("DEPRECATION")
                    Slider(
                        value = if (dragging) preview else page.toFloat(),
                        onValueChange = {
                            dragging = true
                            preview = it
                        },
                        onValueChangeFinished = {
                            dragging = false
                            onSeek(preview.roundToInt())
                        },
                        valueRange = 0f..(pageCount - 1).toFloat(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (fontScale != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onFontScale(fontScale - 0.1f) }, enabled = fontScale > 0.75f) {
                                Text("A", fontSize = 13.sp, fontFamily = FontFamily.Serif, color = ink)
                            }
                            Text("${(fontScale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { onFontScale(fontScale + 0.1f) }, enabled = fontScale < 1.95f) {
                                Text("A", fontSize = 21.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = ink)
                            }
                        }
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, tint = ink.copy(alpha = 0.6f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.m)) {
                        ReaderTheme.entries.forEach { t ->
                            ThemeSwatch(t, selected = t == theme) { onTheme(t) }
                        }
                    }
                }
            }
            }
        }
    }
    if (showToc) {
        AlertDialog(
            onDismissRequest = { showToc = false },
            title = { Text("Contents") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    itemsIndexed(toc) { _, entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    showToc = false
                                    onSeek(entry.page)
                                }
                                .padding(vertical = LeafSpacing.m, horizontal = LeafSpacing.s),
                        ) {
                            Text(entry.title, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(LeafSpacing.m))
                            Text("${entry.page + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showToc = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun ThemeSwatch(theme: ReaderTheme, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(theme.paper)
                .border(
                    BorderStroke(if (selected) 2.5.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.5f)),
                    CircleShape,
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text("Aa", color = theme.ink, fontSize = 12.sp, fontFamily = FontFamily.Serif)
        }
        Text(theme.label, style = MaterialTheme.typography.labelSmall)
    }
}
