package org.leafoffice.feature.workspace.epub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.LeafData
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.EditorMessage
import org.leafoffice.feature.workspace.WorkspaceUi
import org.leafoffice.feature.workspace.reader.PageCurlBook
import org.leafoffice.feature.workspace.reader.ReaderChrome
import org.leafoffice.feature.workspace.reader.ReaderTheme
import org.leafoffice.feature.workspace.reader.TocEntry

private val PAGE_MARGIN_TOP = 48.dp
private val PAGE_MARGIN_BOTTOM = 44.dp
private val TEXT_MAX_WIDTH = 620.dp

@Composable
internal fun EpubViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val data = remember(context) { LeafData.get(context) }
    val session = remember(window.id) { ui.epub(window) }
    LaunchedEffect(session) { session.load(context, window.doc) }
    val theme = ReaderTheme.of(ui.nightPages, ui.sepiaPages)

    Box(modifier.background(theme.paper)) {
        when (val s = session.load) {
            EpubLoadState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is EpubLoadState.Error -> EditorMessage(s.message, Modifier.align(Alignment.Center))
            is EpubLoadState.Loaded -> {
                val pageMode = session.pageMode ?: true
                val onTheme: (ReaderTheme) -> Unit = { t ->
                    data.setNightPages(t == ReaderTheme.Night)
                    if (t != ReaderTheme.Night) data.setSepiaPages(t == ReaderTheme.Sepia)
                }
                if (pageMode) {
                    PagedBook(s, session, theme, ui.readerFontScale, onTheme, data::setReaderFontScale) {
                        session.rememberPlace()
                        session.chapterIndex = session.anchorChapter
                        session.pageMode = false
                    }
                } else {
                    ScrollBook(s, session, theme, ui.readerFontScale)
                }
            }
        }
    }
}

/** Turning pages, laid out to fit the screen. */
@Composable
private fun PagedBook(
    book: EpubLoadState.Loaded,
    session: EpubSession,
    theme: ReaderTheme,
    fontScale: Float,
    onTheme: (ReaderTheme) -> Unit,
    onFontScale: (Float) -> Unit,
    onScrollMode: () -> Unit,
) {
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    var chrome by remember { mutableStateOf(false) }
    BackHandler(enabled = chrome) { chrome = false }

    val body = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = (18f * fontScale).sp,
        lineHeight = (28f * fontScale).sp,
        hyphens = Hyphens.Auto,
    )
    val title = body.copy(
        fontSize = (24f * fontScale).sp,
        lineHeight = (31f * fontScale).sp,
        fontWeight = FontWeight.SemiBold,
    )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val margin = maxOf(24.dp, (maxWidth - TEXT_MAX_WIDTH) / 2)
        val textWidth = maxWidth - margin * 2
        val textHeight = maxHeight - PAGE_MARGIN_TOP - PAGE_MARGIN_BOTTOM
        val widthPx = with(density) { textWidth.roundToPx() }
        val heightPx = with(density) { textHeight.roundToPx() } - 2
        val key = listOf(widthPx, heightPx, fontScale, density.density, density.fontScale)

        LaunchedEffect(book, key) {
            if (session.layoutKey == key && session.pages.isNotEmpty()) return@LaunchedEffect
            session.rememberPlace()
            val measurer = TextMeasurer(resolver, density, direction, cacheSize = 0)
            val gap = with(density) { 14.dp.toPx() }
            val titleGap = with(density) { 22.dp.toPx() }
            val pages = withContext(Dispatchers.Default) {
                paginate(book.chapters, measurer, widthPx, heightPx, body, title, gap, titleGap)
            }
            session.pages = pages
            session.layoutKey = key
            session.pager.pageCount = pages.size
            session.pager.jumpTo(pageForAnchor(pages, session.anchorChapter, session.anchorPara))
        }
        LaunchedEffect(session) {
            snapshotFlow { session.pager.page }.collect { session.rememberPlace() }
        }

        val pages = session.pages
        if (pages.isEmpty() || session.layoutKey != key) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        } else {
            PageCurlBook(
                state = session.pager,
                paper = theme.paper,
                onCenterTap = { chrome = !chrome },
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val page = pages[index]
                BookPage(
                    page = page,
                    chapterTitle = book.chapters.getOrNull(page.chapter)?.title.orEmpty(),
                    number = index + 1,
                    count = pages.size,
                    theme = theme,
                    body = body.copy(color = theme.ink),
                    title = title.copy(color = theme.ink),
                    margin = margin,
                    textWidth = textWidth,
                )
            }
            val current = pages.getOrNull(session.pager.page)
            val toc = remember(pages) {
                book.chapters.indices.mapNotNull { ci ->
                    val first = pages.indexOfFirst { it.chapter == ci }
                    if (first < 0) null else TocEntry(book.chapters[ci].title, first)
                }
            }
            ReaderChrome(
                visible = chrome,
                title = book.title,
                subtitle = current?.let { book.chapters.getOrNull(it.chapter)?.title }.orEmpty(),
                page = session.pager.page,
                pageCount = pages.size,
                theme = theme,
                onSeek = { session.pager.jumpTo(it) },
                onTheme = onTheme,
                onScrollMode = onScrollMode,
                toc = toc,
                fontScale = fontScale,
                onFontScale = onFontScale,
            )
        }
    }
}

