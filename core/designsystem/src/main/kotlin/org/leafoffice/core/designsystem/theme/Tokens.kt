package org.leafoffice.core.designsystem.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Spacing scale. Use these instead of raw dp values. */
object LeafSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp

    /** Horizontal page margin for compact, medium and expanded widths. */
    val pageCompact = 20.dp
    val pageMedium = 32.dp
    val pageExpanded = 40.dp
}

/**
 * Motion: physics-based springs only. Springs are interruptible and keep velocity when a gesture
 * or a new target arrives mid-animation, which is what makes motion feel smooth rather than "played".
 */
object LeafMotion {
    /** Default for most UI movement: settles quickly with no visible overshoot. */
    fun <T> standard(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.9f, stiffness = 380f)

    /** Larger, expressive moves (screens, sheets, hero elements): a touch of bounce. */
    fun <T> emphasized(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.78f, stiffness = 220f)

    /** Immediate feedback (press, toggle): very stiff, no bounce. */
    fun <T> quick(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 1500f)

    /** Tactile press feedback: quick enough to feel instant, soft enough to be seen on tablets. */
    fun <T> press(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.82f, stiffness = 900f)

    /** Scale applied to pressable surfaces while held. */
    const val PRESSED_SCALE = 0.95f
}

internal val LeafShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

internal val LeafTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}
