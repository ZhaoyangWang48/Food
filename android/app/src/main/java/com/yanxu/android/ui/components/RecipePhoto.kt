package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.yanxu.android.data.PixelAssetRegistry

/** Dedicated dish sprites take priority. Other recipes show a labelled ingredient or technique from the same pixel set. */
@Composable
fun RecipePhoto(recipeName: String, modifier: Modifier = Modifier, assetKey: String? = null, trimTransparent: Boolean = false) {
    val key = remember(recipeName, assetKey) {
        assetKey?.takeIf { it.startsWith("dish.") && PixelAssetRegistry.path(it) != null }
            ?: PixelAssetRegistry.labels.entries.firstOrNull { it.key.startsWith("dish.") && it.value == recipeName }?.key
            ?: PixelAssetRegistry.labels.entries.firstOrNull { it.key.startsWith("ingredient.") && recipeName.contains(it.value) }?.key
            ?: when {
                "蒸" in recipeName -> "action.steam"
                "烤" in recipeName -> "action.bake"
                "炒" in recipeName -> "action.stir_fry"
                "煎" in recipeName -> "action.pan_fry"
                "汤" in recipeName || "炖" in recipeName || "粥" in recipeName -> "action.boil"
                else -> "action.prepare"
            }
    }
    val label = if (key.startsWith("dish.")) recipeName else "$recipeName · ${PixelAssetRegistry.labels[key]}示意"
    PixelAsset(key, label, modifier, trimTransparent) { androidx.compose.foundation.layout.Spacer(Modifier.fillMaxSize()) }
}
