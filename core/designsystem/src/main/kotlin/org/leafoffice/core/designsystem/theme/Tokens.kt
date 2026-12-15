package org.leafoffice.core.designsystem.theme

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.leafoffice.core.model.MotionSettings
import kotlin.math.roundToInt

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
 * Motion: physics-based springs. Springs are interruptible and keep velocity when a gesture or a new
 * target arrives mid-animation, which is what makes motion feel smooth rather than "played".
 *
 * Every spec is scaled by [speed], the user's Settings choice: 2 = twice as long, 0 = instant.
 */
object LeafMotion {
    /** Duration multiplier from Settings > Animations. 0 turns animation off. */
    @Volatile
    var speed: Float = 1f

    /** Animations are on (speed above zero). */
    val enabled: Boolean get() = speed > 0f

    /** Default for most UI movement: settles quickly with no visible overshoot. */
    fun <T> standard(): FiniteAnimationSpec<T> = scaledSpring(0.9f, 380f)

    /** Larger, expressive moves (screens, sheets, hero elements): a touch of bounce. */
    fun <T> emphasized(): FiniteAnimationSpec<T> = scaledSpring(0.78f, 220f)

    /** Immediate feedback (press, toggle): very stiff, no bounce. */
    fun <T> quick(): FiniteAnimationSpec<T> = scaledSpring(1f, 1500f)

    /** Tactile press feedback: quick enough to feel instant, soft enough to be seen on tablets. */
    fun <T> press(): FiniteAnimationSpec<T> = scaledSpring(0.82f, 900f)

    /** A bouncy landing, for the wobbly-windows effect. */
    fun <T> jelly(): FiniteAnimationSpec<T> = scaledSpring(0.28f, 170f)

    /** A fixed-length animation of [millis] at normal speed (effects whose pacing is designed in time). */
    fun <T> timed(millis: Int, easing: Easing = FastOutSlowInEasing): FiniteAnimationSpec<T> =
        if (!enabled) snap() else tween(scaledMillis(millis), easing = easing)

    /** [millis] at the current speed. */
    fun scaledMillis(millis: Int): Int = (millis * speed).roundToInt().coerceAtLeast(0)

    /** Spring time scales with 1/sqrt(stiffness), so divide stiffness by speed squared. */
    private fun <T> scaledSpring(damping: Float, stiffness: Float): FiniteAnimationSpec<T> {
        val s = speed
        if (s <= 0f) return snap()
        return spring(dampingRatio = damping, stiffness = stiffness / (s * s))
    }

    /** Scale applied to pressable surfaces while held. */
    const val PRESSED_SCALE = 0.95f
}

/** The user's window-effect choices; provided at the root of the app. */
val LocalMotionSettings = staticCompositionLocalOf { MotionSettings() }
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
