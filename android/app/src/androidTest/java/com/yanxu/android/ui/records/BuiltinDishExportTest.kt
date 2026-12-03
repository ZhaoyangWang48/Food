package com.yanxu.android.ui.records

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** Render real review-catalog data using the same bitmap renderers and encoders as both export screens. */
class BuiltinDishExportTest {
    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun allPublishedBuiltinDishesExportTheirOwnJournalJpegAndTicketPng() = runBlocking {
        assumeTrue(args.getString("builtinDishExports") == "true")
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".review"))
        ApiEndpoint.initialize(context)
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        val previous = LocalApi.accountTokenForSocket()
        val token = args.getString("journalUser")?.let {
            AccountApi().login(it, requireNotNull(args.getString("journalPassword"))).token
        } ?: previous ?: requireNotNull(AccountSessionStore(context).load()) { "Review login is required" }
        val results = JSONArray()
        val historical = context.assets.list("ticket_v1").orEmpty().toSet()
        try {
            LocalApi.setAccountSession(token)
            val recipes = LocalApi.arrayRequest("/recipes?scope=ALL").objects()
                .filter { it.str("catalogOrigin") == "BUILTIN" && it.str("status") == "USABLE" }
            assertEquals(38, recipes.size)
            assertEquals(PixelAssetRegistry.labels.keys.filter { it.startsWith("dish.") }.toSet(),
                recipes.map { it.getString("assetKey") }.toSet())
            for (recipe in recipes) {
                val id = recipe.getLong("id")
                val key = recipe.getString("assetKey")
                val name = recipe.getString("name")
                val source = requireNotNull(PixelAssetRegistry.path(key))
                val nutrition = LocalApi.objectRequest("GET", "/nutrition/recipes/$id")
                assertEquals(name, nutrition.getString("recipeName"))
                assertEquals(name, "ESTIMATED", nutrition.getString("status"))
                val receipt = JSONObject().put("recipeId", id).put("dish", name).put("assetKey", key)
                verifyJournal(recipe, nutrition, source, receipt)
                verifyTicket(recipe, if ("$key.png" in historical) "ticket_v1/$key.png" else source, receipt)
                results.put(receipt)
            }
        } finally {
            LocalApi.setAccountSession(previous)
        }
        assertEquals(38, results.length())
        if (args.getString("acceptanceEvidence") == "true") {
            val directory = File(context.getExternalFilesDir(null), "acceptance-records").apply { mkdirs() }
            File(directory, "38-builtin-export-receipt.json").writeText(results.toString(2))
        }
    }

    private suspend fun verifyJournal(recipe: JSONObject, nutrition: JSONObject, path: String, receipt: JSONObject) {
        val name = recipe.getString("name")
        val ingredients = recipe.list("ingredients").filter { it.optBoolean("usedInRecipe", true) }.map {
            JournalIngredient(it.getString("displayName"), it.str("assetKey"), "${it.str("quantity")} ${it.str("unit")}")
        }
        val data = MealJournal(name, "家常便饭", "", 1, null,
            listOf(JournalDish(name, recipe.getString("assetKey"), recipe.str("servings"))), ingredients,
            JournalNutrition("按菜谱估算", nutrition.getString("kcal"), nutrition.getString("proteinGrams"),
                nutrition.getString("fatGrams"), nutrition.getString("carbsGrams"), nutrition.getString("note")), emptyList())
        val chapters = listOf(JournalSection.TABLE, JournalSection.BASKET, JournalSection.NUTRITION)
        val h = JournalRenderer.height(context, data, chapters, 0, false)
        val width = journalPixelWidth(h, false)
        val uri = JournalFiles.export(context, chapters, false, false) { selected ->
            JournalRenderer.render(context, data, selected, emptyList(), null, width) { _, _ -> error("No user photos") }
        }.single()
        try {
            val info = BitmapFactory.Options()
            val decoded = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, info) }!!
            try {
                assertEquals("image/jpeg", info.outMimeType)
                assertEquals(width, decoded.width)
                assertTrue(decoded.height > width)
                val scale = width.toFloat() / JournalRenderer.DESIGN_WIDTH
                val error = dishPixelError(decoded, path, 204f * scale, (620 * scale).roundToInt())
                assertTrue("$name: JPEG does not show $path (RGB error $error)", error < 22)
                receipt.put("jpegWidth", width).put("jpegHeight", decoded.height).put("jpegRgbError", error)
            } finally { decoded.recycle() }
        } finally { assertEquals(1, context.contentResolver.delete(uri, null, null)) }
    }

    private fun verifyTicket(recipe: JSONObject, path: String, receipt: JSONObject) {
        val id = recipe.getLong("id")
        val name = recipe.getString("name")
        val document = JSONObject().put("templateVersion", 1)
            .put("source", JSONObject().put("assetVersion", "ticket_v1").put("title", name).put("occasion", "家常便饭")
                .put("people", JSONArray()).put("dishes", JSONArray().put(JSONObject().put("id", id)
                    .put("name", name).put("assetKey", recipe.getString("assetKey")))))
            .put("options", JSONObject().put("people", JSONArray()).put("namedPeople", JSONArray()).put("dishes", JSONArray().put(id))
                .put("date", "2026-12-02").put("stamp", "一起吃饭"))
        val original = TicketRenderer.render(context, document).bitmap
        try {
            val file = TicketExport.file(context, android.os.SystemClock.elapsedRealtimeNanos(), 1, original)
            try {
                val info = BitmapFactory.Options()
                val decoded = requireNotNull(BitmapFactory.decodeFile(file.path, info))
                try {
                    assertEquals("image/png", info.outMimeType)
                    assertTrue("$name: PNG pixel round trip", original.sameAs(decoded))
                    val error = dishPixelError(decoded, path, 190f, 650)
                    assertTrue("$name: PNG does not show $path (RGB error $error)", error < 16)
                    receipt.put("pngWidth", decoded.width).put("pngHeight", decoded.height).put("pngRgbError", error)
                } finally { decoded.recycle() }
            } finally { assertTrue(file.delete()) }
        } finally { original.recycle() }
    }

    private data class Sample(val x: Int, val y: Int, val color: Int)

    /** Match opaque pixels from the packaged sprite; headings can move the dish vertically between fonts. */
    private fun dishPixelError(export: Bitmap, path: String, edge: Float, maxCenterY: Int): Double {
        val sprite = context.assets.open(path).use { requireNotNull(BitmapFactory.decodeStream(it)) }
        val samples = mutableListOf<Sample>()
        val halfWidth = (edge / 2).roundToInt() + 2
        val stripWidth = halfWidth * 2
        try {
            val scale = edge / maxOf(sprite.width, sprite.height)
            for (y in sprite.height / 7 until sprite.height * 3 / 4 step maxOf(1, sprite.height / 20)) {
                for (x in 1 until sprite.width - 1 step maxOf(1, sprite.width / 20)) {
                    val color = sprite.getPixel(x, y)
                    if (Color.alpha(color) < 248 || Color.red(color) + Color.green(color) + Color.blue(color) > 690) continue
                    // Skip transparency boundaries and sharp pixel outlines that move after one-pixel resampling.
                    if (listOf(sprite.getPixel(x-1,y), sprite.getPixel(x+1,y), sprite.getPixel(x,y-1), sprite.getPixel(x,y+1))
                        .any { Color.alpha(it) < 248 || rgbDistance(color, it) > 120 }) continue
                    samples += Sample((halfWidth + (x + .5f - sprite.width / 2f) * scale).toInt(),
                        ((y + .5f - sprite.height / 2f) * scale).roundToInt(), color)
                }
            }
        } finally { sprite.recycle() }
        assertTrue("Insufficient opaque reference pixels: $path", samples.size >= 20)
        val rows = minOf(export.height, maxCenterY + halfWidth + 1)
        val strip = IntArray(stripWidth * rows)
        export.getPixels(strip, 0, stripWidth, export.width / 2 - halfWidth, 0, stripWidth, rows)
        return (halfWidth until rows - halfWidth).minOf { center ->
            samples.sumOf { s -> rgbDistance(s.color, strip[(center + s.y) * stripWidth + s.x]) }
        }.toDouble() / (samples.size * 3)
    }

    private fun rgbDistance(a: Int, b: Int) = abs(Color.red(a) - Color.red(b)) +
        abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
}
