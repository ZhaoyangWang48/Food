package com.yanxu.api.phasefive

import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MealView
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import com.yanxu.api.ops.WorkspaceRequestContext
import java.math.BigDecimal

data class CopyHistoryInput(val expectedVersion: Long)
data class CopiedMealView(val meal: MealView, val sourceMealId: Long)
data class DurationEstimateView(val recipeId: Long, val sampleCount: Int, val recipeStepMinutes: Int, val historicalMedianMinutes: Int?, val recommendedMinutes: Int?)
data class FlavorSuggestion(val flavor: String, val sentiment: String, val likes: Int, val dislikes: Int)
data class ConfirmFlavorInput(val expectedVersion: Long, val flavor: String)
data class ConfirmedFlavorView(val profileId: Long, val flavorPreferences: List<String>, val version: Long)

@RestController
@RequestMapping("/api/v1")
class LearningController(private val learning: LearningService) {
    @PostMapping("/meals/{targetMealId}/copy-from-history/{sourceMealId}")
    fun copy(@PathVariable targetMealId: Long, @PathVariable sourceMealId: Long, @RequestBody input: CopyHistoryInput) =
        learning.copyMenu(targetMealId, sourceMealId, input)

    @GetMapping("/recipes/{recipeId}/duration-estimate")
    fun duration(@PathVariable recipeId: Long) = learning.duration(recipeId)

    @GetMapping("/profiles/{profileId}/flavor-suggestions")
    fun suggestions(@PathVariable profileId: Long) = learning.suggestions(profileId)

    @PostMapping("/profiles/{profileId}/flavor-suggestions/confirm")
    fun confirm(@PathVariable profileId: Long, @RequestBody input: ConfirmFlavorInput) = learning.confirm(profileId, input)
}

@Service
class LearningService(private val jdbc: JdbcTemplate, private val meals: MealService) {
    @Transactional
    fun copyMenu(targetMealId: Long, sourceMealId: Long, input: CopyHistoryInput): CopiedMealView {
        meals.lockFoodCatalog()
        val source = meals.getMeal(sourceMealId)
        require(source.status == "COMPLETED") { "只能复制已完成聚餐的菜单" }
        val target = meals.getMeal(targetMealId)
        require(target.status == "DRAFT" && target.restrictionsConfirmed) { "目标聚餐须为草稿并确认参与者禁忌" }
        if (target.version != input.expectedVersion) throw Conflict("目标聚餐版本已变化")
        val items = jdbc.query("SELECT recipe_id,servings,locked_item FROM menu_items WHERE meal_id=? ORDER BY id", { rs, _ ->
            MenuItemInput(rs.getLong(1), rs.getBigDecimal(2), rs.getBoolean(3))
        }, sourceMealId)
        require(items.isNotEmpty()) { "历史菜单为空" }
        // saveMenu rechecks published recipes, current allergies, locked items and optimistic version.
        val copied = meals.saveMenu(targetMealId, MenuInput(input.expectedVersion, items))
        jdbc.update("UPDATE meals SET copied_from_meal_id=? WHERE id=?", sourceMealId, targetMealId)
        return CopiedMealView(copied, sourceMealId)
    }

    @Transactional(readOnly = true)
    fun duration(recipeId: Long): DurationEstimateView {
        val exists = jdbc.queryForObject("SELECT COUNT(*) FROM recipes WHERE id=? AND (workspace_id=? OR catalog_origin='BUILTIN')", Int::class.java, recipeId, WorkspaceRequestContext.workspaceId()) ?: 0
        if (exists == 0) throw NoSuchElementException("菜谱不存在")
        val seconds = jdbc.queryForObject("SELECT COALESCE(SUM(duration_seconds),0) FROM recipe_steps WHERE recipe_id=?", Int::class.java, recipeId) ?: 0
        val baseline = (seconds + 59) / 60
        val samples = jdbc.query("""SELECT f.actual_minutes FROM meal_dish_feedback f
            JOIN meals m ON m.id=f.meal_id WHERE f.recipe_id=? AND m.workspace_id=? AND m.status='COMPLETED'
            AND f.actual_minutes BETWEEN 1 AND 720 ORDER BY f.actual_minutes""", { rs, _ -> rs.getInt(1) }, recipeId, WorkspaceRequestContext.workspaceId())
        if (samples.size < 3) return DurationEstimateView(recipeId, samples.size, baseline, null, null)
        val median = if (samples.size % 2 == 1) samples[samples.size / 2] else
            (samples[samples.size / 2 - 1] + samples[samples.size / 2]) / 2
        return DurationEstimateView(recipeId, samples.size, baseline, median, maxOf(baseline, median))
    }

    @Transactional(readOnly = true)
    fun suggestions(profileId: Long): List<FlavorSuggestion> {
        profile(profileId)
        val rows = jdbc.query("""SELECT r.flavor_tags,f.sentiment FROM person_recipe_feedback f
            JOIN meal_participants p ON p.id=f.meal_participant_id
            JOIN meals m ON m.id=f.meal_id JOIN recipes r ON r.id=f.recipe_id
            WHERE p.profile_id=? AND m.workspace_id=? AND m.status='COMPLETED'""", { rs, _ -> rs.getString(1) to rs.getString(2) }, profileId, WorkspaceRequestContext.workspaceId())
        val counts = mutableMapOf<String, Pair<Int, Int>>()
        rows.forEach { (tags, sentiment) ->
            tags.split('|').map(String::trim).filter(String::isNotBlank).distinct().forEach { flavor ->
                val old = counts[flavor] ?: (0 to 0)
                counts[flavor] = when (sentiment) {
                    "LIKE" -> old.first + 1 to old.second
                    "DISLIKE" -> old.first to old.second + 1
                    else -> old
                }
            }
        }
        return counts.mapNotNull { (flavor, count) ->
            val verdict = when {
                count.first >= 2 && count.first > count.second -> "LIKE"
                count.second >= 2 && count.second > count.first -> "DISLIKE"
                else -> null
            }
            verdict?.let { FlavorSuggestion(flavor, it, count.first, count.second) }
        }.sortedBy { it.flavor }
    }

    @Transactional
    fun confirm(profileId: Long, input: ConfirmFlavorInput): ConfirmedFlavorView {
        val row = profile(profileId)
        if (row.second != input.expectedVersion) throw Conflict("档案版本已变化，请刷新后重试")
        val flavor = input.flavor.trim()
        require(suggestions(profileId).any { it.flavor == flavor && it.sentiment == "LIKE" }) { "该口味没有足够的喜欢反馈，不能确认" }
        val updated = (row.first.split('|').map(String::trim).filter(String::isNotBlank) + flavor).distinct()
        require(updated.joinToString("|").length <= 500) { "偏好字段长度超出限制" }
        val changed = jdbc.update("UPDATE person_profiles SET flavor_preferences=?,version=version+1 WHERE id=? AND workspace_id=? AND version=? AND archived=FALSE",
            updated.joinToString("|"), profileId, WorkspaceRequestContext.workspaceId(), input.expectedVersion)
        if (changed != 1) throw Conflict("档案版本已变化，请刷新后重试")
        return ConfirmedFlavorView(profileId, updated, input.expectedVersion + 1)
    }

    private fun profile(id: Long): Pair<String, Long> = jdbc.query(
        "SELECT flavor_preferences,version FROM person_profiles WHERE id=? AND workspace_id=? AND archived=FALSE",
        { rs, _ -> rs.getString(1) to rs.getLong(2) }, id, WorkspaceRequestContext.workspaceId()
    ).firstOrNull() ?: throw NoSuchElementException("档案不存在或已归档")
}
