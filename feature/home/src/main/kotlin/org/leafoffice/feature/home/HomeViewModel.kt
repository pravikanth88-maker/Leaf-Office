package org.leafoffice.feature.home

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.AppPalette
import org.leafoffice.core.data.LeafData
import org.leafoffice.core.data.TextSize
import org.leafoffice.core.data.ThemeMode
import org.leafoffice.core.engine.LeafEngine
import org.leafoffice.core.engine.ffi.DocumentKind
import org.leafoffice.core.model.BookCollection
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.core.model.LibraryBook
import java.io.File
import java.io.InputStream


@Immutable
data class HomeUiState(
    val recents: List<DocumentRef> = emptyList(),
    val downloads: List<DocumentRef> = emptyList(),
    val linkedFolders: List<String> = emptyList(),
    val downloadsLinked: Boolean = false,
    val folderPickerHintShown: Boolean = false,
    val hasAllFilesAccess: Boolean = false,
    val showAllFilesPrompt: Boolean = false,
    val showDefaultAppTip: Boolean = false,
    val library: List<LibraryBook> = emptyList(),
    val collections: List<BookCollection> = emptyList(),
    val pendingLibraryBook: Pair<DocumentRef, String?>? = null,
    val isOpening: Boolean = false,
    val engineVersion: String? = null,
    val message: String? = null,
    /** A file that was just opened and should be shown in the workspace. */
    val opened: DocumentRef? = null,
    val openedBatch: List<DocumentRef> = emptyList(),
    val theme: ThemeMode = ThemeMode.System,
    val palette: AppPalette = AppPalette.Leaf,
    val textSize: TextSize = TextSize.Default,
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val data = LeafData.get(application)
    private val _state = MutableStateFlow(
        HomeUiState(
            recents = data.recents.value,
            linkedFolders = data.linkedFolders.value,
            downloadsLinked = data.linkedFolders.value.isNotEmpty() || hasAllFilesAccess(),
            folderPickerHintShown = data.folderPickerHintShown.value,
            hasAllFilesAccess = hasAllFilesAccess(),
            showAllFilesPrompt = computeShowAllFilesPrompt(hasAllFilesAccess(), data.allFilesPromptDismissedAt.value),
            library = data.library.value,
            collections = data.collections.value,
            theme = data.theme.value,
            palette = data.palette.value,
            textSize = data.textSize.value,
        ),
    )
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private var lastCleared: List<DocumentRef> = emptyList()
    private val _recentsClearedEvent = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val recentsClearedEvent: SharedFlow<String> = _recentsClearedEvent.asSharedFlow()

    init {
        viewModelScope.launch {
            val version = runCatching { LeafEngine.version() }.getOrNull()
            _state.update { it.copy(engineVersion = version) }
        }
        viewModelScope.launch { data.recents.collect { list -> _state.update { it.copy(recents = list) } } }
        viewModelScope.launch { data.library.collect { list -> _state.update { it.copy(library = list) } } }
        viewModelScope.launch { data.collections.collect { cols -> _state.update { it.copy(collections = cols) } } }
        viewModelScope.launch {
            data.linkedFolders.collect { folders ->
                val allFiles = hasAllFilesAccess()
                _state.update {
                    it.copy(
                        linkedFolders = folders,
                        downloadsLinked = folders.isNotEmpty() || allFiles,
                    )
                }
                refreshDownloads()
            }
        }
        viewModelScope.launch {
            data.folderPickerHintShown.collect { shown ->
                _state.update { it.copy(folderPickerHintShown = shown) }
            }
        }
        viewModelScope.launch {
            data.allFilesPromptDismissedAt.collect { dismissedAt ->
                val allFiles = hasAllFilesAccess()
                _state.update {
                    it.copy(
                        hasAllFilesAccess = allFiles,
                        showAllFilesPrompt = computeShowAllFilesPrompt(allFiles, dismissedAt),
                    )
                }
            }
        }
        viewModelScope.launch { data.theme.collect { mode -> _state.update { it.copy(theme = mode) } } }
        viewModelScope.launch { data.palette.collect { p -> _state.update { it.copy(palette = p) } } }
        viewModelScope.launch { data.textSize.collect { ts -> _state.update { it.copy(textSize = ts) } } }
    }

    fun setTheme(mode: ThemeMode) = data.setTheme(mode)

    fun setPalette(palette: AppPalette) = data.setPalette(palette)

    fun setTextSize(size: TextSize) = data.setTextSize(size)

    fun refreshDownloads() {
        viewModelScope.launch {
            val list = scanRecentDownloads(getApplication(), data.linkedFolders.value)
            _state.update { it.copy(downloads = list) }
        }
    }

    fun refreshAllFilesAccess() {
        val allFiles = hasAllFilesAccess()
        val prev = _state.value.hasAllFilesAccess
        _state.update {
            it.copy(
                hasAllFilesAccess = allFiles,
                downloadsLinked = data.linkedFolders.value.isNotEmpty() || allFiles,
                showAllFilesPrompt = computeShowAllFilesPrompt(allFiles, data.allFilesPromptDismissedAt.value),
            )
        }
        if (allFiles != prev) {
            refreshDownloads()
        }
    }

    fun dismissAllFilesPrompt() {
        data.dismissAllFilesPrompt()
    }

    fun dismissDefaultAppTip() {
        data.markDefaultPdfTipShown()
        _state.update { it.copy(showDefaultAppTip = false) }
    }

    fun linkDownloadsFolder(treeUri: Uri) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            try {
                resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
            }
            data.addLinkedFolder(treeUri.toString())
            data.markFolderPickerHintShown()
        }
    }

    fun unlinkFolder(treeUriStr: String) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            try {
                resolver.releasePersistableUriPermission(
                    Uri.parse(treeUriStr),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
            }
            data.removeLinkedFolder(treeUriStr)
        }
    }

    fun dismissFolderPickerHint() = data.markFolderPickerHintShown()

    fun removeRecent(doc: DocumentRef) {
        val old = _state.value.recents
        lastCleared = old
        data.removeRecent(doc.uri)
        _recentsClearedEvent.tryEmit("Removed from recents. Your files are not deleted.")
    }

    fun clearRecents() {
        val old = data.clearRecents()
        if (old.isNotEmpty()) {
            lastCleared = old
            _recentsClearedEvent.tryEmit("Recent list cleared. Your files are not deleted.")
        }
    }

    fun undoClear() {
        if (lastCleared.isNotEmpty()) {
            data.restoreRecents(lastCleared)
            lastCleared = emptyList()
        }
    }

    fun removeRecents(uris: Set<String>) {
        uris.forEach(data::removeRecent)
    }

    fun moveRecent(fromIndex: Int, toIndex: Int) = data.moveRecent(fromIndex, toIndex)

    fun createCollection(name: String, author: String, bookUris: List<String> = emptyList()) {
        if (name.isBlank()) return
        data.saveCollection(
            BookCollection(
                id = "${System.currentTimeMillis()}_${name.hashCode()}",
                name = name.trim(),
                author = author.trim(),
                bookUris = bookUris,
            ),
        )
    }

    fun addBookToCollection(collectionId: String, uri: String) = data.addBookToCollection(collectionId, uri)

    fun removeBookFromCollection(collectionId: String, uri: String) = data.removeBookFromCollection(collectionId, uri)

    fun deleteCollection(collectionId: String) = data.deleteCollection(collectionId)

    fun updateBookMetadata(uri: String, title: String, author: String, readingMode: Boolean) =
        data.updateBookMetadata(uri, title, author, readingMode)

    fun addBookToLibrary(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(isOpening = true) }
            val result = runCatching {
                val doc = inspect(uri)
                val cover = extractCoverThumbnail(getApplication(), doc)
                doc to cover
            }
            _state.update { s ->
                result.fold(
                    onSuccess = { pair -> s.copy(isOpening = false, pendingLibraryBook = pair) },
                    onFailure = { s.copy(isOpening = false, message = "Couldn't add that book to Library.") },
                )
            }
        }
    }

    fun confirmLibraryBook(readingMode: Boolean) {
        val (doc, cover) = _state.value.pendingLibraryBook ?: return
        val finalDoc = doc.copy(readingMode = readingMode)
        val book = LibraryBook(doc = finalDoc, coverPath = cover, readingMode = readingMode)
        data.addLibraryBook(book)
        data.addRecent(finalDoc)
        _state.update { it.copy(pendingLibraryBook = null, opened = finalDoc) }
    }

    fun dismissLibraryPrompt() = _state.update { it.copy(pendingLibraryBook = null) }

    fun removeLibraryBook(uri: String) = data.removeLibraryBook(uri)

    fun moveLibraryBook(fromIndex: Int, toIndex: Int) = data.moveLibraryBook(fromIndex, toIndex)

    fun sortLibraryByTitle() = data.sortLibrary(compareBy { it.doc.name.lowercase() })

    fun sortLibraryByFormat() = data.sortLibrary(compareBy({ it.doc.kind.name }, { it.doc.name.lowercase() }))

    fun addFolderToLibrary(treeUri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(isOpening = true) }
            val addedCount = withContext(Dispatchers.IO) {
                val context = getApplication<Application>()
                val resolver = context.contentResolver
                try {
                    resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: SecurityException) {
                }
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val folderName = docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "Imported Folder" }
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val importedUris = mutableListOf<String>()
                resolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0)
                        val name = cursor.getString(1).orEmpty()
                        val mime = cursor.getString(2).orEmpty()
                        val isBook = mime == "application/pdf" || mime == "application/epub+zip" ||
                            name.endsWith(".pdf", true) || name.endsWith(".epub", true) || isComicName(name)
                        if (isBook) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            try {
                                val doc = inspect(fileUri).copy(readingMode = true)
                                val cover = extractCoverThumbnail(context, doc)
                                data.addLibraryBook(LibraryBook(doc = doc, coverPath = cover, readingMode = true))
                                importedUris.add(doc.uri)
                            } catch (_: Exception) {}
                        }
                    }
                }
                if (importedUris.isNotEmpty()) {
                    data.saveCollection(
                        BookCollection(
                            id = treeUri.toString(),
                            name = folderName,
                            bookUris = importedUris,
                        ),
                    )
                }
                importedUris.size
            }
            _state.update {
                it.copy(
                    isOpening = false,
                    message = if (addedCount > 0) "Added $addedCount book(s) to Library" else "No PDF or EPUB files found in folder",
                )
            }
        }
    }

    fun open(uri: Uri, fromPicker: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(isOpening = true) }
            val result = runCatching { inspect(uri) }
            result.onSuccess { doc ->
                data.addRecent(doc)
                if (fromPicker && doc.kind == FileKind.Pdf && !data.defaultPdfTipShown.value) {
                    if (data.recordPickerPdfOpen() >= 3) {
                        _state.update { it.copy(showDefaultAppTip = true) }
                    }
                }
            }
            _state.update { s ->
                result.fold(
                    onSuccess = { file -> s.copy(isOpening = false, opened = file) },
                    onFailure = { err ->
                        s.copy(isOpening = false, message = err.message ?: "Couldn't open that file.")
                    },
                )
            }
        }
    }

    fun openIncoming(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(isOpening = true) }
            val openedDocs = mutableListOf<DocumentRef>()
            var lastError: String? = null
            for (uri in uris) {
                val res = runCatching { inspect(uri) }
                res.onSuccess { doc ->
                    data.addRecent(doc)
                    openedDocs.add(doc)
                }
                res.onFailure { err ->
                    lastError = err.message ?: "Couldn't open that file."
                }
            }
            _state.update { s ->
                s.copy(
                    isOpening = false,
                    openedBatch = openedDocs,
                    message = if (openedDocs.isEmpty()) lastError ?: "Couldn't open that file." else lastError,
                )
            }
        }
    }

    fun onOpenedHandled() = _state.update { it.copy(opened = null, openedBatch = emptyList()) }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    private suspend fun inspect(uri: Uri): DocumentRef = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        val resolver = context.contentResolver

        // Keep access across restarts when the file came from the system picker (read + write when allowed).
        var persisted = uri.scheme == "file" || uri.authority == "${context.packageName}.files"
        try {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            persisted = true
        } catch (_: SecurityException) {
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                persisted = true
            } catch (_: SecurityException) {
                // "Open with" / Share grants are one-off and cannot be persisted.
            }
        }

        var name: String? = null
        var size: Long? = null
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
        } catch (_: Exception) {
        }

        val head = resolver.openInputStream(uri)?.use { it.readHead(LeafEngine.DETECT_HEAD_BYTES) }
            ?: throw IllegalStateException("Couldn't read that file.")
        val format = LeafEngine.detect(head, name)
        val verdict = classifyIncomingDocument(format.kind, format.detail, name)
        if (verdict is IncomingFormatVerdict.Unsupported) {
            throw IllegalArgumentException(verdict.message)
        }
        val supported = verdict as IncomingFormatVerdict.Supported

        var finalUri = uri
        var readOnlyCopy = false
        if (!persisted && uri.scheme == "content") {
            val cached = copyIncomingToCache(context, uri, name)
            if (cached != null) {
                finalUri = FileProvider.getUriForFile(context, "${context.packageName}.files", cached)
                readOnlyCopy = true
            }
        }

        val detail = listOfNotNull(
            if (readOnlyCopy) "Read-only copy · Save a copy to keep changes" else null,
            supported.label,
            size?.let { Formatter.formatShortFileSize(context, it) },
        ).joinToString(" · ")
        DocumentRef(
            uri = finalUri.toString(),
            name = name ?: uri.lastPathSegment ?: "Untitled",
            kind = if (supported.isEpub) FileKind.Document else format.kind.toFileKind(),
            detail = detail,
            readOnlyCopy = readOnlyCopy,
        )
    }

    private fun copyIncomingToCache(context: Context, uri: Uri, name: String?): File? {
        val dir = File(context.cacheDir, "incoming").apply { mkdirs() }
        val target = File(dir, "${System.currentTimeMillis()}_${sanitizeIncomingFileName(name)}")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output ->
                    // Bounded: a huge or endless stream from another app must not fill the disk.
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_INCOMING_BYTES) throw IncomingTooLargeException()
                        output.write(buf, 0, n)
                    }
                }
            } ?: return null
            target
        } catch (e: IncomingTooLargeException) {
            target.delete()
            throw IllegalArgumentException(
                "This file is too large to open from another app. Save it to your device first, then open it in Leaf Office.",
            )
        } catch (_: Exception) {
            target.delete()
            null
        }
    }

    private class IncomingTooLargeException : Exception()

    private companion object {
        const val MAX_INCOMING_BYTES = 512L * 1024 * 1024
    }
}

