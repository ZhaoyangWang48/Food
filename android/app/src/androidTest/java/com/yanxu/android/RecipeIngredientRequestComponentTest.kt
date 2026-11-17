package com.yanxu.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.catalog.IngredientSearchPanel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RecipeIngredientRequestComponentTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun missingFoodStaysPendingAfterExplicitRequest() {
        var requested: String? = null
        var pending: String? = null
        ui.setContent { FarmhouseTheme {
            IngredientSearchPanel(emptyList(), onClose = {}, onPending = { pending = it },
                requestMissing = { requested = it }, onSelect = { fail("不可把待审核名称当作已发布食材") })
        } }
        ui.onNodeWithContentDescription("搜索名称或别名").performTextInput("尚未收录的食材")
        ui.onNodeWithText("申请补充并保留待核对").performClick()
        ui.onNodeWithText("保留为待核对食材？").assertExists()
        ui.onNodeWithText("确认申请").performClick()
        ui.waitUntil(10_000) { pending != null }
        assertEquals("尚未收录的食材", requested)
        assertEquals(requested, pending)
    }
}
