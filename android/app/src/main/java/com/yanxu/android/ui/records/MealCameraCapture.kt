package com.yanxu.android.ui.records

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.yanxu.android.ui.components.FarmButton
import com.yanxu.android.ui.components.Glyph
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MealCameraCapture(
    enabled: Boolean,
    busy: Boolean,
    uploadError: String?,
    uploadedUri: Uri?,
    onUploadAcknowledged: () -> Unit,
    appearanceMode: Boolean = false,
    onUpload: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val directory = remember(context) { File(context.cacheDir, "meal-captures") }
    var captureName by rememberSaveable { mutableStateOf<String?>(null) }
    var awaitingCamera by rememberSaveable { mutableStateOf(false) }
    var launchError by rememberSaveable { mutableStateOf<String?>(null) }
    var attemptedUpload by rememberSaveable { mutableStateOf(false) }
    val preview = if (awaitingCamera) null else captureName
    val uploadUri = preview?.let { captureUri(context, File(directory, "upload-$it")) }
    val bitmapState = remember(preview) { mutableStateOf<Bitmap?>(null) }
    val previewError = remember(preview) { mutableStateOf<String?>(null) }

    fun discard() {
        captureName?.let { name ->
            synchronized(captureFileLock) {
                File(directory, name).delete()
                File(directory, "upload-$name").delete()
            }
        }
        captureName = null
        awaitingCamera = false
        attemptedUpload = false
    }

    val contract = remember { object : ActivityResultContracts.TakePicture() {
        override fun createIntent(context: Context, input: Uri) =
            super.createIntent(context, input).setClass(context, MealCaptureActivity::class.java)
    } }
    val camera = rememberLauncherForActivityResult(contract) { taken ->
        if (taken) awaitingCamera = false else discard()
    }
    fun takePhoto() {
        launchError = null
        try {
            directory.mkdirs()
            // Reclaim drafts left behind by process death or by leaving the screen.
            val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            directory.listFiles()?.filter { it.isFile && it.lastModified() < expiry }?.forEach { it.delete() }
            val file = File.createTempFile("capture-", ".jpg", directory)
            captureName = file.name
            awaitingCamera = true
            camera.launch(captureUri(context, file))
        } catch (_: ActivityNotFoundException) {
            discard()
            launchError = if (appearanceMode) "此设备没有可用的相机应用。" else "此设备没有可用的相机应用，可以从相册选择照片。"
        } catch (_: Exception) {
            discard()
            launchError = if (appearanceMode) "无法打开相机，请重试。" else "无法打开相机，可以重试或从相册选择照片。"
        }
    }

    LaunchedEffect(uploadedUri, uploadUri) {
        if (uploadedUri != null && uploadedUri == uploadUri) {
            discard()
            onUploadAcknowledged()
        }
    }

    LaunchedEffect(preview) {
        if (preview == null || uploadedUri == uploadUri) return@LaunchedEffect
        try {
            bitmapState.value = withContext(Dispatchers.IO) {
                prepareCapture(File(directory, preview), File(directory, "upload-$preview"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            previewError.value = "无法读取这张照片，请重新拍摄。"
        }
    }

    FarmButton(if (appearanceMode) "拍照看品相" else "拍照", onClick = ::takePhoto, enabled = enabled && !busy && captureName == null, icon = Glyph.Camera)
    launchError?.let { Text(it) }

    if (preview != null) {
        val bitmap = bitmapState.value
        AlertDialog(
            onDismissRequest = { if (!busy && (bitmap != null || previewError.value != null)) discard() },
            title = { Text("照片预览") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (bitmap != null) {
                        Image(bitmap.asImageBitmap(), "待上传的拍摄照片", Modifier.fillMaxWidth().heightIn(max = 260.dp))
                        Text(if (appearanceMode) "点「开始 AI 分析」后，压缩照片会经宴序发送给视觉模型。照片不会加入餐后相册。" else "确认后上传至当前连接的服务，上传后可选择分析照片。")
                    } else {
                        Text(previewError.value ?: "正在准备照片…")
                    }
                    if (attemptedUpload && uploadError != null) {
                        Text(uploadError)
                        if (!appearanceMode) Text("如果上传结果不确定，请放弃预览并刷新照片记录后再试。")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = enabled && !busy && bitmap != null, onClick = {
                    attemptedUpload = true
                    onUpload(requireNotNull(uploadUri))
                }) { Text(if (appearanceMode) { if (busy) "正在分析…" else "开始 AI 分析" } else if (busy) "正在上传…" else "确认上传") }
            },
            dismissButton = {
                val canDismiss = !busy && (bitmap != null || previewError.value != null)
                TextButton(enabled = canDismiss, onClick = ::discard) { Text(if (appearanceMode) "放弃／重拍" else "放弃照片") }
            }
        )
    }
}

private fun captureUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.meal-captures", file)

private val captureFileLock = Any()

private fun prepareCapture(source: File, destination: File): Bitmap {
    if (destination.isFile) return requireNotNull(BitmapFactory.decodeFile(destination.path))
    val maxSide = 1600
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(source.path, bounds)
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    require(longest > 0)
    var sample = 1
    while (longest / (sample * 2) >= maxSide) sample *= 2
    val bitmap = requireNotNull(BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply {
        inSampleSize = sample
    }))
    val orientation = ExifInterface(source.path).getAttributeInt(
        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
    )
    val rotation = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSVERSE -> 90f
        ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f
        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSPOSE -> 270f
        else -> 0f
    }
    val mirrored = orientation in setOf(
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL, ExifInterface.ORIENTATION_FLIP_VERTICAL,
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE
    )
    val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
    val matrix = Matrix().apply {
        setScale(if (mirrored) -scale else scale, scale)
        postRotate(rotation)
    }
    val prepared = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (prepared !== bitmap) bitmap.recycle()
    val staging = File.createTempFile("encoding-", ".jpg", destination.parentFile)
    try {
        for (quality in listOf(85, 70, 55, 40)) {
            staging.outputStream().use { require(prepared.compress(Bitmap.CompressFormat.JPEG, quality, it)) }
            if (staging.length() <= 2 * 1024 * 1024) break
        }
        require(staging.length() <= 2 * 1024 * 1024) { "照片超过 2 MB，请重新拍摄。" }
        synchronized(captureFileLock) {
            require(source.isFile)
            if (!destination.isFile) require(staging.renameTo(destination))
        }
    } finally {
        staging.delete()
    }
    return prepared
}

class MealCaptureProvider : FileProvider()
