package com.yanxu.api

import com.yanxu.api.phaseone.*
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementStorage
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/** Catalog scope is based on durable identity, never the translated display name or artwork key. */
class RecipeScopeContractTests {
    @Test fun featuredIdentityIsExactlyEightCatalogKeysAndNeverGuessedFromNameOrArtwork() {
        assertEquals(setOf("recipe.tomato_egg", "recipe.kung_pao_chicken", "recipe.mapo_tofu", "recipe.steamed_bass",
            "recipe.wintermelon_rib_soup", "recipe.cucumber_wood_ear", "recipe.roasted_pumpkin", "recipe.white_rice"), FeaturedRecipes.catalogKeys)
        FeaturedRecipes.catalogKeys.forEach { assertTrue(FeaturedRecipes.includes(RecipeScope.FEATURED, it)) }
        listOf(null, "", "番茄炒蛋", "dish.tomato_egg", "recipe.custom").forEach {
            assertFalse(FeaturedRecipes.includes(RecipeScope.FEATURED, it))
            assertTrue(FeaturedRecipes.includes(RecipeScope.ALL, it))
        }
    }

    @Test fun listingDefaultsToAllAndFeaturedKeepsRenamedLatestVersionButNotSameNameCustomRecipe() {
        val repository = mock(RecipeRepository::class.java)
        val old = Recipe(id = 10, name = "番茄炒蛋", status = RecipeStatus.USABLE, catalogOrigin = "BUILTIN", catalogKey = "recipe.tomato_egg")
        val newer = Recipe(id = 11, name = "改名后的番茄家族", status = RecipeStatus.USABLE, parentRecipeId = 10, versionNumber = 2,
            catalogOrigin = "BUILTIN", catalogKey = "recipe.tomato_egg")
        val custom = Recipe(id = 12, name = "番茄炒蛋", status = RecipeStatus.USABLE, catalogOrigin = "USER")
        val draft = Recipe(id = 13, name = "精选的编辑草稿", status = RecipeStatus.DRAFT, parentRecipeId = 10, versionNumber = 3,
            catalogOrigin = "BUILTIN", catalogKey = "recipe.tomato_egg")
        val fixture = Recipe(id = 14, name = "测试夹具", status = RecipeStatus.USABLE, catalogOrigin = "TEST_FIXTURE", catalogKey = "recipe.tomato_egg")
        `when`(repository.findAllByStatusNotOrderByNameAsc(RecipeStatus.ARCHIVED)).thenReturn(listOf(old, newer, custom, draft, fixture))
        val controller = PhaseOneController(mock(PersonProfileRepository::class.java), mock(KitchenConfigRepository::class.java),
            mock(IngredientRepository::class.java), repository, mock(FoodCatalogService::class.java), mock(FoodRequirementStorage::class.java))
        assertEquals(setOf(11L, 12L, 13L), controller.listRecipes().map { it.id }.toSet())
        assertEquals(setOf(11L, 12L, 13L), controller.listRecipes(RecipeScope.ALL).map { it.id }.toSet())
        assertEquals(setOf(11L, 13L), controller.listRecipes(RecipeScope.FEATURED).map { it.id }.toSet())
    }
}
