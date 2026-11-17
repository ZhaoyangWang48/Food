package com.yanxu.android.theme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
internal fun foodTypography(ink: Color, readable: Boolean = false): Typography {
    fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size.sp,
        lineHeight = line.sp, letterSpacing = 0.sp, color = ink,
    )
    if (readable) return Typography(
        headlineLarge = type(28, 36, FontWeight.Bold), headlineMedium = type(26, 34, FontWeight.Bold),
        headlineSmall = type(24, 32, FontWeight.SemiBold), titleLarge = type(22, 30, FontWeight.SemiBold),
        titleMedium = type(18, 26, FontWeight.SemiBold), titleSmall = type(16, 24, FontWeight.Medium),
        bodyLarge = type(18, 26), bodyMedium = type(16, 24), bodySmall = type(14, 20),
        labelLarge = type(22, 28, FontWeight.SemiBold), labelMedium = type(16, 22, FontWeight.Medium),
        labelSmall = type(14, 20, FontWeight.Medium),
    )
    return Typography(
        headlineLarge = type(28, 36, FontWeight.Bold), headlineMedium = type(26, 34, FontWeight.Bold),
        headlineSmall = type(24, 32, FontWeight.SemiBold), titleLarge = type(20, 28, FontWeight.SemiBold),
        titleMedium = type(17, 24, FontWeight.SemiBold), titleSmall = type(16, 24, FontWeight.Medium),
        bodyLarge = type(16, 24), bodyMedium = type(14, 20), bodySmall = type(12, 16),
        labelLarge = type(22, 28, FontWeight.SemiBold), labelMedium = type(14, 20, FontWeight.Medium),
        labelSmall = type(12, 16, FontWeight.Medium),
    )
}

val Typography = foodTypography(FoodColors.Ink)
