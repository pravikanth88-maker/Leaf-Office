package org.leafoffice.app

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.home.HomeRoute
import org.leafoffice.feature.workspace.WorkspaceDock
import org.leafoffice.feature.workspace.WorkspaceLayer
import org.leafoffice.feature.workspace.WorkspaceViewModel

/**
 * The app is two layers: the home screen, and the document workspace drawn over it.
 * Minimized documents wait in a dock at the bottom of the home screen.
 */
@Composable
fun LeafApp(incomingUris: List<Uri>, onIncomingHandled: () -> Unit) {
    val workspace: WorkspaceViewModel = viewModel()
    val ws by workspace.state.collectAsStateWithLifecycle()

    /** Where the workspace grows from and shrinks into: a tapped file or the dock. */
    var origin by remember { mutableStateOf<Rect?>(null) }
    var dockBounds by remember { mutableStateOf<Rect?>(null) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Until the dock has been laid out, minimize into where it will appear.
        val fallbackDock = with(LocalDensity.current) {
            val w = 220.dp.toPx()
            val h = 56.dp.toPx()
            val bottom = maxHeight.toPx() - 48.dp.toPx()
            Rect(maxWidth.toPx() / 2 - w / 2, bottom - h, maxWidth.toPx() / 2 + w / 2, bottom)
        }

        HomeRoute(
            incomingUris = incomingUris,
            onIncomingHandled = onIncomingHandled,
            onOpenDocument = { doc, from ->
                origin = from
                workspace.open(doc)
            },
        )

        AnimatedVisibility(
            visible = ws.windows.isNotEmpty() && !ws.visible,
            enter = slideInVertically(LeafMotion.emphasized()) { it * 2 } + fadeIn(LeafMotion.standard()),
            exit = slideOutVertically(LeafMotion.standard()) { it * 2 } + fadeOut(LeafMotion.quick()),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                // Phones have an 80 dp bottom nav: float above it so its middle item stays reachable.
                .padding(bottom = if (maxWidth < 600.dp) 80.dp + LeafSpacing.s else LeafSpacing.l),
        ) {
            WorkspaceDock(
                windows = ws.windows,
                onRestore = { id ->
                    origin = dockBounds ?: fallbackDock
                    workspace.restore(id)
                },
                onRestoreSplit = { primary, secondary ->
                    origin = dockBounds ?: fallbackDock
                    workspace.restoreSplit(primary, secondary)
                },
                onBoundsChanged = { dockBounds = it },
            )
        }

        WorkspaceLayer(
            state = ws,
            originRect = origin,
            onActivate = workspace::activate,
            onToggleSplit = workspace::toggleSplit,
            onCloseSplit = workspace::closeSplit,
            onClose = workspace::close,
            onMinimize = {
                origin = dockBounds ?: fallbackDock
                workspace.minimize()
            },
            onToggleMaximize = workspace::toggleMaximize,
            onOpenDocument = workspace::open,
        )
    }

    // Back leaves focus mode first, then minimizes; documents are never lost to a back swipe.
    BackHandler(enabled = ws.visible) {
        if (ws.maximized) workspace.toggleMaximize() else {
            origin = dockBounds
            workspace.minimize()
        }
    }
}
