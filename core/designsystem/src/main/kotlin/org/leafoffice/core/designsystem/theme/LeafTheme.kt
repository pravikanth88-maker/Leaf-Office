package org.leafoffice.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext

/**
 * Root theme for every Leaf Office screen.
 *
 * @param dynamicColor use the wallpaper-based palette on Android 12+. File-kind colors stay fixed
 *   either way so a PDF always looks like a PDF.
 */
@Composable
fun LeafTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    palette: LeafPalette = LeafPalette.Leaf,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorsFor(palette)
        else -> lightColorsFor(palette)
    }
    CompositionLocalProvider(
        LocalFileKindColors provides if (darkTheme) DarkFileKindColors else LightFileKindColors,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LeafTypography,
            shapes = LeafShapes,
            content = content,
        )
    }
}

/** Leaf-specific theme values that Material 3 does not model. */
object LeafTheme {
    val fileKindColors: FileKindColors
        @Composable @ReadOnlyComposable get() = LocalFileKindColors.current
}
