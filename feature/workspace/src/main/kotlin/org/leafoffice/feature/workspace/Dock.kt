package org.leafoffice.feature.workspace

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.component.FileKindBadge
import org.leafoffice.core.designsystem.component.pressScale
import org.leafoffice.core.designsystem.theme.LeafSpacing

private const val MAX_DOCK_ITEMS = 5

/**
 * The dock: minimized documents wait here on the home screen. Tap one to grow the workspace back
 * out of the dock. [onBoundsChanged] tells the workspace where to shrink into.
 */
@Composable
fun WorkspaceDock(
    windows: List<DocWindow>,
    onRestore: (Long) -> Unit,
    onBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 12.dp,
        modifier = modifier.onGloballyPositioned { onBoundsChanged(it.boundsInRoot()) },
    ) {
        Row(
            Modifier.padding(start = LeafSpacing.l + LeafSpacing.xs, end = LeafSpacing.s, top = LeafSpacing.s, bottom = LeafSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
        ) {
            Text(
                if (windows.size == 1) "1 open" else "${windows.size} open",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(end = LeafSpacing.s),
            )
            windows.takeLast(MAX_DOCK_ITEMS).forEach { window ->
                key(window.id) {
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .pressScale(interaction)
                            .clip(MaterialTheme.shapes.small)
                            .clickable(interactionSource = interaction, indication = ripple()) { onRestore(window.id) }
                            .semantics { contentDescription = "Restore ${window.doc.name}" }
                            .padding(LeafSpacing.xs),
                    ) {
                        FileKindBadge(window.doc.kind, size = 34.dp)
                    }
                }
            }
        }
    }
}
