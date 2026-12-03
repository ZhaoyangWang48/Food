package com.yanxu.android.ui.records

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.OperationApplicationException
import android.content.pm.PackageManager
import android.database.SQLException
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.RemoteException
import android.provider.MediaStore
import android.util.LruCache
import androidx.core.content.FileProvider
import com.yanxu.android.data.ApiEndpoint
import com.yanxu.android.data.ApiException
import com.yanxu.android.data.LocalApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.UUID

/** The caller owns each returned bitmap. Only encoded meal photos are cached, in memory. */
internal class JournalPhotos(val context: Context, val mealId: Long) {
    private data class PhotoKey(val account: String, val id: Long)

    private class BytesCache(limit: Int) : LruCache<PhotoKey, ByteArray>(limit) {
        override fun sizeOf(key: PhotoKey, value: ByteArray): Int = value.size
    }

    private val thumbnails = BytesCache(2 * 1024 * 1024)
    private val originals = BytesCache(8 * 1024 * 1024)
    private val downloads = Array(4) { Mutex() }
    private val decoders = Semaphore(2)
    private val localSizeLimit = 32L * 1024 * 1024

    suspend fun bitmap(key: String, edge: Int, thumbnail: Boolean): Bitmap {
        require(edge > 0) { "照片尺寸无效" }
        val target = edge.coerceAtMost(2048)
        var result: Bitmap? = null
        try {
            return withContext(Dispatchers.IO) {
                decoders.withPermit {
                    val image = if (key.startsWith("meal:")) {
                        val photoId = key.removePrefix("meal:").toLongOrNull()
                        require(mealId > 0 && photoId != null && photoId > 0) { "本餐照片编号无效" }
                        val bytes = mealBytes(photoId, thumbnail)
                        if (Build.VERSION.SDK_INT >= 28) {
                            decodeMealPhoto(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), target)
                        } else {
                            decodeLegacyMealPhoto(target) { bytes.inputStream() }
                        }
                    } else {
                        pickedBitmap(Uri.parse(key), target)
                    }
                    result = image
                    image
                }
            }
        } catch (failure: Throwable) {
            // withContext can be cancelled while delivering a successfully decoded bitmap.
            result?.recycle()
            throw when (failure) {
                is ApiException -> IllegalStateException(when (failure.status) {
                    401, 403 -> "没有读取本餐照片的权限，请重新登录后重试"
                    404, 410 -> "这张本餐照片已移除，请重新选择"
                    409, 423, 425 -> "本餐照片正在准备中，请稍后重试"
                    else -> "本餐照片暂时无法读取，请稍后重试"
                }, failure)
                is SecurityException -> IllegalStateException("照片读取权限已失效，请重新选择照片", failure)
                is FileNotFoundException -> IllegalStateException("照片已移除或尚未就绪，请重新选择", failure)
                is IOException -> IllegalStateException("照片暂时无法读取，请确认照片可用后重试", failure)
                is OutOfMemoryError -> IllegalStateException("可用内存不足，请选择较小的照片后重试", failure)
                else -> failure
            }
        }
    }

    private suspend fun mealBytes(id: Long, thumbnail: Boolean): ByteArray {
        val key = PhotoKey(ApiEndpoint.scopedName("journal-photos"), id)
        val cache = if (thumbnail) thumbnails else originals
        val download = downloads[Math.floorMod(id.hashCode(), downloads.size)]
        return cache.get(key) ?: download.withLock {
            cache.get(key) ?: LocalApi.photoBytes(mealId, id, thumbnail).also {
                check(it.isNotEmpty()) { "本餐照片正在准备中，请稍后重试" }
                cache.put(key, it)
            }
        }
    }

    private fun pickedBitmap(uri: Uri, edge: Int): Bitmap {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank()) {
            "请从系统照片选择器重新选择照片"
        }
        val resolver = context.contentResolver
        val type = resolver.getType(uri)
        require(type == null || type.startsWith("image/", true) || type == "application/octet-stream") {
            "所选文件不是图片，请重新选择"
        }
        val mediaImage = uri.authority == MediaStore.AUTHORITY && uri.pathSegments.takeLast(3).let {
            it.size == 3 && it[0] == "images" && it[1] == "media" && it[2].toLongOrNull() != null
        }
        if (Build.VERSION.SDK_INT >= 29 && mediaImage) {
            val pending = MediaStore.Images.Media.IS_PENDING
            resolver.query(uri, arrayOf(pending), null, null, null)?.use {
                val column = it.getColumnIndex(pending)
                check(!it.moveToFirst() || column < 0 || it.getInt(column) == 0) { "照片正在写入相册，请稍后重试" }
            }
        }
        val length = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: error("无法打开所选照片，请重新选择")
        check(length != 0L) { "照片尚未准备好，请稍后重试" }
        require(length <= localSizeLimit) { "所选照片超过 32 MB，请选择较小的图片" }
        return if (Build.VERSION.SDK_INT >= 28 && length > 0L) {
            decodeMealPhoto(ImageDecoder.createSource(resolver, uri), edge)
        } else {
            decodeLegacyMealPhoto(edge) {
                val input = resolver.openInputStream(uri) ?: error("无法打开所选照片，请重新选择")
                if (length < 0L) limitedStream(input) else input
            }
        }
    }

    // Document providers may return a pipe of unknown length. Keep those inputs streaming and bounded.
    private fun limitedStream(source: InputStream): InputStream = object : FilterInputStream(source) {
        private var consumed = 0L
        private fun count(n: Long) {
            consumed += n.coerceAtLeast(0L)
            require(consumed <= localSizeLimit) { "所选照片超过 32 MB，请选择较小的图片" }
        }
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
            super.read(bytes, offset, length).also { count(it.toLong()) }
        override fun skip(n: Long): Long = super.skip(n).also(::count)
    }
}