/** One page: running head, the text, and the page number, on paper. */
@Composable
private fun BookPage(
    page: BookPageText,
    chapterTitle: String,
    number: Int,
    count: Int,
    theme: ReaderTheme,
    body: TextStyle,
    title: TextStyle,
    margin: Dp,
    textWidth: Dp,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(theme.paper),
    ) {
        Text(
            chapterTitle,
            style = MaterialTheme.typography.labelSmall,
            color = theme.ink.copy(alpha = 0.5f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 18.dp, start = margin, end = margin),
        )
        Column(
            Modifier
                .padding(start = margin, top = PAGE_MARGIN_TOP)
                .width(textWidth),
        ) {
            page.blocks.forEachIndexed { i, block ->
                if (i > 0) Spacer(Modifier.height(if (page.blocks[i - 1].isTitle) 22.dp else 14.dp))
                BasicText(block.text, style = if (block.isTitle) title else body, modifier = Modifier.width(textWidth))
            }
        }
        Text(
            "$number / $count",
            style = MaterialTheme.typography.labelSmall,
            color = theme.ink.copy(alpha = 0.45f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp),
        )
    }
}

/** Continuous scrolling, one chapter at a time. */
@Composable
private fun ScrollBook(book: EpubLoadState.Loaded, session: EpubSession, theme: ReaderTheme, fontScale: Float) {
    val chapterIndex = session.chapterIndex.coerceIn(0, book.chapters.lastIndex)
    val chapter = book.chapters[chapterIndex]
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        val list = rememberLazyListState()
        LaunchedEffect(chapterIndex) { list.scrollToItem(0) }
        LazyColumn(
            state = list,
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 720.dp)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = LeafSpacing.xl, vertical = LeafSpacing.xl),
        ) {
            item {
                Text(
                    chapter.title,
                    fontFamily = FontFamily.Serif,
                    fontSize = (22f * fontScale).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = theme.ink,
                )
                Spacer(Modifier.height(LeafSpacing.l))
            }
            items(chapter.paragraphs) { para ->
                Text(
                    para,
                    fontFamily = FontFamily.Serif,
                    fontSize = (17f * fontScale).sp,
                    lineHeight = (27f * fontScale).sp,
                    color = theme.ink,
                    modifier = Modifier.padding(bottom = (12f * fontScale).dp),
                )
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
                IconButton(onClick = { session.chapterIndex = chapterIndex - 1 }, enabled = chapterIndex > 0) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Previous chapter")
                }
                Text(
                    "${book.title} · Chapter ${chapterIndex + 1} of ${book.chapters.size}",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = LeafSpacing.s),
                )
                IconButton(onClick = {
                    // Back to turning pages, at the start of this chapter.
                    session.anchorChapter = chapterIndex
                    session.anchorPara = 0
                    session.pages.takeIf { it.isNotEmpty() }?.let {
                        session.pager.jumpTo(pageForAnchor(it, chapterIndex, 0))
                    }
                    session.pageMode = true
                }) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = "Turn pages like a book")
                }
                IconButton(onClick = { session.chapterIndex = chapterIndex + 1 }, enabled = chapterIndex < book.chapters.lastIndex) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Next chapter")
                }
            }
        }
    }
}
