package org.leafoffice.feature.workspace.ai

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * Animated "live" AI launcher button with a slow rotating gradient halo and subtle breathing
 * sparkle icon. Calm enough for a reading app while clearly signaling local AI is ready.
 */
@Composable
internal fun LiveAiFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Ask local AI",
) {
    val transition = rememberInfiniteTransition(label = "liveAiFab")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ringAngle",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "iconPulse",
    )
    val glowAlpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glowAlpha",
    )

    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val container = MaterialTheme.colorScheme.primaryContainer
    val onContainer = MaterialTheme.colorScheme.onPrimaryContainer

    val ringColors = listOf(primary, tertiary, Color(0xFF4FC3F7), primary)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(56.dp)
            .drawBehind {
                rotate(angle) {
                    drawCircle(
                        brush = Brush.sweepGradient(ringColors),
                        radius = size.minDimension / 2f,
                        alpha = glowAlpha + 0.35f,
                    )
                }
            }
            .padding(2.5.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = container,
            shadowElevation = 6.dp,
            modifier = Modifier
                .size(51.dp)
                .clip(CircleShape)
                .background(container)
                .clickable(role = Role.Button, onClick = onClick),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = contentDescription,
                    tint = onContainer,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            scaleX = pulse
                            scaleY = pulse
                            rotationZ = (pulse - 1f) * 35f
                        },
                )
            }
        }
    }
}
