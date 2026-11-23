package com.yanxu.api

import com.yanxu.api.phasefour.ConfirmFoodInput
import com.yanxu.api.phasefour.AiUsageService
import com.yanxu.api.phasefour.NutrientInput
import com.yanxu.api.phasefour.NutritionService
import com.yanxu.api.phasefour.PhotoAnalysisService
import com.yanxu.api.phasefour.PhotoService
import com.yanxu.api.phasefour.PhotoVisionModel
import com.yanxu.api.phasefour.PrivatePhotoStore
import com.yanxu.api.phasefour.VisionReply
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import javax.imageio.ImageIO

@SpringBootTest
@Transactional
class PhotoNutritionIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val nutrition: NutritionService,
    private val usage: AiUsageService,
    private val json: JsonMapper,
) {
    private class MemoryPhotos : PrivatePhotoStore {
        val values = mutableMapOf<String, ByteArray>()
        override fun put(key: String, bytes: ByteArray, mimeType: String) { values[key] = bytes }
        override fun get(key: String) = values[key] ?: throw NoSuchElementException("image missing")
        override fun delete(key: String) { values.remove(key) }
    }
    private class FakeVision(var answer: String) : PhotoVisionModel {
        var calls = 0
        override fun available() = true
        override fun analyze(image: ByteArray, mimeType: String, menu: List<Pair<Long, String>>): VisionReply {
            calls++
            return VisionReply(answer, 100, 30)
        }
    }

    @Test
    fun anotherWorkspaceCannotReadOrDeletePhoto() {
        val meal = meals.createMeal(MealInput("私有照片隔离", "家庭"))
        val storage = MemoryPhotos()
        val photos = PhotoService(jdbc, meals, storage)
        val bytes = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpg", it)
        }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "private.jpg", "image/jpeg", bytes))
        com.yanxu.api.ops.WorkspaceRequestContext.install(com.yanxu.api.ops.WorkspaceIdentity(999999, 999999))
        try {
            assertThrows(NoSuchElementException::class.java) { photos.download(meal.id, photo.id) }
            assertThrows(NoSuchElementException::class.java) { photos.delete(meal.id, photo.id) }
            assertEquals(1, storage.values.size)
        } finally {
            com.yanxu.api.ops.WorkspaceRequestContext.install(null)
        }
        assertTrue(photos.download(meal.id, photo.id).second.isNotEmpty())
    }

    @Test
    fun photoAnalysisNeedsHumanConfirmationAndUnknownNutritionStaysUnknown() {
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE name='蒸南瓜' AND status='USABLE' ORDER BY version_number DESC, id DESC LIMIT 1", Long::class.java)!!
        val ingredientId = jdbc.queryForObject("SELECT id FROM ingredients WHERE name='南瓜'", Long::class.java)!!
        val meal = meals.createMeal(MealInput("照片营养测试", "家庭", restrictionsConfirmed = true))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipeId, BigDecimal(2)))))
        val storage = MemoryPhotos()
        val photos = PhotoService(jdbc, meals, storage)
        val fake = FakeVision("""{"foodVisible":true,"candidateRecipeId":$recipeId,"visibleObservations":["黄色块状食物"],"needsReview":["无法仅凭照片判断是否熟透"]}""")
        val analysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, fake, json, 3, "kimi-k2.6")
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "food.jpg", "image/jpeg", bytes))
        assertEquals("READY", analysis.analyze(meal.id, photo.id).status)
        assertEquals("READY", analysis.analyze(meal.id, photo.id).status)
        assertEquals(1, fake.calls)
        assertEquals(100, analysis.get(meal.id, photo.id).promptTokens)
        assertTrue(usage.usage().promptTokens >= 100)
        val unknown = analysis.confirm(meal.id, photo.id, ConfirmFoodInput(recipeId, BigDecimal.ONE))
        assertEquals("UNKNOWN", unknown.nutrition.status)
        assertNull(unknown.nutrition.kcal)
        assertEquals(1, analysis.mealNutrition(meal.id).unknownEntryCount)

        nutrition.save(ingredientId, NutrientInput("USDA_FDC", "999999", "test fixture", "Fixture pumpkin", "克",
            BigDecimal.ONE, BigDecimal(30), BigDecimal.ONE, BigDecimal.ZERO, BigDecimal(7)))
        val known = analysis.confirm(meal.id, photo.id, ConfirmFoodInput(recipeId, BigDecimal.ONE))
        assertEquals("ESTIMATED", known.nutrition.status)
        assertTrue(requireNotNull(known.nutrition.kcal) > BigDecimal.ZERO)
        assertEquals(known.nutrition.kcal, analysis.mealNutrition(meal.id).knownKcalSubtotal)
        photos.delete(meal.id, photo.id)
        assertTrue(storage.values.isEmpty())
        assertEquals(0, analysis.mealNutrition(meal.id).entries.size)
        assertThrows(NoSuchElementException::class.java) { analysis.get(meal.id, photo.id) }
    }

    @Test
    fun invalidVisionRecipeIsRejectedAndCannotWriteFoodEntry() {
        val meal = meals.createMeal(MealInput("无效识别", "家庭"))
        val storage = MemoryPhotos()
        val photos = PhotoService(jdbc, meals, storage)
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "food.jpg", "image/jpeg", bytes))
        val fake = FakeVision("""{"foodVisible":true,"candidateRecipeId":999999999,"visibleObservations":[],"needsReview":[]}""")
        val analysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, fake, json, 3, "test-model")
        assertEquals("FAILED", analysis.analyze(meal.id, photo.id).status)
        assertEquals("INVALID_OUTPUT", analysis.get(meal.id, photo.id).errorCode)
        assertEquals(0, analysis.mealNutrition(meal.id).entries.size)
    }
}
