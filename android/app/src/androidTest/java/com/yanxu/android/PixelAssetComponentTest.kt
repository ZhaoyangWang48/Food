package com.yanxu.android

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.yanxu.android.ui.components.PixelAsset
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
        val keys=context.assets.list("pixel_v1").orEmpty().filter{it.endsWith(".png")}.map{it.removeSuffix(".png")}.sorted()
        assertTrue("The preview APK must contain pixel assets",keys.isNotEmpty())
        assertTrue("Every packaged asset must resolve through the public asset registry",keys.all{PixelAssetRegistry.path(it)!=null})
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

}
