package org.leafoffice.feature.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import org.leafoffice.core.data.ThemeMode
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.leafoffice.core.designsystem.component.ActionTile
import org.leafoffice.core.designsystem.component.EmptyState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import org.leafoffice.core.designsystem.component.FileRow
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.core.designsystem.component.PrivacyChip
import org.leafoffice.core.designsystem.component.SectionHeader
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.designsystem.theme.LeafTheme

private object Mime {
    const val PDF = "application/pdf"
    const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    const val DOC = "application/msword"
    const val XLS = "application/vnd.ms-excel"
    const val ODT = "application/vnd.oasis.opendocument.text"
    const val ODS = "application/vnd.oasis.opendocument.spreadsheet"
    const val CSV = "text/csv"
    const val CSV_ALT = "text/comma-separated-values"
    const val TEXT = "text/plain"

    val ALL = arrayOf(PDF, DOCX, XLSX, PPTX, DOC, XLS, ODT, ODS, CSV, CSV_ALT, TEXT)
    val DOCUMENTS = arrayOf(DOCX, DOC, ODT)
    val SHEETS = arrayOf(XLSX, XLS, ODS, CSV, CSV_ALT)
}

private val DOCK_CLEARANCE = 104.dp

private data class StartAction(val title: String, val subtitle: String, val kind: FileKind, val mimeTypes: Array<String>)

private val startActions = listOf(
    StartAction("PDF", "Read, search and annotate", FileKind.Pdf, arrayOf(Mime.PDF)),
    StartAction("Documents", "Word and OpenDocument", FileKind.Document, Mime.DOCUMENTS),
    StartAction("Spreadsheets", "Excel, CSV and ODS", FileKind.Spreadsheet, Mime.SHEETS),
    StartAction("Text", "Plain-text notes", FileKind.Text, arrayOf(Mime.TEXT)),
)

/** Stateful entry point: wires the ViewModel, the system file picker and incoming "Open with" intents. */
@Composable
fun HomeRoute(
    incomingUri: Uri?,
    onIncomingHandled: () -> Unit,
    onOpenDocument: (doc: DocumentRef, origin: Rect?) -> Unit,
    viewModel: HomeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::open)
    }
    LaunchedEffect(incomingUri) {
        if (incomingUri != null) {
            viewModel.open(incomingUri)
            onIncomingHandled()
        }
    }
    LaunchedEffect(state.opened) {
        state.opened?.let {
            onOpenDocument(it, null)
            viewModel.onOpenedHandled()
        }
    }
    HomeScreen(
        state = state,
        onOpen = { mimeTypes -> picker.launch(mimeTypes) },
        onRecentClick = onOpenDocument,
        onMessageShown = viewModel::onMessageShown,
        onThemeChange = viewModel::setTheme,
    )
}

/** Stateless home screen. Adapts between one column (phones) and two panes (tablets, unfolded). */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpen: (Array<String>) -> Unit,
    onRecentClick: (DocumentRef, Rect?) -> Unit,
    onMessageShown: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    // The header is shared by every layout; give it the theme callback without threading it through each.
    val header: @Composable () -> Unit = { Header(state, onOpen, onThemeChange) }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            onMessageShown()
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            when {
                maxWidth >= 840.dp -> TwoPaneHome(state, header, onOpen, onRecentClick, insets)
                maxWidth >= 600.dp -> SinglePaneHome(state, header, onOpen, onRecentClick, insets, LeafSpacing.pageMedium, tilesPerRow = 4)
                else -> SinglePaneHome(state, header, onOpen, onRecentClick, insets, LeafSpacing.pageCompact, tilesPerRow = 2)
            }
        }
    }
}

@Composable
private fun SinglePaneHome(
    state: HomeUiState,
    header: @Composable () -> Unit,
    onOpen: (Array<String>) -> Unit,
    onRecentClick: (DocumentRef, Rect?) -> Unit,
    insets: PaddingValues,
    margin: Dp,
    tilesPerRow: Int,
) {
    LazyColumn(
        contentPadding = PaddingValues(
            start = margin,
            end = margin,
            top = insets.calculateTopPadding() + LeafSpacing.xl,
            // Room for the dock of minimized documents.
            bottom = insets.calculateBottomPadding() + DOCK_CLEARANCE,
        ),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "header", contentType = "header") { header() }
        item(key = "start-title", contentType = "section") { SectionHeader("Start") }
        startActions.chunked(tilesPerRow).forEachIndexed { index, row ->
            item(key = "tiles-$index", contentType = "tiles") { TileRow(row, onOpen) }
        }
        item(key = "recent-title", contentType = "section") { SectionHeader("Recent") }
        recentItems(state.recents, onRecentClick)
    }
}