private fun DocumentKind.toFileKind(): FileKind = when (this) {
    DocumentKind.PDF -> FileKind.Pdf
    DocumentKind.DOCX, DocumentKind.ODT, DocumentKind.LEGACY_DOC -> FileKind.Document
    DocumentKind.XLSX, DocumentKind.ODS, DocumentKind.LEGACY_XLS, DocumentKind.CSV -> FileKind.Spreadsheet
    DocumentKind.PPTX, DocumentKind.ODP, DocumentKind.LEGACY_PPT -> FileKind.Presentation
    DocumentKind.PLAIN_TEXT -> FileKind.Text
    DocumentKind.UNKNOWN -> FileKind.Other
}

/** Reads up to [max] bytes. `InputStream.readNBytes` needs API 33, so do it by hand. */
private fun InputStream.readHead(max: Int): ByteArray {
    val buffer = ByteArray(max)
    var total = 0
    while (total < max) {
        val n = read(buffer, total, max - total)
        if (n < 0) break
        total += n
    }
    return buffer.copyOf(total)
}

private const val THIRTY_DAYS_MS = 30L * 24 * 60 * 60 * 1000

private fun computeShowAllFilesPrompt(hasAccess: Boolean, dismissedAtMs: Long): Boolean =
    Build.VERSION.SDK_INT >= 30 && !hasAccess &&
        (dismissedAtMs <= 0L || (System.currentTimeMillis() - dismissedAtMs) >= THIRTY_DAYS_MS)
