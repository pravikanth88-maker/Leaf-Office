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
import org.leafoffice.core.designsystem.component.FileKind
import org.leafoffice.core.engine.LeafEngine
import org.leafoffice.core.engine.ffi.DocumentKind
import java.io.InputStream

@Immutable
data class RecentFile(
    val uri: String,
    val name: String,
    val kind: FileKind,
    val detail: String,
)

@Immutable
data class HomeUiState(
    val recents: List<RecentFile> = emptyList(),
    val isOpening: Boolean = false,
    val engineVersion: String? = null,
    val message: String? = null,
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val version = runCatching { LeafEngine.version() }.getOrNull()
            _state.update { it.copy(engineVersion = version) }
        }
    }

    fun open(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(isOpening = true) }
            val result = runCatching { inspect(uri) }
            _state.update { s ->
                result.fold(
                    onSuccess = { file ->
                        s.copy(isOpening = false, recents = listOf(file) + s.recents.filterNot { it.uri == file.uri })
                    },
                    onFailure = { s.copy(isOpening = false, message = "Couldn't open that file.") },
                )
            }
        }
    }

    fun onRecentClicked(file: RecentFile) {
        val viewer = when (file.kind) {
            FileKind.Pdf -> "The PDF viewer"
            FileKind.Spreadsheet -> "The spreadsheet editor"
            FileKind.Document -> "The document editor"
            else -> "A viewer for this file"
        }
        _state.update { it.copy(message = "$viewer is next on the roadmap.") }
    }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    private suspend fun inspect(uri: Uri): RecentFile = withContext(Dispatchers.IO) {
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
        RecentFile(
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
