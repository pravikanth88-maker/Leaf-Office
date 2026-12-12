package org.leafoffice.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.designsystem.theme.LeafTheme
import org.leafoffice.core.model.FileKind

/** A large, tappable card that starts a task (open a PDF, new sheet, ...). */
@Composable
fun ActionTile(
    title: String,
    subtitle: String,
    kind: FileKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            },
    ) {
        Column(Modifier.padding(LeafSpacing.l)) {
            FileKindBadge(kind, size = 40.dp)
            Spacer(Modifier.height(LeafSpacing.m))
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(LeafSpacing.xxs))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                minLines = 2, // keeps tiles in a row the same height
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A row describing one file: badge, name, detail. */
@Composable
fun FileRow(
    name: String,
    detail: String,
    kind: FileKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileKindBadge(kind, size = 40.dp)
            Spacer(Modifier.width(LeafSpacing.l))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .padding(top = LeafSpacing.xl, bottom = LeafSpacing.s)
            .semantics { heading() },
    )
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = LeafSpacing.xxl, horizontal = LeafSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            FileKindBadge(FileKind.Document, size = 48.dp)
            FileKindBadge(FileKind.Pdf, size = 56.dp)
            FileKindBadge(FileKind.Spreadsheet, size = 48.dp)
        }
        Spacer(Modifier.height(LeafSpacing.l))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(LeafSpacing.xs))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** States the app's privacy promise wherever it helps build trust. */
@Composable
fun PrivacyChip(text: String, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs + LeafSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(LeafSpacing.s))
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Preview(widthDp = 360)
@Composable
private fun ComponentsPreview() {
    LeafTheme {
        Surface {
            Column(Modifier.padding(LeafSpacing.l)) {
                PrivacyChip("Offline · No ads · No tracking")
                SectionHeader("Start")
                ActionTile("PDF", "Read, search and annotate", FileKind.Pdf, onClick = {})
                SectionHeader("Recent")
                FileRow("Quarterly report.pdf", "PDF 1.7 · 2.4 MB", FileKind.Pdf, onClick = {})
            }
        }
    }
}
