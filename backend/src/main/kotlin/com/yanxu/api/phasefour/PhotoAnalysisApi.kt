package com.yanxu.api.phasefour

import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasetwo.MealService
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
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
    val unknownEntryCount: Int, val complete: Boolean, val calculatedEntryCount: Int, val partialEntryCount: Int, val menu: MenuNutritionView,
    val caution: String = "仅汇总已逐张确认的照片。重复拍摄同一份食物会重复计入，请只确认一张；仅累计能估算的食材")

@RestController
@RequestMapping("/api/v1/meals/{mealId}")
@ConditionalOnProperty(name = ["yanxu.storage.enabled"], havingValue = "true")
class PhotoAnalysisController(private val analysis: PhotoAnalysisService) {
    @PostMapping("/photos/{photoId}/analyze") fun analyze(@PathVariable mealId: Long, @PathVariable photoId: Long) = analysis.analyze(mealId, photoId)
    @GetMapping("/photos/{photoId}/analysis") fun get(@PathVariable mealId: Long, @PathVariable photoId: Long) = analysis.get(mealId, photoId)
    @PutMapping("/photos/{photoId}/food-entry")
    fun confirm(@PathVariable mealId: Long, @PathVariable photoId: Long, @RequestBody input: ConfirmFoodInput) = analysis.confirm(mealId, photoId, input)
    @DeleteMapping("/photos/{photoId}/food-entry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteFoodEntry(@PathVariable mealId: Long, @PathVariable photoId: Long) = analysis.deleteFoodEntry(mealId, photoId)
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
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    private data class StoredAnalysis(val requestId: String, val view: PhotoAnalysisView)

    private sealed interface Claim {
        data class Replay(val view: PhotoAnalysisView) : Claim
        data class Started(val requestId: String, val previousRequestId: String?) : Claim
        data class Rejected(val reason: String) : Claim
    }

    private data class Outcome(
        val status: String, val candidate: Long? = null, val observations: List<String> = emptyList(),
        val flags: List<String> = emptyList(), val errorCode: String? = null,
    )

    @EventListener(ApplicationReadyEvent::class)
    fun recoverInterrupted() {
        transactions.executeWithoutResult {
            jdbc.update("""UPDATE photo_analyses p JOIN photo_analysis_attempts a ON a.request_id=p.request_id
                SET p.status='FAILED',p.model_name=a.model_name,p.created_at=a.created_at,p.error_code='INTERRUPTED',
                    p.candidate_recipe_id=NULL,p.observations_json=NULL,p.review_flags_json=NULL,p.prompt_tokens=NULL,p.completion_tokens=NULL,
                    p.completed_at=CURRENT_TIMESTAMP WHERE p.status='RUNNING'""")
            jdbc.update("UPDATE photo_analysis_attempts SET status='FAILED' WHERE status='RUNNING'")
        }
    }

    fun analyze(mealId: Long, photoId: Long): PhotoAnalysisView {
        photos.requireActive(mealId, photoId)
        val observed = find(mealId, photoId)
        if (observed != null && observed.view.status != "FAILED") return observed.view
        val claim = when (val result = reserve(mealId, photoId, observed?.requestId)) {
            is Claim.Replay -> return result.view
            is Claim.Started -> result
            is Claim.Rejected -> throw AgentUnavailable(result.reason)
        }
        val (photo, bytes, menu) = try {
            val (photo, bytes) = photos.download(mealId, photoId)
            Triple(photo, bytes, meals.getMeal(mealId).items.map { it.recipeId to it.recipeName })
        } catch (error: Exception) {
            try {
                release(photoId, claim)
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
        var reply: VisionReply? = null
        val outcome = try {
            val result = model.analyze(bytes, photo.mimeType, menu)
            reply = result
            val (candidate, observations, flags) = validate(result.content, menu.map { it.first }.toSet())
            Outcome(if (candidate == null) "UNKNOWN" else "READY", candidate, observations, flags)
        } catch (invalid: AgentOutputInvalid) {
            invalid.reply?.let { reply = VisionReply("", it.promptTokens, it.completionTokens) }
            Outcome("FAILED", errorCode = "INVALID_OUTPUT")
        } catch (failure: KimiCallFailure) {
            Outcome("FAILED", errorCode = failure.code)
        } catch (_: Exception) {
            Outcome("FAILED", errorCode = "PROVIDER_ERROR")
        }
        finish(photoId, claim.requestId, outcome, reply)
        return get(mealId, photoId)
    }

    private fun reserve(mealId: Long, photoId: Long, observedRequestId: String?): Claim = requireNotNull(transactions.execute {
        // Lock the owning workspace across photos and meals while reserving a quota slot.
        val workspaceId = jdbc.query("""SELECT w.id FROM personal_workspaces w JOIN meals m ON m.workspace_id=w.id
            JOIN meal_photos p ON p.meal_id=m.id WHERE w.id=? AND m.id=? AND p.id=? AND p.status='ACTIVE' FOR UPDATE""",
            { rs, _ -> rs.getLong(1) }, WorkspaceRequestContext.workspaceId(), mealId, photoId).firstOrNull()
            ?: throw NoSuchElementException("照片不存在或已删除")
        val previous = find(mealId, photoId)
        if (previous != null && (previous.view.status != "FAILED" || previous.requestId != observedRequestId)) {
            return@execute Claim.Replay(previous.view)
        }
        if (!model.available()) return@execute Claim.Rejected("图片模型未配置；仍可手动确认照片中的菜品")
        val today = jdbc.queryForObject("""SELECT COUNT(*) FROM photo_analysis_attempts
            WHERE workspace_id=? AND created_at >= CURRENT_DATE()""", Int::class.java, workspaceId) ?: 0
        if (today >= dailyLimit) return@execute Claim.Rejected("今日图片分析额度已用尽；仍可手动确认菜品")
        val requestId = UUID.randomUUID().toString()
        if (previous == null) {
            jdbc.update("INSERT INTO photo_analyses(photo_id,meal_id,request_id,model_name,status) VALUES(?,?,?,?,'RUNNING')",
                photoId, mealId, requestId, modelName)
        } else {
            jdbc.update("UPDATE photo_analyses SET request_id=?,status='RUNNING' WHERE photo_id=?", requestId, photoId)
        }
        jdbc.update("INSERT INTO photo_analysis_attempts(request_id,workspace_id,model_name,status) VALUES(?,?,?,'RUNNING')",
            requestId, workspaceId, modelName)
        Claim.Started(requestId, previous?.requestId)
    })

    private fun release(photoId: Long, claim: Claim.Started) {
        transactions.executeWithoutResult {
            val previousId = claim.previousRequestId
            if (previousId == null) {
                jdbc.update("DELETE FROM photo_analyses WHERE photo_id=? AND request_id=? AND status='RUNNING'", photoId, claim.requestId)
            } else {
                jdbc.update("UPDATE photo_analyses SET request_id=?,status='FAILED' WHERE photo_id=? AND request_id=? AND status='RUNNING'",
                    previousId, photoId, claim.requestId)
            }
            jdbc.update("DELETE FROM photo_analysis_attempts WHERE request_id=? AND status='RUNNING'", claim.requestId)
        }
    }

    private fun finish(photoId: Long, requestId: String, outcome: Outcome, reply: VisionReply?) {
        transactions.executeWithoutResult {
            jdbc.update("""UPDATE photo_analyses p JOIN photo_analysis_attempts a ON a.request_id=p.request_id
                SET p.status=?,p.model_name=a.model_name,p.created_at=a.created_at,p.candidate_recipe_id=?,p.observations_json=?,
                    p.review_flags_json=?,p.error_code=?,p.prompt_tokens=?,p.completion_tokens=?,p.completed_at=CURRENT_TIMESTAMP
                WHERE p.photo_id=? AND p.request_id=? AND p.status='RUNNING'""",
                outcome.status, outcome.candidate, json.writeValueAsString(outcome.observations), json.writeValueAsString(outcome.flags),
                outcome.errorCode, reply?.promptTokens, reply?.completionTokens, photoId, requestId)
            jdbc.update("""UPDATE photo_analysis_attempts SET status=?,prompt_tokens=?,completion_tokens=?
                WHERE request_id=? AND status='RUNNING'""", outcome.status, reply?.promptTokens, reply?.completionTokens, requestId)
        }
    }

    fun get(mealId: Long, photoId: Long): PhotoAnalysisView {
        photos.requireActive(mealId, photoId)
        return find(mealId, photoId)?.view ?: throw NoSuchElementException("照片尚未分析")
    }

    private fun find(mealId: Long, photoId: Long): StoredAnalysis? = jdbc.query(
        """SELECT request_id,status,candidate_recipe_id,observations_json,review_flags_json,error_code,prompt_tokens,completion_tokens
            FROM photo_analyses WHERE photo_id=? AND meal_id=?""", { rs, _ ->
            val status = rs.getString("status")
            val view = if (status == "RUNNING") PhotoAnalysisView(photoId, status, null, emptyList(), emptyList(), null, null, null)
            else PhotoAnalysisView(photoId, status, rs.getLong("candidate_recipe_id").takeUnless { rs.wasNull() },
                strings(rs.getString("observations_json")), strings(rs.getString("review_flags_json")), rs.getString("error_code"),
                rs.getInt("prompt_tokens").takeUnless { rs.wasNull() }, rs.getInt("completion_tokens").takeUnless { rs.wasNull() })
            StoredAnalysis(rs.getString("request_id"), view)
        }, photoId, mealId
    ).firstOrNull()

    fun confirm(mealId: Long, photoId: Long, input: ConfirmFoodInput): FoodEntryView {
        photos.requireActive(mealId, photoId)
        val meal = meals.getMeal(mealId)
        require(meal.items.any { it.recipeId == input.recipeId }) { "只能确认本餐菜单中的菜谱" }
        require(input.consumedServings > BigDecimal.ZERO && input.consumedServings <= BigDecimal(100)) { "食用份数须大于0且不超过100" }
        val estimate = nutrition.recipe(input.recipeId, input.consumedServings)
        val updated = jdbc.update("""INSERT INTO photo_food_entries(photo_id,meal_id,recipe_id,consumed_servings,nutrition_status,kcal,protein_grams,
            fat_grams,carbs_grams,missing_json,sources_json,approximate)
            SELECT p.id,p.meal_id,?,?,?,?,?,?,?,?,?,? FROM meal_photos p WHERE p.id=? AND p.meal_id=? AND p.status='ACTIVE'
            ON DUPLICATE KEY UPDATE recipe_id=VALUES(recipe_id),consumed_servings=VALUES(consumed_servings),nutrition_status=VALUES(nutrition_status),
            kcal=VALUES(kcal),protein_grams=VALUES(protein_grams),fat_grams=VALUES(fat_grams),carbs_grams=VALUES(carbs_grams),
            missing_json=VALUES(missing_json),sources_json=VALUES(sources_json),approximate=VALUES(approximate),confirmed_at=CURRENT_TIMESTAMP""",
            input.recipeId, input.consumedServings, estimate.status, estimate.kcal, estimate.proteinGrams,
            estimate.fatGrams, estimate.carbsGrams, json.writeValueAsString(estimate.missingIngredients), json.writeValueAsString(estimate.sources),
            estimate.approximate, photoId, mealId)
        if (updated == 0) photos.requireActive(mealId, photoId)
        return FoodEntryView(photoId, input.recipeId, input.consumedServings, estimate)
    }

    fun deleteFoodEntry(mealId: Long, photoId: Long) {
        val deleted = jdbc.update("""DELETE e FROM photo_food_entries e JOIN meal_photos p ON p.id=e.photo_id AND p.meal_id=e.meal_id
            JOIN meals m ON m.id=p.meal_id WHERE p.id=? AND p.meal_id=? AND p.status='ACTIVE' AND m.workspace_id=?""",
            photoId, mealId, WorkspaceRequestContext.workspaceId())
        if (deleted == 0) photos.requireActive(mealId, photoId)
    }

    fun mealNutrition(mealId: Long): MealNutritionView = nutrition.meal(mealId)

    private fun validate(raw: String, allowed: Set<Long>): Triple<Long?, List<String>, List<String>> {
        val node = readAgentObject(json, raw, 4000)
        if (node.properties().any { it.key !in setOf("foodVisible", "candidateRecipeId", "visibleObservations", "needsReview") })
            throw AgentOutputInvalid("图片输出字段无效")
        val visible = node.get("foodVisible") ?: throw AgentOutputInvalid("缺少可见食物标志")
        if (!visible.isBoolean) throw AgentOutputInvalid("可见食物标志无效")
        val recipeNode = node.get("candidateRecipeId")
        val candidate = if (recipeNode == null || recipeNode.isNull) null else {
            if (!recipeNode.isIntegralNumber || !recipeNode.canConvertToLong() || recipeNode.longValue() !in allowed) throw AgentOutputInvalid("菜谱编号不在本餐菜单")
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

    private fun strings(raw: String?): List<String> {
        if (raw == null) return emptyList()
        val node: JsonNode = json.readTree(raw)
        return node.values().map { it.asText() }
    }
}
