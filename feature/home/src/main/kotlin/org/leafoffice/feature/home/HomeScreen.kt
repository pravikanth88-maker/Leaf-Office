package org.leafoffice.feature.home

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.leafoffice.core.data.AppPalette
import org.leafoffice.core.data.TextSize
import org.leafoffice.core.data.ThemeMode
import org.leafoffice.core.designsystem.component.ActionTile
import org.leafoffice.core.designsystem.component.EmptyState
import org.leafoffice.core.designsystem.component.FileRow
import org.leafoffice.core.designsystem.component.SectionHeader
import org.leafoffice.core.designsystem.component.pressScale
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafPalette
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.designsystem.theme.LeafTheme
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

private object Mime {
    const val PDF = "application/pdf"
    const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    const val DOC = "application/msword"
    const val XLS = "application/vnd.ms-excel"
    const val ODT = "application/vnd.oasis.opendocument.text"
    const val ODS = "application/vnd.oasis.opendocument.spreadsheet"
    const val EPUB = "application/epub+zip"
    const val CSV = "text/csv"
    const val CSV_ALT = "text/comma-separated-values"
    const val TEXT = "text/plain"

    // Phones that don't know comics report them as plain binary files.
    val COMICS = arrayOf(
        "application/x-cbz",
        "application/x-cbr",
        "application/vnd.comicbook+zip",
        "application/vnd.comicbook-rar",
        "application/octet-stream",
    )
    val BOOKS = arrayOf(PDF, EPUB) + COMICS
    val ALL = arrayOf(PDF, DOCX, XLSX, PPTX, DOC, XLS, ODT, ODS, EPUB, CSV, CSV_ALT, TEXT) + COMICS
    val DOCUMENTS = arrayOf(DOCX, DOC, ODT, EPUB)
    val SHEETS = arrayOf(XLSX, XLS, ODS, CSV, CSV_ALT)
}

private enum class HomeDestination(val label: String) {
    Home("Home"),
    Office("Office"),
    Library("Library"),
    Settings("Settings"),
}

private enum class OfficeFilter(val label: String, val kind: FileKind?) {
    All("All", null),
    Pdf("PDF", FileKind.Pdf),
    Docs("Docs", FileKind.Document),
    Sheets("Sheets", FileKind.Spreadsheet),
    Text("Text", FileKind.Text),
}

private data class StartAction(val title: String, val subtitle: String, val kind: FileKind, val mimeTypes: Array<String>)

private val startActions = listOf(
    StartAction("PDF", "Read, search & annotate", FileKind.Pdf, arrayOf(Mime.PDF)),
    StartAction("Documents", "Word & OpenDocument", FileKind.Document, Mime.DOCUMENTS),
    StartAction("Spreadsheets", "Excel, CSV & ODS", FileKind.Spreadsheet, Mime.SHEETS),
    StartAction("Text", "Plain-text notes", FileKind.Text, arrayOf(Mime.TEXT)),
)

