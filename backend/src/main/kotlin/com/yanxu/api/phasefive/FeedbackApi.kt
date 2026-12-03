package com.yanxu.api.phasefive

import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MealView
import com.yanxu.api.phasetwo.MealSummaryView
import com.yanxu.api.phaseone.Gender
import com.yanxu.api.phaseone.AvatarMode
import com.yanxu.api.phaseone.PersonAppearance
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import com.yanxu.api.ops.WorkspaceRequestContext

data class DishFeedbackInput(val satisfaction: Int? = null, val difficultyNote: String? = null, val actualMinutes: Int? = null, val notes: String? = null)
data class PersonFeedbackInput(val sentiment: String, val reason: String? = null)
data class DishFeedbackView(val menuItemId: Long, val recipeId: Long, val recipeVersion: Int, val satisfaction: Int?, val difficultyNote: String?, val actualMinutes: Int?, val notes: String?)
data class PersonFeedbackView(val menuItemId: Long, val participantId: Long, val recipeId: Long, val recipeVersion: Int, val sentiment: String, val reason: String?)
data class ParticipantSnapshot(val id: Long, val displayName: String, val ageGroup: String, val allergies: List<String>, val dietaryRestrictions: List<String>, val participantKey: String? = null, val gender: Gender = Gender.UNSPECIFIED, val avatarMode: AvatarMode = AvatarMode.AUTO, val avatarKey: String = "avatar.unknown.neutral", val active: Boolean = true)
data class MenuSnapshot(val id: Long, val recipeId: Long, val recipeVersion: Int, val recipeName: String, val servings: java.math.BigDecimal, val locked: Boolean)
data class PurchaseSnapshot(val batchId: Long, val status: String, val ingredientName: String, val requestedQuantity: java.math.BigDecimal, val boughtQuantity: java.math.BigDecimal?, val unit: String, val actualUnitPrice: java.math.BigDecimal?)
data class CookingSnapshot(val taskId: Long, val recipeId: Long, val dishName: String, val instruction: String, val state: String, val plannedSeconds: Int, val startedAt: java.time.LocalDateTime?, val completedAt: java.time.LocalDateTime?)
data class InventorySnapshot(val ingredientName: String, val quantityChange: java.math.BigDecimal, val unit: String, val sourceType: String)
data class ScheduleSnapshot(val planVersion: Int, val mode: String, val solverStatus: String, val planState: String, val estimatedFinishSeconds: Int?)
data class FoodSnapshot(val photoId: Long, val recipeId: Long, val consumedServings: java.math.BigDecimal, val nutritionStatus: String, val kcal: java.math.BigDecimal?, val proteinGrams: java.math.BigDecimal?, val fatGrams: java.math.BigDecimal?, val carbsGrams: java.math.BigDecimal?)
data class CollaborationMemberSummary(val memberId: Long, val displayName: String, val completedSteps: Int)
data class CollaborationSummary(val members: List<CollaborationMemberSummary>, val acceptedHandoffs: Int)
data class HistoryView(val meal: MealView, val participants: List<ParticipantSnapshot>, val menu: List<MenuSnapshot>, val dishFeedback: List<DishFeedbackView>, val personFeedback: List<PersonFeedbackView>, val purchases: List<PurchaseSnapshot>, val cooking: List<CookingSnapshot>, val inventory: List<InventorySnapshot>, val schedules: List<ScheduleSnapshot>, val foodEntries: List<FoodSnapshot>, val copiedFromMealId: Long?, val ticketRevision: Long? = null, val collaboration: CollaborationSummary? = null)
data class HistorySummaryView(val meal: MealSummaryView, val completedAt: java.time.LocalDateTime?, val menuCount: Int)

@RestController
@RequestMapping("/api/v1")
class FeedbackController(private val feedback: FeedbackService) {
    @GetMapping("/history") fun history() = feedback.history()
    @GetMapping("/history/summaries") fun summaries() = feedback.summaries()
    @GetMapping("/history/{mealId}") fun meal(@PathVariable mealId: Long) = feedback.detail(mealId)
    @PutMapping("/meals/{mealId}/menu-items/{itemId}/feedback")
    fun dish(@PathVariable mealId: Long, @PathVariable itemId: Long, @RequestBody input: DishFeedbackInput) = feedback.saveDish(mealId, itemId, input)
    @PutMapping("/meals/{mealId}/menu-items/{itemId}/participants/{participantId}/feedback")
    fun person(@PathVariable mealId: Long, @PathVariable itemId: Long, @PathVariable participantId: Long, @RequestBody input: PersonFeedbackInput) = feedback.savePerson(mealId, itemId, participantId, input)
}

@Service
class FeedbackService(private val jdbc: JdbcTemplate, private val meals: MealService) {
    @Transactional(readOnly = true)
    fun history(): List<HistoryView> = jdbc.query("SELECT id FROM meals WHERE status='COMPLETED' AND workspace_id=? ORDER BY id DESC", { rs, _ -> rs.getLong(1) }, WorkspaceRequestContext.workspaceId()).map(::detail)

