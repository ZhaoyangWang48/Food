package com.yanxu.android.ui.records

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.widget.Button
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class MealCaptureDeviceTest {
    @Test fun shutterWritesDecodablePhotoToThePreviewUri() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        val dir = File(context.cacheDir, "meal-captures").apply { mkdirs() }
        val file = File.createTempFile("device-", ".jpg", dir)
        val output = FileProvider.getUriForFile(context, "${context.packageName}.meal-captures", file)
        val intent = Intent(context, MealCaptureActivity::class.java).putExtra(MediaStore.EXTRA_OUTPUT, output)
        try {
            ActivityScenario.launchActivityForResult<MealCaptureActivity>(intent).use { scenario ->
                var clicked = false
                val until = android.os.SystemClock.elapsedRealtime() + 15000
                while (!clicked && android.os.SystemClock.elapsedRealtime() < until) {
                    scenario.onActivity { activity ->
                        val matches = arrayListOf<android.view.View>()
                        activity.window.decorView.findViewsWithText(matches, "拍摄", android.view.View.FIND_VIEWS_WITH_TEXT)
                        val shutter = matches.filterIsInstance<Button>().singleOrNull()
                        if (shutter?.isEnabled == true) clicked = shutter.performClick()
                    }
                    if (!clicked) Thread.sleep(100)
                }
                assertTrue("Camera preview never became ready", clicked)
                assertEquals(Activity.RESULT_OK, scenario.result.resultCode)
            }
            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, info)
            assertTrue("Capture must contain an image", info.outWidth > 0 && info.outHeight > 0)
        } finally { file.delete() }
    }
}
