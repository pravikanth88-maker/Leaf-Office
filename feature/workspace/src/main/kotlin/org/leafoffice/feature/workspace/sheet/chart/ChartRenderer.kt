package org.leafoffice.feature.workspace.sheet.chart

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.feature.workspace.sheet.ChartSpec
import org.leafoffice.feature.workspace.sheet.ChartType
import org.leafoffice.feature.workspace.sheet.formatNumber
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val lightSeriesColors = listOf(
    Color(0xFF2E6F40),
    Color(0xFF1E5F74),
    Color(0xFFD87A2B),
    Color(0xFF6B3FA0),
    Color(0xFFC62828),
    Color(0xFF00838F),
    Color(0xFF827717),
    Color(0xFF546E7A),
)

private val darkSeriesColors = listOf(
    Color(0xFF6DD58C),
    Color(0xFF6EC6E2),
    Color(0xFFFFB74D),
    Color(0xFFCE93D8),
    Color(0xFFEF9A9A),
    Color(0xFF4DD0E1),
    Color(0xFFDCE775),
    Color(0xFFB0BEC5),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChartView(
    spec: ChartSpec,
    data: ChartData,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val palette = if (dark) darkSeriesColors else lightSeriesColors
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val textMeasurer = rememberTextMeasurer()

    val progress = remember(spec.id, spec.type, animate) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(spec.id, spec.type, animate) {
        if (animate) {
            progress.snapTo(0f)
            progress.animateTo(1f, LeafMotion.emphasized())
        }
    }

    var tooltip by remember(spec.id) { mutableStateOf<String?>(null) }

    Column(modifier.padding(8.dp)) {
        if (spec.title.isNotBlank()) {
            Text(
                spec.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        tooltip?.let { tip ->
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Text(
                    tip,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        val p = progress.value
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(spec, data) {
                        detectTapGestures { offset ->
                            val cats = data.categories
                            val sCount = data.series.size
                            if (cats.isEmpty() || sCount == 0) return@detectTapGestures
                            if (spec.type == ChartType.Pie) {
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val r = min(cx, cy) * 0.8f
                                val dist = hypot(offset.x - cx, offset.y - cy)
                                if (dist <= r) {
                                    val vals = data.series.first().values.map { max(0.0, it) }
                                    val total = vals.sum().takeIf { it > 0 } ?: 1.0
                                    var deg = Math.toDegrees(atan2((offset.y - cy).toDouble(), (offset.x - cx).toDouble())) + 90.0
                                    if (deg < 0) deg += 360.0
                                    var acc = 0.0
                                    for (i in vals.indices) {
                                        acc += vals[i] / total * 360.0
                                        if (deg <= acc) {
                                            tooltip = "${cats.getOrElse(i) { "" }}: ${formatNumber(vals[i])}"
                                            break
                                        }
                                    }
                                }
                            } else {
                                val padL = 42f
                                val catIdx = (((offset.x - padL) / max(1f, size.width - padL)) * cats.size)
                                    .toInt().coerceIn(0, cats.lastIndex)
                                val summary = data.series.joinToString(" · ") { s ->
                                    "${s.name}: ${formatNumber(s.values.getOrElse(catIdx) { 0.0 })}"
                                }
                                tooltip = "${cats[catIdx]} — $summary"
                            }
                        }
                    },
            ) {
                val allVals = data.series.flatMap { it.values }
                if (allVals.isEmpty() || data.categories.isEmpty()) return@Canvas

                if (spec.type == ChartType.Pie) {
                    val vals = data.series.first().values.map { max(0.0, it) }
                    val total = vals.sum().takeIf { it > 0 } ?: 1.0
                    val diameter = min(size.width, size.height) * 0.78f
                    val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                    var startAngle = -90f
                    vals.forEachIndexed { idx, v ->
                        val sweep = (v / total * 360.0).toFloat() * p
                        drawArc(
                            color = palette[idx % palette.size],
                            startAngle = startAngle,
                            sweepAngle = sweep,
                            useCenter = true,
                            topLeft = topLeft,
                            size = Size(diameter, diameter),
                        )
                        if (p > 0.85f && v / total > 0.06) {
                            val midRad = Math.toRadians((startAngle + sweep / 2f).toDouble())
                            val lx = size.width / 2f + cos(midRad).toFloat() * (diameter * 0.32f)
                            val ly = size.height / 2f + sin(midRad).toFloat() * (diameter * 0.32f)
                            val pct = "${((v / total) * 100).toInt()}%"
                            val layout = textMeasurer.measure(pct, TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold))
                            drawText(layout, topLeft = Offset(lx - layout.size.width / 2f, ly - layout.size.height / 2f))
                        }
                        startAngle += sweep
                    }
                    return@Canvas
                }

                val padL = 40.dp.toPx()
                val padB = 22.dp.toPx()
                val padT = 8.dp.toPx()
                val padR = 8.dp.toPx()
                val plotW = (size.width - padL - padR).coerceAtLeast(10f)
                val plotH = (size.height - padT - padB).coerceAtLeast(10f)

                val minV = minOf(0.0, allVals.min())
                val maxV = max(allVals.max(), minV + 1.0)
                val ticks = niceTicks(minV, maxV, 4)
                val tMin = ticks.first()
                val tMax = ticks.last()
                val tSpan = (tMax - tMin).takeIf { it > 0 } ?: 1.0

                if (spec.type == ChartType.Bar) {
                    val catCount = data.categories.size
                    val sCount = data.series.size
                    val groupH = plotH / catCount
                    val barH = (groupH * 0.72f) / sCount
                    ticks.forEach { t ->
                        val x = padL + ((t - tMin) / tSpan).toFloat() * plotW
                        drawLine(gridColor, Offset(x, padT), Offset(x, padT + plotH), strokeWidth = 1f)
                    }
                    data.categories.forEachIndexed { cIdx, cat ->
                        val gy = padT + cIdx * groupH + groupH * 0.14f
                        val lbl = textMeasurer.measure(cat, TextStyle(color = labelColor, fontSize = 9.sp), maxLines = 1)
                        drawText(lbl, topLeft = Offset(2f, gy + groupH * 0.2f))
                        data.series.forEachIndexed { sIdx, s ->
                            val v = s.values.getOrElse(cIdx) { 0.0 }
                            val bw = (((v - tMin) / tSpan).toFloat() * plotW) * p
                            drawRect(
                                color = palette[sIdx % palette.size],
                                topLeft = Offset(padL, gy + sIdx * barH),
                                size = Size(max(0f, bw), max(2f, barH - 2f)),
                            )
                        }
                    }
                    return@Canvas
                }

                // Vertical axis ticks for Column, Line, Area, Scatter
                ticks.forEach { t ->
                    val y = padT + plotH - ((t - tMin) / tSpan).toFloat() * plotH
                    drawLine(gridColor, Offset(padL, y), Offset(padL + plotW, y), strokeWidth = 1f)
                    val lbl = textMeasurer.measure(formatNumber(t), TextStyle(color = labelColor, fontSize = 9.sp), maxLines = 1)
                    drawText(lbl, topLeft = Offset((padL - lbl.size.width - 4f).coerceAtLeast(0f), y - lbl.size.height / 2f))
                }

                val catCount = data.categories.size
                val groupW = plotW / catCount
                val step = max(1, catCount / 5)
                data.categories.forEachIndexed { idx, cat ->
                    if (idx % step == 0) {
                        val lbl = textMeasurer.measure(cat, TextStyle(color = labelColor, fontSize = 9.sp), maxLines = 1)
                        val cx = padL + idx * groupW + groupW / 2f - lbl.size.width / 2f
                        drawText(lbl, topLeft = Offset(cx.coerceIn(padL, size.width - lbl.size.width), padT + plotH + 4f))
                    }
                }

                val zeroY = padT + plotH - ((0.0 - tMin) / tSpan).toFloat() * plotH

                when (spec.type) {
                    ChartType.Column -> {
                        val sCount = data.series.size
                        val barW = (groupW * 0.72f) / sCount
                        for (cIdx in 0 until catCount) {
                            val gx = padL + cIdx * groupW + groupW * 0.14f
                            data.series.forEachIndexed { sIdx, s ->
                                val v = s.values.getOrElse(cIdx) { 0.0 }
                                val valY = padT + plotH - ((v - tMin) / tSpan).toFloat() * plotH
                                val bh = (zeroY - valY) * p
                                drawRect(
                                    color = palette[sIdx % palette.size],
                                    topLeft = Offset(gx + sIdx * barW, zeroY - bh),
                                    size = Size(max(2f, barW - 2f), max(0f, bh)),
                                )
                            }
                        }
                    }
                    ChartType.Line, ChartType.Area -> {
                        data.series.forEachIndexed { sIdx, s ->
                            val color = palette[sIdx % palette.size]
                            val pts = s.values.mapIndexed { idx, v ->
                                val x = padL + idx * groupW + groupW / 2f
                                val y = padT + plotH - ((v - tMin) / tSpan).toFloat() * plotH
                                Offset(x, y)
                            }
                            if (pts.isNotEmpty()) {
                                val count = max(1, (pts.size * p).toInt().coerceAtLeast(1))
                                val linePath = Path().apply {
                                    moveTo(pts[0].x, pts[0].y)
                                    for (i in 1 until count) lineTo(pts[i].x, pts[i].y)
                                }
                                if (spec.type == ChartType.Area && count > 1) {
                                    val areaPath = Path().apply {
                                        addPath(linePath)
                                        lineTo(pts[count - 1].x, zeroY)
                                        lineTo(pts[0].x, zeroY)
                                        close()
                                    }
                                    drawPath(areaPath, color.copy(alpha = 0.25f))
                                }
                                drawPath(linePath, color, style = Stroke(width = 2.5.dp.toPx()))
                                for (i in 0 until count) {
                                    drawCircle(color, radius = 3.5.dp.toPx(), center = pts[i])
                                }
                            }
                        }
                    }
                    ChartType.Scatter -> {
                        data.series.forEachIndexed { sIdx, s ->
                            val color = palette[sIdx % palette.size]
                            s.values.forEachIndexed { idx, v ->
                                val x = padL + idx * groupW + groupW / 2f
                                val y = padT + plotH - ((v - tMin) / tSpan).toFloat() * plotH
                                drawCircle(color, radius = 4.5.dp.toPx() * p, center = Offset(x, y))
                            }
                        }
                    }
                    ChartType.Bar, ChartType.Pie -> Unit
                }
            }
        }

        if (data.series.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                if (spec.type == ChartType.Pie) {
                    data.categories.take(8).forEachIndexed { idx, cat ->
                        LegendItem(palette[idx % palette.size], cat)
                    }
                } else {
                    data.series.forEachIndexed { idx, s ->
                        LegendItem(palette[idx % palette.size], s.name)
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun drawChartToAndroidCanvas(
    canvas: android.graphics.Canvas,
    width: Float,
    height: Float,
    spec: ChartSpec,
    data: ChartData,
) {
    val bgPaint = Paint().apply { color = android.graphics.Color.WHITE; style = Paint.Style.FILL }
    canvas.drawRect(0f, 0f, width, height, bgPaint)
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.DKGRAY
        textSize = (height * 0.055f).coerceIn(14f, 36f)
        isFakeBoldText = true
    }
    canvas.drawText(spec.title, 24f, titlePaint.textSize + 14f, titlePaint)

    val colors = intArrayOf(
        0xFF2E6F40.toInt(), 0xFF1E5F74.toInt(), 0xFFD87A2B.toInt(), 0xFF6B3FA0.toInt(),
        0xFFC62828.toInt(), 0xFF00838F.toInt(), 0xFF827717.toInt(), 0xFF546E7A.toInt(),
    )
    val padL = 64f
    val padT = titlePaint.textSize + 32f
    val padB = 48f
    val padR = 24f
    val plotW = (width - padL - padR).coerceAtLeast(20f)
    val plotH = (height - padT - padB).coerceAtLeast(20f)

    val allVals = data.series.flatMap { it.values }
    if (allVals.isEmpty() || data.categories.isEmpty()) return

    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    if (spec.type == ChartType.Pie) {
        val vals = data.series.first().values.map { max(0.0, it) }
        val total = vals.sum().takeIf { it > 0 } ?: 1.0
        val d = min(plotW, plotH) * 0.85f
        val rect = RectF((width - d) / 2f, padT + (plotH - d) / 2f, (width + d) / 2f, padT + (plotH + d) / 2f)
        var start = -90f
        vals.forEachIndexed { idx, v ->
            val sweep = (v / total * 360.0).toFloat()
            paint.color = colors[idx % colors.size]
            paint.style = Paint.Style.FILL
            canvas.drawArc(rect, start, sweep, true, paint)
            start += sweep
        }
        return
    }

    val minV = minOf(0.0, allVals.min())
    val maxV = max(allVals.max(), minV + 1.0)
    val ticks = niceTicks(minV, maxV, 4)
    val tMin = ticks.first()
    val tSpan = (ticks.last() - tMin).takeIf { it > 0 } ?: 1.0
    val catCount = data.categories.size
    val groupW = plotW / catCount
    val sCount = data.series.size
    val barW = (groupW * 0.7f) / sCount
    val zeroY = padT + plotH - ((0.0 - tMin) / tSpan).toFloat() * plotH

    val gridPaint = Paint().apply { color = 0xFFDDDDDD.toInt(); strokeWidth = 1.5f }
    ticks.forEach { t ->
        val y = padT + plotH - ((t - tMin) / tSpan).toFloat() * plotH
        canvas.drawLine(padL, y, padL + plotW, y, gridPaint)
    }

    for (cIdx in 0 until catCount) {
        val gx = padL + cIdx * groupW + groupW * 0.15f
        data.series.forEachIndexed { sIdx, s ->
            val v = s.values.getOrElse(cIdx) { 0.0 }
            val valY = padT + plotH - ((v - tMin) / tSpan).toFloat() * plotH
            paint.color = colors[sIdx % colors.size]
            paint.style = Paint.Style.FILL
            if (spec.type == ChartType.Column || spec.type == ChartType.Bar) {
                canvas.drawRect(gx + sIdx * barW, valY, gx + (sIdx + 1) * barW - 2f, zeroY, paint)
            } else {
                val cx = padL + cIdx * groupW + groupW / 2f
                canvas.drawCircle(cx, valY, 5f, paint)
                if (cIdx > 0) {
                    val prevV = s.values.getOrElse(cIdx - 1) { 0.0 }
                    val prevY = padT + plotH - ((prevV - tMin) / tSpan).toFloat() * plotH
                    val prevX = padL + (cIdx - 1) * groupW + groupW / 2f
                    paint.strokeWidth = 3f
                    canvas.drawLine(prevX, prevY, cx, valY, paint)
                }
            }
        }
    }
}

internal fun renderChartToPngBytes(
    spec: ChartSpec,
    data: ChartData,
    widthPx: Int = 1200,
    heightPx: Int = 840,
): ByteArray {
    val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    drawChartToAndroidCanvas(canvas, widthPx.toFloat(), heightPx.toFloat(), spec, data)
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    bmp.recycle()
    return out.toByteArray()
}
