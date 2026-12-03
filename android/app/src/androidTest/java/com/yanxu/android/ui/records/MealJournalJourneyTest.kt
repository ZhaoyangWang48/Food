package com.yanxu.android.ui.records

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.MainActivity
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.abs

internal fun checkImageSharesheet(evidenceName: String, advanceFrame: () -> Unit = {}) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val automation = instrumentation.uiAutomation
    val context = instrumentation.targetContext
    val chooserPackage = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/*"), null)
        .resolveActivity(context.packageManager)?.packageName
    val deadline = SystemClock.elapsedRealtime() + 15_000
    var opened = false
    try {
        while (SystemClock.elapsedRealtime() < deadline) {
            advanceFrame()
            val top = ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("dumpsys activity activities")
            ).bufferedReader().use { input ->
                input.lineSequence().any { line ->
                    (line.contains("ResumedActivity") || line.contains("topResumedActivity")) &&
                        (line.contains("ChooserActivity") || line.contains("ResolverActivity"))
                }
            }
            val window = automation.rootInActiveWindow
            val owner = window?.packageName?.toString().orEmpty()
            if (top && owner.isNotEmpty() && owner != context.packageName &&
                (owner == chooserPackage || owner == "android" || owner.endsWith(".intentresolver")) &&
                window != null && window.childCount > 0) {
                opened = true
                break
            }
            SystemClock.sleep(150)
        }
        assertTrue("Android 应显示图片分享面板", opened)
        if (InstrumentationRegistry.getArguments().getString("acceptanceEvidence") == "true") {
            // The system sheet is a separate window. Capture the composed display after its entry animation.
            SystemClock.sleep(550)
            val directory = File(context.getExternalFilesDir(null), "acceptance-records").apply { mkdirs() }
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("screencap -p")).use { input ->
                File(directory, "$evidenceName.png").outputStream().use(input::copyTo)
            }
        }
    } finally {
        if (opened) assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
    }
}

@SdkSuppress(minSdkVersion = 30)
class MealJournalJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val media = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    /** Opt-in fixture: one completed meal with a menu and real completion timestamps in an isolated database. */
    @Test fun historyExportsALongJournalThenOnlyTheTwoSelectedPhotoChapters() {
        assumeTrue(args.containsKey("journalMealId"))
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".review"))
        ApiEndpoint.initialize(context)
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        val meal = args.getString("journalMealId")!!.toLong()
        runBlocking {
            val session = AccountApi().login(args.getString("journalUser")!!, args.getString("journalPassword")!!)
            AccountSessionStore(context).save(session)
            ApiEndpoint.setAccountScope(session.account.id)
            LocalApi.setAccountSession(session.token)
            assertEquals("COMPLETED", LocalApi.objectRequest("GET", "/meals/$meal").str("status"))
        }
        context.getSharedPreferences(ApiEndpoint.scopedName("food-ui"), 0).edit()
            .putLong(ApiEndpoint.scopedName("current-meal"), meal).commit()
        val before = albumImages()
        val tablePhoto = fixturePhoto("steamed_egg")
        val processPhoto = fixturePhoto("tomato_egg")
        val galleryPhoto = fixturePhoto("wintermelon_soup")
        val gallery = galleryFixture(galleryPhoto)
        val cache = File(context.cacheDir, "meal-journals")
        val previousShares = cache.listFiles().orEmpty().toSet()
        val fixtures = mutableListOf<Long>()
        try {
            listOf(tablePhoto, processPhoto).forEach { fixtures += uploadPhoto(meal, it) }
            ActivityScenario.launch(MainActivity::class.java).use {
                click("查看餐后记录")
                click("分享这一餐")
                waitFor(hasContentDescription(JournalSection.COVER.label))
                ui.onNodeWithText("配照片").assertDoesNotExist()
                acceptanceEvidence("30-journal-preview")
                click("存入相册")
                waitFor(hasText("已存入相册「宴序」，共 1 张"))
                val longImage = (albumImages() - before).single()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(longImage)!!.use { stream -> BitmapFactory.decodeStream(stream, null, bounds) }
                assertTrue(bounds.outWidth >= 480 && bounds.outHeight > bounds.outWidth * 2)
                if (args.getString("journalEvidence") == "true") {
                    val sample = File(context.getExternalFilesDir(null), "meal-journal-sample.jpg")
                    context.contentResolver.openInputStream(longImage)!!.use { src -> sample.outputStream().use(src::copyTo) }
                }
                click("分享图片")
                checkImageSharesheet("30a-journal-long-share")

                click("选章节")
                chapter(JournalSection.PHOTOS).assertIsOff().assertIsNotEnabled()
                chapter(JournalSection.TABLE).assertIsOn().performClick()
                options(hasText("配照片")).assertIsDisplayed()
                acceptanceEvidence("31-journal-chapters")
                pick(fixtures.first())
                chapter(JournalSection.PHOTOS).assertIsOn().performClick()
                pickFromGallery(gallery)
                chapter(JournalSection.PHOTOS).assertIsOn()
                pick(fixtures.last())
                options(hasContentDescription("移除第 1 张")).performClick()
                options(hasContentDescription("第 2 张前移")).performClick()
                options(hasContentDescription("第 1 张后移")).assertIsEnabled()
                acceptanceEvidence("32-journal-process-photos")

                optionButton("全桌照").performClick()
                pick(fixtures.last())
                chapter(JournalSection.TABLE).assertIsOn()
                pick(fixtures.first())
                click("看预览")
                waitFor(hasContentDescription(JournalSection.TABLE.label))
                acceptanceEvidence("33-journal-table-photo")
                click("选章节")
                optionButton("按章分图").performClick()
                listOf(JournalSection.COVER, JournalSection.BASKET, JournalSection.NUTRITION, JournalSection.COOKING)
                    .forEach { section ->
                        val row = chapter(section)
                        if (!row.fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)) {
                            row.assertIsOn().performClick()
                        }
                    }
                click("看预览")
                waitFor(hasText("2 张分图"))
                ui.onNodeWithTag("journal-page-position").assertTextContains("1 / 2", substring = true)
                waitFor(hasContentDescription(JournalSection.PHOTOS.label))
                ui.onNodeWithContentDescription(JournalSection.TABLE.label).assertDoesNotExist()
                click("下一章")
                waitFor(hasContentDescription(JournalSection.TABLE.label))
                ui.onNodeWithTag("journal-page-position").assertTextContains("2 / 2", substring = true)
                acceptanceEvidence("33a-journal-chapter-preview")
                click("存入相册")
                waitFor(hasText("已存入相册「宴序」，共 2 张"))
                val parts = (albumImages() - before - longImage).sortedBy { ContentUris.parseId(it) }
                assertEquals(2, parts.size)
                if (args.getString("journalEvidence") == "true") {
                    parts.forEachIndexed { index, uri ->
                        val sample = File(context.getExternalFilesDir(null), "meal-journal-chapter-${index + 1}.jpg")
                        context.contentResolver.openInputStream(uri)!!.use { src -> sample.outputStream().use(src::copyTo) }
                    }
                }
                assertPhotoInSlot(parts[0], processPhoto, 74, 272)
                assertPhotoInSlot(parts[0], galleryPhoto, 374, 272)
                assertPhotoInSlot(parts[1], tablePhoto, 72, 576)
                click("分享图片")
                checkImageSharesheet("34-journal-share")
                click("选章节")
                repeat(2) { options(hasContentDescription("移除第 1 张")).performClick() }
                chapter(JournalSection.PHOTOS).assertIsNotEnabled()
                optionButton("全桌照").performClick()
                optionButton("移除").performClick()
                options(hasText("还没有全桌照，预览将使用像素餐桌")).assertExists()
                click("看预览")
                waitFor(hasText("1 张分图"))
                waitFor(hasContentDescription(JournalSection.TABLE.label))
                click("选章节")
                chapter(JournalSection.TABLE).performClick()
                click("看预览")
                waitFor(hasText("选一段你想分享的内容"))
                ui.onNodeWithText("分享图片").assertIsNotEnabled()
            }
        } finally {
            (albumImages() - before).forEach { context.contentResolver.delete(it, null, null) }
            context.contentResolver.delete(gallery, null, null)
            cache.listFiles().orEmpty().filter { it !in previousShares && it.name.startsWith("宴序手账-") }.forEach { it.delete() }
            fixtures.forEach { id -> runBlocking { LocalApi.objectRequest("DELETE", "/meals/$meal/photos/$id") } }
        }
    }

    private fun click(text: String) {
        val matcher = hasText(text) and hasClickAction() and isEnabled()
        waitFor(matcher)
        val node = ui.onAllNodes(matcher).onLast()
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        ui.waitUntil(matcher.description, 30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun options(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(matcher.description, 15_000) {
            runCatching { ui.onNodeWithTag("journal-options-list").performScrollToNode(matcher) }.isSuccess
        }
        return ui.onNode(matcher and hasAnyAncestor(hasTestTag("journal-options-list")))
    }

    private fun chapter(section: JournalSection) = options(isToggleable() and hasText(section.label))
    private fun optionButton(label: String) = options(hasClickAction() and hasText(label))
    private fun pick(id: Long) = options(hasTestTag("journal-photo-$id")).performClick()

    private fun pickFromGallery(uri: Uri) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val picker = IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("*/*")
        }
        val picked = Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
        val monitor = instrumentation.addMonitor(picker, picked, true)
        try {
            optionButton("从手机相册选").performClick()
            ui.waitUntil("已从系统文档选择器返回相册图片", 10_000) { monitor.hits == 1 }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun albumImages(): Set<Uri> {
        val id = MediaStore.Images.Media._ID
        return context.contentResolver.query(media, arrayOf(id),
            "${MediaStore.Images.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Images.Media.RELATIVE_PATH}=? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
            arrayOf(context.packageName, "Pictures/宴序/", "宴序手账-%"), null)!!.use { cursor ->
            buildSet { while (cursor.moveToNext()) add(ContentUris.withAppendedId(media, cursor.getLong(0))) }
        }
    }

    private fun uploadPhoto(meal: Long, jpeg: ByteArray): Long {
        val dir = File(context.cacheDir, "meal-captures").apply { mkdirs() }
        val file = File.createTempFile("journal-test-", ".jpg", dir)
        return try {
            file.writeBytes(jpeg)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.meal-captures", file)
            runBlocking { LocalApi.uploadPhoto(context, meal, uri).getLong("id") }
        } finally {
            file.delete()
        }
    }

    private fun fixturePhoto(name: String): ByteArray {
        val source = context.assets.open("recipe_photos/$name.jpg").use { BitmapFactory.decodeStream(it)!! }
        val image = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        try {
            val scale = maxOf(image.width.toFloat() / source.width, image.height.toFloat() / source.height)
            val x = (image.width - source.width * scale) / 2f
            val y = (image.height - source.height * scale) / 2f
            Canvas(image).drawBitmap(source, null, RectF(x, y, image.width - x, image.height - y), Paint(Paint.FILTER_BITMAP_FLAG))
            return ByteArrayOutputStream().use {
                assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it))
                it.toByteArray()
            }
        } finally {
            source.recycle()
            image.recycle()
        }
    }

    private fun galleryFixture(jpeg: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "journal-picker-${UUID.randomUUID()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/宴序")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(media, values))
        try {
            resolver.openOutputStream(uri)!!.use { it.write(jpeg) }
            val published = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            assertEquals(1, resolver.update(uri, published, null, null))
            return uri
        } catch (failure: Throwable) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }

    /** Match the original dish photograph inside the exported chapter, independent of the heading's height. */
    private fun assertPhotoInSlot(uri: Uri, jpeg: ByteArray, left: Int, width: Int) {
        val reference = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)!!
        val image = context.contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 })!!
        }
        try {
            val scale = image.width.toFloat() / JournalRenderer.DESIGN_WIDTH
            val height = (width * scale * reference.height / reference.width).toInt()
            val samples = buildList {
                for (y in 1..5) for (x in 1..7) {
                    val color = reference.getPixel(reference.width * x / 8, reference.height * y / 6)
                    add(Triple(((left + width * x / 8f) * scale).toInt(), height * y / 6, color))
                }
            }
            val difference = (0..image.height - height).minOf { top ->
                samples.sumOf { (x, y, expected) ->
                    val actual = image.getPixel(x, top + y)
                    abs(Color.red(actual) - Color.red(expected)) + abs(Color.green(actual) - Color.green(expected)) +
                        abs(Color.blue(actual) - Color.blue(expected))
                }
            }.toDouble() / (3 * samples.size)
            assertTrue("导出照片位置不符（平均色差 $difference）", difference < 25)
        } finally {
            reference.recycle()
            image.recycle()
        }
    }
}
