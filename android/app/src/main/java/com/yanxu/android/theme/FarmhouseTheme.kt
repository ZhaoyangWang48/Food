package com.yanxu.android.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object FarmColors {
    val Paper = Color(0xFFFFF8E9)
    val Surface = Color(0xFFFFFBF2)
    val Shade = Color(0xFFF3E6CE)
    val Ink = Color(0xFF3B2719)
    val Quiet = Color(0xFF6F5541)
    val Border = Color(0xFFD6BC96)
    val Honey = Color(0xFFECC28A)
    val HoneyEdge = Color(0xFFC49156)
    val Olive = Color(0xFF4B601F)
    val OliveDark = Color(0xFF3B4D18)
    val Selected = Color(0xFFEAF0CD)
    val Error = Color(0xFF9B3026)
}

internal val LocalFarmhouse = staticCompositionLocalOf { false }

private val FarmPalette = lightColorScheme(
    primary = FarmColors.Olive,
    onPrimary = Color.White,
    primaryContainer = FarmColors.Selected,
    onPrimaryContainer = FarmColors.OliveDark,
    secondary = FarmColors.Quiet,
    secondaryContainer = FarmColors.Shade,
    onSecondaryContainer = FarmColors.Ink,
    background = FarmColors.Paper,
    onBackground = FarmColors.Ink,
    surface = FarmColors.Surface,
    surfaceTint = FarmColors.Surface,
    surfaceContainerHigh = FarmColors.Surface,
    surfaceContainer = FarmColors.Surface,
    surfaceContainerLow = FarmColors.Paper,
    onSurface = FarmColors.Ink,
    surfaceVariant = FarmColors.Shade,
    onSurfaceVariant = FarmColors.Quiet,
    outline = FarmColors.Quiet,
    outlineVariant = FarmColors.Border,
    error = FarmColors.Error,
    onError = Color.White,
    errorContainer = Color(0xFFFBE3D8),
    onErrorContainer = FarmColors.Error,
)

/** Main navigation opts in. The independent ticket activity still uses Theme. */
@Composable
fun FarmhouseTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFarmhouse provides true) {
        MaterialTheme(
            colorScheme = FarmPalette,
            typography = foodTypography(FarmColors.Ink, readable = true),
            shapes = Shapes(
                small = RoundedCornerShape(6.dp),
                medium = RoundedCornerShape(10.dp),
                large = RoundedCornerShape(16.dp),
            ),
            content = content,
        )
    }
}
