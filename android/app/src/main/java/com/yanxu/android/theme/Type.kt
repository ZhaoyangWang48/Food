package com.yanxu.android.theme
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
private fun type(size:Int,line:Int,weight:FontWeight=FontWeight.Normal)=TextStyle(fontFamily=FontFamily.SansSerif,fontWeight=weight,fontSize=size.sp,lineHeight=line.sp,letterSpacing=0.sp,color=FoodColors.Ink)
val Typography=Typography(headlineLarge=type(28,36,FontWeight.Bold),headlineMedium=type(26,34,FontWeight.Bold),headlineSmall=type(24,32,FontWeight.SemiBold),titleLarge=type(20,28,FontWeight.SemiBold),titleMedium=type(17,24,FontWeight.SemiBold),titleSmall=type(16,24,FontWeight.Medium),bodyLarge=type(16,24),bodyMedium=type(14,20),bodySmall=type(12,16),labelLarge=type(17,24,FontWeight.SemiBold),labelMedium=type(14,20,FontWeight.Medium),labelSmall=type(12,16,FontWeight.Medium))
