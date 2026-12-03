package com.yanxu.android.ui.records

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.TicketShareReceiver
import com.yanxu.android.theme.FarmColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class JournalFilesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sections = listOf(JournalSection.COVER, JournalSection.PHOTOS)

    @Suppress("DEPRECATION")
    private fun checkShare(mime: String, files: List<Uri>, launch: (ContextWrapper) -> Unit): Intent {
        val receiver = object : ContextWrapper(context) {
            lateinit var chooser: Intent
            override fun startActivity(intent: Intent) { chooser = intent }
        }
        launch(receiver)
        val outer = receiver.chooser
        assertEquals(Intent.ACTION_CHOOSER, outer.action)
        assertTrue(outer.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val send = requireNotNull(outer.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(mime, send.type)
        for (intent in listOf(send, outer)) {
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val clip = requireNotNull(intent.clipData)
            assertEquals(1, clip.description.mimeTypeCount)
            assertEquals(mime, clip.description.getMimeType(0))
            assertEquals(files, (0 until clip.itemCount).map { clip.getItemAt(it).uri })
        }
        return send
    }

    @Test fun pickedPhotoUsesUprightPixelsWithoutSharingSourceMetadata() = runBlocking {
        val directory = File(context.cacheDir, "meal-captures").apply { mkdirs() }
        val source = File.createTempFile("journal-source-", ".jpg", directory)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.meal-captures", source)
        var exported: List<Uri> = emptyList()
        try {
            val original = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
            try {
                source.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            } finally {
                original.recycle()
            }
            ExifInterface(source.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                setAttribute(ExifInterface.TAG_MAKE, "fixture-private-camera")
                saveAttributes()
            }
            val photos = JournalPhotos(context, 9)
            val thumbnail = photos.bitmap(uri.toString(), 75, thumbnail = true)
            try {
                assertEquals(50, thumbnail.width)
                assertEquals(75, thumbnail.height)
            } finally {
                thumbnail.recycle()
            }
            exported = JournalFiles.export(context, sections, separate = false, saveToAlbum = false) { chosen ->
                assertEquals(sections, chosen)
                photos.bitmap(uri.toString(), 150, thumbnail = false)
            }
            val result = exported.single()
            assertNotEquals(uri, result)
            context.contentResolver.openInputStream(result)!!.use {
                val decoded = BitmapFactory.decodeStream(it)!!
                try {
                    assertEquals(100, decoded.width)
                    assertEquals(150, decoded.height)
                } finally {
                    decoded.recycle()
                }
            }
            context.contentResolver.openInputStream(result)!!.use {
                assertNull(ExifInterface(it).getAttribute(ExifInterface.TAG_MAKE))
            }
            assertEquals("fixture-private-camera", ExifInterface(source.path).getAttribute(ExifInterface.TAG_MAKE))
        } finally {
            exported.forEach { context.contentResolver.delete(it, null, null) }
            source.delete()
        }
    }

    @Suppress("DEPRECATION")
    @Test fun sharesOnlyTheRenderedChaptersInOrderWithReadGrants() = runBlocking {
        val rendered = mutableListOf<List<JournalSection>>()
        var previous: Bitmap? = null
        val outputs = JournalFiles.export(context, sections, separate = true, saveToAlbum = false) {
            previous?.let { bitmap -> assertTrue(bitmap.isRecycled) }
            rendered += it
            Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888).also { bitmap -> previous = bitmap }
        }
        try {
            assertTrue(requireNotNull(previous).isRecycled)
            assertEquals(sections.map { listOf(it) }, rendered)
            assertEquals(2, outputs.distinct().size)
            fun shared(files: List<Uri>) = checkShare("image/jpeg", files) { JournalFiles.share(it, files) }
            val multi = shared(outputs)
            assertEquals(Intent.ACTION_SEND_MULTIPLE, multi.action)
            assertEquals("image/jpeg", multi.type)
            assertEquals(outputs, multi.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
            val single = shared(listOf(outputs.last()))
            assertEquals(Intent.ACTION_SEND, single.action)
            assertEquals(outputs.last(), single.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals(1, single.clipData!!.itemCount)
        } finally {
            outputs.forEach { context.contentResolver.delete(it, null, null) }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun ticketsShareTheRenderedPngFromANonActivityAndExplainAnUnavailableChooser() {
        val bitmap = Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888)
        val file = try { TicketExport.file(context, 91, 2, bitmap) } finally { bitmap.recycle() }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.meal-tickets", file, "yanxu-91-v2.png")
            val send = checkShare("image/png", listOf(uri)) { TicketExport.share(it, file) }
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals(uri, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals("image/png", context.contentResolver.getType(uri))
            val unavailable = object : ContextWrapper(context) {
                override fun startActivity(intent: Intent) { throw ActivityNotFoundException() }
            }
            val failure = runCatching { TicketExport.share(unavailable, file) }.exceptionOrNull()
            assertTrue(failure is IllegalStateException && failure.message.orEmpty().contains("没有可用的分享应用"))
        } finally {
            file.delete()
        }
    }

    @Test fun exportingTheSameTicketRevisionAgainPreservesTheGrantedFile() {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val files = mutableListOf<File>()
        try {
            bitmap.eraseColor(android.graphics.Color.RED)
            files += TicketExport.file(context, 91, 2, bitmap)
            val first = files.first().readBytes()
            assertEquals(files.first(), TicketExport.file(context, 91, 2, bitmap))
            bitmap.eraseColor(android.graphics.Color.BLUE)
            files += TicketExport.file(context, 91, 2, bitmap)
            assertNotEquals(files.first(), files.last())
            assertArrayEquals(first, files.first().readBytes())
        } finally {
            bitmap.recycle()
            files.forEach { it.delete() }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun aSeparateAppReadsEverySharedJpegAndPngWithOnlyReadAccess() = runBlocking {
        val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
        fun verify(uris: List<Uri>, share: (ContextWrapper) -> Unit) {
            val hashes = uris.map { uri ->
                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes), Base64.NO_WRAP)
            }
            val replies = ArrayBlockingQueue<ActivityResult>(1)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val launcher = activity.activityResultRegistry.register("verify-image-grants",
                        ActivityResultContracts.StartActivityForResult()) { replies.offer(it) }
                    share(object : ContextWrapper(activity) {
                        override fun startActivity(intent: Intent) {
                            // Select the test APK deterministically, forwarding the production share and its original grants.
                            val send = requireNotNull(intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                            send.setClassName(testPackage, TicketShareReceiver::class.java.name)
                            launcher.launch(send.putExtra(TicketShareReceiver.EXTRA_VERIFY, true))
                        }
                    })
                }
                val reply = requireNotNull(replies.poll(10, TimeUnit.SECONDS)) { "接收应用没有返回读取结果" }
                assertEquals(reply.data?.getStringExtra(Intent.EXTRA_TEXT), Activity.RESULT_OK, reply.resultCode)
                val data = requireNotNull(reply.data)
                assertNotEquals(android.os.Process.myUid(), data.getIntExtra(TicketShareReceiver.EXTRA_UID, -1))
                assertEquals(hashes, data.getStringArrayListExtra(TicketShareReceiver.EXTRA_HASHES))
            }
        }
        val outputs = JournalFiles.export(context, sections, separate = true, saveToAlbum = false) { chapter ->
            Bitmap.createBitmap(72, 48, Bitmap.Config.ARGB_8888).apply {
                eraseColor(if (chapter.single() == JournalSection.COVER) android.graphics.Color.RED else android.graphics.Color.BLUE)
            }
        }
        try {
            verify(outputs) { JournalFiles.share(it, outputs) }
            val bitmap = Bitmap.createBitmap(48, 72, Bitmap.Config.ARGB_8888)
            val file = try { TicketExport.file(context, 91, 2, bitmap) } finally { bitmap.recycle() }
            try {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.meal-tickets", file)
                verify(listOf(uri)) { TicketExport.share(it, file) }
            } finally {
                file.delete()
            }
        } finally {
            outputs.forEach { context.contentResolver.delete(it, null, null) }
        }
    }

    @Test fun longJournalJoinsThePaperWhileSeparateChapterHasItsOwnFrame() = runBlocking {
        val journal = MealJournal(
            "春日家宴", "家常便饭", "2026年11月30日", 2, "25 分钟",
            listOf(JournalDish("蒸蛋羹", null, "2")), emptyList(),
            JournalNutrition("按菜单估算", null, null, null, null, ""), emptyList(),
        )
        val chosen = listOf(JournalSection.COVER, JournalSection.TABLE)
        val heights = chosen.map { JournalRenderer.height(context, journal, listOf(it), 0, false) }
        val image = JournalRenderer.render(context, journal, chosen, emptyList(), null, JournalRenderer.DESIGN_WIDTH) { _, _ ->
            error("像素餐桌不读取用户照片")
        }
        val chapter = JournalRenderer.render(context, journal, listOf(JournalSection.TABLE), emptyList(), null, JournalRenderer.DESIGN_WIDTH) { _, _ ->
            error("像素餐桌不读取用户照片")
        }
        try {
            assertEquals(heights.sum(), image.height)
            for (top in listOf(0, heights.first())) {
                assertEquals(FarmColors.Paper.toArgb(), image.getPixel(0, top + 48))
                assertEquals(FarmColors.Surface.toArgb(), image.getPixel(43, top + 48))
            }
            val join = heights.first()
            assertEquals(FarmColors.Surface.toArgb(), image.getPixel(120, join - 1))
            assertEquals(FarmColors.Surface.toArgb(), image.getPixel(120, join))
            assertEquals(FarmColors.Paper.toArgb(), chapter.getPixel(120, 0))
            val olive = FarmColors.Olive.toArgb()
            assertTrue((20..54).any { x -> (20..46).any { y -> chapter.getPixel(x, y) == olive } })
        } finally {
            image.recycle()
            chapter.recycle()
        }
    }

    @Test fun cancelledSeparateExportRemovesItsCacheFiles() = runBlocking {
        val directory = File(context.cacheDir, "meal-journals")
        val before = directory.listFiles().orEmpty().toSet()
        try {
            JournalFiles.export(context, sections, separate = true, saveToAlbum = false) {
                if (it.single() == JournalSection.PHOTOS) throw CancellationException("测试取消导出")
                Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
            }
            fail("应传播取消")
        } catch (_: CancellationException) {
            assertTrue(directory.listFiles().orEmpty().all { it in before })
        }
    }

    @SdkSuppress(minSdkVersion = 29)
    @Suppress("DEPRECATION")
    @Test fun failingSecondChapterRemovesTheFirstPendingAlbumRow() = runBlocking {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val mediaId = MediaStore.Images.Media._ID
        val pending = MediaStore.Images.Media.IS_PENDING
        val displayName = MediaStore.Images.Media.DISPLAY_NAME
        fun pendingJournalIds(): Set<Long> =
            resolver.query(MediaStore.setIncludePending(collection), arrayOf(mediaId),
                "$pending = ? AND $displayName LIKE ?", arrayOf("1", "宴序手账-%"), null)!!.use {
                buildSet { while (it.moveToNext()) add(it.getLong(0)) }
            }
        val before = pendingJournalIds()
        var first: Uri? = null
        val failure = IllegalStateException("测试第二章渲染失败")
        try {
            JournalFiles.export(context, sections, separate = true, saveToAlbum = true) {
                if (it.single() == JournalSection.PHOTOS) {
                    first = ContentUris.withAppendedId(collection, (pendingJournalIds() - before).single())
                    throw failure
                }
                Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
            }
            fail("应传播章节渲染失败")
        } catch (error: IllegalStateException) {
            assertEquals(failure.message, error.message)
        }
        val firstUri = requireNotNull(first)
        resolver.query(MediaStore.setIncludePending(firstUri), arrayOf(mediaId), null, null, null)!!.use {
            assertEquals(0, it.count)
        }
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test fun publishesAlbumJpegsAfterAllChaptersRender() = runBlocking {
        val outputs = JournalFiles.export(context, sections, separate = true, saveToAlbum = true) {
            Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
        }
        try {
            assertEquals(2, outputs.distinct().size)
            for (uri in outputs) {
                val projection = arrayOf(MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.IS_PENDING)
                context.contentResolver.query(uri, projection, null, null, null)!!.use {
                    assertTrue(it.moveToFirst())
                    assertEquals("image/jpeg", it.getString(0))
                    assertEquals(0, it.getInt(1))
                }
            }
        } finally {
            outputs.forEach { context.contentResolver.delete(it, null, null) }
        }
    }
}