    @Transactional(readOnly = true)
    fun summaries(): List<HistorySummaryView> {
        val completedAt = jdbc.query("""SELECT t.meal_id,MAX(t.actual_completed_at) FROM cooking_tasks t
            JOIN meals m ON m.id=t.meal_id WHERE m.status='COMPLETED' AND m.workspace_id=? GROUP BY t.meal_id""", { rs, _ ->
            rs.getLong(1) to rs.getTimestamp(2)?.toLocalDateTime()
        }, WorkspaceRequestContext.workspaceId()).toMap()
        return meals.listMealSummaries().filter { it.status == "COMPLETED" }.map { meal ->
            HistorySummaryView(meal, completedAt[meal.id], meal.items.size)
        }
    }

    @Transactional(readOnly = true)
    fun detail(mealId: Long): HistoryView {
        val meal = meals.getMeal(mealId)
        require(meal.status == "COMPLETED") { "只有已完成聚餐可进入历史" }
        val participants = jdbc.query("SELECT p.id,p.display_name,p.age_group,p.allergies,p.dietary_restrictions,p.participant_key,p.gender,p.avatar_mode,p.avatar_key,p.active FROM meal_participants p WHERE p.meal_id=? AND (p.active=TRUE OR EXISTS(SELECT 1 FROM person_recipe_feedback f WHERE f.meal_participant_id=p.id)) ORDER BY p.sort_order,p.id", { rs, _ ->
            val gender = Gender.valueOf(rs.getString(7)); val mode = AvatarMode.valueOf(rs.getString(8))
            ParticipantSnapshot(rs.getLong(1), rs.getString(2), rs.getString(3), split(rs.getString(4)), split(rs.getString(5)), rs.getString(6), gender, mode, PersonAppearance.resolve(rs.getString(3), gender, mode, rs.getString(9)), rs.getBoolean(10))
        }, mealId)
        val menu = jdbc.query("SELECT mi.id,mi.recipe_id,r.version_number,r.name,mi.servings,mi.locked_item FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id WHERE mi.meal_id=? ORDER BY mi.id", { rs, _ ->
            MenuSnapshot(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4), rs.getBigDecimal(5), rs.getBoolean(6))
        }, mealId)
        val dishes = jdbc.query("SELECT menu_item_id,recipe_id,recipe_version,satisfaction,difficulty_note,actual_minutes,notes FROM meal_dish_feedback WHERE meal_id=? ORDER BY menu_item_id", { rs, _ ->
            DishFeedbackView(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getInt(4).takeUnless { rs.wasNull() }, rs.getString(5), rs.getInt(6).takeUnless { rs.wasNull() }, rs.getString(7))
        }, mealId)
        val people = jdbc.query("SELECT menu_item_id,meal_participant_id,recipe_id,recipe_version,sentiment,reason FROM person_recipe_feedback WHERE meal_id=? ORDER BY menu_item_id,meal_participant_id", { rs, _ ->
            PersonFeedbackView(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4), rs.getString(5), rs.getString(6))
        }, mealId)
        val purchases = jdbc.query("""SELECT pb.id,pb.status,i.name,pl.requested_quantity,pl.bought_quantity,pl.unit,pl.actual_unit_price
            FROM purchase_batches pb JOIN purchase_lines pl ON pl.batch_id=pb.id JOIN ingredients i ON i.id=pl.ingredient_id
            WHERE pb.meal_id=? ORDER BY pb.id,pl.id""", { rs, _ ->
            PurchaseSnapshot(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getString(6), rs.getBigDecimal(7))
        }, mealId)
        val cooking = jdbc.query("""SELECT id,recipe_id,dish_name,instruction_text,state,duration_seconds,actual_started_at,actual_completed_at
            FROM cooking_tasks WHERE meal_id=? ORDER BY menu_item_id,step_order""", { rs, _ ->
            CookingSnapshot(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getTimestamp(7)?.toLocalDateTime(), rs.getTimestamp(8)?.toLocalDateTime())
        }, mealId)
        val inventory = jdbc.query("""SELECT i.name,m.delta_quantity,m.unit,m.source_type FROM inventory_movements m
            JOIN ingredients i ON i.id=m.ingredient_id WHERE m.workspace_id=? AND ((m.source_type='COOKING' AND m.source_id=?)
            OR (m.source_type='PURCHASE' AND m.source_id IN
                (SELECT pl.id FROM purchase_lines pl JOIN purchase_batches pb ON pb.id=pl.batch_id WHERE pb.meal_id=?)) )
            ORDER BY m.id""", { rs, _ -> InventorySnapshot(rs.getString(1), rs.getBigDecimal(2), rs.getString(3), rs.getString(4)) }, WorkspaceRequestContext.workspaceId(), mealId, mealId)
        val schedules = jdbc.query("SELECT plan_version,mode,solver_status,plan_state,estimated_finish_seconds FROM schedule_plans WHERE meal_id=? ORDER BY plan_version", { rs, _ ->
            ScheduleSnapshot(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5).takeUnless { rs.wasNull() })
        }, mealId)
        val foodEntries = jdbc.query("""SELECT e.photo_id,e.recipe_id,e.consumed_servings,e.nutrition_status,e.kcal,e.protein_grams,e.fat_grams,e.carbs_grams
            FROM photo_food_entries e JOIN meal_photos p ON p.id=e.photo_id WHERE e.meal_id=? AND p.status='ACTIVE' ORDER BY e.photo_id""", { rs, _ ->
            FoodSnapshot(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3), rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8))
        }, mealId)
        val copiedFrom = jdbc.queryForObject("SELECT copied_from_meal_id FROM meals WHERE id=?", Long::class.java, mealId)
        val kitchenMembers = jdbc.query("""SELECT km.id,km.display_name,(SELECT COUNT(*) FROM kitchen_audit ka
                WHERE ka.member_id=km.id AND ka.event_type='TASK_COMPLETED') FROM kitchen_members km
                JOIN kitchen_sessions ks ON ks.id=km.session_id WHERE ks.meal_id=? ORDER BY km.id""",
            { rs, _ -> CollaborationMemberSummary(rs.getLong(1), rs.getString(2), rs.getInt(3)) }, mealId)
        val collaboration = kitchenMembers.takeIf { it.isNotEmpty() }?.let { members ->
            val accepted = jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_handoffs h JOIN kitchen_sessions s ON s.id=h.session_id WHERE s.meal_id=? AND h.state='ACCEPTED'", Int::class.java, mealId) ?: 0
            CollaborationSummary(members, accepted)
        }
        return HistoryView(meal, participants, menu, dishes, people, purchases, cooking, inventory, schedules, foodEntries, copiedFrom, jdbc.query("SELECT revision FROM meal_tickets WHERE meal_id=?", { r, _ -> r.getLong(1) }, mealId).firstOrNull(), collaboration)
    }

    @Transactional
    fun saveDish(mealId: Long, itemId: Long, input: DishFeedbackInput): DishFeedbackView {
        completedMeal(mealId)
        require(input.satisfaction == null || input.satisfaction in 1..5) { "满意度须为1到5分" }
        require(input.actualMinutes == null || input.actualMinutes > 0) { "实际耗时须为正数" }
        val difficulty = clean(input.difficultyNote)
        val notes = clean(input.notes)
        val (recipeId, version) = recipeForItem(mealId, itemId)
        jdbc.update("""INSERT INTO meal_dish_feedback(meal_id,menu_item_id,recipe_id,recipe_version,satisfaction,difficulty_note,actual_minutes,notes)
            VALUES(?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE satisfaction=VALUES(satisfaction),difficulty_note=VALUES(difficulty_note),actual_minutes=VALUES(actual_minutes),notes=VALUES(notes)""",
            mealId, itemId, recipeId, version, input.satisfaction, difficulty, input.actualMinutes, notes)
        return DishFeedbackView(itemId, recipeId, version, input.satisfaction, difficulty, input.actualMinutes, notes)
    }

    @Transactional
    fun savePerson(mealId: Long, itemId: Long, participantId: Long, input: PersonFeedbackInput): PersonFeedbackView {
        completedMeal(mealId)
        require(input.sentiment in setOf("LIKE", "NEUTRAL", "DISLIKE")) { "评价只能是 LIKE、NEUTRAL 或 DISLIKE" }
        val exists = jdbc.queryForObject("SELECT COUNT(*) FROM meal_participants p WHERE p.id=? AND p.meal_id=? AND (p.active=TRUE OR EXISTS(SELECT 1 FROM person_recipe_feedback f WHERE f.meal_participant_id=p.id AND f.menu_item_id=?))", Int::class.java, participantId, mealId, itemId) ?: 0
        if (exists == 0) throw NoSuchElementException("本餐参与者不存在")
        val (recipeId, version) = recipeForItem(mealId, itemId)
        val reason = clean(input.reason)
        jdbc.update("""INSERT INTO person_recipe_feedback(meal_id,menu_item_id,meal_participant_id,recipe_id,recipe_version,sentiment,reason)
            VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE sentiment=VALUES(sentiment),reason=VALUES(reason)""",
            mealId, itemId, participantId, recipeId, version, input.sentiment, reason)
        return PersonFeedbackView(itemId, participantId, recipeId, version, input.sentiment, reason)
    }

    private fun completedMeal(mealId: Long) {
        require(meals.getMeal(mealId).status == "COMPLETED") { "聚餐完成后才能记录反馈" }
    }

    private fun recipeForItem(mealId: Long, itemId: Long): Pair<Long, Int> = jdbc.query(
        "SELECT mi.recipe_id,r.version_number FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id WHERE mi.id=? AND mi.meal_id=?",
        { rs, _ -> rs.getLong(1) to rs.getInt(2) }, itemId, mealId
    ).firstOrNull() ?: throw NoSuchElementException("本餐菜单项不存在")

    private fun clean(value: String?): String? {
        require(value == null || value.length <= 500) { "反馈文字不能超过500字" }
        return value?.trim()?.ifEmpty { null }
    }

    private fun split(value: String) = value.split('|').map(String::trim).filter(String::isNotBlank)
}
