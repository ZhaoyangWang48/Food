package com.yanxu.android

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.yanxu.android.ui.components.PixelAsset
import com.yanxu.android.ui.components.RecipePhoto
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.PixelAssetRegistry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Offline component test only. Does not create a repository or launch the business Activity. */
class PixelAssetComponentTest {
    @get:Rule val compose=createComposeRule()
    @Test fun reusedSlotClearsPreviousBitmapForUnknownIdentity(){
        val key=mutableStateOf<String?>("dish.tomato_egg")
        compose.setContent{PixelAsset(key.value,"current:"+key.value,Modifier.size(96.dp)){Text("explicit fallback")}}
        compose.waitUntil(10_000){compose.onAllNodesWithContentDescription("current:dish.tomato_egg").fetchSemanticsNodes().isNotEmpty()}
        compose.runOnIdle{key.value="dish.missing"}
        compose.onNodeWithContentDescription("current:dish.tomato_egg").assertDoesNotExist()
        compose.onNodeWithText("explicit fallback").assertIsDisplayed()
        compose.runOnIdle{key.value=null}
        compose.onNodeWithText("explicit fallback").assertIsDisplayed()
    }
    @Test fun unknownIdentityFallsBackWithoutCrashing(){
        compose.setContent{PixelAsset("not.registered","unknown",Modifier.size(64.dp)){Text("safe fallback")}}
        compose.onNodeWithText("safe fallback").assertIsDisplayed()
        compose.onNodeWithContentDescription("unknown").assertDoesNotExist()
    }
    @Test fun everyPackagedPixelAssetDecodesAt48_64_96(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val pixels=context.assets.list("pixel_v1").orEmpty().filter{it.endsWith(".png")}.map{it.removeSuffix(".png")}
        assertTrue("The preview APK must contain pixel assets",pixels.isNotEmpty())
        val keys=(pixels + PixelAssetRegistry.labels.keys).distinct().sorted()
        keys.forEach { key ->
            val path = requireNotNull(PixelAssetRegistry.path(key)) { "Unregistered sprite $key" }
            context.assets.open(path).use { assertTrue("Empty sprite $path", it.read() != -1) }
        }
        val selected=mutableStateOf(keys.first())
        val side=mutableStateOf(48)
        compose.setContent{PixelAsset(selected.value,"decoded:"+selected.value,Modifier.size(side.value.dp)){Text("decode fallback")}}
        keys.forEach{key->listOf(48,64,96).forEach{size->
            compose.runOnIdle{selected.value=key;side.value=size}
            compose.waitUntil(10_000){compose.onAllNodesWithContentDescription("decoded:$key").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("decoded:$key").assertIsDisplayed()
            compose.onNodeWithText("decode fallback").assertDoesNotExist()
        }}
    }

    @Test fun recipeCoverUsesDedicatedPixelArtAndFallsBackToPlatedArt() {
        val name = mutableStateOf("蒜蓉西兰花")
        compose.setContent { RecipePhoto(name.value, Modifier.size(96.dp), assetKey = "ingredient.tomato") }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("蒜蓉西兰花").fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { name.value = "自定义蒜蓉西兰花拼盘" }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("自定义蒜蓉西兰花拼盘 · 摆盘示意").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("蒜蓉西兰花").assertDoesNotExist()
        compose.onNodeWithContentDescription("自定义蒜蓉西兰花拼盘 · 摆盘示意").assertIsDisplayed()
    }

    @Test fun formerlyPhotographicCoversEachShowDedicatedRecipeArt() {
        val recipes = listOf(
            "蛋炒饭", "酸辣土豆丝", "家常豆腐", "烤鸡腿", "土豆炖牛肉", "香煎鸡胸肉", "蒜蓉西兰花", "虾仁滑蛋",
            "香煎三文鱼", "蒸蛋羹", "青椒肉丝", "凉拌豆腐", "洋葱炒鸡蛋", "蒜蓉粉丝蒸虾", "红烧鸡翅",
        )
        val name = mutableStateOf(recipes.first())
        compose.setContent { RecipePhoto(name.value, Modifier.size(96.dp), trimTransparent = true) }
        for (recipe in recipes) {
            compose.runOnIdle { name.value = recipe }
            compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(recipe).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription(recipe).assertIsDisplayed()
        }
    }

    @Test fun ticketUsesTheStableDishArtEvenWithAnUnrecognizedDisplayName() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun ticket(key: String): android.graphics.Bitmap {
            val document = org.json.JSONObject("""{
                "templateVersion":1,
                "source":{"assetVersion":"ticket_v1","title":"家常晚饭","occasion":"家宴","people":[],
                    "dishes":[{"id":1,"name":"松软蒸蛋","assetKey":"$key"}]},
                "options":{"people":[],"namedPeople":[],"dishes":[1],"date":"2026-12-02","stamp":"一起吃饭"}
            }""")
            return com.yanxu.android.ui.records.TicketRenderer.render(context, document).bitmap
        }
        val served = ticket("dish.steamed_egg")
        val coveredPlate = ticket("dish.plate")
        try {
            assertTrue("Registered artwork must replace the generic covered plate", !served.sameAs(coveredPlate))
        } finally {
            served.recycle()
            coveredPlate.recycle()
        }
    }

}
