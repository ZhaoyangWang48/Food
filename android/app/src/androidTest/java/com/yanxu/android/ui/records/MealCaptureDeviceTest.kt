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
import com.yanxu.android.acceptanceEvidence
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
                var ready = false
                val until = android.os.SystemClock.elapsedRealtime() + 15000
                while (!ready && android.os.SystemClock.elapsedRealtime() < until) {
                    scenario.onActivity { activity ->
                        val matches = arrayListOf<android.view.View>()
                        activity.window.decorView.findViewsWithText(matches, "拍摄", android.view.View.FIND_VIEWS_WITH_TEXT)
                        val shutter = matches.filterIsInstance<Button>().singleOrNull()
                        ready = shutter?.isEnabled == true
                    }
                    if (!ready) Thread.sleep(100)
                }
                assertTrue("Camera preview never became ready", ready)
                acceptanceEvidence("camera-live-preview")
                scenario.onActivity { activity ->
                    val matches = arrayListOf<android.view.View>()
                    activity.window.decorView.findViewsWithText(matches, "拍摄", android.view.View.FIND_VIEWS_WITH_TEXT)
                    assertTrue(matches.filterIsInstance<Button>().single().performClick())
                }
                assertEquals(Activity.RESULT_OK, scenario.result.resultCode)
            }
            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, info)
            assertTrue("Capture must contain an image", info.outWidth > 0 && info.outHeight > 0)
            if (InstrumentationRegistry.getArguments().getString("acceptanceEvidence") == "true") {
                val folder = File(context.getExternalFilesDir(null), "acceptance-records").apply { mkdirs() }
                file.copyTo(File(folder, "camera-original.jpg"), overwrite = true)
            }
        } finally { file.delete() }
    }
}
