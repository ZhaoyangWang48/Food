package com.yanxu.android.ui.records

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.yanxu.android.theme.FarmhouseTheme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class MealCameraCaptureTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun captureWaitsForConfirmationAndDeletesTheTemporaryFileAfterUpload() {
        val camera = renderCamera()
        ui.onNodeWithText("拍照").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("待上传的照片").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("确认后将照片保存到宴序，识图需要另行选择").assertIsDisplayed()
        ui.runOnIdle { assertEquals(0, camera.uploads) }
        ui.onNodeWithText("确认上传").performClick()
        ui.runOnIdle {
            assertEquals(1, camera.uploads)
            assertNotEquals(camera.sourceUri, camera.uploadUri)
            val directory = java.io.File(ui.activity.cacheDir, "meal-captures")
            assertFalse(java.io.File(directory, checkNotNull(camera.sourceUri?.lastPathSegment)).exists())
        }
    }

    @Test fun cameraCancellationAndPreviewDiscardNeverUpload() {
        val camera = renderCamera()
        camera.cancel = true
        ui.onNodeWithText("拍照").performClick()
        ui.runOnIdle {
            assertEquals(0, camera.uploads)
            camera.cancel = false
        }
        ui.onNodeWithText("拍照").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("待上传的照片").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("放弃照片").assertIsEnabled().performClick()
        ui.runOnIdle { assertEquals(0, camera.uploads) }
        ui.onNodeWithText("照片预览").assertDoesNotExist()
    }

    @Test fun galleryWaitsForPreviewAndUploadsOnlyTheCompressedCopy() {
        val camera = renderCamera()
        ui.onNodeWithText("从相册选择").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("待上传的照片").fetchSemanticsNodes().isNotEmpty()
        }
        ui.runOnIdle { assertEquals(0, camera.uploads) }
        ui.onNodeWithText("确认上传").performClick()
        ui.runOnIdle {
            assertEquals(1, camera.uploads)
            assertEquals(1, camera.acknowledgments)
        }
    }

    @Test fun integratedWebcamTakesAPhotoThatCanBeDiscarded() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("checkWebcam") == "true")
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val previousFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        ui.setContent { FarmhouseTheme {
            MealCameraCapture(true, false, null, null, {}) { fail("The webcam check must not upload") }
        } }
        ui.onNodeWithText("拍照").performClick()
        try {
            ui.waitUntil(12000) {
                val root = automation.rootInActiveWindow
                val controller = root?.packageName?.toString().orEmpty()
                if (controller.endsWith(".permissioncontroller")) {
                    val allow = root?.findAccessibilityNodeInfosByViewId("$controller:id/permission_allow_foreground_only_button")
                        ?.firstOrNull()
                        ?: listOf("在使用此应用时", "使用应用时", "While using the app")
                            .firstNotNullOfOrNull { root?.findAccessibilityNodeInfosByText(it)?.firstOrNull() }
                    allow?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                }
                root?.findAccessibilityNodeInfosByText("拍摄")
                    ?.any { it.text?.toString() == "拍摄" && it.isEnabled } == true
            }
            val shutter = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("拍摄")
                ?.firstOrNull { it.text?.toString() == "拍摄" && it.isEnabled }
            assertTrue(checkNotNull(shutter).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            ui.waitUntil(15000) {
                runCatching {
                    ui.onAllNodesWithContentDescription("待上传的照片").fetchSemanticsNodes().isNotEmpty()
                }.getOrDefault(false)
            }
            ui.onNodeWithText("放弃照片").performClick()
            ui.onNodeWithText("照片预览").assertDoesNotExist()
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            val root = automation.rootInActiveWindow
            val labels = listOf("拍摄", "相机", "摄像头", "照片", "图片").flatMap { query ->
                root?.findAccessibilityNodeInfosByText(query).orEmpty().map { "${it.text} (enabled=${it.isEnabled})" }
            }
            throw AssertionError("Preview did not open: ${root?.packageName} $labels", failure)
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = previousFlags }
            if (automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("拍摄")?.isNotEmpty() == true)
                automation.executeShellCommand("input keyevent BACK").close()
        }
    }

    @Test fun uploadCompletionClosesPreviewAfterStateRestoration() {
        val restoration = StateRestorationTester(ui)
        val camera = renderCamera(restoration)
        ui.runOnIdle { camera.completeImmediately = false }
        ui.onNodeWithText("拍照").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("待上传的照片").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("确认上传").performClick()
        restoration.emulateSavedInstanceStateRestore()
        ui.runOnIdle { camera.uploaded.value = camera.uploadUri }
        ui.onNodeWithText("照片预览").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(1, camera.uploads)
            assertEquals(1, camera.acknowledgments)
        }
    }

    private fun renderCamera(restoration: StateRestorationTester? = null): FakeCamera {
        val camera = FakeCamera()
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            FarmhouseTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides camera) {
                    MealCameraCapture(
                        enabled = true, busy = false, uploadError = null,
                        uploadedUri = camera.uploaded.value,
                        onUploadAcknowledged = { camera.acknowledgments++ },
                    ) { uri ->
                        camera.uploads++
                        camera.uploadUri = uri
                        ui.activity.contentResolver.openInputStream(uri)!!.use {
                            val bitmap = android.graphics.BitmapFactory.decodeStream(it)!!
                            assertEquals(800, bitmap.width)
                            assertEquals(1600, bitmap.height)
                            bitmap.recycle()
                        }
                        if (camera.completeImmediately) camera.uploaded.value = uri
                    }
                }
            }
        }
        if (restoration == null) ui.setContent(content) else restoration.setContent(content)
        return camera
    }

    private inner class FakeCamera : ActivityResultRegistryOwner {
        var cancel = false
        var uploads = 0
        var acknowledgments = 0
        var completeImmediately = true
        val uploaded = mutableStateOf<Uri?>(null)
        var sourceUri: Uri? = null
        var uploadUri: Uri? = null
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?
            ) {
                val intent = contract.createIntent(ui.activity, input)
                val fromCamera = contract is ActivityResultContracts.TakePicture
                val galleryFile = if (fromCamera) null else java.io.File.createTempFile("fake-gallery-", ".jpg", ui.activity.cacheDir)
                val uri = if (fromCamera) intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)!! else Uri.fromFile(galleryFile!!)
                sourceUri = uri
                if (!cancel) {
                    val bitmap = Bitmap.createBitmap(2000, 1000, Bitmap.Config.ARGB_8888)
                    ui.activity.contentResolver.openOutputStream(uri)!!.use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it))
                    }
                    bitmap.recycle()
                    ui.activity.contentResolver.openFileDescriptor(uri, "rw")!!.use {
                        android.media.ExifInterface(it.fileDescriptor).apply {
                            setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6")
                            saveAttributes()
                        }
                    }
                }
                ui.activity.window.decorView.post {
                    dispatchResult(requestCode, if (cancel) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                        Intent().apply { if (!fromCamera) data = uri })
                    galleryFile?.let { file -> ui.activity.window.decorView.postDelayed({ file.delete() }, 10000L) }
                }
            }
        }
    }
}
