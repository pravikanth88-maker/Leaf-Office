package org.leafoffice.feature.home

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.component.FileKindBadge
import org.leafoffice.core.designsystem.component.pressScale
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.BookCollection
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.core.model.LibraryBook

private enum class LibraryFilter(val label: String) {
    All("All"),
    Collections("Collections"),
    Books("Books"),
    Pdf("PDF"),
    Epub("EPUB"),
    Comics("Comics"),
}

@Composable
internal fun LibraryContent(
    books: List<LibraryBook>,
    collections: List<BookCollection>,
    onAddBook: () -> Unit,
    onAddFolder: () -> Unit,
    onCreateCollection: (name: String, author: String) -> Unit,
    onAddBookToCollection: (collectionId: String, uri: String) -> Unit,
    onRemoveBookFromCollection: (collectionId: String, uri: String) -> Unit,
    onDeleteCollection: (collectionId: String) -> Unit,
    onUpdateBookMetadata: (uri: String, title: String, author: String, readingMode: Boolean) -> Unit,
    onSortByTitle: () -> Unit,
    onSortByFormat: () -> Unit,
    onOpenBook: (DocumentRef, Rect?) -> Unit,
    onRemoveBook: (String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(LibraryFilter.All) }
    var activeCollectionId by remember { mutableStateOf<String?>(null) }
    var showNewCollection by remember { mutableStateOf(false) }
    var editingBook by remember { mutableStateOf<LibraryBook?>(null) }
    var assignBookUri by remember { mutableStateOf<String?>(null) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    val activeCollection = activeCollectionId?.let { id -> collections.firstOrNull { it.id == id } }
    if (activeCollection != null) {
        BackHandler { activeCollectionId = null }
        CollectionDetailView(
            collection = activeCollection,
            allBooks = books,
            onBack = { activeCollectionId = null },
            onDeleteCollection = {
                onDeleteCollection(activeCollection.id)
                activeCollectionId = null
            },
            onOpenBook = onOpenBook,
            onRemoveFromCollection = { uri -> onRemoveBookFromCollection(activeCollection.id, uri) },
            onEditBook = { editingBook = it },
            contentPadding = contentPadding,
            modifier = modifier,
        )
    } else {
        val booksByUri = remember(books) { books.associateBy { it.doc.uri } }
        val filteredBooks = remember(books, search, filter) {
            books.filter { book ->
                val matchesSearch = search.isBlank() ||
                    book.doc.name.contains(search, ignoreCase = true) ||
                    book.author.contains(search, ignoreCase = true)
                val matchesFilter = when (filter) {
                    LibraryFilter.All, LibraryFilter.Books -> true
                    LibraryFilter.Collections -> false
                    LibraryFilter.Pdf -> book.doc.kind == FileKind.Pdf
                    LibraryFilter.Epub -> book.doc.name.endsWith(".epub", ignoreCase = true)
                    LibraryFilter.Comics -> isComicName(book.doc.name)
                }
                matchesSearch && matchesFilter
            }
        }
        val filteredCollections = remember(collections, search, filter) {
            if (filter != LibraryFilter.All && filter != LibraryFilter.Collections) {
                emptyList()
            } else {
                collections.filter { col ->
                    search.isBlank() || col.name.contains(search, ignoreCase = true) || col.author.contains(search, ignoreCase = true)
                }
            }
        }

        Column(
            modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding()),
        ) {
            // Header row
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("My Library", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "${books.size} books · ${collections.size} collections",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    IconButton(onClick = { sortMenuOpen = true }) {
                        Icon(Icons.Rounded.SwapVert, contentDescription = "Sort library")
                    }
                    DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Sort by title (A–Z)") },
                            onClick = {
                                sortMenuOpen = false
                                onSortByTitle()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Sort by format") },
                            onClick = {
                                sortMenuOpen = false
                                onSortByFormat()
                            },
                        )
                    }
                }
                IconButton(onClick = { showNewCollection = true }) {
                    Icon(Icons.Rounded.CollectionsBookmark, contentDescription = "New collection")
                }
                IconButton(onClick = onAddFolder) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = "Add folder")
                }
                IconButton(onClick = onAddBook) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add book")
                }
            }

            // Search bar
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.xs),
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
                                        "Search books, authors, or collections",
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

            // Filter chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = LeafSpacing.l, vertical = LeafSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s),
            ) {
                items(LibraryFilter.entries) { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.label) },
                    )
                }
            }

            if (books.isEmpty() && collections.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(LeafSpacing.xl),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(LeafSpacing.m))
                        Text("Your Library is empty", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(LeafSpacing.xs))
                        Text(
                            "Add EPUBs, PDFs, or an entire folder to organize books into collections.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(LeafSpacing.l))
                        Row(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                            Button(onClick = onAddBook) { Text("Add book") }
                            OutlinedButton(onClick = onAddFolder) { Text("Add folder") }
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 136.dp),
                    contentPadding = PaddingValues(
                        start = LeafSpacing.l,
                        end = LeafSpacing.l,
                        top = LeafSpacing.s,
                        bottom = contentPadding.calculateBottomPadding() + 88.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(LeafSpacing.m),
                    verticalArrangement = Arrangement.spacedBy(LeafSpacing.l),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    if (filteredCollections.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "collections-header") {
                            Column {
                                Text(
                                    "Collections",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = LeafSpacing.s),
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(LeafSpacing.m)) {
                                    items(filteredCollections, key = { it.id }) { col ->
                                        CollectionCard(
                                            collection = col,
                                            booksByUri = booksByUri,
                                            onClick = { activeCollectionId = col.id },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(LeafSpacing.m))
                            }
                        }
                    }

                    if (filteredBooks.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "books-header") {
                            Text(
                                "All Books",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(filteredBooks, key = { it.doc.uri }) { book ->
                            PortraitBookCard(
                                book = book,
                                onOpen = { mode, rect -> onOpenBook(book.doc.copy(readingMode = mode), rect) },
                                onAddToCollection = { assignBookUri = book.doc.uri },
                                onEditInfo = { editingBook = book },
                                onRemove = { onRemoveBook(book.doc.uri) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewCollection) {
        var name by remember { mutableStateOf("") }
        var author by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewCollection = false },
            title = { Text("New collection") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Collection name") }, singleLine = true)
                    OutlinedTextField(value = author, onValueChange = { author = it }, label = { Text("Author / Series (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onCreateCollection(name, author)
                    showNewCollection = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewCollection = false }) { Text("Cancel") }
            },
        )
    }

    editingBook?.let { book ->
        var title by remember(book) { mutableStateOf(book.doc.name.substringBeforeLast('.')) }
        var author by remember(book) { mutableStateOf(book.author) }
        var mode by remember(book) { mutableStateOf(book.readingMode) }
        AlertDialog(
            onDismissRequest = { editingBook = null },
            title = { Text("Edit book details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = author, onValueChange = { author = it }, label = { Text("Author") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { mode = !mode }) {
                        Checkbox(checked = mode, onCheckedChange = { mode = it })
                        Text("Open in Book Reading Mode", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val ext = book.doc.name.substringAfterLast('.', "")
                    val fullName = if (ext.isNotEmpty()) "$title.$ext" else title
                    onUpdateBookMetadata(book.doc.uri, fullName, author, mode)
                    editingBook = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingBook = null }) { Text("Cancel") }
            },
        )
    }

    assignBookUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { assignBookUri = null },
            title = { Text("Add to collection") },
            text = {
                if (collections.isEmpty()) {
                    Text("No collections yet. Create one using the collection icon in the top bar.")
                } else {
                    Column {
                        collections.forEach { col ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onAddBookToCollection(col.id, uri)
                                        assignBookUri = null
                                    }
                                    .padding(vertical = 10.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(LeafSpacing.s))
                                Text(col.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text("${col.bookUris.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { assignBookUri = null }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun CollectionCard(
    collection: BookCollection,
    booksByUri: Map<String, LibraryBook>,
    onClick: () -> Unit,
) {
    val firstBook = collection.bookUris.firstOrNull()?.let { booksByUri[it] }
    val secondBook = collection.bookUris.getOrNull(1)?.let { booksByUri[it] }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier
            .width(236.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(LeafSpacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(64.dp).height(84.dp)) {
                if (secondBook != null) {
                    BookCoverThumbnail(
                        book = secondBook,
                        modifier = Modifier
                            .size(width = 50.dp, height = 74.dp)
                            .offset(x = 12.dp, y = 4.dp),
                    )
                }
                if (firstBook != null) {
                    BookCoverThumbnail(
                        book = firstBook,
                        modifier = Modifier.size(width = 54.dp, height = 80.dp),
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(width = 54.dp, height = 80.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.CollectionsBookmark, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
            }
            Spacer(Modifier.width(LeafSpacing.m))
            Column(Modifier.weight(1f)) {
                Text(collection.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (collection.author.isNotBlank()) {
                    Text(collection.author, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (collection.bookUris.size == 1) "1 book" else "${collection.bookUris.size} books",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun CollectionDetailView(
    collection: BookCollection,
    allBooks: List<LibraryBook>,
    onBack: () -> Unit,
    onDeleteCollection: () -> Unit,
    onOpenBook: (DocumentRef, Rect?) -> Unit,
    onRemoveFromCollection: (String) -> Unit,
    onEditBook: (LibraryBook) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val booksByUri = remember(allBooks) { allBooks.associateBy { it.doc.uri } }
    val books = remember(collection, booksByUri) { collection.bookUris.mapNotNull { booksByUri[it] } }
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding()),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to library")
            }
            Column(Modifier.weight(1f)) {
                Text(collection.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (books.size == 1) "1 book" else "${books.size} books",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Collection options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Delete collection (keep books)", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuOpen = false
                            onDeleteCollection()
                        },
                    )
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 136.dp),
            contentPadding = PaddingValues(
                start = LeafSpacing.l,
                end = LeafSpacing.l,
                top = LeafSpacing.s,
                bottom = contentPadding.calculateBottomPadding() + 88.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(LeafSpacing.m),
            verticalArrangement = Arrangement.spacedBy(LeafSpacing.l),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            items(books, key = { it.doc.uri }) { book ->
                PortraitBookCard(
                    book = book,
                    onOpen = { mode, rect -> onOpenBook(book.doc.copy(readingMode = mode), rect) },
                    onAddToCollection = null,
                    onEditInfo = { onEditBook(book) },
                    onRemove = { onRemoveFromCollection(book.doc.uri) },
                    removeLabel = "Remove from collection",
                )
            }
        }
    }
}

@Composable
private fun PortraitBookCard(
    book: LibraryBook,
    onOpen: (readingMode: Boolean, Rect?) -> Unit,
    onAddToCollection: (() -> Unit)?,
    onEditInfo: () -> Unit,
    onRemove: () -> Unit,
    removeLabel: String = "Remove from library",
) {
    val haptics = LocalHapticFeedback.current
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }

    Column {
        Surface(
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 1.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .onGloballyPositioned { bounds = it.boundsInRoot() }
                .pressScale(interaction, pressedScale = 0.96f)
                .clickable(interactionSource = interaction, indication = ripple()) {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onOpen(book.readingMode, bounds)
                },
        ) {
            BookCoverThumbnail(book = book, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    book.doc.name.substringBeforeLast('.'),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    book.author.ifBlank { if (book.readingMode) "${book.doc.kind.label} · Book Mode" else book.doc.kind.label },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = "Book actions",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Read in Book Mode") },
                        onClick = {
                            menuOpen = false
                            onOpen(true, bounds)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Open Original Layout") },
                        onClick = {
                            menuOpen = false
                            onOpen(false, bounds)
                        },
                    )
                    if (onAddToCollection != null) {
                        DropdownMenuItem(
                            text = { Text("Add to collection") },
                            onClick = {
                                menuOpen = false
                                onAddToCollection()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Edit info") },
                        onClick = {
                            menuOpen = false
                            onEditInfo()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(removeLabel, color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuOpen = false
                            onRemove()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BookCoverThumbnail(book: LibraryBook, modifier: Modifier = Modifier) {
    val coverBmp = remember(book.coverPath) {
        book.coverPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
        }
    }
    if (coverBmp != null) {
        Image(
            bitmap = coverBmp,
            contentDescription = book.doc.name,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            filterQuality = FilterQuality.High,
            modifier = modifier.clip(RoundedCornerShape(12.dp)),
        )
    } else {
        Box(
            modifier
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    ),
                )
                .padding(LeafSpacing.m),
        ) {
            FileKindBadge(book.doc.kind, size = 26.dp)
            Text(
                book.doc.name.substringBeforeLast('.'),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }
    }
}

@Composable
internal fun ReadingModePromptDialog(
    doc: DocumentRef,
    onChoose: (readingMode: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to Library") },
        text = {
            Text(
                "Open \"${doc.name.substringBeforeLast('.')}\" in Book Reading Mode? " +
                    "You can turn pages like a physical book with 3D page-flip animations.",
            )
        },
        confirmButton = {
            Button(onClick = { onChoose(true) }) {
                Text("Book Reading Mode")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = { onChoose(false) }) {
                Text("Original Layout")
            }
        },
    )
}