/** Stateful entry point: wires the ViewModel, system file/folder pickers, and incoming intents. */
@Composable
fun HomeRoute(
    incomingUris: List<Uri> = emptyList(),
    onIncomingHandled: () -> Unit,
    onOpenDocument: (doc: DocumentRef, origin: Rect?) -> Unit,
    viewModel: HomeViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshAllFilesAccess()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.open(it, fromPicker = true) }
    }
    val bookPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::addBookToLibrary)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        treeUri?.let(viewModel::addFolderToLibrary)
    }
    val downloadsFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        treeUri?.let(viewModel::linkDownloadsFolder)
    }

    state.pendingLibraryBook?.let { (doc, _) ->
        ReadingModePromptDialog(
            doc = doc,
            onChoose = viewModel::confirmLibraryBook,
            onDismiss = viewModel::dismissLibraryPrompt,
        )
    }

    if (state.showDefaultAppTip) {
        Dialog(onDismissRequest = viewModel::dismissDefaultAppTip) {
            DefaultAppHelpSection(onDismiss = viewModel::dismissDefaultAppTip)
        }
    }

    LaunchedEffect(incomingUris) {
        if (incomingUris.isNotEmpty()) {
            viewModel.openIncoming(incomingUris)
            onIncomingHandled()
        }
    }
    LaunchedEffect(state.opened, state.openedBatch) {
        if (state.opened != null || state.openedBatch.isNotEmpty()) {
            state.opened?.let { onOpenDocument(it, null) }
            state.openedBatch.forEach { doc -> onOpenDocument(doc, null) }
            viewModel.onOpenedHandled()
        }
    }

    HomeScreen(
        state = state,
        onOpen = { mimeTypes -> picker.launch(mimeTypes) },
        onAddBook = { bookPicker.launch(Mime.BOOKS) },
        onAddFolder = { folderPicker.launch(null) },
        onLinkDownloads = {
            downloadsFolderPicker.launch(
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"),
            )
        },
        onUnlinkFolder = viewModel::unlinkFolder,
        onDismissFolderPickerHint = viewModel::dismissFolderPickerHint,
        onAllowAllFiles = {
            try {
                context.startActivity(allFilesAccessIntent(context))
            } catch (_: Exception) {
            }
        },
        onDismissAllFilesPrompt = viewModel::dismissAllFilesPrompt,
        onRefreshDownloads = viewModel::refreshDownloads,
        onCreateCollection = viewModel::createCollection,
        onAddBookToCollection = viewModel::addBookToCollection,
        onRemoveBookFromCollection = viewModel::removeBookFromCollection,
        onDeleteCollection = viewModel::deleteCollection,
        onUpdateBookMetadata = viewModel::updateBookMetadata,
        onSortByTitle = viewModel::sortLibraryByTitle,
        onSortByFormat = viewModel::sortLibraryByFormat,
        onRecentClick = onOpenDocument,
        onRemoveBook = viewModel::removeLibraryBook,
        onRemoveRecent = viewModel::removeRecent,
        onClearRecents = viewModel::clearRecents,
        onUndoClearRecents = viewModel::undoClear,
        recentsClearedEvents = viewModel.recentsClearedEvent,
        onRemoveRecents = viewModel::removeRecents,
        onMoveRecent = viewModel::moveRecent,
        onMessageShown = viewModel::onMessageShown,
        onThemeChange = viewModel::setTheme,
        onPaletteChange = viewModel::setPalette,
        onTextSizeChange = viewModel::setTextSize,
    )
}

