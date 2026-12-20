package org.leafoffice.feature.workspace.ai

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing

internal val UserBubbleShape: Shape = RoundedCornerShape(
    topStart = 18.dp,
    topEnd = 18.dp,
    bottomStart = 18.dp,
    bottomEnd = 4.dp,
)

internal val AssistantBubbleShape: Shape = RoundedCornerShape(
    topStart = 4.dp,
    topEnd = 18.dp,
    bottomStart = 18.dp,
    bottomEnd = 18.dp,
)

/** Smoothly animates a chat bubble entering the conversation. */
@Composable
internal fun AnimatedChatBubbleEntry(
    fromUser: Boolean,
    content: @Composable () -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(LeafMotion.standard()) +
            slideInVertically(LeafMotion.emphasized()) { if (fromUser) it / 3 else it / 4 } +
            scaleIn(LeafMotion.emphasized(), initialScale = 0.96f),
    ) {
        Box(Modifier.animateContentSize(LeafMotion.standard())) {
            content()
        }
    }
}

/** Three softly pulsing dots with a rotating sparkle icon while the local model loads or thinks. */
@Composable
internal fun AiThinkingIndicator(
    statusText: String,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "aiThinking")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "sparkleSpin",
    )
    val dotColor = MaterialTheme.colorScheme.primary

    Row(
        modifier = modifier.padding(vertical = LeafSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = dotColor,
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = spin },
        )
        Spacer(Modifier.width(LeafSpacing.s))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { i ->
                val pulse by transition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(600, delayMillis = i * 160, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "dot$i",
                )
                Box(
                    Modifier
                        .size(6.dp)
                        .graphicsLayer {
                            alpha = pulse
                            scaleX = 0.75f + 0.35f * pulse
                            scaleY = 0.75f + 0.35f * pulse
                        }
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
        Spacer(Modifier.width(LeafSpacing.s))
        AnimatedContent(
            targetState = statusText,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "statusCrossfade",
        ) { text ->
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Subtle blinking cursor shown after the assistant's text while tokens are actively streaming. */
@Composable
internal fun StreamingCursorText(
    text: String,
    isStreaming: Boolean,
    style: androidx.compose.ui.text.TextStyle,
    color: androidx.compose.ui.graphics.Color,
) {
    if (!isStreaming) {
        Text(text, style = style, color = color)
        return
    }
    val transition = rememberInfiniteTransition(label = "streamCursor")
    val blink by transition.animateFloat(
        initialValue = 0.15f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(450, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "cursorAlpha",
    )
    Row(verticalAlignment = Alignment.Bottom) {
        Text(text.ifEmpty { " " }, style = style, color = color, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(2.dp))
        Box(
            Modifier
                .size(width = 3.dp, height = 14.dp)
                .alpha(blink)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}
