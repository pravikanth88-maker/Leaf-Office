package org.leafoffice.feature.workspace.capture

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafSpacing
import kotlin.math.max
import kotlin.math.min

@Composable
internal fun CaptureOverlay(
    session: CaptureSession,
    onMessage: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val bmp = remember(session.sourceBitmap) { session.sourceBitmap.asImageBitmap() }
    val activeStroke = remember { mutableStateListOf<Offset>() }
    var dragStart by remember { mutableStateOf<Offset?>(null) }

    val pngSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) {
            val outBmp = session.renderOutputBitmap()
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    outBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }
                onMessage("Saved capture PNG")
            } catch (_: Exception) {
                onMessage("Couldn't save PNG")
            } finally {
                outBmp.recycle()
            }
            onClose()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f)),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // Top bar: mode + tools + close
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = LeafSpacing.s, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = session.tool == CaptureTool.Select && session.mode == CaptureMode.Rectangle,
                        onClick = { session.tool = CaptureTool.Select; session.mode = CaptureMode.Rectangle },
                        label = { Text("Rect") },
                        leadingIcon = { Icon(Icons.Rounded.Crop, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                    FilterChip(
                        selected = session.tool == CaptureTool.Select && session.mode == CaptureMode.Freeform,
                        onClick = { session.tool = CaptureTool.Select; session.mode = CaptureMode.Freeform },
                        label = { Text("Lasso") },
                    )
                    FilterChip(
                        selected = session.tool == CaptureTool.Pen,
                        onClick = { session.tool = CaptureTool.Pen },
                        label = { Icon(Icons.Rounded.Gesture, contentDescription = "Pen", modifier = Modifier.size(18.dp)) },
                    )
                    FilterChip(
                        selected = session.tool == CaptureTool.Highlighter,
                        onClick = { session.tool = CaptureTool.Highlighter },
                        label = { Icon(Icons.Rounded.Highlight, contentDescription = "Highlight", modifier = Modifier.size(18.dp)) },
                    )
                    FilterChip(
                        selected = session.tool == CaptureTool.Eraser,
                        onClick = { session.tool = CaptureTool.Eraser },
                        label = { Text("Erase") },
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = session::undo) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel")
                    }
                }
            }

            // Frozen capture canvas
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(LeafSpacing.m),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(session.tool, session.mode, session.color, session.strokeWidth) {
                            detectDragGestures(
                                onDragStart = { pos ->
                                    val nx = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val ny = (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val pt = Offset(nx, ny)
                                    when (session.tool) {
                                        CaptureTool.Select -> {
                                            if (session.mode == CaptureMode.Rectangle) {
                                                dragStart = pt
                                                session.rectSelection = Rect(pt, pt)
                                            } else {
                                                session.lassoPoints.clear()
                                                session.lassoPoints.add(pt)
                                            }
                                        }
                                        CaptureTool.Eraser -> session.eraseNear(pt)
                                        CaptureTool.Pen, CaptureTool.Highlighter -> {
                                            activeStroke.clear()
                                            activeStroke.add(pt)
                                        }
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val nx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val ny = (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val pt = Offset(nx, ny)
                                    when (session.tool) {
                                        CaptureTool.Select -> {
                                            if (session.mode == CaptureMode.Rectangle) {
                                                val start = dragStart ?: pt
                                                session.rectSelection = Rect(
                                                    min(start.x, pt.x),
                                                    min(start.y, pt.y),
                                                    max(start.x, pt.x),
                                                    max(start.y, pt.y),
                                                )
                                            } else {
                                                session.lassoPoints.add(pt)
                                            }
                                        }
                                        CaptureTool.Eraser -> session.eraseNear(pt)
                                        CaptureTool.Pen, CaptureTool.Highlighter -> activeStroke.add(pt)
                                    }
                                },
                                onDragEnd = {
                                    if ((session.tool == CaptureTool.Pen || session.tool == CaptureTool.Highlighter) && activeStroke.size >= 2) {
                                        session.strokes.add(
                                            CaptureStroke(
                                                points = activeStroke.toList(),
                                                color = session.color,
                                                widthPx = session.strokeWidth,
                                                isHighlighter = session.tool == CaptureTool.Highlighter,
                                            ),
                                        )
                                    }
                                    activeStroke.clear()
                                    dragStart = null
                                },
                                onDragCancel = {
                                    activeStroke.clear()
                                    dragStart = null
                                },
                            )
                        },
                ) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Captured document",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        fun drawStroke(pts: List<Offset>, c: Color, w: Float, hl: Boolean) {
                            if (pts.size < 2) return
                            val path = Path().apply {
                                moveTo(pts[0].x * size.width, pts[0].y * size.height)
                                for (i in 1 until pts.size) lineTo(pts[i].x * size.width, pts[i].y * size.height)
                            }
                            drawPath(
                                path,
                                color = if (hl) c.copy(alpha = 0.45f) else c,
                                style = Stroke(
                                    width = w * (if (hl) 2.4f else 1f),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                                blendMode = if (hl) BlendMode.Multiply else BlendMode.SrcOver,
                            )
                        }
                        session.strokes.forEach { drawStroke(it.points, it.color, it.widthPx, it.isHighlighter) }
                        if (activeStroke.isNotEmpty()) {
                            drawStroke(activeStroke, session.color, session.strokeWidth, session.tool == CaptureTool.Highlighter)
                        }

                        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                        if (session.mode == CaptureMode.Rectangle) {
                            session.rectSelection?.let { r ->
                                drawRect(
                                    color = Color(0xFF4CAF50),
                                    topLeft = Offset(r.left * size.width, r.top * size.height),
                                    size = Size(r.width * size.width, r.height * size.height),
                                    style = Stroke(width = 2.5.dp.toPx(), pathEffect = dash),
                                )
                            }
                        } else if (session.lassoPoints.size >= 2) {
                            val lp = Path().apply {
                                moveTo(session.lassoPoints[0].x * size.width, session.lassoPoints[0].y * size.height)
                                for (i in 1 until session.lassoPoints.size) {
                                    lineTo(session.lassoPoints[i].x * size.width, session.lassoPoints[i].y * size.height)
                                }
                            }
                            drawPath(lp, color = Color(0xFF4CAF50), style = Stroke(width = 2.5.dp.toPx(), pathEffect = dash))
                        }
                    }
                }
            }

            // Bottom bar: color swatches, widths, Copy / Save PNG / Share
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = LeafSpacing.m, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    captureColors.forEach { c ->
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(if (session.color == c) 2.5.dp else 1.dp, Color.White, CircleShape)
                                .clickable { session.color = c },
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    captureWidths.forEach { w ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (session.strokeWidth == w) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            modifier = Modifier.clickable { session.strokeWidth = w },
                        ) {
                            Text(
                                "${w.toInt()}px",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = {
                        val out = session.renderOutputBitmap()
                        copyCaptureToClipboard(context, out)
                        out.recycle()
                        onMessage("Capture copied to clipboard")
                        onClose()
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                    }
                    IconButton(onClick = { pngSaver.launch("Leaf-Capture-${System.currentTimeMillis()}.png") }) {
                        Icon(Icons.Rounded.Save, contentDescription = "Save PNG")
                    }
                    IconButton(onClick = {
                        val out = session.renderOutputBitmap()
                        shareCaptureBitmap(context, out)
                        out.recycle()
                        onClose()
                    }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share")
                    }
                }
            }
        }
    }
}
