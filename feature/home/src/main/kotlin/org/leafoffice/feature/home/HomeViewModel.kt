package org.leafoffice.feature.home

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.LeafData
import org.leafoffice.core.data.ThemeMode
import org.leafoffice.core.engine.LeafEngine
import org.leafoffice.core.engine.ffi.DocumentKind
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import java.io.InputStream


@Immutable
data class HomeUiState(
    val recents: List<DocumentRef> = emptyList(),
    val isOpening: Boolean = false,
    val engineVersion: String? = null,
    val message: String? = null,
    /** A file that was just opened and should be shown in the workspace. */
    val opened: DocumentRef? = null,
    val theme: ThemeMode = ThemeMode.System,
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val data = LeafData.get(application)
    private val _state = MutableStateFlow(HomeUiState(recents = data.recents.value, theme = data.theme.value))
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val version = runCatching { LeafEngine.version() }.getOrNull()
            _state.update { it.copy(engineVersion = version) }
        }
        viewModelScope.launch { data.recents.collect { list -> _state.update { it.copy(recents = list) } } }
        viewModelScope.launch { data.theme.collect { mode -> _state.update { it.copy(theme = mode) } } }
    }

    fun setTheme(mode: ThemeMode) = data.setTheme(mode)

    fun removeRecent(doc: DocumentRef) = data.removeRecent(doc.uri)

    fun open(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(isOpening = true) }
            val result = runCatching { inspect(uri) }
            result.onSuccess(data::addRecent)
            _state.update { s ->
                result.fold(
                    onSuccess = { file -> s.copy(isOpening = false, opened = file) },
                    onFailure = { s.copy(isOpening = false, message = "Couldn't open that file.") },
                )
            }
        }
    }

    fun onOpenedHandled() = _state.update { it.copy(opened = null) }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    private suspend fun inspect(uri: Uri): DocumentRef = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        val resolver = context.contentResolver

        // Keep access across restarts when the file came from the system picker.
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // "Open with" grants are one-off and cannot be persisted; that's fine.
        }

        var name: String? = null
        var size: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let { name = c.getString(it) }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
            }
        }

        val head = resolver.openInputStream(uri)?.use { it.readHead(LeafEngine.DETECT_HEAD_BYTES) }
            ?: error("Cannot read $uri")
        val format = LeafEngine.detect(head, name)

        val detail = listOfNotNull(format.detail, size?.let { Formatter.formatShortFileSize(context, it) })
            .joinToString(" · ")
        DocumentRef(
            uri = uri.toString(),
            name = name ?: uri.lastPathSegment ?: "Untitled",
            kind = format.kind.toFileKind(),
            detail = detail,
        )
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
