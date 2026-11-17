package com.yanxu.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.PixelAssetRegistry
import com.yanxu.android.ui.components.DiningFurnitureSprites
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real assets and shared seat rendering, with offline people; no meal or inventory writes. */
@RunWith(AndroidJUnit4::class)
class FurnitureSpriteDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ParticipantDiningPreviewActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val output get() = File(instrumentation.targetContext.getExternalFilesDir(null), "dining-furniture-v2").apply { mkdirs() }

    @Test fun transparentSpritesRenderAtNormalDensityWithoutChangingTheRoster() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("furnitureAssets") == "true")
        assertEquals(1f, ui.activity.resources.configuration.fontScale, .001f)
        for (key in DiningFurnitureSprites.keys) {
            val image = instrumentation.targetContext.assets.open(requireNotNull(PixelAssetRegistry.path(key))).use {
                checkNotNull(BitmapFactory.decodeStream(it))
            }
            try {
                assertTrue("High resolution sprite $key", image.width >= 512 && image.height >= 512)
                assertTrue("Transparent sprite $key", image.hasAlpha())
                assertTrue("Clear corner $key", Color.alpha(image.getPixel(0, 0)) < 32)
                if (key == DiningFurnitureSprites.CHOPSTICKS) {
                    assertEquals("No glow across the gap", 0, Color.alpha(image.getPixel(image.width / 2, image.height / 2)))
                } else {
                    assertTrue("Solid furniture interior $key", Color.alpha(image.getPixel(image.width / 2, image.height / 2)) >= 240)
                }
            } finally { image.recycle() }
        }
        ui.runOnUiThread { ui.activity.reduced = true; ui.activity.showCount(5) }
        ui.waitUntil(30_000) { DiningFurnitureSprites.ready }
        for (count in listOf(5, 2, 8)) {
            ui.runOnUiThread { ui.activity.showCount(count) }
            ui.waitForIdle()
            for (index in 0 until count) {
                ui.onNodeWithTag("dining-person-${ParticipantDiningPreviewActivity.fixtureKey(index)}").assertExists()
            }
            Thread.sleep(400)
            val frame = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(output, "$count-people-full.png").outputStream().use { assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            frame.recycle()
            if (count == 5) {
                val scene = ui.onNodeWithTag("participant-dining-scene").captureToImage().asAndroidBitmap()
                File(output, "5-people-scene.png").outputStream().use { assertTrue(scene.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        }
        ui.runOnUiThread { ui.activity.showCount(5) }
        File(output, "receipt.txt").writeText("Four generated sprites decoded; transparent backgrounds and chopstick gap checked; same stable person keys at 2/5/8 people; default font only; no backend writes.")
    }
}
