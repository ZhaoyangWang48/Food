package com.yanxu.api.phaseone

/** Catalog identity survives display-name edits and published recipe versions. */
enum class RecipeScope { FEATURED, ALL }

object FeaturedRecipes {
    val catalogKeys: Set<String> = setOf(
        "recipe.tomato_egg", "recipe.kung_pao_chicken", "recipe.mapo_tofu", "recipe.steamed_bass",
        "recipe.wintermelon_rib_soup", "recipe.cucumber_wood_ear", "recipe.roasted_pumpkin", "recipe.white_rice",
    )
    fun includes(scope: RecipeScope, catalogKey: String?): Boolean = scope == RecipeScope.ALL || catalogKey in catalogKeys
}
