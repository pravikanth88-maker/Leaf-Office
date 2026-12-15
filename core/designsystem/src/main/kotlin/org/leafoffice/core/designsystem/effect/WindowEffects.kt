package org.leafoffice.core.designsystem.effect

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.util.lerp
import org.leafoffice.core.model.CloseEffect
import org.leafoffice.core.model.MinimizeEffect
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.sin

/**
 * The effect chosen in Settings for closing a document or tab.
 * [progress]: 0 = untouched, 1 = gone. [origin]: where it starts (the close button), if anywhere.
 */
@Composable
fun Modifier.closeEffect(
    effect: CloseEffect,
    progress: () -> Float,
    origin: () -> Offset = { Offset.Unspecified },
): Modifier = when (effect) {
    CloseEffect.Burn -> burnAway(progress, origin)
    CloseEffect.Explode -> shatter(progress, origin)
    CloseEffect.Shrink, CloseEffect.None -> graphicsLayer {
        val p = progress().coerceIn(0f, 1f)
        alpha = 1f - p
        val s = 1f - 0.22f * p
        scaleX = s
        scaleY = s
    }
}

/** How long each close effect plays at normal speed, in milliseconds. */
fun CloseEffect.durationMillis(wholeWindow: Boolean): Int = when (this) {
    CloseEffect.Burn -> if (wholeWindow) 1400 else 1100
    CloseEffect.Explode -> if (wholeWindow) 900 else 750
    CloseEffect.Shrink -> 260
    CloseEffect.None -> 0
}

/**
 * Breaks the content into tiles that fly outwards from [origin], spinning and shrinking, with the
 * tiles nearest the origin leaving first. Drawn by replaying one recorded layer per tile, so it
 * needs no bitmap and works on every Android version.
 */
@Composable
fun Modifier.shatter(progress: () -> Float, origin: () -> Offset = { Offset.Unspecified }): Modifier {
    val layer = rememberGraphicsLayer()
    return this.drawWithContent {
        val p = progress().coerceIn(0f, 1f)
        if (p <= 0f) {
            drawContent()
            return@drawWithContent
        }
        if (p >= 1f || size.width <= 0f || size.height <= 0f) return@drawWithContent
        layer.record { this@drawWithContent.drawContent() }
        val cols = SHATTER_COLUMNS
        val rows = ceil(cols * size.height / size.width).toInt().coerceIn(4, 16)
        val tw = size.width / cols
        val th = size.height / rows
        val o = origin().takeIf { it.isSpecified } ?: center
        val diag = size.maxDimension
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val cx = (c + 0.5f) * tw
                val cy = (r + 0.5f) * th
                val seed = hash(r, c)
                val toTile = Offset(cx - o.x, cy - o.y)
                val dist = toTile.getDistance()
                val delay = (dist / diag * 0.45f).coerceAtMost(0.45f)
                val t = ((p - delay) / (1f - delay)).coerceIn(0f, 1f)
                if (t >= 1f) continue
                val dir = if (dist > 1f) toTile / dist else Offset(cos(seed * 6.28f), sin(seed * 6.28f))
                val burst = 1f - (1f - t) * (1f - t)
                val travel = diag * (0.35f + 0.55f * seed) * burst
                val dx = dir.x * travel
                val dy = dir.y * travel + diag * 0.5f * t * t
                val spin = (hash(c, r) - 0.5f) * 540f * t
                val s = 1f - t
                val pivot = Offset(cx, cy)
                withTransform({
                    translate(dx, dy)
                    rotate(spin, pivot)
                    scale(s, s, pivot)
                }) {
                    clipRect(c * tw, r * th, (c + 1) * tw, (r + 1) * th) { drawLayer(layer) }
                }
            }
        }
    }
}

/**
 * How the workspace leaves for the dock and comes back from it.
 * [progress]: 1 = fully shown, 0 = in the dock (or not yet open). [target]: the dock, or the tapped
 * file it grows from; without one every effect scales from the centre.
 */
@Composable
fun Modifier.windowTransition(
    effect: MinimizeEffect,
    progress: () -> Float,
    target: Rect?,
    cornerPx: Float,
): Modifier = when {
    effect == MinimizeEffect.Glide -> graphicsLayer { glide(progress()) }
    effect == MinimizeEffect.MagicLamp && target != null -> magicLamp(progress, target)
    else -> graphicsLayer { scaleInto(progress(), target, cornerPx) }
}

/** Slides down and fades, like a sheet being put away. */
private fun GraphicsLayerScope.glide(p: Float) {
    val q = p.coerceIn(0f, 1f)
    alpha = q
    val s = lerp(0.94f, 1f, q)
    scaleX = s
    scaleY = s
    translationY = (1f - q) * size.height * 0.3f
}

