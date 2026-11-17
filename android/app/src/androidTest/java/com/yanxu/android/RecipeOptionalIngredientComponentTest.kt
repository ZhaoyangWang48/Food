package com.yanxu.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.catalog.RecipeIngredientsEditor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RecipeOptionalIngredientComponentTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun optionalItemCanBeExplicitlyExcludedAndRestored() {
        var current by mutableStateOf(JSONObject().put("servings", 1).put("ingredients", JSONArray().put(
            JSONObject().put("ingredientId", 1).put("displayName", "虾仁").put("quantity", 1).put("unit", "克").put("optionalItem", true))).toString())
        val ingredient = JSONObject().put("id", 1).put("name", "虾仁").put("baseUnit", "克")
        ui.setContent { FarmhouseTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            RecipeIngredientsEditor(JSONObject(current), listOf(ingredient)) { change -> current = JSONObject(current).apply(change).toString() }
        } } }
        ui.onNode(hasText("虾仁") and hasClickAction()).performClick()
        ui.onNode(hasText("本版本使用此食材") and hasClickAction()).performScrollTo().performClick()
        ui.runOnIdle { assertFalse(JSONObject(current).getJSONArray("ingredients").getJSONObject(0).getBoolean("usedInRecipe")) }
        ui.onNode(hasText("本版本使用此食材") and hasClickAction()).performScrollTo().performClick()
        ui.runOnIdle { assertTrue(JSONObject(current).getJSONArray("ingredients").getJSONObject(0).getBoolean("usedInRecipe")) }
    }
}
