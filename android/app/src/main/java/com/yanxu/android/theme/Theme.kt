package com.yanxu.android.theme

import android.graphics.Color
import android.os.Build
import android.view.ViewTreeObserver
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

val LocalReduceMotion = staticCompositionLocalOf { false }
val LocalHaptics = staticCompositionLocalOf { true }

fun ComponentActivity.useWarmSystemBars() {
    val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
    enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    window.useDarkBarIcons()
}

private fun Window.useDarkBarIcons() {
    if (Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightStatusBars = true
        isAppearanceLightNavigationBars = true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
internal val warmSheetProperties = ModalBottomSheetProperties(
    isAppearanceLightStatusBars = true,
    isAppearanceLightNavigationBars = true,
)

@Composable
internal fun WarmDialogSystemBars() {
    val view = LocalView.current
    val activity = LocalActivity.current
    DisposableEffect(view, activity) {
        fun applyAppearance() {
            val dialog = generateSequence(view.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()
            (dialog?.window ?: activity?.window)?.useDarkBarIcons()
        }
        applyAppearance()
        // Dialog.show() and returning from system pickers can update the focused window's appearance.
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { if (it) applyAppearance() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose { if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
    }
}
