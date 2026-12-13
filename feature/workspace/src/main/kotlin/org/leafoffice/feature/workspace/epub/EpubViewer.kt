package org.leafoffice.feature.workspace.epub

import android.content.Context
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.LeafData
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.WorkspaceUi
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.math.absoluteValue

internal data class EpubChapter(val title: String, val paragraphs: List<String>)

private data class BookPage(val chapterTitle: String, val paragraphs: List<String>)

private sealed interface EpubLoadState {
    data object Loading : EpubLoadState
    data class Loaded(val title: String, val chapters: List<EpubChapter>) : EpubLoadState
    data class Error(val message: String) : EpubLoadState
}

@Composable
internal fun EpubViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val data = remember(context) { LeafData.get(context) }
    val scope = rememberCoroutineScope()
    var loadState by remember(window.doc.uri) { mutableStateOf<EpubLoadState>(EpubLoadState.Loading) }
    var chapterIndex by remember(window.doc.uri) { mutableIntStateOf(0) }
    var bookPageMode by remember(window.doc.uri) { mutableStateOf(window.doc.readingMode) }
    var controlsVisible by remember(window.doc.uri) { mutableStateOf(false) }

    LaunchedEffect(window.doc.uri) {
        loadState = EpubLoadState.Loading
        loadState = loadEpub(context, window.doc.uri, window.doc.name)
        chapterIndex = 0
    }

    val transform = rememberTransformableState { _, zoomChange, _, _ ->
        ui.setZoom(window.id, ui.zoomOf(window.id) * zoomChange)
    }
    val zoom = ui.zoomOf(window.id)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f || ui.nightPages
    val paper = if (dark) Color(0xFF141815) else Color(0xFFFBF8F1)
    val ink = if (dark) Color(0xFFE0E4DF) else Color(0xFF212420)

    Box(
        modifier
            .background(paper)
            .transformable(transform),
    ) {
        when (val s = loadState) {
            EpubLoadState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is EpubLoadState.Error -> Text(
                s.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.align(Alignment.Center).padding(LeafSpacing.xl),
            )
            is EpubLoadState.Loaded -> {
                if (bookPageMode) {
                    val pages = remember(s.chapters) { paginateChapters(s.chapters) }
                    val pagerState = rememberPagerState { pages.size }
                    Box(Modifier.fillMaxSize()) {
                        HorizontalPager(
                            state = pagerState,
                            beyondViewportPageCount = 1,
                            modifier = Modifier.fillMaxSize(),
                        ) { idx ->
                            val page = pages[idx]
                            val pageOffset = (pagerState.currentPage - idx) + pagerState.currentPageOffsetFraction
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(paper)
                                    .zIndex(-pageOffset.absoluteValue)
                                    .graphicsLayer {
                                        cameraDistance = 16f * density
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                        rotationY = (pageOffset * -75f).coerceIn(-90f, 90f)
                                        alpha = (1f - pageOffset.absoluteValue * 0.3f).coerceIn(0f, 1f)
                                    }
                                    .pointerInput(idx) {
                                        detectTapGestures { offset ->
                                            when {
                                                offset.x > size.width * 0.68f && idx < pages.lastIndex -> {
                                                    controlsVisible = false
                                                    scope.launch { pagerState.animateScrollToPage(idx + 1) }
                                                }
                                                offset.x < size.width * 0.32f && idx > 0 -> {
                                                    controlsVisible = false
                                                    scope.launch { pagerState.animateScrollToPage(idx - 1) }
                                                }
                                                else -> controlsVisible = !controlsVisible
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                Column(
                                    Modifier
                                        .widthIn(max = 780.dp)
                                        .fillMaxSize()
                                        .statusBarsPadding()
                                        .navigationBarsPadding()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = LeafSpacing.xl, vertical = LeafSpacing.xl),
                                ) {
                                    Text(
                                        page.chapterTitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ink.copy(alpha = 0.5f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(LeafSpacing.l))
                                    page.paragraphs.forEach { para ->
                                        Text(
                                            para,
                                            fontFamily = FontFamily.Serif,
                                            fontSize = (17f * zoom).sp,
                                            lineHeight = (27f * zoom).sp,
                                            color = ink,
                                        )
                                        Spacer(Modifier.height((12f * zoom).dp))
                                    }
                                    Spacer(Modifier.height(LeafSpacing.xl))
                                    Text(
                                        "${idx + 1} / ${pages.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ink.copy(alpha = 0.4f),
                                        modifier = Modifier.align(Alignment.CenterHorizontally),
                                    )
                                }
                            }
                        }

                        // Floating overlay controls revealed on center tap
                        AnimatedVisibility(
                            visible = controlsVisible,
                            enter = slideInVertically(LeafMotion.emphasized()) { it } + fadeIn(LeafMotion.standard()),
                            exit = slideOutVertically(LeafMotion.standard()) { it } + fadeOut(LeafMotion.quick()),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(LeafSpacing.l),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                shadowElevation = 12.dp,
                            ) {
                                Row(
                                    Modifier.padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.xs),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s),
                                ) {
                                    Text(
                                        "Page ${pagerState.currentPage + 1} / ${pages.size}",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    IconButton(onClick = { data.setNightPages(!ui.nightPages) }) {
                                        Icon(Icons.Rounded.DarkMode, contentDescription = "Toggle night paper")
                                    }
                                    IconButton(onClick = { bookPageMode = false }) {
                                        Icon(Icons.Rounded.ViewDay, contentDescription = "Switch to scroll mode")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val chapter = s.chapters.getOrNull(chapterIndex)
                    Column(
                        Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = paper,
                            contentColor = ink,
                            shadowElevation = 6.dp,
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 760.dp)
                                .fillMaxWidth()
                                .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.m),
                        ) {
                            val scroll = rememberScrollState(chapterIndex)
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scroll)
                                    .padding(horizontal = LeafSpacing.xl, vertical = LeafSpacing.xl),
                            ) {
                                if (chapter != null) {
                                    Text(
                                        chapter.title,
                                        fontFamily = FontFamily.Serif,
                                        fontSize = (21f * zoom).sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ink,
                                    )
                                    Spacer(Modifier.height(LeafSpacing.l))
                                    chapter.paragraphs.forEach { para ->
                                        Text(
                                            para,
                                            fontFamily = FontFamily.Serif,
                                            fontSize = (16.5f * zoom).sp,
                                            lineHeight = (26f * zoom).sp,
                                            color = ink,
                                        )
                                        Spacer(Modifier.height((12f * zoom).dp))
                                    }
                                }
                            }
                        }

                        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                IconButton(
                                    onClick = { if (chapterIndex > 0) chapterIndex-- },
                                    enabled = chapterIndex > 0,
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Previous chapter")
                                }
                                Text(
                                    "${s.title} · Ch ${chapterIndex + 1} / ${s.chapters.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(horizontal = LeafSpacing.s),
                                )
                                IconButton(onClick = { bookPageMode = true }) {
                                    Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = "Book page-turn mode")
                                }
                                IconButton(
                                    onClick = { if (chapterIndex < s.chapters.lastIndex) chapterIndex++ },
                                    enabled = chapterIndex < s.chapters.lastIndex,
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Next chapter")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun paginateChapters(chapters: List<EpubChapter>, wordsPerPage: Int = 140): List<BookPage> {
    val pages = mutableListOf<BookPage>()
    for (ch in chapters) {
        val current = mutableListOf<String>()
        var words = 0
        for (p in ch.paragraphs) {
            val w = p.split(' ').size
            if (words + w > wordsPerPage && current.isNotEmpty()) {
                pages.add(BookPage(ch.title, current.toList()))
                current.clear()
                words = 0
            }
            current.add(p)
            words += w
        }
        if (current.isNotEmpty()) pages.add(BookPage(ch.title, current.toList()))
    }
    return pages.ifEmpty { listOf(BookPage("Empty", emptyList())) }
}

private suspend fun loadEpub(context: Context, uriString: String, fileName: String): EpubLoadState =
    withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(uriString)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext EpubLoadState.Error("Could not open this EPUB.")

            val htmlEntries = linkedMapOf<String, String>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name.lowercase()
                    if (!entry.isDirectory && (name.endsWith(".xhtml") || name.endsWith(".html") || name.endsWith(".htm"))) {
                        htmlEntries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            if (htmlEntries.isEmpty()) {
                return@withContext EpubLoadState.Error("No readable chapters found in this EPUB.")
            }

            val chapters = htmlEntries.entries.sortedBy { it.key }.mapIndexed { idx, (_, html) ->
                val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(html)?.groupValues?.get(1)?.let(::stripHtml)?.takeIf { it.isNotBlank() }
                    ?: "Chapter ${idx + 1}"
                val body = Regex("<body[^>]*>(.*?)</body>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(html)?.groupValues?.get(1) ?: html
                val blocks = Regex("<(?:p|h[1-6]|div|li)[^>]*>(.*?)</(?:p|h[1-6]|div|li)>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .findAll(body)
                    .map { stripHtml(it.groupValues[1]) }
                    .filter { it.isNotBlank() }
                    .toList()
                    .ifEmpty { listOf(stripHtml(body)).filter { it.isNotBlank() } }
                EpubChapter(title, blocks)
            }.filter { it.paragraphs.isNotEmpty() }

            if (chapters.isEmpty()) {
                return@withContext EpubLoadState.Error("This EPUB has no readable text.")
            }
            EpubLoadState.Loaded(fileName.substringBeforeLast('.'), chapters)
        }.getOrElse {
            EpubLoadState.Error(it.message ?: "Failed to read EPUB.")
        }
    }

private fun stripHtml(raw: String): String =
    raw.replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(Regex("\\s+"), " ")
        .trim()
