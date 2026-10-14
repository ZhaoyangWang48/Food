package com.yanxu.api.phasefour

import com.yanxu.api.phasetwo.MealService
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.util.UUID

data class PhotoAnalysisView(val photoId: Long, val status: String, val candidateRecipeId: Long?,
    val observations: List<String>, val needsReview: List<String>, val errorCode: String?,
    val promptTokens: Int?, val completionTokens: Int?,
    val caution: String = "仅记录可见线索；照片不能证明食品安全，菜品及食用量须由人确认")
data class ConfirmFoodInput(val recipeId: Long, val consumedServings: BigDecimal)
data class FoodEntryView(val photoId: Long, val recipeId: Long, val consumedServings: BigDecimal, val nutrition: RecipeNutritionView)
data class MealNutritionView(val mealId: Long, val entries: List<FoodEntryView>, val knownKcalSubtotal: BigDecimal,
    val unknownEntryCount: Int, val complete: Boolean,
    val caution: String = "仅汇总已逐张确认的照片。重复拍摄同一份食物会重复计入，请只确认一张；未知项不计入已知小计")

@RestController
@RequestMapping("/api/v1/meals/{mealId}")
@ConditionalOnProperty(name = ["yanxu.storage.enabled"], havingValue = "true")
class PhotoAnalysisController(private val analysis: PhotoAnalysisService) {
    @PostMapping("/photos/{photoId}/analyze") fun analyze(@PathVariable mealId: Long, @PathVariable photoId: Long) = analysis.analyze(mealId, photoId)
    @GetMapping("/photos/{photoId}/analysis") fun get(@PathVariable mealId: Long, @PathVariable photoId: Long) = analysis.get(mealId, photoId)
    @PutMapping("/photos/{photoId}/food-entry")
    fun confirm(@PathVariable mealId: Long, @PathVariable photoId: Long, @RequestBody input: ConfirmFoodInput) = analysis.confirm(mealId, photoId, input)
    @GetMapping("/nutrition") fun nutrition(@PathVariable mealId: Long) = analysis.mealNutrition(mealId)
}

