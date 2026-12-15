package org.leafoffice.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import org.leafoffice.core.designsystem.component.FileKindBadge
import org.leafoffice.core.designsystem.component.color
import org.leafoffice.core.designsystem.component.pressElevation
import org.leafoffice.core.designsystem.component.pressScale
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.FileKind
import kotlin.math.absoluteValue

private const val MAX_DOCK_ITEMS = 5

private enum class DockLayoutMode { Stack, Horizontal }

/**
 * The dock: minimized documents wait here on the home screen.
 *
 * When multiple documents are minimized, tapping the dock expands a 3D Stack / Horizontal card
 * switcher showing large document previews so you can swipe between formats, restore one, or
 * launch two side-by-side in split screen. [onBoundsChanged] tells the workspace where to shrink into.
 */
@Composable
fun WorkspaceDock(
    windows: List<DocWindow>,
    onRestore: (Long) -> Unit,
    onRestoreSplit: (Long, Long) -> Unit = { _, _ -> },
    onBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val canExpand = windows.size > 1
    if (!canExpand && expanded) expanded = false

    AnimatedContent(
        targetState = expanded && canExpand,
        transitionSpec = {
            (fadeIn(LeafMotion.standard()) + scaleIn(LeafMotion.emphasized(), initialScale = 0.86f)) togetherWith
                (fadeOut(LeafMotion.quick()) + scaleOut(LeafMotion.standard(), targetScale = 0.88f))
        },
        label = "dockMode",
        modifier = modifier.onGloballyPositioned { onBoundsChanged(it.boundsInRoot()) },
    ) { isExpanded ->
        if (isExpanded) {
            DockTaskSwitcher(
                windows = windows,
                onRestore = { id ->
                    expanded = false
                    onRestore(id)
                },
                onRestoreSplit = { a, b ->
                    expanded = false
                    onRestoreSplit(a, b)
                },
                onCollapse = { expanded = false },
            )
        } else {
            CompactDockPill(
                windows = windows,
                onRestore = onRestore,
                onExpand = { expanded = true },
            )
        }
    }
}

@Composable
private fun CompactDockPill(
    windows: List<DocWindow>,
    onRestore: (Long) -> Unit,
    onExpand: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    // On a phone the pill must fit the screen with the task-switcher cube still showing.
    val narrow = LocalConfiguration.current.screenWidthDp < 600
    val maxBadges = if (narrow) 3 else MAX_DOCK_ITEMS
    val pillInteraction = remember { MutableInteractionSource() }
    val elevation by pressElevation(pillInteraction, resting = 12.dp, pressed = 6.dp)
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = elevation,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.12f)),
        modifier = Modifier
            .pressScale(pillInteraction, pressedScale = 0.96f)
            .clickable(
                interactionSource = pillInteraction,
                indication = ripple(color = MaterialTheme.colorScheme.inverseOnSurface),
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                if (windows.size > 1) onExpand() else windows.firstOrNull()?.let { onRestore(it.id) }
            },
    ) {
        Row(
            Modifier.padding(start = LeafSpacing.l + LeafSpacing.xs, end = LeafSpacing.s, top = LeafSpacing.s, bottom = LeafSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
        ) {
            Text(
                if (windows.size == 1) windows.first().doc.name else "${windows.size} open",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = if (narrow) 110.dp else 160.dp)
                    .padding(end = LeafSpacing.xs),
            )
            windows.takeLast(maxBadges).forEach { window ->
                key(window.id) {
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .pressScale(interaction, pressedScale = 0.90f)
                            .clip(MaterialTheme.shapes.small)
                            .clickable(
                                interactionSource = interaction,
                                indication = ripple(color = MaterialTheme.colorScheme.inverseOnSurface),
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onRestore(window.id)
                            }
                            .semantics { contentDescription = "Restore ${window.doc.name}" }
                            .padding(LeafSpacing.xs),
                    ) {
                        FileKindBadge(window.doc.kind, size = 34.dp)
                    }
                }
            }
            if (windows.size > 1) {
                Icon(
                    Icons.Rounded.ViewInAr,
                    contentDescription = "Task switcher",
                    modifier = Modifier
                        .padding(horizontal = LeafSpacing.xs)
                        .size(20.dp),
                    tint = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.8f),
                )
            }
        }
    }
}

