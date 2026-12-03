package com.yanxu.api

import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceIdentity
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasefour.AgentUnavailable
import com.yanxu.api.phasefour.ConfirmFoodInput
import com.yanxu.api.phasefour.AiUsageService
import com.yanxu.api.phasefour.NutrientInput
import com.yanxu.api.phasefour.NutritionService
import com.yanxu.api.phasefour.PhotoAnalysisController
import com.yanxu.api.phasefour.PhotoAnalysisService
import com.yanxu.api.phasefour.PhotoController
import com.yanxu.api.phasefour.PhotoService
import com.yanxu.api.phasefour.PhotoVisionModel
import com.yanxu.api.phasefour.PrivatePhotoStore
import com.yanxu.api.phasefour.VisionReply
import com.yanxu.api.phaseone.ApiErrorHandler
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.json.JsonMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import javax.imageio.ImageIO

@SpringBootTest
@Transactional
class PhotoNutritionIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val nutrition: NutritionService,
    private val usage: AiUsageService,
    private val json: JsonMapper,
    private val transactions: PlatformTransactionManager,
    private val accounts: OperationsAccounts,
    private val workspaces: PersonalWorkspaces,
) {
    private class MemoryPhotos : PrivatePhotoStore {
        val values = mutableMapOf<String, ByteArray>()
        var reads = 0
            private set
        override fun put(key: String, bytes: ByteArray, mimeType: String) { values[key] = bytes }
        override fun get(key: String): ByteArray {
            reads++
            return values.getValue(key)
        }
        override fun delete(key: String) { values.remove(key) }
    }
    private class FakeVision(private val answer: String, private val enabled: Boolean = true) : PhotoVisionModel {
        var calls = 0
        override fun available() = enabled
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
        WorkspaceRequestContext.install(WorkspaceIdentity(999999, 999999))
        try {
            assertThrows(NoSuchElementException::class.java) { photos.download(meal.id, photo.id) }
            assertThrows(NoSuchElementException::class.java) { photos.delete(meal.id, photo.id) }
            assertEquals(1, storage.values.size)
        } finally {
            WorkspaceRequestContext.install(null)
        }
        assertTrue(photos.download(meal.id, photo.id).second.isNotEmpty())
    }

    @Test
    fun photoAnalysisNeedsHumanConfirmationAndUnknownNutritionStaysUnknown() {
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE name='蒸南瓜' AND status='USABLE' ORDER BY version_number DESC, id DESC LIMIT 1", Long::class.java)!!
        val ingredientId = jdbc.queryForObject("SELECT id FROM ingredients WHERE name='南瓜'", Long::class.java)!!
        jdbc.update("DELETE FROM ingredient_nutrition WHERE ingredient_id=?", ingredientId)
        val meal = meals.createMeal(MealInput("照片营养测试", "家庭", restrictionsConfirmed = true))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipeId, BigDecimal(2)))))
        val storage = MemoryPhotos()
        val photos = PhotoService(jdbc, meals, storage)
        val fake = FakeVision("""{"foodVisible":true,"candidateRecipeId":$recipeId,"visibleObservations":["黄色块状食物"],"needsReview":["无法仅凭照片判断是否熟透"]}""")
        val analysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, fake, json, 3, "kimi-k2.6", transactions)
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "food.jpg", "image/jpeg", bytes))
        assertEquals("READY", analysis.analyze(meal.id, photo.id).status)
        assertEquals("READY", analysis.analyze(meal.id, photo.id).status)
        assertEquals(1, fake.calls)
        assertEquals(1, storage.reads, "analysis and replay should only fetch the original once")
        assertEquals(100, analysis.get(meal.id, photo.id).promptTokens)
        assertTrue(usage.usage().promptTokens >= 100)
        val unknown = analysis.confirm(meal.id, photo.id, ConfirmFoodInput(recipeId, BigDecimal.ONE))
        assertEquals("UNKNOWN", unknown.nutrition.status)
        assertNull(unknown.nutrition.kcal)
        assertEquals(1, analysis.mealNutrition(meal.id).unknownEntryCount)

        nutrition.save(ingredientId, NutrientInput("USDA_FDC", "999999", "test fixture", "Fixture pumpkin", "克",
            BigDecimal.ONE, BigDecimal(30), BigDecimal.ONE, BigDecimal.ZERO, BigDecimal(7)))
        val historical = analysis.mealNutrition(meal.id)
        assertEquals(0, historical.unknownEntryCount)
        assertEquals(1, historical.calculatedEntryCount)
        assertTrue(historical.knownKcalSubtotal > BigDecimal.ZERO)
        val known = analysis.confirm(meal.id, photo.id, ConfirmFoodInput(recipeId, BigDecimal.ONE))
        assertEquals("ESTIMATED", known.nutrition.status)
        assertTrue(requireNotNull(known.nutrition.kcal) > BigDecimal.ZERO)
        assertEquals(known.nutrition.kcal, analysis.mealNutrition(meal.id).knownKcalSubtotal)
        assertEquals(1, storage.reads, "reading analysis and confirming nutrition only need photo metadata")
        photos.delete(meal.id, photo.id)
        assertTrue(storage.values.isEmpty())
        assertEquals(0, analysis.mealNutrition(meal.id).entries.size)
        assertThrows(NoSuchElementException::class.java) { analysis.get(meal.id, photo.id) }
    }

    @Test
    fun blockedAnalysisNeverDownloadsTheOriginal() {
        val meal = meals.createMeal(MealInput("图片分析前置校验", "家庭"))
        val storage = MemoryPhotos()
        val photos = PhotoService(jdbc, meals, storage)
        val bytes = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpg", it)
        }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "food.jpg", "image/jpeg", bytes))
        val disabled = FakeVision("", enabled = false)
        val enabled = FakeVision("")
        val disabledAnalysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, disabled, json, 3, "fake", transactions)
        val quotaExceededAnalysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, enabled, json, 0, "fake", transactions)

        assertThrows(AgentUnavailable::class.java) { disabledAnalysis.analyze(meal.id, photo.id) }
        assertThrows(AgentUnavailable::class.java) { quotaExceededAnalysis.analyze(meal.id, photo.id) }
        assertThrows(NoSuchElementException::class.java) { disabledAnalysis.get(meal.id, photo.id) }
        assertThrows(NoSuchElementException::class.java) { disabledAnalysis.analyze(meal.id, Long.MAX_VALUE) }
        assertEquals(0, disabled.calls + enabled.calls)
        assertEquals(0, storage.reads)
    }

    @Test
    fun failedOriginalReadDoesNotConsumeTheAnalysisAttempt() {
        val meal = meals.createMeal(MealInput("照片读取重试", "家庭"))
        val storage = MemoryPhotos()
        val photos = PhotoService(jdbc, meals, storage)
        val bytes = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpg", it)
        }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "food.jpg", "image/jpeg", bytes))
        val (key, original) = storage.values.entries.single()
        val fake = FakeVision("""{"foodVisible":false,"candidateRecipeId":null,"visibleObservations":[],"needsReview":[]}""")
        val analysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, fake, json, 1, "fake", transactions)

        storage.values.remove(key)
        assertThrows(NoSuchElementException::class.java) { analysis.analyze(meal.id, photo.id) }
        assertThrows(NoSuchElementException::class.java) { analysis.get(meal.id, photo.id) }
        assertEquals(0, fake.calls)
        storage.values[key] = original
        assertEquals("UNKNOWN", analysis.analyze(meal.id, photo.id).status)
        assertEquals(1, fake.calls)
        assertEquals(2, storage.reads)
    }

    @Test
    fun thumbnailRouteServesSmallPrivateJpegAndRejectsUnauthorizedCachedReads() {
        val meal = meals.createMeal(MealInput("私有缩略图", "家庭"))
        val anotherMeal = meals.createMeal(MealInput("其他餐次", "家庭"))
        val storage = MemoryPhotos()
        val photos = PhotoService(jdbc, meals, storage)
        val mvc = MockMvcBuilders.standaloneSetup(PhotoController(photos)).setControllerAdvice(ApiErrorHandler()).build()
        val image = BufferedImage(1200, 800, BufferedImage.TYPE_INT_ARGB)
        val random = Random(81)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) image.setRGB(x, y, random.nextInt())
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "food.png", "image/png", bytes))
        val path = "/api/v1/meals/${meal.id}/photos/${photo.id}/thumbnail"
        val response = mvc.perform(get(path)).andReturn().response
        assertEquals(200, response.status)
        assertEquals("image/jpeg", response.contentType)
        assertEquals("no-store", response.getHeader("Cache-Control"))
        assertTrue(response.contentAsByteArray.size < photo.byteSize / 10)
        val thumbnail = ImageIO.read(response.contentAsByteArray.inputStream())
        assertTrue(thumbnail.width in 1..256 && thumbnail.height in 1..256)
        assertTrue(thumbnail.width > thumbnail.height)
        assertEquals(200, mvc.perform(get(path)).andReturn().response.status)
        assertEquals(1, storage.reads, "a warm thumbnail should not cause another original read")
        assertEquals(1, storage.values.size, "the thumbnail must not create another stored object")

        val wrongMealPath = "/api/v1/meals/${anotherMeal.id}/photos/${photo.id}/thumbnail"
        assertEquals(404, mvc.perform(get(wrongMealPath)).andReturn().response.status)
        WorkspaceRequestContext.install(WorkspaceIdentity(999999, 999999))
        try {
            assertEquals(404, mvc.perform(get(path)).andReturn().response.status)
        } finally {
            WorkspaceRequestContext.install(null)
        }
        photos.delete(meal.id, photo.id)
        assertEquals(404, mvc.perform(get(path)).andReturn().response.status)
        assertTrue(storage.values.isEmpty())
        assertEquals(1, storage.reads, "wrong meal, wrong workspace and deleted photos must not fetch bytes")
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
        val analysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, fake, json, 3, "test-model", transactions)
        assertEquals("FAILED", analysis.analyze(meal.id, photo.id).status)
        assertEquals("INVALID_OUTPUT", analysis.get(meal.id, photo.id).errorCode)
        assertEquals(0, analysis.mealNutrition(meal.id).entries.size)
    }

    @Test
    fun thumbnailBypassesJsonLengthWrapping() {
        val provider = StaticListableBeanFactory().getBeanProvider(RequestMappingHandlerMapping::class.java)
        val filter = ApiJsonLengthFilter(provider)
        val request = MockHttpServletRequest("GET", "/api/v1/meals/1/photos/2/thumbnail")
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()

        filter.doFilter(request, response, chain)

        assertSame(response, chain.response)
    }

    @Test
    fun phoneSizedJpegAndPngAreNormalizedWithinStoredCaps() {
        val meal = meals.createMeal(MealInput("大照片归一化", "家庭"))
        val photos = PhotoService(jdbc, meals, MemoryPhotos())
        for ((format, type) in listOf("jpeg" to BufferedImage.TYPE_INT_RGB, "png" to BufferedImage.TYPE_INT_ARGB)) {
            val photo = photos.upload(meal.id, picture(4200, 3100, format, type))
            val normalized = ImageIO.read(photos.download(meal.id, photo.id).second.inputStream())
            assertEquals("image/$format", photo.mimeType)
            assertTrue(normalized.width <= 4096 && normalized.height <= 4096)
            assertTrue(normalized.width.toLong() * normalized.height <= 12_000_000)
            assertTrue(kotlin.math.abs(normalized.width.toDouble() / normalized.height - 4200.0 / 3100.0) < 0.01)
        }
        assertThrows(IllegalArgumentException::class.java) { photos.upload(meal.id, picture(8193, 32)) }
        assertThrows(IllegalArgumentException::class.java) { photos.upload(meal.id, picture(64, 64, "bmp")) }
    }

    @Test
    fun photoListIncludesSavedFoodAndDeletingTheEntryPreservesThePhoto() {
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE name='蒸南瓜' AND status='USABLE' ORDER BY version_number DESC,id DESC LIMIT 1", Long::class.java)!!
        val meal = meals.createMeal(MealInput("保存照片食用记录", "家庭", restrictionsConfirmed = true))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipeId, BigDecimal.ONE))))
        val photos = PhotoService(jdbc, meals, MemoryPhotos())
        val photo = photos.upload(meal.id, picture())
        val analysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, FakeVision(""), json, 3, "fake", transactions)
        val mvc = MockMvcBuilders.standaloneSetup(PhotoController(photos), PhotoAnalysisController(analysis)).build()
        val photosPath = "/api/v1/meals/${meal.id}/photos"
        val listed = json.readTree(mvc.perform(get(photosPath)).andReturn().response.contentAsByteArray).get(0)
        assertTrue(listed.path("createdAt").isTextual)
        assertEquals("NONE", listed.path("analysisStatus").asText())

        analysis.confirm(meal.id, photo.id, ConfirmFoodInput(recipeId, BigDecimal("1.25")))
        val food = json.readTree(mvc.perform(get(photosPath)).andReturn().response.contentAsByteArray).get(0).path("foodEntry")
        assertEquals(recipeId, food.path("recipeId").asLong())
        assertEquals("蒸南瓜", food.path("recipeName").asText())
        assertEquals(1.25, food.path("consumedServings").asDouble())
        assertEquals(204, mvc.perform(delete("$photosPath/${photo.id}/food-entry")).andReturn().response.status)
        assertTrue(analysis.mealNutrition(meal.id).entries.isEmpty())
        assertTrue(photos.download(meal.id, photo.id).second.isNotEmpty())
    }

    @Test
    fun failedRetriesConsumeQuotaInTheOwningWorkspaceAndReportAllModels() {
        val workspace = newWorkspace()
        val otherWorkspace = newWorkspace()
        val photos = PhotoService(jdbc, meals, MemoryPhotos())
        val firstModel = FakeVision("invalid")
        val secondModel = FakeVision("""{"foodVisible":false,"candidateRecipeId":null,"visibleObservations":[],"needsReview":[]}""")
        val first = PhotoAnalysisService(jdbc, meals, photos, nutrition, firstModel, json, 2, "kimi-k2.6", transactions)
        val second = PhotoAnalysisService(jdbc, meals, photos, nutrition, secondModel, json, 2, "test-vision-v2", transactions)

        WorkspaceRequestContext.withWorkspace(workspace) {
            val meal = meals.createMeal(MealInput("按工作区计算分析配额", "家庭"))
            val photo = photos.upload(meal.id, picture())
            assertEquals("FAILED", first.analyze(meal.id, photo.id).status)
            val listed = json.readTree(json.writeValueAsString(photos.list(meal.id))).get(0)
            assertEquals("FAILED", listed.path("analysisStatus").asText())
            assertEquals("UNKNOWN", second.analyze(meal.id, photo.id).status)
            assertEquals(1, secondModel.calls)
            photos.delete(meal.id, photo.id)
            val anotherMeal = meals.createMeal(MealInput("同工作区另一餐", "家庭"))
            val next = photos.upload(anotherMeal.id, picture())
            assertThrows(AgentUnavailable::class.java) { second.analyze(anotherMeal.id, next.id) }

            val report = json.readTree(json.writeValueAsString(usage.usage()))
            assertEquals(2, report.path("recordedRequests").asInt())
            assertEquals(200, report.path("promptTokens").asInt())
            assertEquals(2, report.path("today").path("recordedRequests").asInt())
            assertEquals(200, report.path("today").path("promptTokens").asInt())
            val byModel = report.path("models").values().associateBy { it.path("model").asText() }
            assertEquals(setOf("kimi-k2.6", "test-vision-v2"), byModel.keys)
            assertTrue(byModel.getValue("test-vision-v2").path("estimatedKnownCostCny").isNull)
        }
        WorkspaceRequestContext.withWorkspace(otherWorkspace) {
            val meal = meals.createMeal(MealInput("独立工作区额度", "家庭"))
            val photo = photos.upload(meal.id, picture())
            assertEquals("UNKNOWN", second.analyze(meal.id, photo.id).status)
            assertEquals(1, usage.usage().recordedRequests)
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun concurrentRetryReusesTheRunningClaimAcrossServiceInstances() {
        val workspace = newWorkspace()
        val photos = PhotoService(jdbc, meals, MemoryPhotos())
        val (meal, photo) = WorkspaceRequestContext.withWorkspace(workspace) {
            val meal = meals.createMeal(MealInput("并发重试照片", "家庭"))
            meal to photos.upload(meal.id, picture())
        }
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val calls = AtomicInteger()
        val model = object : PhotoVisionModel {
            override fun available() = true
            override fun analyze(image: ByteArray, mimeType: String, menu: List<Pair<Long, String>>): VisionReply {
                if (calls.incrementAndGet() == 1) return VisionReply("invalid", 100, 30)
                started.countDown()
                check(finish.await(10, TimeUnit.SECONDS))
                return VisionReply("""{"foodVisible":false,"candidateRecipeId":null,"visibleObservations":[],"needsReview":[]}""", 100, 30)
            }
        }
        val first = PhotoAnalysisService(jdbc, meals, photos, nutrition, model, json, Int.MAX_VALUE, "fake", transactions)
        val second = PhotoAnalysisService(jdbc, meals, photos, nutrition, model, json, Int.MAX_VALUE, "fake", transactions)
        val executor = Executors.newSingleThreadExecutor()
        try {
            assertEquals("FAILED", WorkspaceRequestContext.withWorkspace(workspace) { first.analyze(meal.id, photo.id).status })
            val retry = executor.submit<String> { WorkspaceRequestContext.withWorkspace(workspace) { first.analyze(meal.id, photo.id).status } }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertEquals("RUNNING", WorkspaceRequestContext.withWorkspace(workspace) { second.analyze(meal.id, photo.id).status })
            finish.countDown()
            assertEquals("UNKNOWN", retry.get(5, TimeUnit.SECONDS))
            assertEquals(2, calls.get())
        } finally {
            finish.countDown()
            executor.shutdown()
            check(executor.awaitTermination(10, TimeUnit.SECONDS))
            WorkspaceRequestContext.withWorkspace(workspace) { photos.delete(meal.id, photo.id) }
        }
    }

    private fun newWorkspace(): Long {
        val account = accounts.register("photo-${UUID.randomUUID().toString().take(20)}", "photo-test-workspace")
        return workspaces.requireWorkspace(account.token).workspaceId
    }

    private fun picture(width: Int = 64, height: Int = 64, format: String = "jpeg", type: Int = BufferedImage.TYPE_INT_RGB): MockMultipartFile {
        val bytes = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(width, height, type), format, it) }.toByteArray()
        return MockMultipartFile("file", "food.$format", "image/$format", bytes)
    }
}
