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
    val visible: Boolean = false,
    val maximized: Boolean = false,
) {
    val active: DocWindow? get() = windows.firstOrNull { it.id == activeId }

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
            s.copy(activeId = existing.id, visible = true)
        } else {
            val window = DocWindow(nextId++, doc)
            s.copy(windows = s.windows + window, activeId = window.id, visible = true)
        }
    }

    fun activate(id: Long) = _state.update { it.copy(activeId = id, visible = true) }

    fun minimize() = _state.update { it.copy(visible = false, maximized = false) }

    fun restore(id: Long) = _state.update { s ->
        if (s.windows.any { it.id == id }) s.copy(activeId = id, visible = true) else s
    }

    fun toggleMaximize() = _state.update { it.copy(maximized = !it.maximized) }

    fun close(id: Long) = _state.update { s ->
        if (s.windows.none { it.id == id }) return@update s
        val nextActive = if (s.activeId == id) s.neighborOf(id)?.id else s.activeId
        val remaining = s.windows.filterNot { it.id == id }
        s.copy(
            windows = remaining,
            activeId = nextActive,
            visible = s.visible && remaining.isNotEmpty(),
            maximized = s.maximized && remaining.isNotEmpty(),
        )
    }
}
