package org.leafoffice.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

/** The app's leaf, the same shape as the launcher icon, cropped to its own bounds (48×48 units). */
@Composable
fun LeafMark(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    veinColor: Color = MaterialTheme.colorScheme.surface,
) {
    val paths = remember {
        val p = { d: String -> PathParser().parsePathString(d).toPath() }
        Triple(
            p("M74,32 C76,56 64,74 42,76 C38,76 35,75 33,74 C33,52 46,34 74,32 Z"),
            p("M36,72 C46,60 56,48 68,38"),
            p("M48,58 L47,47 M56,49 L56,41 M50,56 L59,58 M58,47 L66,48"),
        )
    }
    Canvas(modifier) {
        val s = minOf(size.width, size.height) / 48f
        translate((size.width - 48f * s) / 2f, (size.height - 48f * s) / 2f) {
            scale(s, s, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                translate(-30f, -30f) {
                    drawPath(paths.first, color)
                    drawPath(paths.second, veinColor, style = Stroke(width = 3f, cap = StrokeCap.Round))
                    drawPath(paths.third, veinColor, style = Stroke(width = 2.2f, cap = StrokeCap.Round))
                }
            }
        }
    }
}
