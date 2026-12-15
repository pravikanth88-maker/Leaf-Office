package org.leafoffice.feature.workspace.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

private const val TURN_MS = 480
private const val FLING_VELOCITY = 900f

/** A page being turned: [front] lifts off to reveal [front] + 1 underneath. */
internal data class Turn(val front: Int, val forward: Boolean, val cornerY: Float)

/**
 * Page position and the turn in progress for a paper-like book. Lives outside the composition so
 * a book keeps its page when the tab is switched.
 */
@Stable
internal class BookPager(initialPage: Int = 0) {
    var page by mutableIntStateOf(initialPage)
    var pageCount by mutableIntStateOf(0)
    internal var turn by mutableStateOf<Turn?>(null)

    /** Where the lifted corner is, in page pixels. */
    internal val corner = Animatable(Offset.Zero, Offset.VectorConverter)
    internal var width = 0f
    internal var height = 0f

    val turning: Boolean get() = turn != null

    fun jumpTo(index: Int) {
        if (turn != null) return
        page = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    }

    /** Turns forward with the full animation, as a tap on the right edge does. */
    suspend fun next() {
        if (turn != null || page >= pageCount - 1 || width <= 0f) return
        val t = Turn(page, forward = true, cornerY = height)
        corner.snapTo(Offset(width, height * 0.86f))
        turn = t
        finish(t, complete = true)
    }

    suspend fun previous() {
        if (turn != null || page <= 0 || width <= 0f) return
        val t = Turn(page - 1, forward = false, cornerY = height)
        corner.snapTo(Offset(-width, height * 0.86f))
        turn = t
        finish(t, complete = true)
    }

    internal suspend fun finish(t: Turn, complete: Boolean) {
        val landsLeft = t.forward == complete
        val target = Offset(if (landsLeft) -width else width, t.cornerY)
        try {
            corner.animateTo(target, tween(TURN_MS, easing = FastOutSlowInEasing))
            if (complete) page = if (t.forward) t.front + 1 else t.front
        } finally {
            turn = null
        }
    }
}

/**
 * A book whose pages turn like paper: drag a page edge and it folds back along a diagonal crease
 * that follows the finger, casting a soft shadow on the page beneath. Tap the right or left third
 * to turn; tap the middle for [onCenterTap].
 *
 * The current page and its neighbours stay composed, so turning never waits for a page to build.
 * Turning only redraws: the fold is applied in the draw phase, not by recomposing.
 */
