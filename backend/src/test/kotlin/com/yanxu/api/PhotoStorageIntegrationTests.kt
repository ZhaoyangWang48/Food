package com.yanxu.api

import com.yanxu.api.phasefour.PhotoService
import com.yanxu.api.phasefour.PhotoAnalysisService
import com.yanxu.api.phasefour.PhotoVisionModel
import com.yanxu.api.phasefour.VisionReply
import com.yanxu.api.phasefour.NutritionService
import com.yanxu.api.phasefour.ConfirmFoodInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.mock.web.MockMultipartFile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import javax.imageio.ImageIO

@SpringBootTest(properties = ["yanxu.storage.enabled=true"])
@EnabledIfEnvironmentVariable(named = "YANXU_STORAGE_ENABLED", matches = "true")
@Transactional
class PhotoStorageIntegrationTests @Autowired constructor(
    private val meals: MealService,
    private val photos: PhotoService,
    private val nutrition: NutritionService,
    private val jdbc: JdbcTemplate,
    private val json: JsonMapper,
    private val transactions: PlatformTransactionManager,
) {
    @Test
    fun photoIsPrivateRoundTripsAndCanBeDeleted() {
        val meal = meals.createMeal(MealInput("照片存储验收", "家庭聚餐"))
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        val output = ByteArrayOutputStream()
        ImageIO.write(image, "jpg", output)
        val uploaded = photos.upload(meal.id, MockMultipartFile("file", "photo.jpg", "image/jpeg", output.toByteArray()))
        assertEquals("image/jpeg", uploaded.mimeType)
        assertTrue(Duration.between(uploaded.createdAt, Instant.now()).abs() < Duration.ofSeconds(30))
        assertEquals(listOf(uploaded.id), photos.list(meal.id).map { it.id })
        val content = photos.download(meal.id, uploaded.id).second
        assertTrue(content.isNotEmpty())
        assertTrue(ImageIO.read(content.inputStream()) != null)
        photos.delete(meal.id, uploaded.id)
        assertTrue(photos.list(meal.id).isEmpty())
        assertThrows(NoSuchElementException::class.java) { photos.download(meal.id, uploaded.id) }
    }

    @Test
    fun privateObjectCanBeAnalyzedWithFakeModelConfirmedAndPurged() {
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE name='蒸南瓜' AND status='USABLE' ORDER BY version_number DESC,id DESC LIMIT 1", Long::class.java)!!
        jdbc.update("DELETE n FROM ingredient_nutrition n JOIN ingredients i ON i.id=n.ingredient_id WHERE i.name='南瓜'")
        val meal = meals.createMeal(MealInput("照片闭环验收", "家庭聚餐", restrictionsConfirmed = true))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipeId, BigDecimal.ONE))))
        val output = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpg", output)
        val uploaded = photos.upload(meal.id, MockMultipartFile("file", "food.jpg", "image/jpeg", output.toByteArray()))
        val fake = object : PhotoVisionModel {
            override fun available() = true
            override fun analyze(image: ByteArray, mimeType: String, menu: List<Pair<Long, String>>) =
                VisionReply("""{"foodVisible":true,"candidateRecipeId":$recipeId,"visibleObservations":["可见餐食"],"needsReview":[]}""", 100, 20)
        }
        val service = PhotoAnalysisService(jdbc, meals, photos, nutrition, fake, json, 3, "fake", transactions)
        assertEquals("READY", service.analyze(meal.id, uploaded.id).status)
        assertEquals("UNKNOWN", service.confirm(meal.id, uploaded.id, ConfirmFoodInput(recipeId, BigDecimal.ONE)).nutrition.status)
        assertEquals(1, service.mealNutrition(meal.id).unknownEntryCount)
        photos.delete(meal.id, uploaded.id)
        assertTrue(service.mealNutrition(meal.id).entries.isEmpty())
    }
}
