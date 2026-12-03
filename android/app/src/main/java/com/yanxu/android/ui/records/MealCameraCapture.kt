package com.yanxu.android.ui.records

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.FarmButton
import com.yanxu.android.ui.components.Glyph
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    var importing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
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
            super.createIntent(context, input)
                .setAction(null) // The private capture screen requests camera permission after opening.
                .setClass(context, MealCaptureActivity::class.java)
    } }
    val camera = rememberLauncherForActivityResult(contract) { taken ->
        if (taken) awaitingCamera = false else discard()
    }
    val gallery = rememberLauncherForActivityResult(remember { LocalImagePicker() }) { uri ->
        if (uri != null) {
            launchError = null
            importing = true
            scope.launch {
                var draft: File? = null
                try {
                    captureName = withContext(Dispatchers.IO) {
                        directory.mkdirs()
                        val file = File.createTempFile("capture-", ".jpg", directory)
                        draft = file
                        context.copySelectedImage(uri, Uri.fromFile(file))
                        file.name
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    launchError = "无法读取所选照片，请换一张小于 32 MB 的图片"
                } finally {
                    if (captureName == null) draft?.delete()
                    importing = false
                }
            }
        }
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
            launchError = if (appearanceMode) "此设备没有可用的相机应用" else "此设备没有可用的相机应用，可以从相册选择照片"
        } catch (_: Exception) {
            discard()
            launchError = if (appearanceMode) "无法打开相机，请重试" else "无法打开相机，可以重试或从相册选择照片"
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
            previewError.value = "无法读取这张照片，请重新拍摄"
        }
    }

    val canChoosePhoto = enabled && !busy && !importing && captureName == null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (appearanceMode) {
            FarmButton("拍照看品相", onClick = ::takePhoto, enabled = canChoosePhoto, icon = Glyph.Camera)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmButton("拍照", ::takePhoto, Modifier.weight(1f), enabled = canChoosePhoto, icon = Glyph.Camera)
                FarmButton(
                    if (importing) "准备照片…" else "从相册选择",
                    modifier = Modifier.weight(1f),
                    primary = false,
                    enabled = canChoosePhoto,
                    icon = Glyph.Photo,
                    onClick = {
                        launchError = null
                        try {
                            gallery.launch(arrayOf("image/*"))
                        } catch (_: ActivityNotFoundException) {
                            launchError = "这台设备暂时无法打开相册，可以试试直接拍照"
                        }
                    },
                )
            }
        }
        launchError?.let { Text(it) }
    }

    if (preview != null) {
        val bitmap = bitmapState.value
        AlertDialog(
            onDismissRequest = { if (!busy && (bitmap != null || previewError.value != null)) discard() },
            containerColor = FarmColors.Surface,
            tonalElevation = 0.dp,
            title = { Text("照片预览") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (bitmap != null) {
                        Image(bitmap.asImageBitmap(), "待上传的照片", Modifier.fillMaxWidth().heightIn(max = 260.dp))
                        Text(if (appearanceMode) "点「开始 AI 分析」后，压缩照片会经宴序发送给视觉模型，照片不会加入餐后相册" else "确认后将照片保存到宴序，识图需要另行选择")
                    } else {
                        Text(previewError.value ?: "正在准备照片…")
                    }
                    if (attemptedUpload && uploadError != null) {
                        Text(uploadError)
                        if (!appearanceMode) Text("可返回照片记录查看是否已上传")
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

internal fun Context.copySelectedImage(source: Uri, destination: Uri) {
    requireNotNull(contentResolver.openInputStream(source)).use { input ->
        requireNotNull(contentResolver.openOutputStream(destination, "wt")).use { output ->
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= 32 * 1024 * 1024)
                output.write(buffer, 0, count)
            }
            require(total > 0)
        }
    }
}

internal class LocalImagePicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private val captureFileLock = Any()

internal fun prepareCapture(source: File, destination: File): Bitmap {
    if (destination.isFile) return requireNotNull(BitmapFactory.decodeFile(destination.path))
    val staging = File.createTempFile("encoding-", ".jpg", destination.parentFile)
    try {
        var prepared = if (Build.VERSION.SDK_INT >= 28) {
            decodeMealPhoto(ImageDecoder.createSource(source), 1600)
        } else {
            decodeLegacyMealPhoto(1600, source::inputStream)
        }
        try {
            // Android 14+ can retain an HDR gain map even on an sRGB base bitmap.
            if (Build.VERSION.SDK_INT >= 34 && prepared.hasGainmap()) prepared.gainmap = null
            var quality = 85
            while (true) {
                staging.outputStream().use { check(prepared.compress(Bitmap.CompressFormat.JPEG, quality, it)) }
                if (staging.length() <= 2L * 1024 * 1024) break
                if (quality > 40) quality -= 15
                else {
                    val smaller = Bitmap.createScaledBitmap(prepared, maxOf(1, prepared.width / 2), maxOf(1, prepared.height / 2), true)
                    check(smaller !== prepared)
                    prepared.recycle()
                    prepared = smaller
                    quality = 85
                }
            }
            synchronized(captureFileLock) {
                require(source.isFile)
                if (!destination.isFile) require(staging.renameTo(destination))
            }
            return prepared
        } catch (failure: Throwable) {
            prepared.recycle()
            throw failure
        }
    } finally {
        staging.delete()
    }
}

class MealCaptureProvider : FileProvider()