@Service
@ConditionalOnProperty(name = ["yanxu.storage.enabled"], havingValue = "true")
class PhotoAnalysisService(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val photos: PhotoService,
    private val nutrition: NutritionService,
    private val model: PhotoVisionModel,
    private val json: JsonMapper,
    @Value("\${yanxu.ai.photo-daily-limit:3}") private val dailyLimit: Int,
    @Value("\${spring.ai.openai.chat.model:kimi-k2.6}") private val modelName: String,
) {
    @EventListener(ApplicationReadyEvent::class)
    fun recoverInterrupted() {
        jdbc.update("UPDATE photo_analyses SET status='FAILED',error_code='INTERRUPTED',completed_at=CURRENT_TIMESTAMP WHERE status='RUNNING'")
    }

    fun analyze(mealId: Long, photoId: Long): PhotoAnalysisView {
        val (photo, bytes) = photos.download(mealId, photoId)
        synchronized(this) {
            val previous = find(mealId, photoId)
            if (previous != null) return previous
            if (!model.available()) throw AgentUnavailable("图片模型未配置；仍可手动确认照片中的菜品")
            val today = jdbc.queryForObject("SELECT COUNT(*) FROM photo_analyses WHERE created_at >= CURRENT_DATE()", Int::class.java) ?: 0
            if (today >= dailyLimit) throw AgentUnavailable("今日图片分析额度已用尽；仍可手动确认菜品")
            jdbc.update("INSERT INTO photo_analyses(photo_id,meal_id,request_id,model_name,status) VALUES(?,?,?,?,'RUNNING')",
                photoId, mealId, UUID.randomUUID().toString(), modelName)
        }
        val menu = meals.getMeal(mealId).items.map { it.recipeId to it.recipeName }
        try {
            val reply = model.analyze(bytes, photo.mimeType, menu)
            val (candidate, observations, flags) = validate(reply.content, menu.map { it.first }.toSet())
            jdbc.update("""UPDATE photo_analyses SET status=?,candidate_recipe_id=?,observations_json=?,review_flags_json=?,
                prompt_tokens=?,completion_tokens=?,completed_at=CURRENT_TIMESTAMP WHERE photo_id=? AND status='RUNNING'""",
                if (candidate == null) "UNKNOWN" else "READY", candidate, json.writeValueAsString(observations), json.writeValueAsString(flags),
                reply.promptTokens, reply.completionTokens, photoId)
        } catch (_: AgentOutputInvalid) {
            fail(photoId, "INVALID_OUTPUT")
        } catch (_: Exception) {
            fail(photoId, "PROVIDER_ERROR")
        }
        return get(mealId, photoId)
    }

    fun get(mealId: Long, photoId: Long): PhotoAnalysisView {
        photos.download(mealId, photoId) // deleted photos must not reveal prior observations
        return find(mealId, photoId) ?: throw NoSuchElementException("照片尚未分析")
    }

    private fun find(mealId: Long, photoId: Long): PhotoAnalysisView? = jdbc.query(
        "SELECT status,candidate_recipe_id,observations_json,review_flags_json,error_code,prompt_tokens,completion_tokens FROM photo_analyses WHERE photo_id=? AND meal_id=?",
        { rs, _ -> PhotoAnalysisView(photoId, rs.getString(1), rs.getLong(2).takeUnless { rs.wasNull() }, strings(rs.getString(3)), strings(rs.getString(4)),
            rs.getString(5), rs.getInt(6).takeUnless { rs.wasNull() }, rs.getInt(7).takeUnless { rs.wasNull() }) }, photoId, mealId
    ).firstOrNull()

    fun confirm(mealId: Long, photoId: Long, input: ConfirmFoodInput): FoodEntryView {
        photos.download(mealId, photoId)
        val meal = meals.getMeal(mealId)
        require(meal.items.any { it.recipeId == input.recipeId }) { "只能确认本餐菜单中的菜谱" }
        require(input.consumedServings > BigDecimal.ZERO && input.consumedServings <= BigDecimal(100)) { "食用份数须大于0且不超过100" }
        val estimate = nutrition.recipe(input.recipeId, input.consumedServings)
        jdbc.update("""INSERT INTO photo_food_entries(photo_id,meal_id,recipe_id,consumed_servings,nutrition_status,kcal,protein_grams,
            fat_grams,carbs_grams,missing_json,sources_json,approximate) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE recipe_id=VALUES(recipe_id),consumed_servings=VALUES(consumed_servings),nutrition_status=VALUES(nutrition_status),
            kcal=VALUES(kcal),protein_grams=VALUES(protein_grams),fat_grams=VALUES(fat_grams),carbs_grams=VALUES(carbs_grams),
            missing_json=VALUES(missing_json),sources_json=VALUES(sources_json),approximate=VALUES(approximate),confirmed_at=CURRENT_TIMESTAMP""",
            photoId, mealId, input.recipeId, input.consumedServings, estimate.status, estimate.kcal, estimate.proteinGrams,
            estimate.fatGrams, estimate.carbsGrams, json.writeValueAsString(estimate.missingIngredients), json.writeValueAsString(estimate.sources), estimate.approximate)
        return FoodEntryView(photoId, input.recipeId, input.consumedServings, estimate)
    }

    fun mealNutrition(mealId: Long): MealNutritionView {
        meals.getMeal(mealId)
        val entries = jdbc.query("""SELECT e.photo_id,e.recipe_id,e.consumed_servings,e.nutrition_status,e.kcal,e.protein_grams,
            e.fat_grams,e.carbs_grams,e.missing_json,e.sources_json,e.approximate,r.name
            FROM photo_food_entries e JOIN meal_photos p ON p.id=e.photo_id JOIN recipes r ON r.id=e.recipe_id
            WHERE e.meal_id=? AND p.status='ACTIVE' ORDER BY e.photo_id""", { rs, _ ->
            val status = rs.getString(4)
            val nutrients = RecipeNutritionView(rs.getLong(2), rs.getString(12), rs.getBigDecimal(3), status,
                rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                strings(rs.getString(9)), strings(rs.getString(10)), rs.getBoolean(11))
            FoodEntryView(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3), nutrients)
        }, mealId)
        val unknown = entries.count { it.nutrition.status == "UNKNOWN" }
        val subtotal = entries.mapNotNull { it.nutrition.kcal }.fold(BigDecimal.ZERO, BigDecimal::add)
        return MealNutritionView(mealId, entries, subtotal, unknown, unknown == 0 && entries.isNotEmpty())
    }

    private fun validate(raw: String, allowed: Set<Long>): Triple<Long?, List<String>, List<String>> {
        if (raw.length > 4000 || !raw.trim().startsWith("{") || !raw.trim().endsWith("}")) throw AgentOutputInvalid("图片输出格式无效")
        val node = try { json.readTree(raw) } catch (_: Exception) { throw AgentOutputInvalid("图片输出 JSON 无效") }
        if (!node.isObject || node.properties().any { it.key !in setOf("foodVisible", "candidateRecipeId", "visibleObservations", "needsReview") })
            throw AgentOutputInvalid("图片输出字段无效")
        val visible = node.get("foodVisible") ?: throw AgentOutputInvalid("缺少可见食物标志")
        if (!visible.isBoolean) throw AgentOutputInvalid("可见食物标志无效")
        val recipeNode = node.get("candidateRecipeId")
        val candidate = if (recipeNode == null || recipeNode.isNull) null else {
            if (!recipeNode.isIntegralNumber || recipeNode.longValue() !in allowed) throw AgentOutputInvalid("菜谱编号不在本餐菜单")
            recipeNode.longValue()
        }
        if (!visible.booleanValue() && candidate != null) throw AgentOutputInvalid("无食物时不能给出菜谱")
        fun checked(field: String): List<String> {
            val array = node.get(field) ?: throw AgentOutputInvalid("缺少 $field")
            if (!array.isArray || array.size() > 5) throw AgentOutputInvalid("$field 数量无效")
            return array.values().map {
                if (!it.isTextual || it.asText().isBlank() || it.asText().length > 120) throw AgentOutputInvalid("$field 内容无效")
                it.asText().trim()
            }
        }
        return Triple(candidate, checked("visibleObservations"), checked("needsReview"))
    }

    private fun fail(photoId: Long, code: String) {
        jdbc.update("UPDATE photo_analyses SET status='FAILED',error_code=?,completed_at=CURRENT_TIMESTAMP WHERE photo_id=? AND status='RUNNING'", code, photoId)
    }

    private fun strings(raw: String?): List<String> {
        if (raw == null) return emptyList()
        val node: JsonNode = json.readTree(raw)
        return node.values().map { it.asText() }
    }
}
