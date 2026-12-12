package org.leafoffice.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.leafoffice.core.designsystem.theme.LeafTheme

/** The kinds of file the UI distinguishes visually. */
enum class FileKind(val label: String) {
    Pdf("PDF"),
    Document("DOC"),
    Spreadsheet("XLS"),
    Presentation("PPT"),
    Text("TXT"),
    Other("FILE"),
}

@Composable
fun FileKind.color(): Color = LeafTheme.fileKindColors.let {
    when (this) {
        FileKind.Pdf -> it.pdf
        FileKind.Document -> it.document
        FileKind.Spreadsheet -> it.spreadsheet
        FileKind.Presentation -> it.presentation
        FileKind.Text, FileKind.Other -> it.text
    }
}

/**
 * A small "page with a folded corner" that identifies a file type by color and label.
 * Drawn on a Canvas: no bitmaps, crisp at any density, and cheap to draw in long lists.
 */
@Composable
fun FileKindBadge(kind: FileKind, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val accent = kind.color()
    // Opaque tints (pre-blended over the surface) so overlapping badges don't muddy each other.
    val base = MaterialTheme.colorScheme.surface
    val pageColor = accent.copy(alpha = 0.16f).compositeOver(base)
    val cornerColor = accent.copy(alpha = 0.42f).compositeOver(base)
    Box(modifier.size(width = size * 0.82f, height = size), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val r = 6.dp.toPx()
            val fold = w * 0.32f
            val page = Path().apply {
                moveTo(r, 0f)
                lineTo(w - fold, 0f)
                lineTo(w, fold)
                lineTo(w, h - r)
                quadraticTo(w, h, w - r, h)
                lineTo(r, h)
                quadraticTo(0f, h, 0f, h - r)
                lineTo(0f, r)
                quadraticTo(0f, 0f, r, 0f)
                close()
            }
            val corner = Path().apply {
                moveTo(w - fold, 0f)
                lineTo(w - fold, fold - r * 0.5f)
                quadraticTo(w - fold, fold, w - fold + r * 0.5f, fold)
                lineTo(w, fold)
                close()
            }
            drawPath(page, pageColor)
            drawPath(corner, cornerColor)
        }
        Text(
            text = kind.label,
            color = accent,
            fontSize = (size.value * 0.22f).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.3.sp,
            modifier = Modifier.padding(bottom = size * 0.14f),
        )
    }
}

@Preview
@Composable
private fun FileKindBadgePreview() {
    LeafTheme {
        androidx.compose.foundation.layout.Row {
            FileKind.entries.forEach { FileKindBadge(it, Modifier.padding(4.dp)) }
        }
    }
}
