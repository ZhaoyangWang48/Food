package com.yanxu.android.ui.records

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest

object TicketExport {
    private val exportName = Regex("""yanxu-\d+-v\d+(?:-[a-f0-9]+)?\.(?:png|tmp)""")
    private val contentHashSuffix = Regex("""-[a-f0-9]{64}\.png$""")

    @Synchronized
    fun file(context: Context, mealId: Long, revision: Long, bitmap: Bitmap): File {
        val dir = File(context.cacheDir, "meal-tickets")
        check(dir.isDirectory || dir.mkdirs()) { "无法创建饭票图片目录" }
        val expiry = System.currentTimeMillis() - 7 * 86_400_000L
        dir.listFiles()?.filter { it.isFile && it.lastModified() < expiry && exportName.matches(it.name) }
            ?.forEach { it.delete() }
        val temporary = File.createTempFile("yanxu-$mealId-v$revision-", ".tmp", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestOutputStream(temporary.outputStream(), digest).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "生成饭票图片失败" }
            }
            // Repeated shares reuse their PNG. A changed image always gets its own grantable URI.
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val target = File(dir, "yanxu-$mealId-v$revision-$hash.png")
            if (target.isFile) {
                target.setLastModified(System.currentTimeMillis())
            } else {
                check(temporary.renameTo(target) || target.isFile) { "保存饭票图片失败" }
            }
            return target
        } finally {
            temporary.delete()
        }
    }

    @Suppress("DEPRECATION")
    fun save(context: Context, file: File): Uri {
        val displayName = file.name.replace(contentHashSuffix, ".png")
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/宴序")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "宴序")
                check(dir.isDirectory || dir.mkdirs()) { "无法创建相册目录" }
                put(MediaStore.Images.Media.DATA, File(dir, "${System.currentTimeMillis()}-$displayName").absolutePath)
            }
        }
        val resolver = context.contentResolver
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values) ?: error("无法创建相册图片")
        try {
            resolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
                ?: error("无法写入相册")
            if (Build.VERSION.SDK_INT >= 29) {
                val published = resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                check(published == 1) { "无法将饭票图片存入相册，请重试" }
            }
            return uri
        } catch (failure: Exception) {
            runCatching { resolver.delete(uri, null, null) }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    fun share(context: Context, file: File) {
        val displayName = file.name.replace(contentHashSuffix, ".png")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.meal-tickets", file, displayName)
        shareMealImages(context, listOf(uri), "image/png", "分享饭票")
    }
}

internal fun shareMealImages(context: Context, uris: List<Uri>, mimeType: String, title: String) {
    require(uris.isNotEmpty() && uris.all { it.scheme == ContentResolver.SCHEME_CONTENT }) { "请先生成要分享的图片" }
    val clip = ClipData(title, arrayOf(mimeType), ClipData.Item(uris.first()))
    uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
    val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = mimeType
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        clipData = clip
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val unavailable = "当前设备没有可用的分享应用，可先将图片存入相册"
    check(send.resolveActivity(context.packageManager) != null) { unavailable }
    val chooser = Intent.createChooser(send, title).apply {
        clipData = clip
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(chooser)
    } catch (error: ActivityNotFoundException) {
        throw IllegalStateException(unavailable, error)
    }
}
