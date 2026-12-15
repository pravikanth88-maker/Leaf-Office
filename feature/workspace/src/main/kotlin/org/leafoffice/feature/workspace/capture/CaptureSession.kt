package org.leafoffice.feature.workspace.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.max
import kotlin.math.min

internal enum class CaptureMode { Rectangle, Freeform }
internal enum class CaptureTool { Select, Pen, Highlighter, Eraser }

internal data class CaptureStroke(
    val points: List<Offset>, // normalized 0..1 relative to sourceBitmap
    val color: Color,
    val widthPx: Float,
    val isHighlighter: Boolean,
)

internal val captureColors = listOf(
    Color(0xFFC62828),
    Color(0xFF1565C0),
    Color(0xFF2E6F40),
    Color(0xFFF9A825),
)

internal val captureWidths = listOf(4f, 8f, 16f)

@Stable
internal class CaptureSession(val sourceBitmap: Bitmap) {
    var mode by mutableStateOf(CaptureMode.Rectangle)
    var tool by mutableStateOf(CaptureTool.Select)
    var color by mutableStateOf(captureColors[0])
    var strokeWidth by mutableFloatStateOf(captureWidths[1])

    var rectSelection by mutableStateOf<Rect?>(null)
    val lassoPoints = mutableStateListOf<Offset>()
    val strokes = mutableStateListOf<CaptureStroke>()

    fun undo() {
        if (strokes.isNotEmpty()) {
            strokes.removeAt(strokes.lastIndex)
        } else if (lassoPoints.isNotEmpty()) {
            lassoPoints.clear()
        } else {
            rectSelection = null
        }
    }

    fun eraseNear(normPt: Offset, radius: Float = 0.03f) {
        strokes.removeAll { s -> s.points.any { (it - normPt).getDistance() <= radius } }
    }

    fun renderOutputBitmap(): Bitmap {
        val w = sourceBitmap.width
        val h = sourceBitmap.height

        // First composite source + strokes onto a full-size ARGB_8888 bitmap
        val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fullCanvas = Canvas(full)
        fullCanvas.drawBitmap(sourceBitmap, 0f, 0f, null)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (s in strokes) {
            if (s.points.size < 2) continue
            paint.color = s.color.toArgb()
            paint.strokeWidth = s.widthPx * (if (s.isHighlighter) 2.4f else 1f)
            paint.alpha = if (s.isHighlighter) 115 else 255
            paint.xfermode = if (s.isHighlighter) PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) else null
            val path = Path().apply {
                moveTo(s.points.first().x * w, s.points.first().y * h)
                for (i in 1 until s.points.size) {
                    lineTo(s.points[i].x * w, s.points[i].y * h)
                }
            }
            fullCanvas.drawPath(path, paint)
        }

        if (mode == CaptureMode.Freeform && lassoPoints.size >= 3) {
            val path = Path().apply {
                moveTo(lassoPoints.first().x * w, lassoPoints.first().y * h)
                for (i in 1 until lassoPoints.size) {
                    lineTo(lassoPoints[i].x * w, lassoPoints[i].y * h)
                }
                close()
            }
            val bounds = RectF()
            path.computeBounds(bounds, true)
            val left = bounds.left.toInt().coerceIn(0, w - 1)
            val top = bounds.top.toInt().coerceIn(0, h - 1)
            val cw = (bounds.width().toInt()).coerceIn(1, w - left)
            val ch = (bounds.height().toInt()).coerceIn(1, h - top)

            val masked = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
            val mc = Canvas(masked)
            path.offset(-left.toFloat(), -top.toFloat())
            mc.clipPath(path)
            mc.drawBitmap(full, -left.toFloat(), -top.toFloat(), null)
            full.recycle()
            return masked
        }

        val rect = rectSelection
        if (rect != null && rect.width > 0.02f && rect.height > 0.02f) {
            val left = (min(rect.left, rect.right) * w).toInt().coerceIn(0, w - 1)
            val top = (min(rect.top, rect.bottom) * h).toInt().coerceIn(0, h - 1)
            val cw = (max(1f, rect.width * w)).toInt().coerceIn(1, w - left)
            val ch = (max(1f, rect.height * h)).toInt().coerceIn(1, h - top)
            val cropped = Bitmap.createBitmap(full, left, top, cw, ch)
            full.recycle()
            return cropped
        }

        return full
    }
}