/** Grows from (p = 0) or shrinks into the [origin] rectangle; scales up from the centre without one. */
fun GraphicsLayerScope.scaleInto(p: Float, origin: Rect?, cornerPx: Float) {
    alpha = (p * 3f).coerceIn(0f, 1f)
    if (origin != null && size.width > 0f && size.height > 0f) {
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = lerp(origin.width / size.width, 1f, p)
        scaleY = lerp(origin.height / size.height, 1f, p)
        translationX = lerp(origin.left, 0f, p)
        translationY = lerp(origin.top, 0f, p)
    } else {
        transformOrigin = TransformOrigin.Center
        val s = lerp(0.88f, 1f, p)
        scaleX = s
        scaleY = s
        translationY = lerp(size.height * 0.06f, 0f, p)
    }
    // Rounded while in flight; divide by the scale so corners look the same size on screen.
    val radius = (cornerPx * (1f - p)).coerceAtLeast(0f) / minOf(scaleX, scaleY).coerceAtLeast(0.05f)
    shape = if (radius > 0.5f) RoundedCornerShape(radius) else RectangleShape
    clip = radius > 0.5f
}

/**
 * The magic lamp: the bottom of the window pinches towards the dock first, then the whole window
 * pours through the funnel into it. The live window is drawn as thin horizontal strips, each
 * squeezed to the funnel's width where it currently sits, so there is no snapshot to wait for.
 */
@Composable
private fun Modifier.magicLamp(progress: () -> Float, target: Rect): Modifier {
    val layer = rememberGraphicsLayer()
    val rows = remember { FloatArray((LAMP_STRIPS + 1) * 3) }
    return this.drawWithContent {
        val p = progress().coerceIn(0f, 1f)
        if (p >= 0.999f) {
            drawContent()
            return@drawWithContent
        }
        if (p <= 0.001f || size.width <= 0f || size.height <= 0f) return@drawWithContent
        layer.record { this@drawWithContent.drawContent() }
        // The funnel only reads when the target sits low; otherwise shrink straight into it.
        if (target.center.y <= size.height * 0.55f) {
            withTransform({
                translate(lerp(target.left, 0f, p), lerp(target.top, 0f, p))
                scale(lerp(target.width / size.width, 1f, p), lerp(target.height / size.height, 1f, p), Offset.Zero)
            }) { drawLayer(layer) }
            return@drawWithContent
        }
        magicLampRows(1f - p, size.width, size.height, target, LAMP_STRIPS, rows)
        val band = size.height / LAMP_STRIPS
        for (r in 0 until LAMP_STRIPS) {
            val top = rows[r * 3 + 2]
            val bottom = rows[(r + 1) * 3 + 2]
            if (bottom - top < 0.05f) continue
            // Each strip takes the funnel width at its middle; strips are thin enough that the steps vanish.
            val left = (rows[r * 3] + rows[(r + 1) * 3]) / 2f
            val right = (rows[r * 3 + 1] + rows[(r + 1) * 3 + 1]) / 2f
            val sx = (right - left) / size.width
            val sy = (bottom - top) / band
            withTransform({
                translate(left, top)
                scale(sx, sy, Offset.Zero)
                translate(0f, -r * band)
                clipRect(0f, r * band, size.width, (r + 1) * band + 0.5f)
            }) { drawLayer(layer) }
        }
    }
}

/**
 * Fills [out] with (left, right, y) for each of the [strips] + 1 strip edges of a [w]×[h] window,
 * [t] of the way (0 to 1) into [target].
 */
fun magicLampRows(t: Float, w: Float, h: Float, target: Rect, strips: Int, out: FloatArray) {
    val tt = t.coerceIn(0f, 1f)
    val pinch = smooth((tt / 0.45f).coerceIn(0f, 1f))
    val slide = smooth(((tt - 0.2f) / 0.8f).coerceIn(0f, 1f))
    // The funnel starts at the target's top edge and rises to the top of the screen as it pinches.
    val funnelTop = target.top * (1f - pinch)
    val funnelSpan = (target.top - funnelTop).coerceAtLeast(1f)
    for (r in 0..strips) {
        val v = r.toFloat() / strips
        val y = lerp(v * h, target.top + v * target.height, slide)
        val f = if (y >= target.top) pinch else pinch * sCurve(((y - funnelTop) / funnelSpan).coerceIn(0f, 1f))
        out[r * 3] = lerp(0f, target.left, f)
        out[r * 3 + 1] = lerp(w, target.right, f)
        out[r * 3 + 2] = y
    }
}
/**
 * A face of a rotating cube, for tab switches. [f] = 0 faces the viewer; +1 is the face to the
 * right (turned away), −1 the face to the left. Two faces whose values differ by exactly 1 share
 * an edge, so an entering and a leaving tab stay joined.
 */
fun GraphicsLayerScope.cubeFace(f: Float) {
    val q = f.coerceIn(-1f, 1f)
    cameraDistance = 14f * density
    transformOrigin = TransformOrigin(if (q >= 0f) 0f else 1f, 0.5f)
    translationX = q * size.width
    rotationY = 90f * q
    alpha = if (kotlin.math.abs(q) > 0.98f) 0f else 1f
}

private fun smooth(x: Float): Float = x * x * (3f - 2f * x)

private fun sCurve(x: Float): Float = ((1.0 - cos(PI * x)) / 2.0).toFloat()

private fun hash(a: Int, b: Int): Float {
    val n = sin(a * 127.1f + b * 311.7f) * 43758.547f
    return n - kotlin.math.floor(n)
}

private const val SHATTER_COLUMNS = 7
private const val LAMP_STRIPS = 96
