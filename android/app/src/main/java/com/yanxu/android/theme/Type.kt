package com.yanxu.android.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tabular: Boolean = false) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontFeatureSettings = if (tabular) "tnum" else null,
    letterSpacing = 0.sp,
)

val Typography = Typography(
    displayLarge = type(32, 40, FontWeight.Bold, tabular = true),
    displayMedium = type(32, 40, FontWeight.Bold, tabular = true),
    displaySmall = type(30, 38, FontWeight.Bold, tabular = true),
    headlineLarge = type(28, 36, FontWeight.Bold, tabular = true),
    headlineMedium = type(20, 28, FontWeight.Bold),
    headlineSmall = type(18, 26, FontWeight.SemiBold),
    titleLarge = type(17, 24, FontWeight.SemiBold),
    titleMedium = type(16, 23, FontWeight.SemiBold),
    titleSmall = type(15, 22, FontWeight.Medium),
    bodyLarge = type(15, 23),
    bodyMedium = type(15, 22),
    bodySmall = type(13, 19),
    labelLarge = type(15, 21, FontWeight.SemiBold),
    labelMedium = type(13, 18, FontWeight.Medium),
    labelSmall = type(12, 16, FontWeight.Medium),
)
