package org.leafoffice.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.leafoffice.core.data.DocPreviewData
import org.leafoffice.core.data.SheetPreviewData

@Composable
internal fun SheetMiniPreview(preview: SheetPreviewData, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val textColor = MaterialTheme.colorScheme.onSurface
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    Canvas(modifier = modifier.fillMaxSize()) {
        val cols = (preview.rows.maxOfOrNull { it.size } ?: 5).coerceIn(1, 5)
        val rows = preview.rows.size.coerceIn(1, 8)
        val cellW = size.width / cols
        val cellH = (size.height / 8f).coerceAtLeast(14f)

        for (c in 0..cols) {
            val x = c * cellW
            drawLine(gridColor, Offset(x, 0f), Offset(x, cellH * rows), strokeWidth = 1f)
        }
        for (r in 0..rows) {
            val y = r * cellH
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }

        preview.rows.take(8).forEachIndexed { rIdx, row ->
            row.take(cols).forEachIndexed { cIdx, cell ->
                if (cell.isNotBlank()) {
                    val style = TextStyle(
                        fontSize = 9.sp,
                        fontWeight = if (rIdx == 0) FontWeight.Bold else FontWeight.Normal,
                        color = if (rIdx == 0) textColor else mutedColor,
                    )
                    val layout = measurer.measure(
                        text = cell,
                        style = style,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = (cellW - 6f).toInt().coerceAtLeast(8)),
                    )
                    drawText(
                        layout,
                        topLeft = Offset(cIdx * cellW + 3f, rIdx * cellH + (cellH - layout.size.height) / 2f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DocMiniPreview(preview: DocPreviewData, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val heading = preview.heading
        if (!heading.isNullOrBlank()) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
        }
        preview.lines.take(6).forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
