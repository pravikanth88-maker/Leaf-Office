package org.leafoffice.feature.workspace

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.feature.workspace.doc.WordViewer
import org.leafoffice.feature.workspace.epub.EpubViewer
import org.leafoffice.feature.workspace.pdf.BookPdfReader
import org.leafoffice.feature.workspace.pdf.PdfViewer
import org.leafoffice.feature.workspace.sheet.SheetViewer
import org.leafoffice.feature.workspace.text.TextViewer
import kotlin.random.Random

private const val A4_RATIO = 0.707f

/**
 * One document on its "desk". Until the real viewers land this shows a faithful page or sheet
 * placeholder, clearly labelled as a preview. Pinch to zoom; the zoom is applied on the GPU layer.
 */
@Composable
internal fun DocumentView(window: DocWindow, ui: WorkspaceUi, modifier: Modifier = Modifier) {
    if (window.doc.name.endsWith(".epub", ignoreCase = true)) {
        EpubViewer(window, ui, modifier)
        return
    }
    when (window.doc.kind) {
        FileKind.Pdf -> {
            if (window.doc.readingMode) BookPdfReader(window, ui, modifier) else PdfViewer(window, ui, modifier)
            return
        }
        FileKind.Text -> {
            TextViewer(window, ui, modifier)
            return
        }
        FileKind.Spreadsheet -> {
            SheetViewer(window, ui, modifier)
            return
        }
        FileKind.Document -> {
            WordViewer(window, ui, modifier)
            return
        }
        else -> Unit
    }
    val transform = rememberTransformableState { _, zoomChange, _, _ ->
        ui.setZoom(window.id, ui.zoomOf(window.id) * zoomChange)
    }
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .transformable(transform)
            .padding(horizontal = LeafSpacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PreviewPill(window.doc.kind, Modifier.padding(vertical = LeafSpacing.m))
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = LeafSpacing.l),
            contentAlignment = Alignment.TopCenter,
        ) {
            // A page keeps its A4 proportions; a sheet is a canvas and fills the space.
            val pageSize = if (window.doc.kind == FileKind.Spreadsheet) {
                Modifier.fillMaxSize()
            } else {
                val width: Dp = min(min(maxWidth, maxHeight * A4_RATIO), 900.dp)
                Modifier.size(width, width / A4_RATIO)
            }
            Paper(
                window.doc,
                pageSize
                    .graphicsLayer {
                        val z = ui.zoomOf(window.id)
                        scaleX = z
                        scaleY = z
                        transformOrigin = TransformOrigin(0.5f, 0f)
                    },
            )
        }
    }
}

@Composable
private fun PreviewPill(kind: FileKind, modifier: Modifier = Modifier) {
    val (what, version) = when (kind) {
        FileKind.Spreadsheet -> "The spreadsheet editor" to "v0.3"
        FileKind.Document -> "The document editor" to "v0.4"
        else -> "A viewer for this file" to "a later release"
    }
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.tertiaryContainer, modifier = modifier) {
        Text(
            "Preview · $what arrives in $version",
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
        )
    }
}

@Composable
private fun Paper(doc: DocumentRef, modifier: Modifier) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f // follows the app's theme choice
    val paper = if (dark) Color(0xFF1F2521) else Color.White
    val ink = if (dark) Color(0xFFE3E7E3) else Color(0xFF1B1F1C)
    Surface(shape = RoundedCornerShape(6.dp), color = paper, contentColor = ink, shadowElevation = 6.dp, modifier = modifier) {
        when (doc.kind) {
            FileKind.Spreadsheet -> SheetGrid(ink, MaterialTheme.colorScheme.primary)
            else -> PageSkeleton(doc, ink)
        }
    }
}

/** A page: real title and details, then a deterministic text-like skeleton. */
@Composable
private fun PageSkeleton(doc: DocumentRef, ink: Color) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val margin = maxWidth * 0.09f
        Column(Modifier.fillMaxSize().padding(horizontal = margin, vertical = margin * 0.9f)) {
            Text(
                doc.name.substringBeforeLast('.'),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(doc.detail, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.6f))
            Spacer(Modifier.height(LeafSpacing.l))
            val withFigure = doc.kind == FileKind.Pdf
            Canvas(Modifier.fillMaxWidth().weight(1f)) {
                val random = Random(doc.uri.hashCode())
                val lineH = 7.dp.toPx()
                val gap = 11.dp.toPx()
                val bar = ink.copy(alpha = 0.10f)
                var y = 0f
                var line = 0
                while (y + lineH < size.height) {
                    if (withFigure && line == 6 && y + 110.dp.toPx() < size.height) {
                        drawRoundRect(bar, Offset(0f, y), Size(size.width, 96.dp.toPx()), CornerRadius(6.dp.toPx()))
                        y += 96.dp.toPx() + gap * 1.5f
                    }
                    val endOfParagraph = line % 5 == 4
                    val w = size.width * if (endOfParagraph) random.nextFloat() * 0.3f + 0.35f else random.nextFloat() * 0.08f + 0.92f
                    drawRoundRect(bar, Offset(0f, y), Size(w, lineH), CornerRadius(lineH / 2))
                    y += lineH + gap + if (endOfParagraph) gap else 0f
                    line++
                }
            }
        }
    }
}

/** A spreadsheet: lettered columns, numbered rows, gridlines and a selected A1. */
@Composable
private fun SheetGrid(ink: Color, accent: Color) {
    val measurer = rememberTextMeasurer()
    val headerStyle = MaterialTheme.typography.labelSmall.copy(color = ink.copy(alpha = 0.6f))
    Canvas(Modifier.fillMaxSize()) {
        val rowH = 26.dp.toPx()
        val colW = 84.dp.toPx()
        val headW = 40.dp.toPx()
        val headerBg = ink.copy(alpha = 0.05f)
        val line = ink.copy(alpha = 0.12f)
        drawRect(headerBg, size = Size(size.width, rowH))
        drawRect(headerBg, size = Size(headW, size.height))

        var x = headW
        var col = 0
        while (x < size.width && col < 26) {
            drawLine(line, Offset(x, 0f), Offset(x, size.height))
            val label = measurer.measure(('A' + col).toString(), headerStyle)
            drawText(label, topLeft = Offset(x + (colW - label.size.width) / 2, (rowH - label.size.height) / 2))
            x += colW
            col++
        }
        var y = rowH
        var row = 1
        while (y < size.height) {
            drawLine(line, Offset(0f, y), Offset(size.width, y))
            val label = measurer.measure("$row", headerStyle)
            drawText(label, topLeft = Offset((headW - label.size.width) / 2, y + (rowH - label.size.height) / 2))
            y += rowH
            row++
        }
        drawRect(accent, topLeft = Offset(headW, rowH), size = Size(colW, rowH), style = Stroke(2.dp.toPx()))
    }
}
