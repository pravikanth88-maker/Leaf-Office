package org.leafoffice.feature.home

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.AppPalette
import org.leafoffice.core.data.DocPreviewData
import org.leafoffice.core.data.MiniPreviewExtractor
import org.leafoffice.core.data.SafeZip
import org.leafoffice.core.data.SheetPreviewData
import org.leafoffice.core.data.TextSize
import org.leafoffice.core.data.ThemeMode
import org.leafoffice.core.designsystem.component.FileKindBadge
import org.leafoffice.core.designsystem.component.FileRow
import org.leafoffice.core.designsystem.component.color
import org.leafoffice.core.designsystem.component.pressScale
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import java.io.File
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

private const val MAX_STACK_DOCS = 6

private data class StackPeek(
    val cover: ImageBitmap? = null,
    val lines: List<String> = emptyList(),
    val sheetPreview: SheetPreviewData? = null,
    val docPreview: DocPreviewData? = null,
)

@Composable
internal fun HomeDashboardContent(
    state: HomeUiState,
    onAddFile: () -> Unit,
    onOpenDocument: (DocumentRef, Rect?) -> Unit,
    onRemoveRecent: (DocumentRef) -> Unit = {},
    onLinkDownloads: () -> Unit,
    onUnlinkFolder: (String) -> Unit = {},
    onDismissFolderPickerHint: () -> Unit = {},
    onAllowAllFiles: () -> Unit = {},
    onDismissAllFilesPrompt: () -> Unit = {},
    onRefreshDownloads: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onPaletteChange: (AppPalette) -> Unit,
    onTextSizeChange: (TextSize) -> Unit,
    contentPadding: PaddingValues,
) {
    val recentStack = remember(state.recents) { state.recents.take(MAX_STACK_DOCS) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        // Tall enough for the cards behind the front one to fan out, as on tablets.
        val phoneStackHeight = (maxHeight * 0.5f).coerceIn(300.dp, 430.dp)
        val margin = if (wide) LeafSpacing.pageExpanded else LeafSpacing.pageCompact

        Column(
            Modifier
                .fillMaxSize()
                .widthIn(max = 1200.dp)
                .padding(top = contentPadding.calculateTopPadding()),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = margin, vertical = LeafSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s),
            ) {
                Text("Home", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = onAddFile) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add")
                }
                AppearanceButton(
                    theme = state.theme,
                    palette = state.palette,
                    textSize = state.textSize,
                    onThemeChange = onThemeChange,
                    onPaletteChange = onPaletteChange,
                    onTextSizeChange = onTextSizeChange,
                )
            }

            if (wide) {
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = margin, vertical = LeafSpacing.s),
                    horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xl),
                ) {
                    Column(Modifier.weight(0.55f).fillMaxHeight()) {
                        Text(
                            "Jump back in · Swipe stack",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = LeafSpacing.s),
                        )
                        VerticalDocumentStack(
                            docs = recentStack,
                            onOpenDocument = onOpenDocument,
                            onRemoveRecent = onRemoveRecent,
                            onAddFile = onAddFile,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .weight(0.45f)
                            .fillMaxHeight()
                            .padding(bottom = contentPadding.calculateBottomPadding() + LeafSpacing.l),
                    ) {
                        DownloadsColumn(
                            downloads = state.downloads,
                            linked = state.downloadsLinked,
                            linkedFolders = state.linkedFolders,
                            folderPickerHintShown = state.folderPickerHintShown,
                            showAllFilesPrompt = state.showAllFilesPrompt,
                            onLinkDownloads = onLinkDownloads,
                            onUnlinkFolder = onUnlinkFolder,
                            onDismissFolderPickerHint = onDismissFolderPickerHint,
                            onAllowAllFiles = onAllowAllFiles,
                            onDismissAllFilesPrompt = onDismissAllFilesPrompt,
                            onRefreshDownloads = onRefreshDownloads,
                            onOpenDocument = onOpenDocument,
                        )
                    }
                }
            } else {
                // Phone: dedicated non-nested VerticalDocumentStack + Downloads list below
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = margin),
                ) {
                    Text(
                        "Jump back in · Swipe stack",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = LeafSpacing.xs),
                    )
                    VerticalDocumentStack(
                        docs = recentStack,
                        onOpenDocument = onOpenDocument,
                        onRemoveRecent = onRemoveRecent,
                        onAddFile = onAddFile,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(phoneStackHeight),
                    )
                    Spacer(Modifier.height(LeafSpacing.m))
                    DownloadsHeader(
                        linked = state.downloadsLinked,
                        linkedFolders = state.linkedFolders,
                        onLinkDownloads = onLinkDownloads,
                        onUnlinkFolder = onUnlinkFolder,
                        onRefreshDownloads = onRefreshDownloads,
                    )
                    if (state.showAllFilesPrompt) {
                        AllFilesPromptCard(
                            onAllow = onAllowAllFiles,
                            onDismiss = onDismissAllFilesPrompt,
                        )
                        Spacer(Modifier.height(LeafSpacing.s))
                    } else if (!state.folderPickerHintShown) {
                        FolderPickerHintCard(onDismiss = onDismissFolderPickerHint)
                        Spacer(Modifier.height(LeafSpacing.s))
                    }
                    var selectedFolder by remember(state.downloads) { mutableStateOf<String?>(null) }
                    val folders = remember(state.downloads) {
                        state.downloads.map { it.folder }.filter { it.isNotBlank() }.distinct()
                    }
                    val visibleDownloads = remember(state.downloads, selectedFolder) {
                        if (selectedFolder == null) state.downloads
                        else state.downloads.filter { it.folder == selectedFolder }
                    }
                    if (folders.size > 1) {
                        FolderFilterChips(
                            folders = folders,
                            selected = selectedFolder,
                            onSelect = { selectedFolder = it },
                        )
                        Spacer(Modifier.height(LeafSpacing.xs))
                    }
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 96.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        if (visibleDownloads.isEmpty()) {
                            item(key = "downloads-empty") {
                                DownloadsEmptyCard(state.downloadsLinked, onLinkDownloads)
                            }
                        } else {
                            items(visibleDownloads, key = { "dl_${it.uri}" }) { file ->
                                var bounds by remember { mutableStateOf<Rect?>(null) }
                                FileRow(
                                    name = file.name,
                                    detail = file.detail,
                                    kind = file.kind,
                                    onClick = { onOpenDocument(file, bounds) },
                                    modifier = Modifier
                                        .padding(bottom = LeafSpacing.s)
                                        .onGloballyPositioned { bounds = it.boundsInRoot() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Apple-style vertical 3D multitasking stack of the most recent documents.
 * Uses clean positive/small page spacing so VerticalPager swipes smoothly, while applying
 * translationY + scale + rotationX + zIndex in graphicsLayer for the overlapping 3D stack feel.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VerticalDocumentStack(
    docs: List<DocumentRef>,
    onOpenDocument: (DocumentRef, Rect?) -> Unit,
    onRemoveRecent: (DocumentRef) -> Unit,
    onAddFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (docs.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = modifier,
        ) {
            Box(Modifier.fillMaxSize().padding(LeafSpacing.xl), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No recent documents", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(LeafSpacing.xs))
                    Text(
                        "Open a PDF, Word doc, spreadsheet, or EPUB to see your live stack here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(LeafSpacing.m))
                    FilledTonalButton(onClick = onAddFile) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add a document")
                    }
                }
            }
        }
        return
    }

    val pagerState = rememberPagerState(initialPage = 0) { docs.size }
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current

    VerticalPager(
        state = pagerState,
        pageSize = PageSize.Fixed(210.dp),
        pageSpacing = 12.dp,
        contentPadding = PaddingValues(top = 12.dp, bottom = 72.dp),
        beyondViewportPageCount = 3,
        modifier = modifier,
    ) { index ->
        val doc = docs[index]
        val pageOffset = (pagerState.currentPage - index) + pagerState.currentPageOffsetFraction
        val absOffset = pageOffset.absoluteValue
        var bounds by remember { mutableStateOf<Rect?>(null) }
        val interaction = remember { MutableInteractionSource() }

        var peek by remember(doc.uri) { mutableStateOf(StackPeek()) }
        var menuOpen by remember(doc.uri) { mutableStateOf(false) }
        val densityPx = LocalDensity.current.density

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            tonalElevation = 2.dp,
            shadowElevation = if (absOffset < 0.4f) 10.dp else 3.dp,
            border = BorderStroke(
                width = if (absOffset < 0.4f) 1.5.dp else 1.dp,
                color = if (absOffset < 0.4f) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .zIndex(10f - absOffset)
                .graphicsLayer {
                    cameraDistance = 14f * density
                    val scale = (1f - absOffset * 0.08f).coerceAtLeast(0.78f)
                    scaleX = scale
                    scaleY = scale
                    // Pull neighboring cards slightly closer to create the stacked deck illusion
                    translationY = pageOffset * 48f * density
                    rotationX = (pageOffset * 10f).coerceIn(-22f, 22f)
                    alpha = (1f - absOffset * 0.2f).coerceIn(0.25f, 1f)
                }
                .onGloballyPositioned { bounds = it.boundsInRoot() }
                .pressScale(interaction, pressedScale = 0.97f)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onOpenDocument(doc, bounds)
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menuOpen = true
                    },
                ),
        ) {
            Box(Modifier.fillMaxSize()) {
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Open") },
                        onClick = {
                            menuOpen = false
                            onOpenDocument(doc, bounds)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove from recents") },
                        onClick = {
                            menuOpen = false
                            onRemoveRecent(doc)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Share") },
                        onClick = {
                            menuOpen = false
                            try {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "*/*"
                                    putExtra(Intent.EXTRA_STREAM, Uri.parse(doc.uri))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(send, "Share ${doc.name}"))
                            } catch (_: Exception) {}
                        },
                    )
                }
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FileKindBadge(doc.kind, size = 26.dp)
                    Spacer(Modifier.width(LeafSpacing.s))
                    Column(Modifier.weight(1f)) {
                        Text(doc.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            doc.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(LeafSpacing.m),
                ) {
                    val widthPx = (maxWidth.value * densityPx).roundToInt().coerceIn(240, 1080)
                    LaunchedEffect(doc.uri, widthPx) {
                        peek = loadStackPeek(context, doc, widthPx)
                    }
                    val coverAlpha by animateFloatAsState(
                        targetValue = if (peek.cover != null) 1f else 0f,
                        animationSpec = LeafMotion.standard(),
                        label = "coverFade",
                    )
                    when {
                        peek.cover != null -> {
                            Image(
                                bitmap = peek.cover!!,
                                contentDescription = doc.name,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                filterQuality = FilterQuality.High,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .graphicsLayer { alpha = coverAlpha },
                            )
                        }
                        peek.sheetPreview != null && peek.sheetPreview!!.rows.isNotEmpty() -> {
                            SheetMiniPreview(peek.sheetPreview!!, Modifier.fillMaxSize())
                        }
                        peek.docPreview != null &&
                            (!peek.docPreview!!.heading.isNullOrBlank() || peek.docPreview!!.lines.isNotEmpty()) -> {
                            DocMiniPreview(peek.docPreview!!, Modifier.fillMaxSize())
                        }
                        peek.lines.isNotEmpty() -> {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                peek.lines.forEach { line ->
                                    Text(
                                        line,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        else -> StackPreviewCanvas(doc.kind, Modifier.fillMaxSize())
                    }
                }
            }
            }
        }
    }
}

private suspend fun loadStackPeek(context: Context, doc: DocumentRef, widthPx: Int = 480): StackPeek =
    withContext(Dispatchers.IO) {
        val cachedFile = coverCacheFile(context, doc, widthPx)
        if (cachedFile.exists()) {
            val bmp = runCatching { BitmapFactory.decodeFile(cachedFile.absolutePath)?.asImageBitmap() }.getOrNull()
            if (bmp != null) return@withContext StackPeek(cover = bmp)
        }
        if (doc.kind == FileKind.Pdf || doc.name.endsWith(".epub", ignoreCase = true)) {
            val path = extractCoverThumbnail(context, doc, widthPx)
            if (path != null) {
                val bmp = runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
                if (bmp != null) return@withContext StackPeek(cover = bmp)
            }
        }
        if (doc.kind == FileKind.Spreadsheet || doc.name.endsWith(".csv", true) || doc.name.endsWith(".tsv", true) ||
            doc.name.endsWith(".xlsx", true) || doc.name.endsWith(".ods", true)
        ) {
            val cached = MiniPreviewExtractor.getCachedSheet(doc.uri)
            if (cached != null) return@withContext StackPeek(sheetPreview = cached)
            val parsed = runCatching {
                val bytes = context.contentResolver.openInputStream(Uri.parse(doc.uri))?.use { SafeZip.readAllBounded(it) }
                if (bytes != null) MiniPreviewExtractor.extractSheetMiniPreview(bytes, doc.name) else null
            }.getOrNull()
            if (parsed != null && parsed.rows.isNotEmpty()) {
                MiniPreviewExtractor.putCachedSheet(doc.uri, parsed)
                return@withContext StackPeek(sheetPreview = parsed)
            }
        }
        if (doc.kind == FileKind.Document || doc.name.endsWith(".docx", true) || doc.name.endsWith(".odt", true)) {
            val cached = MiniPreviewExtractor.getCachedDoc(doc.uri)
            if (cached != null) return@withContext StackPeek(docPreview = cached)
            val parsed = runCatching {
                val bytes = context.contentResolver.openInputStream(Uri.parse(doc.uri))?.use { SafeZip.readAllBounded(it) }
                if (bytes != null) MiniPreviewExtractor.extractDocMiniPreview(bytes, doc.name) else null
            }.getOrNull()
            if (parsed != null && (!parsed.heading.isNullOrBlank() || parsed.lines.isNotEmpty())) {
                MiniPreviewExtractor.putCachedDoc(doc.uri, parsed)
                return@withContext StackPeek(docPreview = parsed)
            }
        }
        if (doc.kind == FileKind.Text) {
            val lines = runCatching {
                context.contentResolver.openInputStream(Uri.parse(doc.uri))?.bufferedReader()?.use { reader ->
                    buildList {
                        repeat(5) {
                            val line = reader.readLine() ?: return@buildList
                            if (line.isNotBlank()) add(line.trim())
                        }
                    }
                }.orEmpty()
            }.getOrDefault(emptyList())
            if (lines.isNotEmpty()) return@withContext StackPeek(lines = lines)
        }
        StackPeek()
    }

@Composable
private fun StackPreviewCanvas(kind: FileKind, modifier: Modifier = Modifier) {
    val accent = kind.color()
    Canvas(modifier) {
        when (kind) {
            FileKind.Spreadsheet -> {
                val cols = 5
                val rows = 5
                val cw = size.width / cols
                val rh = size.height / rows
                drawRoundRect(accent.copy(alpha = 0.16f), Offset.Zero, Size(size.width, rh), CornerRadius(6f))
                for (r in 0..rows) drawLine(Color(0xFFD5DBD5), Offset(0f, r * rh), Offset(size.width, r * rh), 1.5f)
                for (c in 0..cols) drawLine(Color(0xFFD5DBD5), Offset(c * cw, 0f), Offset(c * cw, size.height), 1.5f)
            }
            FileKind.Pdf -> {
                drawRoundRect(accent.copy(alpha = 0.8f), Offset.Zero, Size(size.width * 0.45f, 8.dp.toPx()), CornerRadius(4f))
                drawRoundRect(accent.copy(alpha = 0.14f), Offset(0f, 16.dp.toPx()), Size(size.width * 0.42f, size.height - 16.dp.toPx()), CornerRadius(8f))
                for (i in 0..5) {
                    val y = 18.dp.toPx() + i * 14.dp.toPx()
                    if (y + 6.dp.toPx() > size.height) break
                    drawRoundRect(Color(0xFFB5BDB5), Offset(size.width * 0.48f, y), Size(size.width * 0.52f, 5.dp.toPx()), CornerRadius(3f))
                }
            }
            else -> {
                drawRoundRect(accent.copy(alpha = 0.75f), Offset.Zero, Size(size.width * 0.55f, 8.dp.toPx()), CornerRadius(4f))
                for (i in 0..6) {
                    val y = 18.dp.toPx() + i * 13.dp.toPx()
                    if (y + 5.dp.toPx() > size.height) break
                    val w = if (i % 3 == 2) size.width * 0.65f else size.width
                    drawRoundRect(Color(0xFFB5BDB5), Offset(0f, y), Size(w, 4.5.dp.toPx()), CornerRadius(3f))
                }
            }
        }
    }
}

@Composable
private fun DownloadsColumn(
    downloads: List<DocumentRef>,
    linked: Boolean,
    linkedFolders: List<String>,
    folderPickerHintShown: Boolean,
    showAllFilesPrompt: Boolean,
    onLinkDownloads: () -> Unit,
    onUnlinkFolder: (String) -> Unit,
    onDismissFolderPickerHint: () -> Unit,
    onAllowAllFiles: () -> Unit,
    onDismissAllFilesPrompt: () -> Unit,
    onRefreshDownloads: () -> Unit,
    onOpenDocument: (DocumentRef, Rect?) -> Unit,
) {
    var selectedFolder by remember(downloads) { mutableStateOf<String?>(null) }
    val folders = remember(downloads) {
        downloads.map { it.folder }.filter { it.isNotBlank() }.distinct()
    }
    val visibleDownloads = remember(downloads, selectedFolder) {
        if (selectedFolder == null) downloads else downloads.filter { it.folder == selectedFolder }
    }
    LazyColumn(
        contentPadding = PaddingValues(LeafSpacing.l),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "dl-header") {
            DownloadsHeader(
                linked = linked,
                linkedFolders = linkedFolders,
                onLinkDownloads = onLinkDownloads,
                onUnlinkFolder = onUnlinkFolder,
                onRefreshDownloads = onRefreshDownloads,
            )
        }
        if (showAllFilesPrompt) {
            item(key = "dl-all-files") {
                AllFilesPromptCard(onAllow = onAllowAllFiles, onDismiss = onDismissAllFilesPrompt)
                Spacer(Modifier.height(LeafSpacing.s))
            }
        } else if (!folderPickerHintShown) {
            item(key = "dl-hint") {
                FolderPickerHintCard(onDismiss = onDismissFolderPickerHint)
                Spacer(Modifier.height(LeafSpacing.s))
            }
        }
        if (folders.size > 1) {
            item(key = "dl-folder-chips") {
                FolderFilterChips(
                    folders = folders,
                    selected = selectedFolder,
                    onSelect = { selectedFolder = it },
                )
                Spacer(Modifier.height(LeafSpacing.xs))
            }
        }
        if (visibleDownloads.isEmpty()) {
            item(key = "dl-empty") {
                DownloadsEmptyCard(linked, onLinkDownloads)
            }
        } else {
            items(visibleDownloads, key = { it.uri }) { file ->
                var bounds by remember { mutableStateOf<Rect?>(null) }
                FileRow(
                    name = file.name,
                    detail = file.detail,
                    kind = file.kind,
                    onClick = { onOpenDocument(file, bounds) },
                    modifier = Modifier
                        .padding(bottom = LeafSpacing.s)
                        .onGloballyPositioned { bounds = it.boundsInRoot() },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadsHeader(
    linked: Boolean,
    linkedFolders: List<String>,
    onLinkDownloads: () -> Unit,
    onUnlinkFolder: (String) -> Unit,
    onRefreshDownloads: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = LeafSpacing.s),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Your folders",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRefreshDownloads, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh folders", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onLinkDownloads, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Rounded.FolderOpen,
                    contentDescription = if (linked) "Add folder" else "Link folder",
                    tint = if (linked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (linkedFolders.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
                modifier = Modifier.fillMaxWidth().padding(top = LeafSpacing.xs),
            ) {
                linkedFolders.forEach { treeUri ->
                    val label = remember(treeUri) { folderDisplayName(treeUri) }
                    InputChip(
                        selected = true,
                        onClick = { onUnlinkFolder(treeUri) },
                        label = {
                            Text(
                                label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Unlink $label",
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AllFilesPromptCard(
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(LeafSpacing.m)) {
            Text(
                "See all your documents",
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Let Leaf Office list PDFs, documents and spreadsheets in Download and Documents, including subfolders. Leaf Office has no internet access, so nothing leaves your phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(LeafSpacing.s))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Not now")
                }
                FilledTonalButton(onClick = onAllow) {
                    Text("Allow")
                }
            }
        }
    }
}

@Composable
private fun FolderFilterChips(
    folders: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
        modifier = Modifier.fillMaxWidth(),
    ) {
        item(key = "all-folders") {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text("All") },
            )
        }
        items(folders, key = { it }) { folder ->
            FilterChip(
                selected = selected == folder,
                onClick = { onSelect(if (selected == folder) null else folder) },
                label = { Text(folder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun FolderPickerHintCard(onDismiss: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s)) {
            Text(
                "Android doesn't let apps link the whole Download folder. Pick a folder inside it, or Documents. Files you open with 'Open a file' work from anywhere.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) {
                    Text("Got it")
                }
            }
        }
    }
}

@Composable
private fun DownloadsEmptyCard(linked: Boolean, onLinkDownloads: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(LeafSpacing.l)) {
            Text(
                if (linked) "No supported files found in linked folders yet." else "Link a folder",
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (linked) "Newly added PDFs, Word docs, Excel sheets, and EPUBs in your linked folders will appear here."
                else "Pick a folder inside Downloads, Documents, or anywhere else to grant read-only access.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!linked) {
                Spacer(Modifier.height(LeafSpacing.m))
                OutlinedButton(onClick = onLinkDownloads) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Link folder")
                }
            }
        }
    }
}