@Composable
private fun DockTaskSwitcher(
    windows: List<DocWindow>,
    onRestore: (Long) -> Unit,
    onRestoreSplit: (Long, Long) -> Unit,
    onCollapse: () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = windows.lastIndex.coerceAtLeast(0)) { windows.size }
    var mode by remember { mutableStateOf(DockLayoutMode.Stack) }
    val haptics = LocalHapticFeedback.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val cardWidth = 172.dp
            val sidePadding = ((maxWidth - cardWidth) / 2).coerceAtLeast(16.dp)
            HorizontalPager(
                state = pagerState,
                pageSize = PageSize.Fixed(cardWidth),
                contentPadding = PaddingValues(horizontal = sidePadding),
                pageSpacing = if (mode == DockLayoutMode.Horizontal) 14.dp else (-92).dp,
                beyondViewportPageCount = 3,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                val window = windows[page]
                val neighbor = windows.getOrNull(if (page + 1 < windows.size) page + 1 else page - 1)
                val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                val absOffset = pageOffset.absoluteValue

                Column(
                    horizontalAlignment = Alignment.Start,
                    modifier = Modifier
                        .width(cardWidth)
                        .zIndex(-absOffset)
                        .graphicsLayer {
                            cameraDistance = 14f * density
                            if (mode == DockLayoutMode.Stack) {
                                val scale = (1f - absOffset * 0.10f).coerceAtLeast(0.72f)
                                scaleX = scale
                                scaleY = scale
                                rotationY = (pageOffset * -10f).coerceIn(-28f, 28f)
                                translationX = pageOffset * -18f
                                alpha = (1f - absOffset * 0.24f).coerceIn(0f, 1f)
                            } else {
                                val scale = (1f - absOffset * 0.08f).coerceAtLeast(0.84f)
                                scaleX = scale
                                scaleY = scale
                                alpha = (1f - absOffset * 0.18f).coerceIn(0.35f, 1f)
                            }
                        },
                ) {
                    // Header above card (matches Stack / Horizontal card switcher style)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        FileKindBadge(window.doc.kind, size = 22.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            window.doc.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    val cardInteraction = remember { MutableInteractionSource() }
                    val elevation by pressElevation(cardInteraction, resting = 12.dp, pressed = 4.dp)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFFFDFDFD),
                        shadowElevation = elevation,
                        border = BorderStroke(
                            width = if (absOffset < 0.35f) 2.dp else 1.dp,
                            color = if (absOffset < 0.35f) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .pressScale(cardInteraction, pressedScale = 0.96f)
                            .clickable(
                                interactionSource = cardInteraction,
                                indication = ripple(),
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onRestore(window.id)
                            },
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            CubeDocumentPreview(
                                kind = window.doc.kind,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(14.dp),
                            )
                            // Bottom action pill on the card
                            Row(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    window.doc.kind.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (neighbor != null) {
                                    IconButton(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                            onRestoreSplit(window.id, neighbor.id)
                                        },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.VerticalSplit,
                                            contentDescription = "Split screen with ${neighbor.doc.name}",
                                            tint = MaterialTheme.colorScheme.inversePrimary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(LeafSpacing.s))
        // Bottom control bar: Stack / Horizontal toggle + page dots + collapse
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 8.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
                modifier = Modifier.padding(horizontal = LeafSpacing.m, vertical = 4.dp),
            ) {
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        mode = if (mode == DockLayoutMode.Stack) DockLayoutMode.Horizontal else DockLayoutMode.Stack
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        if (mode == DockLayoutMode.Stack) Icons.Rounded.Layers else Icons.Rounded.ViewCarousel,
                        contentDescription = if (mode == DockLayoutMode.Stack) "Switch to Horizontal" else "Switch to Stack",
                        tint = MaterialTheme.colorScheme.inversePrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    if (mode == DockLayoutMode.Stack) "Stack" else "Horizontal",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(end = LeafSpacing.xs),
                )
                repeat(windows.size) { index ->
                    val selected = pagerState.currentPage == index
                    Box(
                        Modifier
                            .size(if (selected) 8.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.inversePrimary
                                else MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.35f),
                            ),
                    )
                }
                IconButton(onClick = onCollapse, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Collapse dock",
                        tint = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CubeDocumentPreview(kind: FileKind, modifier: Modifier = Modifier) {
    val accent = kind.color()
    Canvas(modifier) {
        when (kind) {
            FileKind.Spreadsheet -> {
                val cols = 4
                val rows = 7
                val cw = size.width / cols
                val rh = size.height / rows
                drawRect(accent.copy(alpha = 0.22f), Offset.Zero, Size(size.width, rh))
                for (r in 0..rows) {
                    drawLine(Color(0xFFD5DBD5), Offset(0f, r * rh), Offset(size.width, r * rh), 1.5f)
                }
                for (c in 0..cols) {
                    drawLine(Color(0xFFD5DBD5), Offset(c * cw, 0f), Offset(c * cw, size.height), 1.5f)
                }
            }
            FileKind.Pdf -> {
                drawRoundRect(accent.copy(alpha = 0.85f), Offset.Zero, Size(size.width * 0.62f, 8.dp.toPx()), CornerRadius(4f))
                drawRoundRect(accent.copy(alpha = 0.16f), Offset(0f, 16.dp.toPx()), Size(size.width, 46.dp.toPx()), CornerRadius(6f))
                for (i in 0..7) {
                    val y = 72.dp.toPx() + i * 11.dp.toPx()
                    if (y + 5.dp.toPx() > size.height) break
                    val w = if (i % 3 == 2) size.width * 0.65f else size.width
                    drawRoundRect(Color(0xFFB5BDB5), Offset(0f, y), Size(w, 4.5.dp.toPx()), CornerRadius(3f))
                }
            }
            FileKind.Presentation -> {
                drawRoundRect(
                    accent.copy(alpha = 0.2f),
                    Offset(0f, size.height * 0.16f),
                    Size(size.width, size.height * 0.64f),
                    CornerRadius(8f),
                    style = Stroke(width = 2f),
                )
                drawRoundRect(accent, Offset(10.dp.toPx(), size.height * 0.28f), Size(size.width * 0.6f, 8.dp.toPx()), CornerRadius(4f))
                drawRoundRect(Color(0xFFB5BDB5), Offset(10.dp.toPx(), size.height * 0.44f), Size(size.width * 0.72f, 5.dp.toPx()), CornerRadius(3f))
            }
            else -> {
                drawRoundRect(accent.copy(alpha = 0.85f), Offset.Zero, Size(size.width * 0.68f, 8.dp.toPx()), CornerRadius(4f))
                for (i in 0..10) {
                    val y = 18.dp.toPx() + i * 12.dp.toPx()
                    if (y + 5.dp.toPx() > size.height) break
                    val w = if (i % 4 == 3) size.width * 0.58f else size.width
                    drawRoundRect(Color(0xFFB5BDB5), Offset(0f, y), Size(w, 4.5.dp.toPx()), CornerRadius(3f))
                }
            }
        }
    }
}
