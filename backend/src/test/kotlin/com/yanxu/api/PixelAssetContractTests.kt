package com.yanxu.api

import com.yanxu.api.phaseone.*
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementStorage
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.*
import java.math.BigDecimal
import java.util.Optional

/** Pure controller tests: no Spring context, datasource, migrations, or external services. */
class PixelAssetContractTests {
    private fun copy(source:Recipe):Pair<RecipeResponse,Recipe> {
        val repository=mock(RecipeRepository::class.java)
        `when`(repository.findById(42L)).thenReturn(Optional.of(source))
        var saved:Recipe?=null
        `when`(repository.saveAndFlush(any(Recipe::class.java))).thenAnswer{call->
            call.getArgument<Recipe>(0).apply{id=900L;saved=this}
        }
        val controller=PhaseOneController(mock(PersonProfileRepository::class.java),mock(KitchenConfigRepository::class.java),mock(IngredientRepository::class.java),repository,mock(FoodCatalogService::class.java),mock(FoodRequirementStorage::class.java))
        return controller.newVersion(42L) to requireNotNull(saved)
    }
    @Test fun renamedPublishedFamilyRetainsLogicalKeysInNewVersionWithoutSharingChildren(){
        val ingredient=Ingredient(id=7,name="干木耳",assetKey="ingredient.dried_wood_ear")
        val source=Recipe(id=42,name="已改名的家族配方",parentRecipeId=5,versionNumber=3,status=RecipeStatus.USABLE,
            catalogKey="recipe.cucumber_wood_ear",assetKey="dish.cucumber_wood_ear")
        source.ingredients+=RecipeIngredient(recipe=source,ingredient=ingredient,displayName="干木耳",quantity=BigDecimal(8),unit="克",specification="干品")
        source.steps+=RecipeStep(recipe=source,stepOrder=1,instructionText="检查干品",durationSeconds=180,activeCook=true)
        val(response,saved)=copy(source)
        assertEquals("recipe.cucumber_wood_ear",response.catalogKey)
        assertEquals("dish.cucumber_wood_ear",response.assetKey)
        assertEquals("ingredient.dried_wood_ear",response.ingredients.single().assetKey)
        assertEquals(5L,response.familyId)
        assertEquals(4,response.versionNumber)
        assertEquals(RecipeStatus.DRAFT,response.status)
        assertNotSame(source.steps.single(),saved.steps.single())
        assertNotSame(source.ingredients.single(),saved.ingredients.single())
        assertEquals(RecipeStatus.USABLE,source.status)
        assertEquals(3,source.versionNumber)
    }
    @Test fun unboundLegacyAndCustomFamiliesStayUnboundRatherThanGuessingFromTheirNames(){
        val(response,_)=copy(Recipe(id=42,name="番茄炒蛋",status=RecipeStatus.USABLE))
        assertNull(response.assetKey)
        assertNull(response.catalogKey)
    }
}
