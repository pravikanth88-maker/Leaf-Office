package org.leafoffice.feature.workspace

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.leafoffice.core.model.DocumentRef

/** One open document: a tab in the workspace. */
@Immutable
data class DocWindow(val id: Long, val doc: DocumentRef)

/**
 * The workspace window model.
 *
 * - **visible = false** with open windows means minimized: the documents stay open in the dock.
 * - **maximized** is focus mode: chrome and system bars hidden.
 */
@Immutable
data class WorkspaceState(
    val windows: List<DocWindow> = emptyList(),
    val activeId: Long? = null,
    val splitId: Long? = null,
    val visible: Boolean = false,
    val maximized: Boolean = false,
) {
    val active: DocWindow? get() = windows.firstOrNull { it.id == activeId }
    val split: DocWindow? get() = splitId?.takeIf { it != activeId }?.let { id -> windows.firstOrNull { it.id == id } }

    /** The tab that takes over when [id] closes: the one to its right, else to its left. */
    fun neighborOf(id: Long): DocWindow? {
        val i = windows.indexOfFirst { it.id == id }
        if (i < 0) return null
        return windows.getOrNull(i + 1) ?: windows.getOrNull(i - 1)
    }
}

class WorkspaceViewModel : ViewModel() {

    private var nextId = 1L
    private val _state = MutableStateFlow(WorkspaceState())
    val state: StateFlow<WorkspaceState> = _state.asStateFlow()

    /** Opens [doc] in a new tab, or brings its existing tab to the front. */
    fun open(doc: DocumentRef) = _state.update { s ->
        val existing = s.windows.firstOrNull { it.doc.uri == doc.uri }
        if (existing != null) {
            val updated = existing.copy(doc = doc)
            val windows = s.windows.map { if (it.id == existing.id) updated else it }
            val nextSplit = if (s.splitId == existing.id) null else s.splitId
            s.copy(windows = windows, activeId = existing.id, splitId = nextSplit, visible = true, maximized = doc.readingMode)
        } else {
            val window = DocWindow(nextId++, doc)
            s.copy(windows = s.windows + window, activeId = window.id, visible = true, maximized = doc.readingMode)
        }
    }

    fun activate(id: Long) = _state.update { s ->
        val nextSplit = if (s.splitId == id) s.activeId?.takeIf { it != id } else s.splitId
        s.copy(activeId = id, splitId = nextSplit, visible = true)
    }

    fun toggleSplit(id: Long) = _state.update { s ->
        if (s.windows.none { it.id == id } || s.activeId == null) return@update s
        val nextSplit = when {
            s.splitId == id -> null
            s.activeId == id -> s.neighborOf(id)?.id
            else -> id
        }
        s.copy(splitId = nextSplit, visible = true)
    }

    fun closeSplit() = _state.update { it.copy(splitId = null) }

    fun minimize() = _state.update { it.copy(visible = false, maximized = false) }

    fun restore(id: Long) = _state.update { s ->
        if (s.windows.any { it.id == id }) {
            val nextSplit = if (s.splitId == id) null else s.splitId
            s.copy(activeId = id, splitId = nextSplit, visible = true)
        } else s
    }

    fun restoreSplit(primaryId: Long, secondaryId: Long) = _state.update { s ->
        if (s.windows.any { it.id == primaryId } && s.windows.any { it.id == secondaryId } && primaryId != secondaryId) {
            s.copy(activeId = primaryId, splitId = secondaryId, visible = true)
        } else {
            s
        }
    }

    fun toggleMaximize() = _state.update { it.copy(maximized = !it.maximized) }

    fun close(id: Long) = _state.update { s ->
        if (s.windows.none { it.id == id }) return@update s
        val nextActive = if (s.activeId == id) s.neighborOf(id)?.id else s.activeId
        val nextSplit = if (s.splitId == id || s.splitId == nextActive) null else s.splitId
        val remaining = s.windows.filterNot { it.id == id }
        s.copy(
            windows = remaining,
            activeId = nextActive,
            splitId = nextSplit,
            visible = s.visible && remaining.isNotEmpty(),
            maximized = s.maximized && remaining.isNotEmpty(),
        )
    }
}