@Composable
internal fun PageCurlBook(
    state: BookPager,
    paper: Color,
    onCenterTap: () -> Unit,
    modifier: Modifier = Modifier,
    page: @Composable (index: Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val slop = LocalViewConfiguration.current.touchSlop
    val centerTap by rememberUpdatedState(onCenterTap)
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        state.width = w
        state.height = h
        val turn = state.turn
        val visible = if (turn != null) listOf(turn.front, turn.front + 1) else listOf(state.page)
        val composed = (state.page - 1..state.page + 1) + visible
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(state, w, h) { turnGestures(state, scope, slop) { centerTap() } },
        ) {
            for (index in composed.distinct().filter { it in 0 until state.pageCount }.sorted()) {
                key(index) {
                    val isFront = turn != null && index == turn.front
                    val isUnder = turn != null && index == turn.front + 1
                    val shown = index in visible
                    Box(
                        Modifier
                            .fillMaxSize()
                            .zIndex(if (isFront) 2f else if (isUnder || shown) 1f else 0f)
                            .graphicsLayer {
                                alpha = if (shown) 1f else 0f
                                if (isFront) {
                                    val keep = foldOf(state.corner.value, turn!!.cornerY, w, h)?.keep
                                    if (keep != null) {
                                        clip = true
                                        shape = GenericShape { _, _ -> addPolygon(keep) }
                                    }
                                } else {
                                    clip = false
                                }
                            },
                    ) { page(index) }
                }
            }
            if (turn != null) {
                Canvas(Modifier.fillMaxSize().zIndex(3f)) {
                    val fold = foldOf(state.corner.value, turn.cornerY, w, h) ?: return@Canvas
                    // Shadow on the page underneath, falling away from the crease.
                    val shadowWidth = (fold.depth * 0.45f).coerceIn(12f, size.width * 0.3f)
                    clipPath(polygonPath(fold.turned)) {
                        drawRect(
                            Brush.linearGradient(
                                0f to Color.Black.copy(alpha = 0.32f),
                                1f to Color.Transparent,
                                start = fold.mid,
                                end = fold.mid + fold.normal * shadowWidth,
                            ),
                        )
                    }
                    // The back of the turned page, shaded like a curving sheet.
                    val flap = polygonPath(fold.flap)
                    val back = lerp(paper, Color(0xFF9E9E9E), 0.10f)
                    drawPath(flap, back)
                    drawPath(
                        flap,
                        Brush.linearGradient(
                            0f to Color.Black.copy(alpha = 0.18f),
                            0.35f to Color.White.copy(alpha = 0.10f),
                            1f to Color.Black.copy(alpha = 0.06f),
                            start = fold.mid,
                            end = fold.mid - fold.normal * fold.depth.coerceAtLeast(1f),
                        ),
                    )
                    drawPath(flap, Color.Black.copy(alpha = 0.12f), style = Stroke(1.2f))
                }
            }
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.turnGestures(
    state: BookPager,
    scope: CoroutineScope,
    slop: Float,
    onCenterTap: () -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (state.turning) return@awaitEachGesture
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var turn: Turn? = null
        var dragged = false
        var moved = false
        var startX = down.position.x
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (event.changes.size > 1) {
                // A pinch is not a page turn: put back any page already lifting.
                turn?.let { t -> scope.launch { state.finish(t, complete = false) } }
                return@awaitEachGesture
            }
            tracker.addPosition(change.uptimeMillis, change.position)
            if (!change.pressed) break
            val dx = change.position.x - down.position.x
            if ((change.position - down.position).getDistance() > slop) moved = true
            if (!dragged && abs(dx) > slop && abs(dx) > abs(change.position.y - down.position.y)) {
                dragged = true
                startX = change.position.x
                val cornerY = if (down.position.y > h / 2) h else 0f
                turn = when {
                    dx < 0 && state.page < state.pageCount - 1 -> Turn(state.page, forward = true, cornerY = cornerY)
                    dx > 0 && state.page > 0 -> Turn(state.page - 1, forward = false, cornerY = cornerY)
                    else -> null
                }
                turn?.let { t ->
                    state.turn = t
                    scope.launch { state.corner.snapTo(Offset(if (t.forward) w else -w, cornerY)) }
                }
            }
            val t = turn
            if (dragged && t != null) {
                change.consume()
                // The corner travels twice as far as the finger, so half a swipe turns the page.
                val base = if (t.forward) w else -w
                val x = (base + (change.position.x - startX) * 2f).coerceIn(-w, w)
                val y = (t.cornerY + (change.position.y - down.position.y) * 0.6f).coerceIn(-h * 0.1f, h * 1.1f)
                scope.launch { state.corner.snapTo(Offset(x, y)) }
            }
        }
        val t = turn
        if (dragged && t != null) {
            val vx = tracker.calculateVelocity().x
            val complete = if (t.forward) {
                vx < -FLING_VELOCITY || (vx < FLING_VELOCITY && state.corner.value.x < w * 0.5f)
            } else {
                vx > FLING_VELOCITY || (vx > -FLING_VELOCITY && state.corner.value.x > -w * 0.5f)
            }
            scope.launch { state.finish(t, complete) }
        } else if (!moved) {
            when {
                down.position.x > w * 0.7f -> scope.launch { state.next() }
                down.position.x < w * 0.3f -> scope.launch { state.previous() }
                else -> onCenterTap()
            }
        }
    }
}

/**
 * The fold made by lifting the page corner at (width, [cornerY]) to [touch]. The crease is the
 * perpendicular bisector of corner and touch. [keep] is what stays flat, [turned] the lifted part
 * (where the next page shows), [flap] the lifted part folded over the crease.
 */
internal class Fold(
    val keep: List<Offset>,
    val turned: List<Offset>,
    val flap: List<Offset>,
    val mid: Offset,
    /** Unit vector from the crease towards the lifted corner. */
    val normal: Offset,
    /** How far the corner travelled; scales the shading. */
    val depth: Float,
)

internal fun foldOf(touch: Offset, cornerY: Float, w: Float, h: Float): Fold? {
    val corner = Offset(w, cornerY)
    val d = corner - touch
    val len = hypot(d.x, d.y)
    if (len < 1f) return null
    val n = Offset(d.x / len, d.y / len)
    val mid = (corner + touch) / 2f
    val rect = listOf(Offset(0f, 0f), Offset(w, 0f), Offset(w, h), Offset(0f, h))
    val side = { p: Offset -> (p.x - mid.x) * n.x + (p.y - mid.y) * n.y }
    val keep = clipPolygon(rect) { -side(it) }
    val turned = clipPolygon(rect, side)
    if (turned.size < 3) return null
    val flap = turned.map { p ->
        val s = side(p)
        Offset(p.x - 2 * s * n.x, p.y - 2 * s * n.y)
    }
    return Fold(keep, turned, flap, mid, n, len)
}

/** Sutherland–Hodgman: the part of [poly] where [inside] ≥ 0. */
private fun clipPolygon(poly: List<Offset>, inside: (Offset) -> Float): List<Offset> {
    val out = ArrayList<Offset>(poly.size + 2)
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        val fa = inside(a)
        val fb = inside(b)
        if (fa >= 0) out.add(a)
        if ((fa >= 0) != (fb >= 0)) {
            val t = fa / (fa - fb)
            out.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
    }
    return out
}

private fun polygonPath(points: List<Offset>) = Path().apply { addPolygon(points) }

private fun Path.addPolygon(points: List<Offset>) {
    if (points.isEmpty()) return
    moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    close()
}
