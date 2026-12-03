package com.yanxu.android.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object FarmColors {
    val Paper = Color(0xFFFAF6EE)
    val Surface = Color(0xFFFFFDF9)
    val Shade = Color(0xFFF2EBDD)
    val Ink = Color(0xFF30291F)
    val Quiet = Color(0xFF6F6253)
    val Border = Color(0xFFE6DAC6)
    val Honey = Color(0xFFF2EBDD)
    val HoneyEdge = Color(0xFFDDCAAE)
    val Olive = Color(0xFF3D5A2A)
    val OliveDark = Color(0xFF324C23)
    val Selected = Color(0xFFEAF1E1)
    val Amber = Color(0xFFC86D3B)
    val AmberLight = Color(0xFFFBF0E8)
    val Error = Color(0xFFB83B2E)
}

private val FarmPalette = lightColorScheme(
    primary = FarmColors.Olive,
    onPrimary = Color.White,
    primaryContainer = FarmColors.Selected,
    onPrimaryContainer = FarmColors.OliveDark,
    secondary = FarmColors.Amber,
    secondaryContainer = FarmColors.AmberLight,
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

@Composable
fun FarmhouseTheme(content: @Composable () -> Unit) {
    WarmDialogSystemBars()
    MaterialTheme(
        colorScheme = FarmPalette,
        typography = Typography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(20.dp),
        ),
        content = content,
    )
}
