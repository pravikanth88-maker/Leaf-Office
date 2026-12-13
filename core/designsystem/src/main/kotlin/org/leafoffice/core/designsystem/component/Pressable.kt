package org.leafoffice.core.designsystem.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.effect.rememberReducedMotion
import org.leafoffice.core.designsystem.theme.LeafMotion

/**
 * Springs a surface down slightly while it is pressed.
 *
 * The animated value is read inside the `graphicsLayer` block, so each frame of the animation only
 * updates the layer on the GPU. Nothing recomposes or re-lays out. Use this pattern for any
 * per-frame visual change.
 */
@Composable
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = LeafMotion.PRESSED_SCALE,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = LeafMotion.press(),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Animates [Surface] shadow elevation down on press so cards feel physically suspended. */
@Composable
fun pressElevation(
    interactionSource: InteractionSource,
    resting: Dp = 4.dp,
    pressed: Dp = 1.dp,
): State<Dp> {
    val isPressed by interactionSource.collectIsPressedAsState()
    return animateDpAsState(
        targetValue = if (isPressed) pressed else resting,
        animationSpec = LeafMotion.press(),
        label = "pressElevation",
    )
}

/**
 * Subtle GPU-only breathing lift for primary/floating buttons so they feel alive and inviting.
 * Skipped automatically when the system "remove animations" setting is enabled.
 */
@Composable
fun Modifier.floatingBreath(enabled: Boolean = true, amplitudeDp: Float = 2f): Modifier {
    if (!enabled || rememberReducedMotion()) return this
    val transition = rememberInfiniteTransition(label = "floatingBreath")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathPhase",
    )
    return this.graphicsLayer {
        translationY = -amplitudeDp * density * phase
        val s = 1f + 0.012f * phase
        scaleX = s
        scaleY = s
    }
}