@Composable
private fun TwoPaneHome(
    state: HomeUiState,
    header: @Composable () -> Unit,
    onOpen: (Array<String>) -> Unit,
    onRecentClick: (DocumentRef, Rect?) -> Unit,
    insets: PaddingValues,
) {
    Row(
        Modifier
            .fillMaxSize()
            .padding(
                start = LeafSpacing.pageExpanded,
                end = LeafSpacing.pageExpanded,
                top = insets.calculateTopPadding() + LeafSpacing.xl,
                bottom = insets.calculateBottomPadding() + LeafSpacing.xl,
            ),
        horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xxl),
    ) {
        Column(
            Modifier
                .weight(0.42f)
                .verticalScroll(rememberScrollState()),
        ) {
            header()
            SectionHeader("Start")
            startActions.chunked(2).forEach { row ->
                TileRow(row, onOpen)
            }
        }
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight(),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = LeafSpacing.xl,
                    end = LeafSpacing.xl,
                    top = LeafSpacing.s,
                    bottom = DOCK_CLEARANCE,
                ),
            ) {
                item(key = "recent-title", contentType = "section") { SectionHeader("Recent") }
                recentItems(state.recents, onRecentClick)
            }
        }
    }
}

@Composable
private fun Header(state: HomeUiState, onOpen: (Array<String>) -> Unit, onThemeChange: (ThemeMode) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrivacyChip("Offline · No ads · No tracking")
            Spacer(Modifier.weight(1f))
            ThemeButton(state.theme, onThemeChange)
        }
        Spacer(Modifier.height(LeafSpacing.l))
        Text("Leaf Office", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(LeafSpacing.xs))
        Text(
            "Your documents, PDFs and spreadsheets. Nothing else.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(LeafSpacing.xl))
        Button(
            onClick = { onOpen(Mime.ALL) },
            shape = MaterialTheme.shapes.large,
            contentPadding = PaddingValues(horizontal = LeafSpacing.xl, vertical = LeafSpacing.l),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(LeafSpacing.s))
            Text("Open a file", style = MaterialTheme.typography.labelLarge)
        }
        AnimatedVisibility(
            visible = state.isOpening,
            enter = fadeIn(LeafMotion.standard()) + expandVertically(LeafMotion.standard()),
            exit = fadeOut(LeafMotion.standard()) + shrinkVertically(LeafMotion.standard()),
        ) {
            LinearProgressIndicator(
                Modifier
                    .fillMaxWidth()
                    .padding(top = LeafSpacing.m),
            )
        }
    }
}

/** System, light or dark; remembered on the device. */
@Composable
private fun ThemeButton(theme: ThemeMode, onThemeChange: (ThemeMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(theme.icon(), contentDescription = "Theme: ${theme.label()}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ThemeMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.label()) },
                    leadingIcon = { Icon(mode.icon(), contentDescription = null) },
                    trailingIcon = { if (mode == theme) Icon(Icons.Rounded.Check, contentDescription = "Selected") },
                    onClick = {
                        open = false
                        onThemeChange(mode)
                    },
                )
            }
        }
    }
}

private fun ThemeMode.label() = when (this) {
    ThemeMode.System -> "Match system"
    ThemeMode.Light -> "Light"
    ThemeMode.Dark -> "Dark"
}

private fun ThemeMode.icon() = when (this) {
    ThemeMode.System -> Icons.Rounded.BrightnessAuto
    ThemeMode.Light -> Icons.Rounded.LightMode
    ThemeMode.Dark -> Icons.Rounded.DarkMode
}

@Composable
private fun TileRow(actions: List<StartAction>, onOpen: (Array<String>) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(LeafSpacing.m),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = LeafSpacing.m),
    ) {
        actions.forEach { action ->
            ActionTile(
                title = action.title,
                subtitle = action.subtitle,
                kind = action.kind,
                onClick = { onOpen(action.mimeTypes) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun LazyListScope.recentItems(recents: List<DocumentRef>, onRecentClick: (DocumentRef, Rect?) -> Unit) {
    if (recents.isEmpty()) {
        item(key = "empty", contentType = "empty") {
            EmptyState(
                title = "Nothing here yet",
                body = "Files you open appear here. Nothing leaves your device.",
                modifier = Modifier.animateItem(),
            )
        }
    } else {
        items(recents, key = { it.uri }, contentType = { "file" }) { file ->
            // Where the row is on screen, so the document window can grow out of it.
            var bounds by remember { mutableStateOf<Rect?>(null) }
            FileRow(
                name = file.name,
                detail = file.detail,
                kind = file.kind,
                onClick = { onRecentClick(file, bounds) },
                modifier = Modifier
                    .animateItem(
                        fadeInSpec = LeafMotion.standard(),
                        placementSpec = LeafMotion.emphasized(),
                        fadeOutSpec = LeafMotion.standard(),
                    )
                    .padding(bottom = LeafSpacing.s)
                    .onGloballyPositioned { bounds = it.boundsInRoot() },
            )
        }
    }
}

@Preview(name = "Phone", widthDp = 400, heightDp = 860)
@Preview(name = "Tablet", widthDp = 1280, heightDp = 800)
@Composable
private fun HomePreview() {
    LeafTheme {
        HomeScreen(
            state = HomeUiState(
                recents = listOf(
                    DocumentRef("1", "Quarterly report.pdf", FileKind.Pdf, "PDF 1.7 · 2.4 MB"),
                    DocumentRef("2", "Budget 2027.xlsx", FileKind.Spreadsheet, "Excel workbook · 88 kB"),
                    DocumentRef("3", "Offer letter.docx", FileKind.Document, "Word document · 41 kB"),
                ),
            ),
            onOpen = {},
            onRecentClick = { _, _ -> },
            onMessageShown = {},
        )
    }
}
