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
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.yanxu.android.theme.Theme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MealCameraCaptureTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun captureWaitsForConfirmationAndDeletesTheTemporaryFileAfterUpload() {
        val camera = renderCamera()
        ui.onNodeWithText("拍照").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("待上传的拍摄照片").fetchSemanticsNodes().isNotEmpty()
        }
        ui.runOnIdle { assertEquals(0, camera.uploads) }
        ui.onNodeWithText("确认上传").performClick()
        ui.runOnIdle {
            assertEquals(1, camera.uploads)
            assertNotEquals(camera.captureUri, camera.uploadUri)
            assertThrows(java.io.FileNotFoundException::class.java) {
                ui.activity.contentResolver.openInputStream(camera.captureUri!!)?.close()
            }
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
            ui.onAllNodesWithContentDescription("待上传的拍摄照片").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("放弃照片").assertIsEnabled().performClick()
        ui.runOnIdle { assertEquals(0, camera.uploads) }
        ui.onNodeWithText("照片预览").assertDoesNotExist()
    }

    @Test fun uploadCompletionClosesPreviewAfterStateRestoration() {
        val restoration = StateRestorationTester(ui)
        val camera = renderCamera(restoration)
        ui.runOnIdle { camera.completeImmediately = false }
        ui.onNodeWithText("拍照").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("待上传的拍摄照片").fetchSemanticsNodes().isNotEmpty()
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
            Theme {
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
        var captureUri: Uri? = null
        var uploadUri: Uri? = null
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?
            ) {
                val intent = contract.createIntent(ui.activity, input)
                assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
                val uri = intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)!!
                captureUri = uri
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
                    dispatchResult(requestCode, if (cancel) Activity.RESULT_CANCELED else Activity.RESULT_OK, Intent())
                }
            }
        }
    }
}
