package org.leafoffice.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import org.leafoffice.core.designsystem.theme.LeafMotion

/**
 * Springs a surface down slightly while it is pressed.
 *
 * The animated value is read inside the `graphicsLayer` block, so each frame of the animation only
 * updates the layer on the GPU. Nothing recomposes or re-lays out. Use this pattern for any
 * per-frame visual change.
 */
@Composable
fun Modifier.pressScale(interactionSource: InteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) LeafMotion.PRESSED_SCALE else 1f,
        animationSpec = LeafMotion.quick(),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
