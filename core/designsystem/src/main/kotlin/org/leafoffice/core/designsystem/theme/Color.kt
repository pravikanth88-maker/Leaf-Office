package org.leafoffice.core.designsystem.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Brand tonal palette: a calm leaf green, a quiet moss neutral and a warm sun accent.
internal object Palette {
    val Leaf10 = Color(0xFF002113)
    val Leaf20 = Color(0xFF003822)
    val Leaf30 = Color(0xFF005233)
    val Leaf40 = Color(0xFF1B6B47)
    val Leaf80 = Color(0xFF8DD7AE)
    val Leaf90 = Color(0xFFA9F4C9)

    val Moss10 = Color(0xFF0B1F14)
    val Moss20 = Color(0xFF213528)
    val Moss30 = Color(0xFF374B3E)
    val Moss40 = Color(0xFF4E6355)
    val Moss80 = Color(0xFFB5CCBA)
    val Moss90 = Color(0xFFD0E8D6)

    val Sun10 = Color(0xFF2C1600)
    val Sun20 = Color(0xFF4A2800)
    val Sun30 = Color(0xFF693C00)
    val Sun40 = Color(0xFF8A5100)
    val Sun80 = Color(0xFFFFB868)
    val Sun90 = Color(0xFFFFDDB8)
}

internal val LeafLightColors = lightColorScheme(
    primary = Palette.Leaf40,
    onPrimary = Color.White,
    primaryContainer = Palette.Leaf90,
    onPrimaryContainer = Palette.Leaf10,
    secondary = Palette.Moss40,
    onSecondary = Color.White,
    secondaryContainer = Palette.Moss90,
    onSecondaryContainer = Palette.Moss10,
    tertiary = Palette.Sun40,
    onTertiary = Color.White,
    tertiaryContainer = Palette.Sun90,
    onTertiaryContainer = Palette.Sun10,
    background = Color(0xFFF7FBF6),
    onBackground = Color(0xFF181D1A),
    surface = Color(0xFFF7FBF6),
    onSurface = Color(0xFF181D1A),
    surfaceVariant = Color(0xFFDCE5DD),
    onSurfaceVariant = Color(0xFF404943),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F0),
    surfaceContainer = Color(0xFFEBEFEA),
    surfaceContainerHigh = Color(0xFFE5E9E4),
    surfaceContainerHighest = Color(0xFFE0E4DF),
    outline = Color(0xFF707973),
    outlineVariant = Color(0xFFC0C9C1),
)

internal val LeafDarkColors = darkColorScheme(
    primary = Palette.Leaf80,
    onPrimary = Palette.Leaf20,
    primaryContainer = Palette.Leaf30,
    onPrimaryContainer = Palette.Leaf90,
    secondary = Palette.Moss80,
    onSecondary = Palette.Moss20,
    secondaryContainer = Palette.Moss30,
    onSecondaryContainer = Palette.Moss90,
    tertiary = Palette.Sun80,
    onTertiary = Palette.Sun20,
    tertiaryContainer = Palette.Sun30,
    onTertiaryContainer = Palette.Sun90,
    background = Color(0xFF0F1511),
    onBackground = Color(0xFFDFE4DE),
    surface = Color(0xFF0F1511),
    onSurface = Color(0xFFDFE4DE),
    surfaceVariant = Color(0xFF404943),
    onSurfaceVariant = Color(0xFFC0C9C1),
    surfaceContainerLowest = Color(0xFF0A0F0C),
    surfaceContainerLow = Color(0xFF171D19),
    surfaceContainer = Color(0xFF1B211D),
    surfaceContainerHigh = Color(0xFF262B27),
    surfaceContainerHighest = Color(0xFF303632),
    outline = Color(0xFF8A938C),
    outlineVariant = Color(0xFF404943),
)

/** Colors that identify a file type everywhere in the app (badges, viewers, tools). */
@Immutable
data class FileKindColors(
    val pdf: Color,
    val document: Color,
    val spreadsheet: Color,
    val presentation: Color,
    val text: Color,
)

internal val LightFileKindColors = FileKindColors(
    pdf = Color(0xFFD94F3D),
    document = Color(0xFF2F6FDB),
    spreadsheet = Color(0xFF1E8E4E),
    presentation = Color(0xFFE08A00),
    text = Color(0xFF6B7280),
)

internal val DarkFileKindColors = FileKindColors(
    pdf = Color(0xFFFF8A7A),
    document = Color(0xFF8AB4FF),
    spreadsheet = Color(0xFF6FD49A),
    presentation = Color(0xFFFFC266),
    text = Color(0xFFB4BAC4),
)

internal val LocalFileKindColors = staticCompositionLocalOf { LightFileKindColors }