internal object JournalFiles {
    private const val CACHE_DIRECTORY = "meal-journals"
    private const val ALBUM = "宴序"
    private const val DAY = 86_400_000L
    private const val CACHE_BYTES = 64L * 1024 * 1024
    private val shareName = Regex("""宴序手账-\d{4}-\d{2}-\d{2}-[0-9a-f-]{36}-(?:长图|\d+)\.jpg""")
    private val exportLock = Mutex()

    /** Each render supplies a fresh bitmap. Encode and release it before requesting the next chapter. */
    suspend fun export(
        context: Context,
        sections: List<JournalSection>,
        separate: Boolean,
        saveToAlbum: Boolean,
        render: suspend (List<JournalSection>) -> Bitmap,
    ): List<Uri> {
        val selected = sections.distinct()
        require(selected.isNotEmpty()) { "请先选择要导出的章节" }
        val files = mutableListOf<File>()
        val albumRows = mutableListOf<Uri>()
        val resolver = context.contentResolver
        try {
            return withContext(Dispatchers.IO) {
                exportLock.withLock {
                    val legacyAlbum = saveToAlbum && Build.VERSION.SDK_INT < 29
                    if (legacyAlbum) {
                        check(context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                            "保存到相册需要存储权限，请允许后重试"
                        }
                    }
                    @Suppress("DEPRECATION")
                    val directory = when {
                        !saveToAlbum -> File(context.cacheDir, CACHE_DIRECTORY)
                        legacyAlbum -> File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM)
                        else -> null
                    }
                    if (directory != null) {
                        check(directory.isDirectory || directory.mkdirs()) { "无法创建手账图片目录" }
                        if (!saveToAlbum) trimShares(directory, emptyList())
                    }
                    val prefix = "宴序手账-${LocalDate.now()}-${UUID.randomUUID()}"
                    val groups = if (separate) selected.map { listOf(it) } else listOf(selected)
                    for ((index, group) in groups.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val name = "$prefix-${if (separate) (index + 1).toString() else "长图"}.jpg"
                        val bitmap = render(group)
                        try {
                            currentCoroutineContext().ensureActive()
                            val file = directory?.let {
                                File(it, name).also { target ->
                                    check(target.createNewFile()) { "手账文件名冲突，请重试" }
                                    files += target
                                }
                            }
                            val output = if (saveToAlbum) {
                                val uri = createAlbumRow(resolver, name, file)
                                albumRows += uri
                                resolver.openOutputStream(uri, "w") ?: error("无法打开相册图片")
                            } else {
                                requireNotNull(file).outputStream()
                            }
                            output.use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) { "手账图片编码失败" } }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    if (saveToAlbum) {
                        if (Build.VERSION.SDK_INT >= 29) {
                            val publish = albumRows.map { uri ->
                                ContentProviderOperation.newUpdate(uri)
                                    .withValue(MediaStore.Images.Media.IS_PENDING, 0).withExpectedCount(1).build()
                            }
                            resolver.applyBatch(MediaStore.AUTHORITY, ArrayList(publish))
                        }
                        albumRows.toList()
                    } else {
                        trimShares(requireNotNull(directory), files)
                        files.map { FileProvider.getUriForFile(context, "${context.packageName}.meal-tickets", it) }
                    }
                }.also { currentCoroutineContext().ensureActive() }
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) {
                albumRows.asReversed().forEach { uri ->
                    runCatching { resolver.delete(uri, null, null) }.onFailure(failure::addSuppressed)
                }
                files.forEach { file ->
                    runCatching { check(!file.exists() || file.delete()) { "未能清理手账图片" } }.onFailure(failure::addSuppressed)
                }
            }
            throw when (failure) {
                is CancellationException -> failure
                is SecurityException -> IllegalStateException("写入手账图片的权限已失效，请重新授权", failure)
                is IOException, is SQLException, is OperationApplicationException, is RemoteException ->
                    IllegalStateException("手账图片写入失败，请检查存储空间后重试", failure)
                is OutOfMemoryError -> IllegalStateException("可用内存不足，请按章节导出后重试", failure)
                else -> failure
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createAlbumRow(resolver: ContentResolver, name: String, legacyFile: File?): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                put(MediaStore.Images.Media.DATA, requireNotNull(legacyFile).absolutePath)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        return resolver.insert(collection, values) ?: error("无法创建相册图片")
    }

    private fun trimShares(directory: File, current: List<File>) {
        val files = directory.listFiles()?.filter { it.isFile && shareName.matches(it.name) } ?: error("无法读取手账缓存")
        val now = System.currentTimeMillis()
        var bytes = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (file in current) continue
            val age = now - file.lastModified()
            if (age > 7 * DAY || (bytes > CACHE_BYTES && age > DAY / 24)) {
                val size = file.length()
                if (file.delete()) bytes -= size
            }
        }
        check(bytes <= CACHE_BYTES) { "最近分享的手账暂占缓存，请先保存到相册或稍后重试分享" }
    }

    fun share(context: Context, uris: List<Uri>) {
        shareMealImages(context, uris, "image/jpeg", "分享餐食手账")
    }
}
