package com.yanxu.android.theme
import androidx.compose.material3.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
val LocalReduceMotion = staticCompositionLocalOf { false }
val LocalHaptics = staticCompositionLocalOf { true }
private val Palette = lightColorScheme(
    primary=FoodColors.Ink, onPrimary=Color.White, primaryContainer=FoodColors.Deep, onPrimaryContainer=FoodColors.Ink,
    secondary=FoodColors.Secondary, secondaryContainer=FoodColors.Deep,
    background=FoodColors.Canvas,onBackground=FoodColors.Ink,surface=FoodColors.Surface,onSurface=FoodColors.Ink,
    surfaceVariant=FoodColors.Deep,onSurfaceVariant=FoodColors.Secondary,outline=FoodColors.Line,
    error=FoodColors.Ink,onError=Color.White,errorContainer=FoodColors.Deep,onErrorContainer=FoodColors.Ink)
@Composable fun Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme=Palette,typography=Typography,
        shapes=Shapes(small=RoundedCornerShape(16.dp),medium=RoundedCornerShape(20.dp),large=RoundedCornerShape(28.dp)),content=content)
}
