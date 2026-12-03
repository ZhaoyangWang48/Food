package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.yanxu.android.data.PixelAssetRegistry

private const val platedFallback = "recipe_covers/plated_dish.png"

private val showcaseIllustrations = mapOf(
    "清炒时蔬" to "stir_fried_vegetables",
    "香煎鸡胸肉" to "pan_chicken",
)

private val dishKeysByName = PixelAssetRegistry.labels.filterKeys { it.startsWith("dish.") }
    .entries.associate { (key, name) -> name to key }

internal fun recipeCoverPath(recipeName: String, assetKey: String? = null): String? =
    PixelAssetRegistry.path(dishKeysByName[recipeName])
        ?: showcaseIllustrations[recipeName]?.let { "recipe_covers/$it.png" }
        ?: PixelAssetRegistry.path(assetKey?.takeIf { it.startsWith("dish.") })

/** Recipe covers show served dishes, including a labelled illustration when no dedicated art exists. */
@Composable
fun RecipePhoto(recipeName: String, modifier: Modifier = Modifier, assetKey: String? = null, trimTransparent: Boolean = false) {
    val path = remember(recipeName, assetKey) { recipeCoverPath(recipeName, assetKey) }
    val fallbackLabel = recipeName.takeIf { it.isNotBlank() }?.let { "$it · 摆盘示意" }.orEmpty()
    if (path == null) {
        BundledArtwork(platedFallback, fallbackLabel, modifier, trimTransparent) {}
        return
    }
    val label = if (recipeName in dishKeysByName || recipeName in showcaseIllustrations) recipeName else fallbackLabel
    BundledArtwork(path, label, modifier, trimTransparent) {
        BundledArtwork(platedFallback, fallbackLabel, Modifier.fillMaxSize(), trimTransparent) {}
    }
}