/** Adaptive Home shell: NavigationRail on tablets, NavigationBar on phones, split between Office & Library. */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpen: (Array<String>) -> Unit,
    onRecentClick: (DocumentRef, Rect?) -> Unit,
    onMessageShown: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit = {},
    onPaletteChange: (AppPalette) -> Unit = {},
    onTextSizeChange: (TextSize) -> Unit = {},
    onAddBook: () -> Unit = {},
    onAddFolder: () -> Unit = {},
    onLinkDownloads: () -> Unit = {},
    onUnlinkFolder: (String) -> Unit = {},
    onDismissFolderPickerHint: () -> Unit = {},
    onAllowAllFiles: () -> Unit = {},
    onDismissAllFilesPrompt: () -> Unit = {},
    onRefreshDownloads: () -> Unit = {},
    onCreateCollection: (String, String) -> Unit = { _, _ -> },
    onAddBookToCollection: (String, String) -> Unit = { _, _ -> },
    onRemoveBookFromCollection: (String, String) -> Unit = { _, _ -> },
    onDeleteCollection: (String) -> Unit = {},
    onUpdateBookMetadata: (String, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onSortByTitle: () -> Unit = {},
    onSortByFormat: () -> Unit = {},
    onRemoveBook: (String) -> Unit = {},
    onRemoveRecent: (DocumentRef) -> Unit = {},
    onClearRecents: () -> Unit = {},
    onUndoClearRecents: () -> Unit = {},
    recentsClearedEvents: Flow<String> = emptyFlow(),
    onRemoveRecents: (Set<String>) -> Unit = {},
    onMoveRecent: (Int, Int) -> Unit = { _, _ -> },
) {
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var destination by remember { mutableStateOf(HomeDestination.Home) }

    var pendingImageUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val savePdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { outUri ->
        val images = pendingImageUris
        pendingImageUris = emptyList()
        if (outUri == null || images.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = createPdfFromImages(context, images, outUri)
            snackbar.showSnackbar(
                if (ok) "Created PDF from ${images.size} image(s)" else "Could not create PDF from those images",
            )
        }
    }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            pendingImageUris = uris
            savePdfLauncher.launch("Images_${System.currentTimeMillis() / 1000}.pdf")
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            onMessageShown()
        }
    }
    LaunchedEffect(recentsClearedEvents) {
        recentsClearedEvents.collect { msg ->
            snackbar.currentSnackbarData?.dismiss()
            val result = withTimeoutOrNull(6000L) {
                snackbar.showSnackbar(
                    message = msg,
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            if (result == null) {
                snackbar.currentSnackbarData?.dismiss()
            } else if (result == SnackbarResult.ActionPerformed) {
                onUndoClearRecents()
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = destination == HomeDestination.Home,
                            onClick = { destination = HomeDestination.Home },
                            icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                            label = { Text(HomeDestination.Home.label) },
                        )
                        NavigationBarItem(
                            selected = destination == HomeDestination.Office,
                            onClick = { destination = HomeDestination.Office },
                            icon = { Icon(Icons.Rounded.Description, contentDescription = null) },
                            label = { Text(HomeDestination.Office.label) },
                        )
                        NavigationBarItem(
                            selected = destination == HomeDestination.Library,
                            onClick = { destination = HomeDestination.Library },
                            icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null) },
                            label = { Text(HomeDestination.Library.label) },
                        )
                        NavigationBarItem(
                            selected = destination == HomeDestination.Settings,
                            onClick = { destination = HomeDestination.Settings },
                            icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                            label = { Text(HomeDestination.Settings.label) },
                        )
                    }
                }
            },
            floatingActionButton = {
                if (!useRail && destination != HomeDestination.Settings) {
                    FloatingActionButton(
                        onClick = {
                            if (destination == HomeDestination.Library) onAddBook() else onOpen(Mime.ALL)
                        },
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = if (destination == HomeDestination.Library) "Add book" else "Open file")
                    }
                }
            },
        ) { insets ->
            Row(Modifier.fillMaxSize()) {
                if (useRail) {
                    NavigationRail(
                        header = {
                            if (destination != HomeDestination.Settings) FloatingActionButton(
                                onClick = {
                                    if (destination == HomeDestination.Library) onAddBook() else onOpen(Mime.ALL)
                                },
                                modifier = Modifier.padding(top = LeafSpacing.m, bottom = LeafSpacing.l),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = if (destination == HomeDestination.Library) "Add book" else "Open file")
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        NavigationRailItem(
                            selected = destination == HomeDestination.Home,
                            onClick = { destination = HomeDestination.Home },
                            icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                            label = { Text(HomeDestination.Home.label) },
                        )
                        NavigationRailItem(
                            selected = destination == HomeDestination.Office,
                            onClick = { destination = HomeDestination.Office },
                            icon = { Icon(Icons.Rounded.Description, contentDescription = null) },
                            label = { Text(HomeDestination.Office.label) },
                        )
                        NavigationRailItem(
                            selected = destination == HomeDestination.Library,
                            onClick = { destination = HomeDestination.Library },
                            icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null) },
                            label = { Text(HomeDestination.Library.label) },
                        )
                        NavigationRailItem(
                            selected = destination == HomeDestination.Settings,
                            onClick = { destination = HomeDestination.Settings },
                            icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                            label = { Text(HomeDestination.Settings.label) },
                        )
                    }
                }

                AnimatedContent(
                    targetState = destination,
                    transitionSpec = { fadeIn(LeafMotion.standard()) togetherWith fadeOut(LeafMotion.quick()) },
                    label = "homeDestination",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) { tab ->
                    when (tab) {
                        HomeDestination.Home -> HomeDashboardContent(
                            state = state,
                            onAddFile = { onOpen(Mime.ALL) },
                            onOpenDocument = onRecentClick,
                            onRemoveRecent = onRemoveRecent,
                            onLinkDownloads = onLinkDownloads,
                            onUnlinkFolder = onUnlinkFolder,
                            onDismissFolderPickerHint = onDismissFolderPickerHint,
                            onAllowAllFiles = onAllowAllFiles,
                            onDismissAllFilesPrompt = onDismissAllFilesPrompt,
                            onRefreshDownloads = onRefreshDownloads,
                            onThemeChange = onThemeChange,
                            onPaletteChange = onPaletteChange,
                            onTextSizeChange = onTextSizeChange,
                            contentPadding = insets,
                        )
                        HomeDestination.Office -> OfficeWorkspaceContent(
                            state = state,
                            onOpen = onOpen,
                            onImagesToPdf = { imagePicker.launch(arrayOf("image/*")) },
                            onRecentClick = onRecentClick,
                            onRemoveRecent = onRemoveRecent,
                            onClearRecents = onClearRecents,
                            onRemoveRecents = onRemoveRecents,
                            onMoveRecent = onMoveRecent,
                            onThemeChange = onThemeChange,
                            onPaletteChange = onPaletteChange,
                            onTextSizeChange = onTextSizeChange,
                            contentPadding = insets,
                        )
                        HomeDestination.Settings -> SettingsContent(
                            state = state,
                            onThemeChange = onThemeChange,
                            onPaletteChange = onPaletteChange,
                            onTextSizeChange = onTextSizeChange,
                            onAllowAllFiles = onAllowAllFiles,
                            onLinkFolder = onLinkDownloads,
                            onUnlinkFolder = onUnlinkFolder,
                            contentPadding = insets,
                        )
                        HomeDestination.Library -> LibraryContent(
                            books = state.library,
                            collections = state.collections,
                            onAddBook = onAddBook,
                            onAddFolder = onAddFolder,
                            onCreateCollection = onCreateCollection,
                            onAddBookToCollection = onAddBookToCollection,
                            onRemoveBookFromCollection = onRemoveBookFromCollection,
                            onDeleteCollection = onDeleteCollection,
                            onUpdateBookMetadata = onUpdateBookMetadata,
                            onSortByTitle = onSortByTitle,
                            onSortByFormat = onSortByFormat,
                            onOpenBook = onRecentClick,
                            onRemoveBook = onRemoveBook,
                            contentPadding = insets,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OfficeWorkspaceContent(
    state: HomeUiState,
    onOpen: (Array<String>) -> Unit,
    onImagesToPdf: () -> Unit,
    onRecentClick: (DocumentRef, Rect?) -> Unit,
    onRemoveRecent: (DocumentRef) -> Unit,
    onClearRecents: () -> Unit,
    onRemoveRecents: (Set<String>) -> Unit,
    onMoveRecent: (Int, Int) -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onPaletteChange: (AppPalette) -> Unit,
    onTextSizeChange: (TextSize) -> Unit,
    contentPadding: PaddingValues,
) {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(OfficeFilter.All) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selectionMode = selectedUris.isNotEmpty()
    val haptics = LocalHapticFeedback.current

    BackHandler(enabled = selectionMode) { selectedUris = emptySet() }

    val filteredRecents = remember(state.recents, search, filter) {
        state.recents.filter { doc ->
            val matchesSearch = search.isBlank() || doc.name.contains(search, ignoreCase = true)
            val matchesFilter = filter.kind == null || doc.kind == filter.kind
            matchesSearch && matchesFilter
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val margin = if (maxWidth >= 840.dp) LeafSpacing.pageExpanded else LeafSpacing.pageCompact
        val tilesPerRow = if (maxWidth >= 600.dp) 4 else 2

        Column(
            Modifier
                .fillMaxSize()
                .widthIn(max = 1200.dp)
                .padding(top = contentPadding.calculateTopPadding()),
        ) {
            if (selectionMode) {
                // Contextual multi-select bar
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = margin, vertical = LeafSpacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { selectedUris = emptySet() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel selection")
                        }
                        Text(
                            "${selectedUris.size} selected",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            onRemoveRecents(selectedUris)
                            selectedUris = emptySet()
                        }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Remove selected", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            } else {
                // Clean Drive-style workspace header
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = margin, vertical = LeafSpacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Leaf Office", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                    AppearanceButton(
                        theme = state.theme,
                        palette = state.palette,
                        textSize = state.textSize,
                        onThemeChange = onThemeChange,
                        onPaletteChange = onPaletteChange,
                        onTextSizeChange = onTextSizeChange,
                    )
                }
            }

            // Search bar
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = margin, vertical = LeafSpacing.xs),
            ) {
                Row(
                    Modifier.padding(horizontal = LeafSpacing.m, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(LeafSpacing.s))
                    BasicTextField(
                        value = search,
                        onValueChange = { search = it },
                        singleLine = true,
                        textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(Modifier.fillMaxWidth()) {
                                if (search.isEmpty()) {
                                    Text(
                                        "Search recent documents",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = state.isOpening,
                enter = fadeIn(LeafMotion.standard()) + expandVertically(LeafMotion.standard()),
                exit = fadeOut(LeafMotion.standard()) + shrinkVertically(LeafMotion.standard()),
            ) {
                LinearProgressIndicator(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = margin, vertical = LeafSpacing.xs),
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(
                    start = margin,
                    end = margin,
                    top = LeafSpacing.s,
                    bottom = contentPadding.calculateBottomPadding() + 96.dp,
                ),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                item(key = "filter-chips") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s),
                        modifier = Modifier.padding(bottom = LeafSpacing.m),
                    ) {
                        items(OfficeFilter.entries) { f ->
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = { Text(f.label) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = onImagesToPdf,
                                leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Img → PDF") },
                            )
                        }
                    }
                }

                item(key = "start-title") { SectionHeader("Browse") }
                startActions.chunked(tilesPerRow).forEachIndexed { index, row ->
                    item(key = "tiles-$index") {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LeafSpacing.m),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = LeafSpacing.m),
                        ) {
                            row.forEach { action ->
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
                }

                item(key = "recent-title") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(Modifier.weight(1f)) {
                            SectionHeader("Recent")
                        }
                        if (state.recents.isNotEmpty()) {
                            TextButton(onClick = onClearRecents) {
                                Text("Clear")
                            }
                        }
                    }
                }
                if (filteredRecents.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            title = if (state.recents.isEmpty()) "No recent files" else "No matching files",
                            body = if (state.recents.isEmpty()) "Files you open appear here. Nothing leaves your device." else "Try another filter or search term.",
                            modifier = Modifier.animateItem(),
                        )
                    }
                } else {
                    items(filteredRecents, key = { it.uri }) { file ->
                        var bounds by remember { mutableStateOf<Rect?>(null) }
                        val idxInAll = state.recents.indexOfFirst { it.uri == file.uri }
                        val isSelected = file.uri in selectedUris
                        FileRow(
                            name = file.name,
                            detail = file.detail,
                            kind = file.kind,
                            selected = isSelected,
                            onClick = {
                                if (selectionMode) {
                                    selectedUris = if (isSelected) selectedUris - file.uri else selectedUris + file.uri
                                } else {
                                    onRecentClick(file, bounds)
                                }
                            },
                            onDelete = { onRemoveRecent(file) },
                            onMoveUp = if (idxInAll > 0) ({ onMoveRecent(idxInAll, idxInAll - 1) }) else null,
                            onMoveDown = if (idxInAll in 0 until state.recents.lastIndex) ({ onMoveRecent(idxInAll, idxInAll + 1) }) else null,
                            modifier = Modifier
                                .combinedClickable(
                                    onClick = {
                                        if (selectionMode) {
                                            selectedUris = if (isSelected) selectedUris - file.uri else selectedUris + file.uri
                                        } else {
                                            onRecentClick(file, bounds)
                                        }
                                    },
                                    onLongClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selectedUris = selectedUris + file.uri
                                    },
                                )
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
        }
    }
}

/** Tonal Appearance button + medium floating card for theme, palette, and text size. */
@Composable
internal fun AppearanceButton(
    theme: ThemeMode,
    palette: AppPalette,
    textSize: TextSize,
    onThemeChange: (ThemeMode) -> Unit,
    onPaletteChange: (AppPalette) -> Unit,
    onTextSizeChange: (TextSize) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current

    Box {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .pressScale(interaction, pressedScale = 0.92f)
                .clickable(interactionSource = interaction, indication = ripple()) {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    open = !open
                },
        ) {
            Row(
                Modifier.padding(horizontal = LeafSpacing.m, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Palette, contentDescription = "Appearance", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Style", style = MaterialTheme.typography.labelMedium)
            }
        }

        if (open) {
            Popup(
                alignment = Alignment.TopEnd,
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = 12.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .padding(top = 48.dp)
                        .width(320.dp),
                ) {
                    Column(
                        Modifier.padding(LeafSpacing.l),
                        verticalArrangement = Arrangement.spacedBy(LeafSpacing.m),
                    ) {
                        Text("Appearance", style = MaterialTheme.typography.titleMedium)

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                val selected = mode == theme
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                            onThemeChange(mode)
                                        },
                                ) {
                                    Row(
                                        Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(mode.icon(), contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            when (mode) {
                                                ThemeMode.System -> "Auto"
                                                ThemeMode.Light -> "Light"
                                                ThemeMode.Dark -> "Dark"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Color", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AppPalette.entries.forEachIndexed { idx, p ->
                                        val swatch = LeafPalette.entries[idx].swatch
                                        val selected = p == palette
                                        Surface(
                                            shape = CircleShape,
                                            color = swatch,
                                            border = if (selected) BorderStroke(2.5.dp, MaterialTheme.colorScheme.onSurface) else null,
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clickable {
                                                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                                    onPaletteChange(p)
                                                },
                                        ) {}
                                    }
                                }
                            }

                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("Text size", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextSize.entries.forEach { ts ->
                                        val selected = ts == textSize
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                                    onTextSizeChange(ts)
                                                },
                                        ) {
                                            Text(
                                                when (ts) {
                                                    TextSize.Small -> "S"
                                                    TextSize.Default -> "M"
                                                    TextSize.Large -> "L"
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ThemeMode.icon() = when (this) {
    ThemeMode.System -> Icons.Rounded.BrightnessAuto
    ThemeMode.Light -> Icons.Rounded.LightMode
    ThemeMode.Dark -> Icons.Rounded.DarkMode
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
