package com.yanxu.api.phasetwo

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import com.yanxu.api.phasethree.KitchenCapacity
import com.yanxu.api.phasethree.CookingEvents
import com.yanxu.api.phasethree.snapshot
import com.yanxu.api.market.MarketPriceService
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Statement
import java.time.LocalDateTime
import java.util.UUID
import com.yanxu.api.phaseone.Gender
import com.yanxu.api.phaseone.AvatarMode
import com.yanxu.api.phaseone.PersonAppearance
import com.yanxu.api.phaseone.DislikedIngredientView
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.foodcatalog.FoodRequirementStorage
import com.yanxu.api.foodcatalog.FoodRequirementOwner
import com.yanxu.api.foodcatalog.FoodLabelService
import com.yanxu.api.foodcatalog.FoodLabelInput
import com.yanxu.api.foodcatalog.FoodLabelView
import com.yanxu.api.ops.WorkspaceRequestContext

class Conflict(message: String, val code: String? = null, val details: Map<String, Any?> = emptyMap()) : RuntimeException(message)

data class GuestInput(val displayName: String, val ageGroup: String, val allergies: List<String> = emptyList(), val dietaryRestrictions: List<String> = emptyList(), val notes: String = "", val participantKey: String? = null, val gender: Gender? = null, val avatarMode: AvatarMode? = null, val avatarKey: String? = null, val dislikedIngredientIds: List<Long>? = null, val profileId: Long? = null, val hometown: String? = null, val cuisinePreferences: List<String>? = null, val flavorPreferences: List<String>? = null, val allergySelection: FoodRequirementSelection? = null, val dietarySelection: FoodRequirementSelection? = null)
data class MealInput(val title: String, val occasion: String, val serveAt: LocalDateTime? = null, val budgetAmount: BigDecimal? = null, val profileIds: List<Long> = emptyList(), val guests: List<GuestInput> = emptyList(), val restrictionsConfirmed: Boolean = false, val targetDishCount: Int? = null, val participants: List<GuestInput>? = null)
data class EditMealInput(val expectedVersion: Long, val title: String, val occasion: String, val serveAt: LocalDateTime? = null, val budgetAmount: BigDecimal? = null, val profileIds: List<Long> = emptyList(), val guests: List<GuestInput> = emptyList(), val restrictionsConfirmed: Boolean = false, val targetDishCount: Int? = null, val participants: List<GuestInput>? = null, val clearTargetDishCount: Boolean = false) {
    fun effectiveDishCount(previous: Int?): Int? = if (clearTargetDishCount) null else targetDishCount ?: previous
}
data class ConfirmParticipantsInput(val expectedVersion: Long)
data class ScenarioUpdateInput(val expectedVersion: Long, val occasion: String, val serveAt: LocalDateTime? = null, val budgetAmount: BigDecimal? = null)
data class MenuItemInput(val recipeId: Long, val servings: BigDecimal, val locked: Boolean = false)
data class MenuInput(val expectedVersion: Long, val items: List<MenuItemInput>, val allowUnlock: Boolean = false)
data class InventoryAdjustInput(val ingredientId: Long, val deltaQuantity: BigDecimal, val operationKey: String, val note: String,
    val shoppingLineId: Long? = null, val expectedLineVersion: Long? = null)
data class PurchaseLineInput(val lineId: Long, val checked: Boolean, val boughtQuantity: BigDecimal? = null, val actualUnitPrice: BigDecimal? = null)
data class PurchaseCompleteInput(val batchId: Long, val operationKey: String, val lines: List<PurchaseLineInput>)
data class ShoppingEstimateInput(val expectedMealVersion: Long, val estimatedUnitPrice: BigDecimal?, val source: String? = null)
data class StartCookingInput(val operationKey: String)
data class SaveMealFoodLabelInput(val expectedMealVersion: Long, val operationKey: String, val label: FoodLabelInput)
data class SaveMealFoodLabelResult(val mealVersion: Long, val label: FoodLabelView)

data class ParticipantView(val displayName: String, val ageGroup: String, val allergies: List<String>, val dietaryRestrictions: List<String>, val profileId: Long? = null, val notes: String = "", val hometown: String? = null, val cuisinePreferences: List<String> = emptyList(), val flavorPreferences: List<String> = emptyList(), val participantKey: String? = null, val gender: Gender = Gender.UNSPECIFIED, val avatarMode: AvatarMode = AvatarMode.AUTO, val avatarKey: String = "avatar.unknown.neutral", val dislikedIngredientIds: List<Long> = emptyList(), val dislikedIngredients: List<DislikedIngredientView> = emptyList(), val allergySelection: FoodRequirementSelection? = null, val dietarySelection: FoodRequirementSelection? = null)
fun ParticipantView.toParticipantInput() = GuestInput(displayName, ageGroup, allergies, dietaryRestrictions, notes, participantKey, gender, avatarMode, avatarKey, dislikedIngredientIds, profileId, hometown, cuisinePreferences, flavorPreferences, allergySelection, dietarySelection)

data class MenuItemView(val recipeId: Long, val recipeName: String, val servings: BigDecimal, val locked: Boolean, val assetKey: String? = null, val menuItemId: Long? = null)
data class MealView(val id: Long, val title: String, val occasion: String, val serveAt: LocalDateTime?, val budgetAmount: BigDecimal?, val status: String, val version: Long, val restrictionsConfirmed: Boolean, val participants: List<ParticipantView>, val items: List<MenuItemView>, val capabilities: MealCapabilities = MealCapabilities(), val menuConflicts: List<MenuConflictView> = emptyList(), val unresolvedRestrictions: List<String> = emptyList(), val targetDishCount: Int? = null, val menuWarnings: List<MenuConflictView> = emptyList(), val unresolvedRestrictionDetails: List<UnresolvedRestrictionView> = emptyList(), val cookingMode: String = "SOLO")
/** List-only projection: safety decisions always use getMeal and its full evaluation. */
data class MealSummaryView(val id: Long, val title: String, val occasion: String, val serveAt: LocalDateTime?,
    val budgetAmount: BigDecimal?, val status: String, val version: Long, val restrictionsConfirmed: Boolean,
    val participants: List<ParticipantView>, val items: List<MenuItemView>, val targetDishCount: Int?, val cookingMode: String)
data class InventoryView(val ingredientId: Long, val ingredientName: String, val category: String, val quantity: BigDecimal, val unit: String, val assetKey: String? = null)
data class ShoppingLineView(val id: Long, val ingredientId: Long, val ingredientName: String, val category: String, val requestedQuantity: BigDecimal, val unit: String, val estimatedUnitPrice: BigDecimal?, val priceSource: String?, val priceUpdatedAt: LocalDateTime?, val checked: Boolean, val boughtQuantity: BigDecimal?, val actualUnitPrice: BigDecimal?, val version: Long = 0, val canPurchase: Boolean = false, val purchaseReason: String? = null, val canUndo: Boolean = false, val undoReason: String? = null, val reversibleQuantity: BigDecimal = BigDecimal.ZERO, val consumedQuantity: BigDecimal? = null, val suggestedPurchaseQuantity: BigDecimal = BigDecimal.ZERO, val consumptionRecords: List<ConsumptionRecordView> = emptyList(),
    val requiredQuantity: BigDecimal = requestedQuantity, val coveredByStockQuantity: BigDecimal = BigDecimal.ZERO)
data class InStockLineView(val ingredientId: Long, val ingredientName: String, val category: String, val unit: String,
    val requiredQuantity: BigDecimal, val coveredByStockQuantity: BigDecimal)
data class ShoppingView(val batchId: Long?, val status: String, val lines: List<ShoppingLineView>, val estimatedTotal: BigDecimal?, val unpricedCount: Int, val budgetAmount: BigDecimal?, val budgetExceeded: Boolean?, val purchasedLines: List<ShoppingLineView> = emptyList(), val mealVersion: Long = 0,
    val inStockLines: List<InStockLineView> = emptyList())

@Service
class MealService(private val jdbc: JdbcTemplate, private val ledger: InventoryLedger, private val restrictions: RestrictionEvaluator, private val json: JsonMapper, private val market: MarketPriceService, private val foodCatalog: FoodCatalogService, private val requirementStorage: FoodRequirementStorage, private val foodLabels: FoodLabelService,
    private val cookingEvents: CookingEvents) {
    /** Call before any consistent read in an outer transaction that will later mutate a menu. */
    @Transactional
    fun lockFoodCatalog() = foodCatalog.lockRelease()
    private val zero = BigDecimal.ZERO

    @Transactional(readOnly = true)
    fun listMeals(): List<MealView> = jdbc.query("SELECT id FROM meals WHERE workspace_id=? ORDER BY id DESC", { rs, _ -> rs.getLong(1) }, WorkspaceRequestContext.workspaceId()).map(::getMeal)

    @Transactional(readOnly = true)
    fun listMealSummaries(): List<MealSummaryView> {
        val workspaceId = WorkspaceRequestContext.workspaceId()
        val rows = jdbc.query("SELECT id,title,occasion,serve_at,budget_amount,status,version,target_dish_count,cooking_mode FROM meals WHERE workspace_id=? ORDER BY id DESC", { rs, _ ->
            MealSummaryView(rs.getLong("id"), rs.getString("title"), rs.getString("occasion"), rs.getTimestamp("serve_at")?.toLocalDateTime(),
                rs.getBigDecimal("budget_amount"), rs.getString("status"), rs.getLong("version"), true, emptyList(), emptyList(),
                rs.getInt("target_dish_count").takeUnless { rs.wasNull() }, rs.getString("cooking_mode"))
        }, workspaceId)
        val people = jdbc.query("""SELECT meal_id,display_name,age_group,participant_key,gender,avatar_mode,avatar_key
            FROM meal_participants WHERE active=TRUE AND meal_id IN (SELECT id FROM meals WHERE workspace_id=?) ORDER BY meal_id,sort_order,id""", { rs, _ ->
            val age = rs.getString("age_group")
            val gender = Gender.valueOf(rs.getString("gender"))
            val mode = AvatarMode.valueOf(rs.getString("avatar_mode"))
            rs.getLong("meal_id") to ParticipantView(rs.getString("display_name"), age, emptyList(), emptyList(),
                participantKey = rs.getString("participant_key"), gender = gender, avatarMode = mode,
                avatarKey = PersonAppearance.resolve(age, gender, mode, rs.getString("avatar_key")))
        }, workspaceId).groupBy({ it.first }, { it.second })
        val items = jdbc.query("""SELECT mi.meal_id,mi.recipe_id,r.name,mi.servings,mi.locked_item,r.asset_key,mi.id
            FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id JOIN meals m ON m.id=mi.meal_id WHERE m.workspace_id=? ORDER BY mi.meal_id,mi.id""", { rs, _ ->
            rs.getLong(1) to MenuItemView(rs.getLong(2), rs.getString(3), rs.getBigDecimal(4), rs.getBoolean(5), rs.getString(6), rs.getLong(7))
        }, workspaceId).groupBy({ it.first }, { it.second })
        return rows.map { it.copy(participants = people[it.id].orEmpty(), items = items[it.id].orEmpty()) }
    }

    @Transactional(readOnly = true)
    fun getMeal(id: Long): MealView {
        val row = jdbc.query("SELECT id,title,occasion,serve_at,budget_amount,status,version,restrictions_confirmed,target_dish_count,cooking_mode FROM meals WHERE id=? AND workspace_id=?", { rs, _ ->
            MealView(rs.getLong("id"), rs.getString("title"), rs.getString("occasion"), rs.getTimestamp("serve_at")?.toLocalDateTime(), rs.getBigDecimal("budget_amount"), rs.getString("status"), rs.getLong("version"), true, emptyList(), emptyList(), targetDishCount = rs.getInt("target_dish_count").takeUnless { rs.wasNull() }, cookingMode = rs.getString("cooking_mode"))
        }, id, WorkspaceRequestContext.workspaceId()).firstOrNull() ?: throw NoSuchElementException("聚餐 #$id 不存在")
        val participantRows = jdbc.query("SELECT display_name,age_group,allergies,dietary_restrictions,profile_id,notes,hometown,cuisine_preferences,flavor_preferences,participant_key,gender,avatar_mode,avatar_key,id FROM meal_participants WHERE meal_id=? AND active=TRUE ORDER BY sort_order,id", { rs, _ ->
            readParticipant(rs) to rs.getLong(14)
        }, id)
        val selections = requirementStorage.readParticipants(participantRows.map { it.second })
        val participants = participantRows.map { (person, rowId) -> person.copy(allergySelection = selections[rowId]?.get("ALLERGY"), dietarySelection = selections[rowId]?.get("DIETARY_RESTRICTION")) }
        val items = jdbc.query("SELECT mi.recipe_id,r.name,mi.servings,mi.locked_item,r.asset_key,mi.id FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id WHERE mi.meal_id=? ORDER BY mi.id", { rs, _ ->
            MenuItemView(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getBoolean(4), rs.getString(5), rs.getLong(6))
        }, id)
        val result = row.copy(participants = participants, items = items)
        val evaluation = if (restrictions.requiresVerifiedPeople() && row.status in setOf("COOKING", "COMPLETED")) {
            val snapshot = jdbc.query("SELECT evaluation_json FROM meal_food_review_snapshots WHERE meal_id=?", { rs, _ -> rs.getString(1) }, id).firstOrNull()
            if (snapshot == null) RestrictionEvaluation(emptyList(), listOf("历史核对依据未记录"))
            else json.readValue(snapshot, RestrictionEvaluation::class.java)
        } else restrictions.evaluate(items.map { it.recipeId }, participants, id)
        return result.copy(menuConflicts = evaluation.conflicts, unresolvedRestrictions = evaluation.unresolvedRestrictions, capabilities = capabilities(result, evaluation), menuWarnings = evaluation.warnings, unresolvedRestrictionDetails = evaluation.unresolvedDetails)
    }

    @Transactional
    fun createMeal(input: MealInput): MealView {
        foodCatalog.lockRelease()
        require(input.title.isNotBlank() && input.occasion.isNotBlank()) { "聚餐名称和场景必填" }
        require(input.budgetAmount == null || input.budgetAmount >= zero) { "预算不能为负数" }
        require(input.profileIds.distinct().size == input.profileIds.size) { "参与档案不能重复" }
        require(input.targetDishCount == null || input.targetDishCount in 1..12) { "菜品数量须在1到12之间" }
        val id = insert("INSERT INTO meals(title,occasion,serve_at,budget_amount,status,restrictions_confirmed,target_dish_count,workspace_id) VALUES(?,?,?,?,?,?,?,?)", input.title.trim(), input.occasion.trim(), input.serveAt, input.budgetAmount, "DRAFT", true, input.targetDishCount, WorkspaceRequestContext.workspaceId())
        writeParticipants(id, resolveParticipants(id, input.profileIds, input.guests, emptyList(), input.participants))
        market.snapshotDefaults(id)
        return getMeal(id)
    }

    private fun readParticipant(rs: java.sql.ResultSet): ParticipantView {
        val gender = Gender.valueOf(rs.getString(11)); val mode = AvatarMode.valueOf(rs.getString(12))
        val dislikes = dislikedIngredients("meal_participant_dislikes", "participant_id", rs.getLong(14))
        return ParticipantView(rs.getString(1), rs.getString(2), split(rs.getString(3)), split(rs.getString(4)), rs.getLong(5).takeUnless { rs.wasNull() }, rs.getString(6).orEmpty(), rs.getString(7), split(rs.getString(8)), split(rs.getString(9)), rs.getString(10), gender, mode, PersonAppearance.resolve(rs.getString(2), gender, mode, rs.getString(13)), dislikes.map { it.id }, dislikes)
    }

    private fun dislikedIngredients(table: String, column: String, id: Long): List<DislikedIngredientView> =
        jdbc.query("SELECT i.id,i.name FROM $table d JOIN ingredients i ON i.id=d.ingredient_id WHERE d.$column=? ORDER BY i.id", { r, _ -> DislikedIngredientView(r.getLong(1), r.getString(2)) }, id)

    private fun standardDislikes(ids: List<Long>): List<DislikedIngredientView> {
        require(ids.size <= 200 && ids.distinct().size == ids.size && ids.all { it > 0 }) { "不喜欢食材请选择不同的标准食材" }
        if (ids.isEmpty()) return emptyList()
        val found = jdbc.query("SELECT id,name FROM ingredients WHERE id IN (${ids.joinToString(",") { "?" }}) ORDER BY id", { r, _ -> DislikedIngredientView(r.getLong(1), r.getString(2)) }, *ids.toTypedArray())
        require(found.size == ids.size) { "不喜欢食材包含不存在的标准食材" }
        return found
    }

    private fun profileSnapshot(profileId: Long): ParticipantView = (jdbc.query("SELECT display_name,age_group,allergies,dietary_restrictions,notes,hometown,cuisine_preferences,flavor_preferences,gender,avatar_mode,avatar_key FROM person_profiles WHERE id=? AND workspace_id=? AND archived=FALSE", { r, _ ->
        val gender = Gender.valueOf(r.getString(9)); val mode = AvatarMode.valueOf(r.getString(10))
        val dislikes = dislikedIngredients("person_profile_dislikes", "profile_id", profileId)
        ParticipantView(r.getString(1), r.getString(2), split(r.getString(3)), split(r.getString(4)), profileId, r.getString(5).orEmpty(), r.getString(6), split(r.getString(7)), split(r.getString(8)), UUID.randomUUID().toString(), gender, mode, PersonAppearance.resolve(r.getString(2), gender, mode, r.getString(11)), dislikes.map { it.id }, dislikes)
    }, profileId, WorkspaceRequestContext.workspaceId()).firstOrNull() ?: throw NoSuchElementException("档案 #$profileId 不存在")).let { person ->
        val selections = requirementStorage.readProfiles(listOf(profileId))[profileId].orEmpty()
        person.copy(allergySelection = selections["ALLERGY"], dietarySelection = selections["DIETARY_RESTRICTION"])
    }

    private fun resolveParticipants(mealId: Long, profileIds: List<Long>, guests: List<GuestInput>, existing: List<ParticipantView>, complete: List<GuestInput>?): List<ParticipantView> {
        require(profileIds.distinct().size == profileIds.size) { "参与档案不能重复" }
        require(complete == null || (profileIds.isEmpty() && guests.isEmpty())) { "完整人员快照不能与旧人员数组同时提交" }
        require(guests.all { it.profileId == null }) { "临时人员不能借用档案身份，请使用完整人员快照" }
        val used = mutableSetOf<String>()
        val inactiveRows = jdbc.query("SELECT display_name,age_group,allergies,dietary_restrictions,profile_id,notes,hometown,cuisine_preferences,flavor_preferences,participant_key,gender,avatar_mode,avatar_key,id FROM meal_participants WHERE meal_id=? AND active=FALSE ORDER BY id", { r, _ -> readParticipant(r) to r.getLong(14) }, mealId)
        val inactiveSelections = requirementStorage.readParticipants(inactiveRows.map { it.second })
        val inactive = inactiveRows.map { (person, rowId) -> person.copy(allergySelection=inactiveSelections[rowId]?.get("ALLERGY"), dietarySelection=inactiveSelections[rowId]?.get("DIETARY_RESTRICTION")) }
        val known = (existing + inactive).distinctBy { it.participantKey }
        val oldByKey = known.associateBy { it.participantKey }
        val oldProfiles = known.filter { it.profileId != null }.distinctBy { it.profileId }.associateBy { it.profileId }
        fun identity(p: ParticipantView) = listOf(p.displayName, p.ageGroup, join(p.allergies), join(p.dietaryRestrictions), p.notes)
        fun resolve(g: GuestInput): ParticipantView {
            require(g.displayName.isNotBlank() && g.displayName.length <= 80 && g.ageGroup.isNotBlank() && g.ageGroup.length <= 32) { "人员称呼和年龄描述必填且不能过长" }
            require(g.notes.length <= 2000) { "人员备注不得超过2000字" }
            val requestedKey = g.participantKey?.let { value ->
                val normalized = runCatching { UUID.fromString(value).toString() }.getOrElse { throw IllegalArgumentException("人员标识须为UUID") }
                require(normalized.equals(value, true)) { "人员标识须为完整UUID" }; normalized
            }
            var prior = requestedKey?.let { oldByKey[it] }
            if (requestedKey != null && prior == null) {
                val owner = jdbc.query("SELECT meal_id FROM meal_participants WHERE participant_key=?", { r, _ -> r.getLong(1) }, requestedKey).firstOrNull()
                require(owner == null) { "人员标识不属于当前活动快照；不可跨餐次复用或重新分配" }
                require(g.profileId == null || g.profileId !in oldProfiles) { "该档案在本餐已有稳定人员标识，请保留原标识或省略后恢复旧快照" }
            }
            if (prior == null && requestedKey == null && g.profileId != null) prior = oldProfiles[g.profileId]
            if (prior == null && requestedKey == null && g.profileId == null) {
                val available = existing.filter { it.profileId == null && it.participantKey !in used }
                val draft = ParticipantView(g.displayName.trim(), g.ageGroup.trim(), split(join(g.allergies)), split(join(g.dietaryRestrictions)), notes = g.notes.trim())
                val exact = available.filter { identity(it) == identity(draft) }
                val matching = if (exact.isNotEmpty()) exact else available.filter { it.displayName == draft.displayName && it.ageGroup == draft.ageGroup }
                require(matching.size <= 1) { "同名临时人员无法可靠匹配，请恢复最新人员标识后再编辑" }
                prior = matching.singleOrNull() ?: available.singleOrNull()?.takeIf { (complete ?: guests).count { it.profileId == null && it.participantKey == null } == 1 }
            }
            require(prior == null || prior.profileId == g.profileId) { "已有人员标识不能改绑其他档案" }
            val base = prior ?: g.profileId?.let(::profileSnapshot)
            val key = prior?.participantKey ?: requestedKey ?: UUID.randomUUID().toString()
            require(used.add(requireNotNull(key))) { "人员标识不能重复" }
            val gender = g.gender ?: base?.gender ?: Gender.UNSPECIFIED
            val mode = g.avatarMode ?: base?.avatarMode ?: AvatarMode.AUTO
            val manual = g.avatarKey ?: base?.avatarKey?.takeIf { base.avatarMode == AvatarMode.MANUAL }
            PersonAppearance.validate(mode, manual)
            val dislikes = g.dislikedIngredientIds?.let(::standardDislikes) ?: base?.dislikedIngredients.orEmpty()
            fun resolveField(source: String, texts: List<String>, selection: FoodRequirementSelection?, oldTexts: List<String>?, oldSelection: FoodRequirementSelection?): Pair<List<String>, FoodRequirementSelection?> {
                val normalized = split(join(texts))
                if (selection == null) return normalized to oldSelection.takeIf { oldTexts == normalized }
                if (selection == oldSelection && normalized == oldTexts) return normalized to selection
                val prepared = foodCatalog.prepareRequirement(source, selection)
                return prepared.legacyValues to selection
            }
            val allergy = resolveField("ALLERGY", g.allergies, g.allergySelection, base?.allergies, base?.allergySelection)
            val dietary = resolveField("DIETARY_RESTRICTION", g.dietaryRestrictions, g.dietarySelection, base?.dietaryRestrictions, base?.dietarySelection)
            return ParticipantView(g.displayName.trim(), g.ageGroup.trim(), allergy.first, dietary.first, g.profileId, g.notes.trim(), g.hometown ?: base?.hometown, g.cuisinePreferences?.let { split(join(it)) } ?: base?.cuisinePreferences.orEmpty(), g.flavorPreferences?.let { split(join(it)) } ?: base?.flavorPreferences.orEmpty(), key, gender, mode, PersonAppearance.resolve(g.ageGroup, gender, mode, manual), dislikes.map { it.id }, dislikes, allergy.second, dietary.second)
        }
        val people = complete?.map(::resolve) ?: (profileIds.map { id ->
            val old = oldProfiles[id] ?: profileSnapshot(id)
            require(used.add(requireNotNull(old.participantKey))) { "人员标识不能重复" }; old
        } + guests.map(::resolve))
        require(people.mapNotNull { it.profileId }.distinct().size == people.count { it.profileId != null }) { "参与档案不能重复" }
        return people
    }

    private fun writeParticipants(id: Long, people: List<ParticipantView>) {
        data class Existing(val id: Long, val allergies: String, val dietary: String)
        val existing = jdbc.query("SELECT participant_key,id,allergies,dietary_restrictions FROM meal_participants WHERE meal_id=?", { r, _ -> r.getString(1) to Existing(r.getLong(2), r.getString(3), r.getString(4)) }, id).toMap()
        val existingSelections = requirementStorage.readParticipants(existing.values.map { it.id })
        jdbc.update("UPDATE meal_participants SET active=FALSE WHERE meal_id=?", id)
        people.forEachIndexed { position, p ->
            val key = requireNotNull(p.participantKey)
            val previous = existing[key]
            val rowId = previous?.id ?: insert("INSERT INTO meal_participants(meal_id,participant_key,display_name,age_group,allergies,dietary_restrictions) VALUES(?,?,?,?,?,?)", id, key, p.displayName, p.ageGroup, join(p.allergies), join(p.dietaryRestrictions))
            jdbc.update("UPDATE meal_participants SET profile_id=?,display_name=?,age_group=?,allergies=?,dietary_restrictions=?,notes=?,hometown=?,cuisine_preferences=?,flavor_preferences=?,gender=?,avatar_mode=?,avatar_key=?,active=TRUE,sort_order=? WHERE id=? AND meal_id=?", p.profileId, p.displayName, p.ageGroup, join(p.allergies), join(p.dietaryRestrictions), p.notes, p.hometown, join(p.cuisinePreferences), join(p.flavorPreferences), p.gender.name, p.avatarMode.name, p.avatarKey.takeIf { p.avatarMode == AvatarMode.MANUAL }, position, rowId, id)
            jdbc.update("DELETE FROM meal_participant_dislikes WHERE participant_id=?", rowId)
            p.dislikedIngredientIds.forEach { ingredient -> jdbc.update("INSERT INTO meal_participant_dislikes(participant_id,ingredient_id) VALUES(?,?)", rowId, ingredient) }
            val owner = FoodRequirementOwner.Participant(rowId)
            fun saveField(source: String, text: List<String>, selection: FoodRequirementSelection?, oldText: String?) {
                val before = existingSelections[rowId]?.get(source)
                if (previous != null && oldText == join(text) && before == selection && before != null) return
                if (previous == null && p.profileId != null) {
                    val profile = profileSnapshot(p.profileId)
                    val profileSelection = if (source == "ALLERGY") profile.allergySelection else profile.dietarySelection
                    val profileText = if (source == "ALLERGY") profile.allergies else profile.dietaryRestrictions
                    if (selection == profileSelection && selection != null && text == profileText && requirementStorage.copyProfileToParticipant(p.profileId, rowId, source)) return
                }
                val prepared = if (selection == null) foodCatalog.prepareLegacy(text) else foodCatalog.prepareRequirement(source, selection)
                requirementStorage.replace(owner, source, prepared, "PARTICIPANT_SAVE")
            }
            saveField("ALLERGY", p.allergies, p.allergySelection, previous?.allergies)
            saveField("DIETARY_RESTRICTION", p.dietaryRestrictions, p.dietarySelection, previous?.dietary)
        }
    }

    @Transactional(readOnly = true)
    fun previewEdit(id: Long, input: EditMealInput): MealEditPreview {
        val current = getMeal(id)
        checkEdit(current, input)
        val people = resolveParticipants(id, input.profileIds, input.guests, current.participants, input.participants)
        return editPreview(current, input, people)
    }

    @Transactional
    fun editMeal(id: Long, input: EditMealInput): MealView {
        foodCatalog.lockRelease()
        lockedMeal(id)
        val current = getMeal(id)
        checkEdit(current, input)
        val people = resolveParticipants(id, input.profileIds, input.guests, current.participants, input.participants)
        val impact = editPreview(current, input, people)
        if (impact.changedFields.isEmpty()) return current
        if (impact.participantsChanged) {
            writeParticipants(id, people)
        }
        if (impact.scheduleInvalidated) clearSchedules(id)
        // Only an already-fresh proposal may follow a non-safety participant/title edit.
        // An older proposal remains stale; optimistic expectedMealVersion checks are unchanged.
        if (!impact.scheduleInvalidated && impact.changedFields.all { it in setOf("participants", "title") }) {
            jdbc.update("UPDATE schedule_plans SET based_on_meal_version=? WHERE meal_id=? AND plan_state='PROPOSED' AND based_on_meal_version=?", current.version + 1, id, current.version)
        }
        val needsReview = impact.scheduleInvalidated
        jdbc.update("UPDATE meals SET title=?,occasion=?,serve_at=?,budget_amount=?,restrictions_confirmed=TRUE,target_dish_count=?,status=?,version=version+1 WHERE id=?", input.title.trim(), input.occasion.trim(), input.serveAt, input.budgetAmount, input.effectiveDishCount(current.targetDishCount), if (needsReview) "DRAFT" else current.status, id)
        return getMeal(id)
    }

    @Transactional
    fun confirmParticipants(id: Long, input: ConfirmParticipantsInput): MealView {
        val meal = lockedMeal(id)
        if (meal.version != input.expectedVersion) throw Conflict("本餐人员已变化，请重新核对", "VERSION_CONFLICT", mapOf("currentVersion" to meal.version))
        require(meal.status in editableStates) { "当前聚餐不可重新确认人员" }
        jdbc.update("UPDATE meals SET restrictions_confirmed=TRUE,version=version+1 WHERE id=?", id)
        return getMeal(id)
    }

    @Transactional(readOnly = true)
    fun foodLabels(mealId: Long): List<FoodLabelView> {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM meals WHERE id=?", Int::class.java, mealId) != 1) throw NoSuchElementException("聚餐不存在")
        return foodLabels.list(mealId)
    }

    @Transactional
    fun saveFoodLabel(mealId: Long, input: SaveMealFoodLabelInput): SaveMealFoodLabelResult {
        validKey(input.operationKey)
        foodCatalog.lockRelease()
        val meal = lockedMeal(mealId)
        val digest = hash(json.writeValueAsString(input))
        jdbc.update("INSERT IGNORE INTO food_label_operations(operation_key,meal_id,request_hash) VALUES(?,?,?)", input.operationKey, mealId, digest)
        val operation = jdbc.query("SELECT meal_id,request_hash,response_json FROM food_label_operations WHERE operation_key=? FOR UPDATE", { rs, _ ->
            Triple(rs.getLong(1), rs.getString(2), rs.getString(3))
        }, input.operationKey).single()
        if (operation.first != mealId || operation.second != digest) throw Conflict("操作标识已用于其他配料核对", "OPERATION_KEY_REUSED")
        operation.third?.let { return json.readValue(it, SaveMealFoodLabelResult::class.java) }
        if (meal.version != input.expectedMealVersion) throw Conflict("聚餐信息已变化，请刷新后重新核对", "VERSION_CONFLICT")
        require(meal.status in editableStates) { "制作开始后不能修改本餐配料依据" }
        val label = foodLabels.saveForMeal(mealId, meal.version, input.label)
        clearSchedules(mealId)
        jdbc.update("UPDATE meals SET status='DRAFT',version=version+1 WHERE id=?", mealId)
        val result = SaveMealFoodLabelResult(meal.version + 1, label)
        jdbc.update("UPDATE food_label_operations SET response_json=? WHERE operation_key=?", json.writeValueAsString(result), input.operationKey)
        return result
    }

    @Transactional
    fun updateScenario(mealId: Long, input: ScenarioUpdateInput): MealView {
        foodCatalog.lockRelease()
        lockedMeal(mealId)
        val current = getMeal(mealId)
        return editMeal(mealId, EditMealInput(input.expectedVersion, current.title, input.occasion, input.serveAt, input.budgetAmount,
            restrictionsConfirmed = current.restrictionsConfirmed, participants = current.participants.map { it.toParticipantInput() }))
    }

    @Transactional
    fun saveMenu(mealId: Long, input: MenuInput): MealView {
        foodCatalog.lockRelease()
        val meal = lockedMeal(mealId)
        require(meal.status != "COOKING" && meal.status != "COMPLETED" && meal.status != "CANCELLED") { "制作已开始，不能直接修改菜单" }
        if (meal.version != input.expectedVersion) throw Conflict("菜单已发生变化，请刷新后重试")
        require(input.items.isNotEmpty()) { "菜单至少包含一道菜" }
        require(input.items.map { it.recipeId }.distinct().size == input.items.size) { "同一道菜不能重复加入" }
        val oldLocked = jdbc.query("SELECT recipe_id,servings FROM menu_items WHERE meal_id=? AND locked_item=TRUE", { rs, _ -> rs.getLong(1) to rs.getBigDecimal(2) }, mealId).toMap()
        if (!input.allowUnlock) oldLocked.forEach { (id, servings) ->
            require(input.items.any { it.recipeId == id && it.servings.compareTo(servings) == 0 && it.locked }) { "锁定菜不能被删除或修改，请先明确解除锁定" }
        }
        val seenFamilies = mutableSetOf<Long>()
        input.items.forEach { item ->
            require(item.servings > zero) { "菜品份量必须大于零" }
            val recipe = jdbc.query("SELECT status,COALESCE(parent_recipe_id,id) AS family_id FROM recipes WHERE id=? AND (workspace_id=? OR catalog_origin='BUILTIN')", { rs, _ -> rs.getString(1) to rs.getLong(2) }, item.recipeId, WorkspaceRequestContext.workspaceId()).firstOrNull() ?: throw NoSuchElementException("菜谱 #${item.recipeId} 不存在")
            require(recipe.first == "USABLE") { "只能选择已发布的菜谱 #${item.recipeId}" }
            require(seenFamilies.add(recipe.second)) { "同一道菜的不同版本不能重复加入菜单，请保留一个版本" }
            validateRestrictions(mealId, item.recipeId)
        }
        clearSchedules(mealId)
        jdbc.update("DELETE FROM menu_items WHERE meal_id=?", mealId)
        input.items.forEach { item -> jdbc.update("INSERT INTO menu_items(meal_id,recipe_id,servings,locked_item) VALUES(?,?,?,?)", mealId, item.recipeId, item.servings, item.locked) }
        jdbc.update("UPDATE meals SET status='DRAFT',version=version+1 WHERE id=?", mealId)
        return getMeal(mealId)
    }

    @Transactional
    fun confirmMenu(mealId: Long): ShoppingView {
        foodCatalog.lockRelease()
        val meal = lockedMeal(mealId)
        require(meal.status in editableStates) { "当前聚餐不能重新确认菜单" }
        val reviewedMeal = getMeal(mealId)
        requireSafeMenu(reviewedMeal)
        val amounts = demand(mealId)
        require(amounts.isNotEmpty()) { "菜单没有可计算的食材用量" }
        val balances = ledger.lockIngredients(amounts.keys)
        clearSchedules(mealId)
        reconcileShopping(mealId, amounts, confirming = true, balances = balances)
        jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", mealId)
        return shopping(mealId)
    }

    @Transactional(readOnly = true)
    fun inventory(): List<InventoryView> = jdbc.query("SELECT i.id,i.name,i.category,COALESCE(b.quantity,0),i.base_unit,i.asset_key FROM ingredients i LEFT JOIN inventory_balances b ON b.ingredient_id=i.id AND b.workspace_id=? ORDER BY i.category,i.name", { rs, _ ->
        InventoryView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5), rs.getString(6))
    }, WorkspaceRequestContext.workspaceId())

    @Transactional
    fun adjustInventory(input: InventoryAdjustInput): InventoryView {
        validKey(input.operationKey)
        require(input.deltaQuantity.compareTo(zero) != 0) { "调整数量不能为零" }
        validQuantity(input.deltaQuantity.abs())
        require(input.note.isNotBlank()) { "请填写调整原因" }
        require((input.shoppingLineId == null) == (input.expectedLineVersion == null)) { "请刷新采购清单后再确认家中库存" }
        if (input.shoppingLineId != null) require(input.deltaQuantity > zero) { "家中已有的数量须大于零" }
        // Match confirmation, purchasing and cooking lock order before reading a stock snapshot.
        foodCatalog.lockRelease()
        val ingredient = jdbc.query("SELECT name,category,base_unit FROM ingredients WHERE id=?", { rs, _ -> Triple(rs.getString(1), rs.getString(2), rs.getString(3)) }, input.ingredientId).firstOrNull() ?: throw NoSuchElementException("食材 #${input.ingredientId} 不存在")
        val current = ledger.lockIngredients(listOf(input.ingredientId)).getValue(input.ingredientId)
        val previous = jdbc.query("SELECT delta_quantity,source_type,note,source_id FROM inventory_movements WHERE operation_key=? AND ingredient_id=? AND workspace_id=? FOR UPDATE", { rs, _ ->
            rs.getBigDecimal(1).compareTo(input.deltaQuantity) == 0 && rs.getString(2) == "ADJUSTMENT" &&
                rs.getString(3) == input.note.trim() && rs.getLong(4).takeUnless { rs.wasNull() } == input.shoppingLineId
        }, input.operationKey, input.ingredientId, WorkspaceRequestContext.workspaceId()).firstOrNull()
        if (previous != null) {
            if (!previous) throw Conflict("操作标识已被用于其他库存调整", "OPERATION_KEY_REUSED")
            return InventoryView(input.ingredientId, ingredient.first, ingredient.second, current, ingredient.third)
        }
        if (input.shoppingLineId != null) {
            val line = jdbc.query("""SELECT m.id,pl.version FROM purchase_lines pl JOIN purchase_batches pb ON pb.id=pl.batch_id
                JOIN meals m ON m.id=pb.meal_id WHERE pl.id=? AND pl.ingredient_id=? AND m.workspace_id=?
                AND pl.is_current=TRUE AND m.status IN ('SHOPPING','READY')
                AND pb.id=(SELECT MAX(latest.id) FROM purchase_batches latest WHERE latest.meal_id=m.id) FOR UPDATE""",
                { rs, _ -> rs.getLong(1) to rs.getLong(2) }, input.shoppingLineId, input.ingredientId, WorkspaceRequestContext.workspaceId()).singleOrNull()
            if (line == null || line.second != input.expectedLineVersion ||
                demand(line.first).getOrDefault(input.ingredientId, zero).subtract(current).compareTo(input.deltaQuantity) != 0) {
                throw Conflict("库存或菜单已有变化，请按最新缺口确认", "VERSION_CONFLICT")
            }
        }
        if (input.deltaQuantity > zero) ledger.receive(input.ingredientId, input.deltaQuantity, ingredient.third, "ADJUSTMENT", input.shoppingLineId, input.operationKey, input.note.trim())
        else ledger.consume(input.ingredientId, input.deltaQuantity.negate(), ingredient.third, "ADJUSTMENT", null, input.operationKey, input.note.trim())
        reconcileWorkspaceStock()
        return InventoryView(input.ingredientId, ingredient.first, ingredient.second, current.add(input.deltaQuantity), ingredient.third)
    }

    @Transactional(readOnly = true)
    fun shopping(mealId: Long): ShoppingView {
        val meal = getMeal(mealId)
        val batches = jdbc.query("SELECT id,status,entry_mode FROM purchase_batches WHERE meal_id=? ORDER BY id DESC LIMIT 1", { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) }, mealId)
        val batch = batches.firstOrNull() ?: return ShoppingView(null, "NONE", emptyList(), null, 0, meal.budgetAmount, null, mealVersion = meal.version)
        val coverage = shoppingCoverage(meal)
        val manualEstimateIds = jdbc.query("SELECT id FROM purchase_lines WHERE batch_id=? AND is_current=TRUE AND estimated_manually=TRUE", { rs, _ -> rs.getLong(1) }, batch.first).toSet()
        val pendingLines = shoppingLines("pl.batch_id=? AND pl.is_current=TRUE ORDER BY i.category,i.name", batch.first, meal).map { line ->
            val item = coverage[line.ingredientId]
            val remaining = if (meal.status in editableStates) item?.missing ?: zero else zero
            line.copy(requestedQuantity = remaining, suggestedPurchaseQuantity = (line.boughtQuantity ?: zero).add(remaining),
                requiredQuantity = item?.required ?: zero, coveredByStockQuantity = item?.household ?: zero)
        }.filter { it.requestedQuantity > zero }
        val lines = if (pendingLines.isEmpty()) pendingLines else {
            val context = market.mealContext(mealId)
            val quotes = market.priceList(context.regionCode, context.channel).items.associateBy { it.ingredientId }
            pendingLines.map { line ->
                val quote = quotes[line.ingredientId]?.takeIf { it.baseUnit == line.unit && it.unitPrice != null }
                if (line.id in manualEstimateIds) line else line.copy(
                    estimatedUnitPrice = quote?.unitPrice,
                    priceSource = quote?.sourceName,
                    priceUpdatedAt = quote?.observedAt?.atStartOfDay(),
                )
            }
        }
        val projectedStatus = if (lines.isNotEmpty()) "OPEN" else "COMPLETED"
        val purchasedLines = shoppingLines("pb.meal_id=? AND pl.checked_item=TRUE AND pl.bought_quantity>0 ORDER BY pb.id DESC,i.category,i.name", mealId, meal).map { line ->
            val item = coverage[line.ingredientId]
            line.copy(requiredQuantity = item?.required ?: zero, coveredByStockQuantity = item?.household ?: zero)
        }
        val inStock = coverage.values.filter { it.required > zero && it.household.compareTo(it.required) == 0 }
            .map { InStockLineView(it.ingredientId, it.name, it.category, it.unit, it.required, it.household) }
        val missingPrices = lines.count { it.estimatedUnitPrice == null }
        val total = if (lines.isNotEmpty() && missingPrices == 0) lines.fold(zero) { sum, line -> sum.add(line.requestedQuantity.multiply(requireNotNull(line.estimatedUnitPrice))) }.setScale(2, RoundingMode.HALF_UP) else null
        return ShoppingView(batch.first, projectedStatus, lines, total, missingPrices, meal.budgetAmount, if (total != null && meal.budgetAmount != null) total > meal.budgetAmount else null, purchasedLines, meal.version, inStock)
    }

    @Transactional
    fun reconcileShoppingList(mealId: Long): ShoppingView {
        foodCatalog.lockRelease()
        reconcileWaitingMeal(mealId)
        return shopping(mealId)
    }

    /** Project the same FIFO lots used on start. After cooking, the recorded allocations are authoritative. */
    private fun shoppingCoverage(meal: MealView): Map<Long, ShoppingCoverage> {
        val required = try { demand(meal.id) } catch (_: IllegalArgumentException) { return emptyMap() }
        if (required.isEmpty()) return emptyMap()
        val cooked = meal.status in setOf("COOKING", "COMPLETED")
        val source = if (cooked) """SELECT l.id,l.ingredient_id,l.purchase_line_id,a.quantity
            FROM inventory_allocations a JOIN inventory_lots l ON a.lot_id=l.id
            WHERE l.workspace_id=? AND a.meal_id=? AND a.source_type='COOKING'"""
        else """SELECT id,ingredient_id,purchase_line_id,remaining_quantity AS quantity
            FROM inventory_lots WHERE workspace_id=? AND remaining_quantity>0"""
        val args = mutableListOf<Any>(WorkspaceRequestContext.workspaceId())
        if (cooked) args.add(meal.id)
        args.addAll(required.keys)
        val coverage = linkedMapOf<Long, ShoppingCoverage>()
        jdbc.query("""SELECT i.id,i.name,i.category,i.base_unit,l.quantity,pb.meal_id FROM ingredients i
            LEFT JOIN ($source) l ON l.ingredient_id=i.id
            LEFT JOIN purchase_lines pl ON pl.id=l.purchase_line_id LEFT JOIN purchase_batches pb ON pb.id=pl.batch_id
            WHERE i.id IN (${required.keys.joinToString { "?" }}) ORDER BY i.category,i.name,l.id""",
            RowCallbackHandler { rs ->
                val id = rs.getLong(1)
                val item = coverage.getOrPut(id) { ShoppingCoverage(id, rs.getString(2), rs.getString(3), rs.getString(4), required.getValue(id)) }
                val available = (rs.getBigDecimal(5) ?: zero).min(item.missing)
                item.missing = item.missing.subtract(available)
                if (rs.getLong(6).takeUnless { rs.wasNull() } != meal.id) item.household = item.household.add(available)
            }, *args.toTypedArray())
        return coverage
    }

    private fun shoppingLines(where: String, id: Long, meal: MealView): List<ShoppingLineView> = jdbc.query(
        "SELECT pl.id,pl.ingredient_id,i.name,i.category,pl.requested_quantity,pl.unit,pl.estimated_unit_price,pl.price_source,pl.price_updated_at,pl.checked_item,pl.bought_quantity,pl.actual_unit_price,pl.version,pb.entry_mode,pb.status FROM purchase_lines pl JOIN purchase_batches pb ON pb.id=pl.batch_id JOIN ingredients i ON i.id=pl.ingredient_id WHERE $where",
        { rs, _ ->
            val lineId = rs.getLong(1)
            val bought = rs.getBigDecimal(11) ?: zero
            val available = ledger.availability(lineId, bought)
            val pending = if (rs.getString(15) == "OPEN" || rs.getString(14) == "ITEM") rs.getBigDecimal(5) else zero
            val canUndo = bought > zero && available.tracked && available.reversibleQuantity >= bought
            val purchaseReason = if (rs.getString(4) == "调味料") "调味料视为家中常备，已有采购记录可撤销" else if (bought > zero && !available.tracked) "旧采购不能改数量，请在待购新行记录补货；实购单价可补填" else meal.capabilities.purchaseReason
            val undoReason = when {
                bought <= zero -> "尚未记录购买"
                !available.tracked -> "旧采购缺少批次分摊证据，不能直接撤销；请通过库存更正记录处理"
                available.reversibleQuantity < bought -> "已有 ${available.consumedQuantity?.stripTrailingZeros()?.toPlainString()} ${rs.getString(6)} 记账消耗，最多可撤回 ${available.reversibleQuantity.stripTrailingZeros().toPlainString()} ${rs.getString(6)}"
                else -> null
            }
            ShoppingLineView(lineId, rs.getLong(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getBigDecimal(7), rs.getString(8), rs.getTimestamp(9)?.toLocalDateTime(), rs.getBoolean(10), rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getLong(13), purchaseReason == null, purchaseReason, canUndo, undoReason, available.reversibleQuantity, available.consumedQuantity, bought.add(pending), available.consumptionRecords)
        }, id)

    @Transactional
    fun setPurchased(mealId: Long, lineId: Long, input: SetPurchasedInput): ShoppingView {
        validKey(input.operationKey)
        validPrice(input.actualUnitPrice, "实购单价")
        require(input.desiredState || input.actualUnitPrice == null) { "取消购买时不填写实购单价" }
        val target = if (input.desiredState) requireNotNull(input.quantity) { "请提供本项总已购数量" } else zero
        if (input.desiredState) validQuantity(target)
        require(input.desiredState || input.quantity == null || input.quantity.compareTo(zero) == 0) { "取消购买的目标数量必须为零" }
        val hash = hash(json.writeValueAsString(listOf(mealId, lineId, input.desiredState, target.stripTrailingZeros().toPlainString(), input.actualUnitPrice?.stripTrailingZeros()?.toPlainString(), input.expectedVersion)))
        // Acquire the meal lock before any consistent read: a queued purchase must not keep
        // a REPEATABLE READ snapshot of the menu from before another editor committed.
        foodCatalog.lockRelease()
        val meal = lockedMeal(mealId)
        require(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_lines pl JOIN purchase_batches pb ON pb.id=pl.batch_id WHERE pl.id=? AND pb.meal_id=?", Int::class.java, lineId, mealId) == 1) { "采购项目不属于本餐" }
        jdbc.update("INSERT IGNORE INTO purchase_operations(operation_key,meal_id,line_id,request_hash) VALUES(?,?,?,?)", input.operationKey, mealId, lineId, hash)
        val operation = jdbc.query("SELECT meal_id,line_id,request_hash,response_json FROM purchase_operations WHERE operation_key=? FOR UPDATE", { rs, _ -> StoredPurchaseOperation(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)) }, input.operationKey).single()
        if (operation.mealId != mealId || operation.lineId != lineId || operation.hash != hash) throw Conflict("操作标识已用于另一项采购内容", "OPERATION_KEY_REUSED")
        if (operation.response != null) return json.readValue(operation.response, ShoppingView::class.java)
        val row = jdbc.query("SELECT pl.ingredient_id,pl.unit,COALESCE(pl.bought_quantity,0),pl.actual_unit_price,pl.version,pl.batch_id,pb.status FROM purchase_lines pl JOIN purchase_batches pb ON pb.id=pl.batch_id WHERE pl.id=? AND pb.meal_id=? FOR UPDATE", { rs, _ -> PurchaseEditRow(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getLong(5), rs.getLong(6), rs.getString(7)) }, lineId, mealId).firstOrNull() ?: throw NoSuchElementException("采购项目不属于本餐")
        if (row.version != input.expectedVersion) throw Conflict("这项采购已变化，请刷新后重试", "VERSION_CONFLICT", mapOf("lineId" to lineId, "currentVersion" to row.version))
        val delta = target.subtract(row.bought)
        val amounts = if (meal.status in editableStates) demand(mealId) else emptyMap()
        ledger.lockIngredients(amounts.keys + row.ingredientId)
        if (delta > zero) {
            require(jdbc.queryForObject("SELECT category FROM ingredients WHERE id=?", String::class.java, row.ingredientId) != "调味料") { "调味料视为家中常备，不需加入本餐采购；已有记录仍可撤销" }
            if (row.bought > zero && !ledger.availability(lineId, row.bought, locked = true).tracked) throw Conflict("旧采购缺少批次证据，不能追加到旧记录；请在待购新行记录补货", "PURCHASE_UNTRACKED", mapOf("lineId" to lineId, "currentVersion" to row.version))
            require(meal.status == "SHOPPING" || meal.status == "READY") { "请先确认菜单；已开始制作后不能追加这项采购" }
            requireSafeMenu(getMeal(mealId))
            // A pending legacy batch can be continued through the item API without replacing its IDs.
            if (row.batchStatus == "OPEN") jdbc.update("UPDATE purchase_batches SET entry_mode='ITEM' WHERE id=?", row.batchId)
            ledger.receive(row.ingredientId, delta, row.unit, "PURCHASE", lineId, input.operationKey, "单项采购入库", lineId)
        } else if (delta < zero) {
            val available = ledger.availability(lineId, row.bought, locked = true)
            if (!available.tracked || available.reversibleQuantity < delta.negate()) throw Conflict(
                if (!available.tracked) "旧采购没有批次追溯依据，不能直接撤销" else "采购已有消耗，最多可撤回 ${available.reversibleQuantity.stripTrailingZeros().toPlainString()} ${row.unit}",
                if (!available.tracked) "PURCHASE_UNTRACKED" else "PURCHASE_ALREADY_CONSUMED",
                mapOf("lineId" to lineId, "currentVersion" to row.version, "reversibleQuantity" to available.reversibleQuantity, "consumedQuantity" to available.consumedQuantity, "consumptionRecords" to available.consumptionRecords))
            ledger.reversePurchase(row.ingredientId, lineId, delta.negate(), row.unit, input.operationKey)
        }
        val price = if (target > zero) input.actualUnitPrice ?: row.price else null
        if (delta.compareTo(zero) != 0 || (price == null) != (row.price == null) || (price != null && row.price != null && price.compareTo(row.price) != 0)) {
            jdbc.update("UPDATE purchase_lines SET checked_item=?,bought_quantity=?,actual_unit_price=?,version=version+1 WHERE id=?", target > zero, target, price, lineId)
            if (meal.status in editableStates) reconcileShopping(mealId, amounts)
            jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", mealId)
            if (delta.signum() != 0) reconcileWorkspaceStock(setOf(row.ingredientId), mealId)
        }
        val result = shopping(mealId)
        jdbc.update("UPDATE purchase_operations SET response_json=? WHERE operation_key=?", json.writeValueAsString(result), input.operationKey)
        return result
    }

    @Transactional(readOnly = true)
    fun purchaseOperation(mealId: Long, operationKey: String): ShoppingView {
        validKey(operationKey)
        val response = jdbc.query("""SELECT p.response_json FROM purchase_operations p JOIN meals m ON m.id=p.meal_id
            WHERE p.operation_key=? AND p.meal_id=? AND m.workspace_id=?""", { rs, _ -> rs.getString(1) }, operationKey, mealId, WorkspaceRequestContext.workspaceId()).firstOrNull() ?: throw NoSuchElementException("尚未查询到这次采购操作的已提交结果")
        return json.readValue(response, ShoppingView::class.java)
    }

    @Transactional
    fun updateEstimate(mealId: Long, lineId: Long, input: ShoppingEstimateInput): ShoppingView {
        val meal = lockedMeal(mealId)
        if (meal.version != input.expectedMealVersion) throw Conflict("聚餐状态已变化，请刷新估价")
        require(meal.status == "SHOPPING" || meal.status == "READY") { "当前聚餐不能修改采购估价" }
        validPrice(input.estimatedUnitPrice, "估价")
        require(input.estimatedUnitPrice == null || !input.source.isNullOrBlank()) { "请填写价格依据" }
        val batchStatus = jdbc.query("SELECT pb.status FROM purchase_lines pl JOIN purchase_batches pb ON pb.id=pl.batch_id WHERE pl.id=? AND pb.meal_id=?", { rs, _ -> rs.getString(1) }, lineId, mealId).firstOrNull() ?: throw NoSuchElementException("采购项目不存在")
        require(batchStatus == "OPEN") { "只能修改待采购批次的估价" }
        jdbc.update("UPDATE purchase_lines SET estimated_unit_price=?,price_source=?,price_updated_at=?,estimated_manually=TRUE,version=version+1 WHERE id=?", input.estimatedUnitPrice, input.source?.trim()?.takeIf(String::isNotBlank), if (input.estimatedUnitPrice == null) null else LocalDateTime.now(), lineId)
        jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", mealId)
        return shopping(mealId)
    }

    @Transactional
    fun completePurchase(mealId: Long, input: PurchaseCompleteInput): ShoppingView {
        foodCatalog.lockRelease()
        val meal = lockedMeal(mealId)
        require(meal.status == "SHOPPING" || meal.status == "READY") { "当前聚餐没有待完成的采购" }
        require(input.operationKey.isNotBlank() && input.operationKey.length <= 80) { "操作标识不能为空且不得超过80字符" }
        val requestHash = hash(json.writeValueAsString(listOf(input.batchId, input.lines.sortedBy { it.lineId }.map { listOf(it.lineId, it.checked, it.boughtQuantity?.stripTrailingZeros()?.toPlainString(), it.actualUnitPrice?.stripTrailingZeros()?.toPlainString()) })))
        val batch = jdbc.query("SELECT meal_id,status,operation_key,request_hash FROM purchase_batches WHERE id=? FOR UPDATE", { rs, _ -> LegacyBatch(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)) }, input.batchId).firstOrNull() ?: throw NoSuchElementException("采购批次不存在")
        require(batch.mealId == mealId) { "采购批次不属于本次聚餐" }
        if (batch.status == "COMPLETED") {
            if (batch.key != input.operationKey || (batch.hash != null && batch.hash != requestHash)) throw Conflict("该采购批次已完成")
            return shopping(mealId)
        }
        require(batch.status == "OPEN") { "采购批次不是待采购状态" }
        requireSafeMenu(getMeal(mealId))
        val existing = jdbc.query("SELECT id,ingredient_id,requested_quantity,unit FROM purchase_lines WHERE batch_id=? AND is_current=TRUE AND requested_quantity>0 AND ingredient_id IN (SELECT id FROM ingredients WHERE category<>'调味料') ORDER BY ingredient_id", { rs, _ -> PurchaseLine(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3), rs.getString(4)) }, input.batchId)
        require(input.lines.map { it.lineId }.toSet() == existing.map { it.id }.toSet() && input.lines.size == existing.size) { "须提交本批次全部清单项目" }
        ledger.lockIngredients(demand(mealId).keys + existing.map { it.ingredientId })
        require(existing.all { line -> jdbc.queryForObject("SELECT COALESCE(bought_quantity,0) FROM purchase_lines WHERE id=?", BigDecimal::class.java, line.id)!!.compareTo(zero) == 0 }) { "该批次已有逐项购买记录，请继续逐项操作" }
        existing.forEach { line ->
            val submitted = input.lines.single { it.lineId == line.id }
            val bought = if (submitted.checked) submitted.boughtQuantity ?: line.requested else zero
            require(bought >= zero && (!submitted.checked || bought > zero)) { "已购数量必须大于零" }
            validPrice(submitted.actualUnitPrice, "实购单价")
            require(submitted.checked || submitted.actualUnitPrice == null) { "未购项目不能填写实购单价" }
            jdbc.update("UPDATE purchase_lines SET checked_item=?,bought_quantity=?,actual_unit_price=?,version=version+1 WHERE id=?", submitted.checked, bought, submitted.actualUnitPrice, line.id)
            if (bought > zero) {
                validQuantity(bought)
                ledger.receive(line.ingredientId, bought, line.unit, "PURCHASE", line.id, input.operationKey, "采购入库", line.id)
            }
        }
        jdbc.update("UPDATE purchase_batches SET status='COMPLETED',entry_mode='BATCH',operation_key=?,request_hash=?,completed_at=CURRENT_TIMESTAMP WHERE id=?", input.operationKey, requestHash, input.batchId)
        val remainingDemand = demand(mealId)
        val currentBalances = ledger.lockIngredients(remainingDemand.keys)
        val shortages = remainingDemand.mapNotNull { (ingredientId, quantity) ->
            val remaining = quantity.subtract(currentBalances.getValue(ingredientId))
            if (remaining > zero) ingredientId to remaining else null
        }
        if (shortages.isNotEmpty()) {
            val nextBatch = insert("INSERT INTO purchase_batches(meal_id,status) VALUES(?,?)", mealId, "OPEN")
            remainingDemand.forEach { (ingredientId, quantity) -> insertPurchaseLine(nextBatch, ingredientId, quantity.subtract(currentBalances.getValue(ingredientId)).max(zero), ingredientUnit(ingredientId)) }
            jdbc.update("UPDATE meals SET status='SHOPPING',version=version+1 WHERE id=?", mealId)
        } else jdbc.update("UPDATE meals SET status='READY',version=version+1 WHERE id=?", mealId)
        val received = existing.filter { line -> input.lines.any { it.lineId == line.id && it.checked } }.map { it.ingredientId }
        if (received.isNotEmpty()) reconcileWorkspaceStock(received, mealId)
        return shopping(mealId)
    }

    @Transactional
    fun startCooking(mealId: Long, input: StartCookingInput): MealView {
        require(input.operationKey.isNotBlank() && input.operationKey.length <= 80) { "操作标识不能为空且不得超过80字符" }
        foodCatalog.lockRelease()
        val meal = lockedMeal(mealId)
        if (meal.status == "COOKING") {
            if (meal.startKey != input.operationKey) throw Conflict("本餐已经开始做饭")
            return getMeal(mealId)
        }
        require(meal.status == "READY") { "菜单与采购尚未完成" }
        val activePlan = jdbc.query("SELECT active_plan_id FROM meals WHERE id=?", { rs, _ -> rs.getLong(1).takeUnless { rs.wasNull() } }, mealId).firstOrNull()
        require(activePlan != null) { "请先生成并确认烹饪排程" }
        val kitchen = jdbc.query("SELECT stove_burners,woks,steamers,rice_cookers,ovens FROM kitchen_configs WHERE workspace_id=? ORDER BY id LIMIT 1", { rs, _ -> KitchenCapacity(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)) }, WorkspaceRequestContext.workspaceId()).firstOrNull() ?: throw IllegalArgumentException("请先配置厨房设备")
        val plannedKitchen = jdbc.queryForObject("SELECT kitchen_snapshot FROM schedule_plans WHERE id=?", String::class.java, activePlan)
        if (plannedKitchen != kitchen.snapshot()) throw Conflict("厨房设备已变化，请重新排程后开始")
        val reviewedMeal = getMeal(mealId)
        requireSafeMenu(reviewedMeal)
        val amounts = demand(mealId)
        require(amounts.isNotEmpty()) { "菜单没有食材需求" }
        val balances = ledger.lockIngredients(amounts.keys)
        val missing = amounts.filter { (id, quantity) -> balances.getValue(id) < quantity }.map { (id, quantity) ->
            mapOf("ingredientId" to id, "unit" to ingredientUnit(id), "missingQuantity" to quantity.subtract(balances.getValue(id)))
        }
        if (missing.isNotEmpty()) throw Conflict("食材库存有缺口，请到采购清单补齐后重新安排", "INSUFFICIENT_STOCK", mapOf("shortages" to missing))
        if (restrictions.requiresVerifiedPeople()) saveFoodReviewSnapshot(reviewedMeal)
        amounts.toSortedMap().forEach { (ingredientId, quantity) ->
            ledger.consume(ingredientId, quantity, ingredientUnit(ingredientId), "COOKING", mealId, input.operationKey, "本餐总需求扣减（FIFO 记账分摊）", mealId)
        }
        jdbc.update("UPDATE meals SET status='COOKING',start_operation_key=?,schedule_anchor_at=?,version=version+1 WHERE id=?", input.operationKey, LocalDateTime.now(), mealId)
        reconcileWorkspaceStock(amounts.keys, mealId)
        return getMeal(mealId)
    }

    private fun demand(mealId: Long): Map<Long, BigDecimal> {
        val rows = jdbc.query("SELECT mi.servings,r.servings AS base_servings,ri.ingredient_id,ri.quantity,ri.unit,i.base_unit FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id JOIN recipe_ingredients ri ON ri.recipe_id=r.id LEFT JOIN ingredients i ON i.id=ri.ingredient_id WHERE mi.meal_id=? AND ri.used_in_recipe=TRUE AND (i.category IS NULL OR i.category<>'调味料') ORDER BY ri.ingredient_id", { rs, _ ->
            DemandPart(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getLong(3).takeUnless { rs.wasNull() }, rs.getBigDecimal(4), rs.getString(5), rs.getString(6))
        }, mealId)
        val result = mutableMapOf<Long, BigDecimal>()
        rows.forEach { part ->
            require(part.baseServings > zero) { "菜谱的基准份量无效，请修正菜谱" }
            val ingredientId = part.ingredientId ?: throw IllegalArgumentException("菜谱包含未标准化的食材，不能生成采购清单")
            val baseUnit = part.baseUnit ?: throw IllegalArgumentException("标准食材 #$ingredientId 不存在")
            val quantity = convert(part.quantity, part.unit, baseUnit).multiply(part.servings).divide(part.baseServings, 18, RoundingMode.HALF_UP)
            result[ingredientId] = (result[ingredientId] ?: zero).add(quantity)
        }
        // Round the combined ingredient demand once to the ledger unit, without erasing a positive small portion.
        return result.mapValues { (_, quantity) -> quantity.setScale(3, RoundingMode.CEILING) }
    }

    private fun validateRestrictions(mealId: Long, recipeId: Long) {
        val people = getMeal(mealId).participants
        val evaluation = restrictions.evaluate(listOf(recipeId), people, mealId)
        require(evaluation.conflicts.isEmpty()) { evaluation.conflicts.first().reason }
    }

    private fun convert(quantity: BigDecimal, from: String, to: String): BigDecimal = when {
        from == to -> quantity
        from == "千克" && to == "克" -> quantity.multiply(BigDecimal(1000))
        from == "克" && to == "千克" -> quantity.divide(BigDecimal(1000), 6, RoundingMode.HALF_UP)
        from == "升" && to == "毫升" -> quantity.multiply(BigDecimal(1000))
        from == "毫升" && to == "升" -> quantity.divide(BigDecimal(1000), 6, RoundingMode.HALF_UP)
        else -> throw IllegalArgumentException("$from 与 $to 不能无依据换算，请修正菜谱")
    }

    private fun ingredientUnit(id: Long): String = jdbc.query("SELECT base_unit FROM ingredients WHERE id=?", { rs, _ -> rs.getString(1) }, id).firstOrNull() ?: throw NoSuchElementException("食材 #$id 不存在")
    private fun insertPurchaseLine(batchId: Long, ingredientId: Long, quantity: BigDecimal, unit: String) {
        val mealId = jdbc.queryForObject("SELECT meal_id FROM purchase_batches WHERE id=?", Long::class.java, batchId)!!
        val context = market.mealContext(mealId)
        val quote = market.quote(ingredientId, context.regionCode, context.channel)
        val source = quote.sourceName?.let { if (quote.status == "STALE") "$it（过期参考）" else it }?.take(120)
        jdbc.update("INSERT INTO purchase_lines(batch_id,ingredient_id,requested_quantity,unit,estimated_unit_price,price_source,price_updated_at) VALUES(?,?,?,?,?,?,?)", batchId, ingredientId, quantity, unit, quote.unitPrice, source, quote.observedAt?.atStartOfDay())
    }

    private fun refreshReferencePrice(mealId: Long, lineId: Long, ingredientId: Long) {
        val context = market.mealContext(mealId)
        val quote = market.quote(ingredientId, context.regionCode, context.channel)
        val source = quote.sourceName?.let { if (quote.status == "STALE") "$it（过期参考）" else it }?.take(120)
        jdbc.update("UPDATE purchase_lines SET estimated_unit_price=?,price_source=?,price_updated_at=? WHERE id=?", quote.unitPrice, source, quote.observedAt?.atStartOfDay(), lineId)
    }

    private fun clearSchedules(mealId: Long) {
        // Never delete a task that records an executed fact.
        require(jdbc.queryForObject("SELECT COUNT(*) FROM cooking_tasks WHERE meal_id=? AND state<>'NOT_STARTED'", Int::class.java, mealId) == 0) { "已执行的步骤不能被重新安排覆盖" }
        jdbc.update("UPDATE meals SET active_plan_id=NULL,schedule_anchor_at=NULL WHERE id=?", mealId)
        // Keep room membership and receipts. An unstarted two-person plan needs fresh assignments and confirmations.
        val invalidatedRooms = jdbc.update("""UPDATE kitchen_sessions SET proposed_plan_id=NULL,
            state=CASE WHEN state IN ('PROPOSED','CONFIRMED') THEN 'LOBBY' ELSE state END,
            revision=revision+1,structure_revision=structure_revision+1 WHERE meal_id=? AND proposed_plan_id IS NOT NULL""", mealId)
        jdbc.update("DELETE c FROM kitchen_confirmations c JOIN kitchen_sessions s ON s.id=c.session_id WHERE s.meal_id=? AND s.state<>'SOLO'", mealId)
        jdbc.update("DELETE a FROM kitchen_assignments a JOIN kitchen_sessions s ON s.id=a.session_id WHERE s.meal_id=?", mealId)
        jdbc.update("DELETE h FROM kitchen_handoffs h JOIN kitchen_sessions s ON s.id=h.session_id WHERE s.meal_id=?", mealId)
        jdbc.update("UPDATE kitchen_audit a JOIN kitchen_sessions s ON s.id=a.session_id SET a.task_id=NULL WHERE s.meal_id=? AND a.task_id IS NOT NULL", mealId)
        jdbc.update("DELETE spt FROM schedule_plan_tasks spt JOIN schedule_plans sp ON sp.id=spt.plan_id WHERE sp.meal_id=?", mealId)
        jdbc.update("DELETE FROM schedule_plans WHERE meal_id=?", mealId)
        jdbc.update("DELETE FROM cooking_tasks WHERE meal_id=?", mealId)
        if (invalidatedRooms > 0) cookingEvents.publishAfterCommit(mealId, "KITCHEN_CHANGED")
    }
    private val editableStates = setOf("DRAFT", "SHOPPING", "READY")

    private fun checkEdit(current: MealView, input: EditMealInput) {
        if (current.version != input.expectedVersion) throw Conflict("本餐已变化，请刷新并保留输入后重新核对", "VERSION_CONFLICT", mapOf("currentVersion" to current.version))
        require(input.targetDishCount == null || input.targetDishCount in 1..12) { "菜品数量须在1到12之间" }
        require(!input.clearTargetDishCount || input.targetDishCount == null) { "请选择自动菜数或指定菜数" }
        require(current.status in editableStates) { "本餐已经开始制作，安排快照不能覆盖；可以复制安排另开一餐" }
        require(input.title.isNotBlank() && input.title.trim().length <= 120 && input.occasion.isNotBlank() && input.occasion.trim().length <= 80) { "名称和场景必填且不能过长" }
        require(input.budgetAmount == null || input.budgetAmount >= zero) { "预算不能为负数" }
    }

    private fun participantKey(people: List<ParticipantView>, includeNotes: Boolean = true): List<String> {
        fun selectionKey(selection: FoodRequirementSelection?) = selection?.let {
            listOf(it.state, it.conceptIds.sorted().joinToString(","), it.pendingText.sorted().joinToString("|")).joinToString(";")
        }.orEmpty()
        return people.map { p -> listOf(p.participantKey.orEmpty(), p.profileId?.toString().orEmpty(), p.displayName.trim(), p.ageGroup.trim(),
            p.allergies.map(String::trim).sorted().joinToString("|"), p.dietaryRestrictions.map(String::trim).sorted().joinToString("|"),
            selectionKey(p.allergySelection), selectionKey(p.dietarySelection),
            if (includeNotes) listOf(p.notes.trim(), p.gender.name, p.avatarMode.name, p.avatarKey, p.dislikedIngredientIds.sorted().joinToString(","), p.hometown.orEmpty(), p.cuisinePreferences.joinToString("|"), p.flavorPreferences.joinToString("|")).joinToString("\u001f") else "").joinToString("\u001f") }.sorted()
    }

    private fun editPreview(current: MealView, input: EditMealInput, people: List<ParticipantView>): MealEditPreview {
        val peopleChanged = participantKey(current.participants) != participantKey(people) || current.participants.map { it.participantKey } != people.map { it.participantKey }
        val changed = buildList {
            if (current.title != input.title.trim()) add("title")
            if (current.occasion != input.occasion.trim()) add("occasion")
            if (current.serveAt != input.serveAt) add("serveAt")
            if ((current.budgetAmount == null) != (input.budgetAmount == null) || (current.budgetAmount != null && input.budgetAmount != null && current.budgetAmount.compareTo(input.budgetAmount) != 0)) add("budgetAmount")
            if (peopleChanged) add("participants")
            if (current.targetDishCount != input.effectiveDishCount(current.targetDishCount)) add("targetDishCount")
        }
        val evaluation = restrictions.evaluate(current.items.map { it.recipeId }, people, current.id)
        val invalidated = participantKey(current.participants, false) != participantKey(people, false) || "serveAt" in changed
        val factor = if (current.participants.isNotEmpty() && people.isNotEmpty()) BigDecimal(people.size).divide(BigDecimal(current.participants.size), 6, RoundingMode.HALF_UP) else BigDecimal.ONE
        val suggestions = if (people.size != current.participants.size && factor.compareTo(BigDecimal.ONE) != 0) current.items.map { ServingSuggestion(it.recipeId, it.recipeName, it.servings, it.servings.multiply(factor).setScale(2, RoundingMode.HALF_UP).max(BigDecimal("0.1"))) } else emptyList()
        val changes = if (suggestions.isEmpty()) emptyList() else demand(current.id).map { (ingredient, quantity) ->
            val name = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, ingredient)!!
            ShoppingChange(ingredient, name, ingredientUnit(ingredient), quantity.subtract(balance(ingredient)).max(zero), quantity.multiply(factor).subtract(balance(ingredient)).max(zero).setScale(3, RoundingMode.HALF_UP))
        }
        val messages = buildList {
            if (peopleChanged) add(if (invalidated) "人员信息会保存，菜单需重新核对；现有菜品和已购库存均保留。" else "已保存人员外观、顺序或偏好；现有菜单、采购与排程保留。")
            if (suggestions.isNotEmpty()) add("份量与待购量为人数比例建议，保存安排不会自动修改菜品份量。")
            if (evaluation.conflicts.isNotEmpty()) add("${evaluation.conflicts.map { it.recipeId }.distinct().size} 道菜需要替换，处理前不能确认菜单或开饭。")
            if (evaluation.unresolvedRestrictions.isNotEmpty()) add("存在尚未识别的限制，请补充对应食材后再确认菜单。")
            if (invalidated) add("原排程将失效，需要按新的安排重新排程。")
            if ("targetDishCount" in changed) add(input.targetDishCount?.let { "本餐目标菜数将改为 ${it} 道。" } ?: "本餐将恢复自动配菜数。")
            if (changed == listOf("title")) add("只修改聚餐名称，保留现有菜单、采购和排程。")
        }
        return MealEditPreview(current.version, changed, peopleChanged, invalidated, if (invalidated) "人员、限制核对或用餐时间发生变化" else null, evaluation.conflicts, evaluation.unresolvedRestrictions, current.participants.size, people.size, suggestions, changes, messages, evaluation.warnings, evaluation.unresolvedDetails)
    }

    private fun capabilities(meal: MealView, evaluation: RestrictionEvaluation): MealCapabilities {
        val canEdit = meal.status in editableStates
        val menuReason = when {
            !canEdit -> "制作已开始或本餐已结束，不能覆盖菜单事实"
            restrictions.requiresVerifiedPeople() && meal.participants.isEmpty() -> "请先添加并核对用餐人员"
            meal.items.isEmpty() -> "请先选定至少一道菜"
            evaluation.conflicts.isNotEmpty() -> "有菜品与本餐限制冲突，请先替换"
            evaluation.unresolvedRestrictions.isNotEmpty() -> "部分限制尚不能识别，请先补充标准食材"
            else -> null
        }
        val purchaseReason = menuReason ?: if (meal.status == "DRAFT") "请先确认菜单，生成采购清单" else null
        var stockShortage = false
        val stockReason = if (meal.status == "READY") try {
            val amounts = demand(meal.id)
            stockShortage = amounts.any { (id, quantity) -> balance(id) < quantity }
            when {
                amounts.isEmpty() -> "菜单没有可计算用量"
                stockShortage -> "食材库存有缺口，请到采购清单补齐"
                else -> null
            }
        } catch (error: IllegalArgumentException) { error.message ?: "食材用量尚未标准化" } else null
        val planReason = when {
            meal.status == "COOKING" -> null
            menuReason != null -> menuReason
            meal.status != "READY" -> "请先完成采购"
            else -> stockReason
        }
        val activePlan = jdbc.query("SELECT sp.kitchen_snapshot FROM meals m JOIN schedule_plans sp ON sp.id=m.active_plan_id AND sp.plan_state='ACTIVE' WHERE m.id=?", { rs, _ -> rs.getString(1) }, meal.id).firstOrNull()
        val kitchen = jdbc.query("SELECT stove_burners,woks,steamers,rice_cookers,ovens FROM kitchen_configs WHERE workspace_id=? ORDER BY id LIMIT 1", { rs, _ -> KitchenCapacity(rs.getInt(1),rs.getInt(2),rs.getInt(3),rs.getInt(4),rs.getInt(5)) }, WorkspaceRequestContext.workspaceId()).firstOrNull()
        val startReason = when {
            meal.status != "READY" -> if (meal.status == "COOKING") "本餐已经开始制作" else planReason ?: "请先备齐食材"
            planReason != null -> planReason
            activePlan == null -> "请先生成并采用排程"
            kitchen == null || kitchen.snapshot() != activePlan -> "厨房配置已变化，请重新排程"
            else -> null
        }
        val undo = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_lots l JOIN purchase_lines pl ON pl.id=l.purchase_line_id JOIN purchase_batches pb ON pb.id=pl.batch_id WHERE pb.meal_id=? AND l.remaining_quantity>0", Int::class.java, meal.id)!! > 0
        return MealCapabilities(canEdit, if (canEdit) null else "本餐已经制作或结束；请复制安排另开一餐", purchaseReason == null, purchaseReason,
            undo, if (undo) null else "暂无可追溯且未消耗的采购库存", menuReason == null, menuReason, planReason == null, planReason,
            startReason == null, startReason, stockShortage)
    }

    private fun requireSafeMenu(meal: MealView) {
        require(!restrictions.requiresVerifiedPeople() || meal.participants.isNotEmpty()) { "请先添加并核对用餐人员" }
        require(meal.menuConflicts.isEmpty()) { meal.menuConflicts.first().reason }
        require(meal.unresolvedRestrictions.isEmpty()) { "以下限制尚待核对：${meal.unresolvedRestrictions.joinToString("；")}" }
    }

    private fun saveFoodReviewSnapshot(meal: MealView) {
        val evaluation = RestrictionEvaluation(meal.menuConflicts, meal.unresolvedRestrictions, meal.menuWarnings, meal.unresolvedRestrictionDetails)
        val evidence = mapOf(
            "participants" to meal.participants,
            "menu" to meal.items,
            "recipeIngredients" to jdbc.queryForList("""SELECT ri.recipe_id,ri.ingredient_id,ri.display_name,ri.optional_item,ri.used_in_recipe
                FROM recipe_ingredients ri JOIN menu_items mi ON mi.recipe_id=ri.recipe_id WHERE mi.meal_id=? ORDER BY ri.id""", meal.id),
            "productLabels" to foodLabels.list(meal.id),
            "concepts" to jdbc.queryForList("SELECT id,concept_type,ingredient_id,display_name,composition_kind,status,version,source_note FROM food_concepts ORDER BY id"),
            "aliases" to jdbc.queryForList("SELECT id,concept_id,alias_name,locale,status,source_note,reviewed_by,version FROM food_concept_aliases ORDER BY id"),
            "relations" to jdbc.queryForList("SELECT id,from_concept_id,to_concept_id,relation_type,status,source_note,reviewed_by,version FROM food_concept_relations ORDER BY id"),
            "compositionReviews" to jdbc.queryForList("SELECT concept_id,coverage,source_note,reviewed_by,version FROM food_composition_reviews ORDER BY concept_id")
        )
        jdbc.update("INSERT INTO meal_food_review_snapshots(meal_id,meal_version,catalog_version,evaluation_json,evidence_json) VALUES(?,?,?,?,?)",
            meal.id, meal.version, foodCatalog.catalogVersion(), json.writeValueAsString(evaluation), json.writeValueAsString(evidence))
    }

    private fun reconcileWorkspaceStock(changedIngredients: Collection<Long>? = null, exceptMeal: Long? = null) {
        val args = mutableListOf<Any>(WorkspaceRequestContext.workspaceId())
        val filter = if (changedIngredients == null) "" else {
            args.addAll(changedIngredients)
            """ AND EXISTS (SELECT 1 FROM menu_items mi JOIN recipe_ingredients ri ON ri.recipe_id=mi.recipe_id
                WHERE mi.meal_id=m.id AND ri.used_in_recipe=TRUE AND ri.ingredient_id IN (${changedIngredients.joinToString { "?" }}))"""
        }
        val ids = jdbc.query("SELECT m.id FROM meals m WHERE m.workspace_id=? AND m.status IN ('SHOPPING','READY')$filter ORDER BY m.id",
            { rs, _ -> rs.getLong(1) }, *args.toTypedArray()).filter { it != exceptMeal }
        if (ids.isEmpty()) return
        // The originating ledger mutation already validated its lots. Read workspace balances once for all menus.
        val balances = jdbc.query("SELECT ingredient_id,quantity FROM inventory_balances WHERE workspace_id=? FOR UPDATE",
            { rs, _ -> rs.getLong(1) to rs.getBigDecimal(2) }, WorkspaceRequestContext.workspaceId()).toMap()
        ids.forEach { reconcileWaitingMeal(it, balances, skipInvalidDemand = true) }
    }

    @Transactional
    internal fun reconcileHistoricalStock(mealId: Long) {
        foodCatalog.lockRelease()
        val balances = jdbc.query("SELECT ingredient_id,quantity FROM inventory_balances WHERE workspace_id=? FOR UPDATE",
            { rs, _ -> rs.getLong(1) to rs.getBigDecimal(2) }, WorkspaceRequestContext.workspaceId()).toMap()
        reconcileWaitingMeal(mealId, balances, skipInvalidDemand = true)
    }

    private fun reconcileWaitingMeal(id: Long, balances: Map<Long, BigDecimal>? = null, skipInvalidDemand: Boolean = false) {
        if (lockedMeal(id).status !in setOf("SHOPPING", "READY")) return
        if (jdbc.queryForObject("SELECT COUNT(*) FROM cooking_tasks WHERE meal_id=? AND state<>'NOT_STARTED'", Int::class.java, id) != 0) return
        val amounts = try { demand(id) } catch (error: IllegalArgumentException) {
            if (skipInvalidDemand) return
            throw error
        }
        if (amounts.isNotEmpty() && reconcileShopping(id, amounts, balances = balances)) {
            jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", id)
            cookingEvents.publishAfterCommit(id, "STOCK_CHANGED")
        }
    }

    /** Updates only changed shortages, preserving receipt IDs, completion times and valid plans. */
    private fun reconcileShopping(mealId: Long, amounts: Map<Long, BigDecimal>, confirming: Boolean = false, balances: Map<Long, BigDecimal>? = null): Boolean {
        val currentBalances = balances ?: ledger.lockIngredients(amounts.keys)
        val shortages = amounts.mapValues { (id, quantity) -> quantity.subtract(currentBalances[id] ?: zero).max(zero) }
        val pending = shortages.any { it.value > zero }
        val batchState = if (pending) "OPEN" else "COMPLETED"
        val currentState = jdbc.queryForObject("SELECT status FROM meals WHERE id=?", String::class.java, mealId)!!
        var changed = false
        var batch = jdbc.query("SELECT id,status,entry_mode FROM purchase_batches WHERE meal_id=? ORDER BY id DESC LIMIT 1 FOR UPDATE", { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) }, mealId).firstOrNull()
        // A closed legacy batch is an immutable receipt. Create a new batch only for a new menu or shortage.
        val closedReceipt = batch != null && batch.third != "ITEM" && batch.second == "COMPLETED"
        if (batch == null || closedReceipt) {
            if (amounts.isNotEmpty() && (!closedReceipt || confirming || pending)) {
                val id = insert("INSERT INTO purchase_batches(meal_id,status,entry_mode) VALUES(?,'OPEN','ITEM')", mealId)
                batch = Triple(id, "OPEN", "ITEM")
                changed = true
            } else batch = null
        }
        if (batch != null) {
            val batchId = batch.first
            if (batch.third != "ITEM") {
                jdbc.update("UPDATE purchase_batches SET entry_mode='ITEM' WHERE id=?", batchId)
                changed = true
            }
            val existing = jdbc.query("SELECT id,ingredient_id,requested_quantity,is_current,COALESCE(bought_quantity,0),estimated_manually FROM purchase_lines WHERE batch_id=? ORDER BY ingredient_id FOR UPDATE", { rs, _ -> CurrentShoppingLine(rs.getLong(1),rs.getLong(2),rs.getBigDecimal(3),rs.getBoolean(4),rs.getBigDecimal(5),rs.getBoolean(6)) }, batchId).associateBy { it.ingredient }
            existing.values.forEach { line ->
                val requested = shortages[line.ingredient] ?: zero
                val current = line.ingredient in shortages
                if (requested.compareTo(line.requested) != 0 || current != line.current) {
                    jdbc.update("UPDATE purchase_lines SET requested_quantity=?,is_current=?,version=version+1 WHERE id=?", requested, current, line.id)
                    changed = true
                }
                if (confirming && current && line.bought.compareTo(zero) == 0 && !line.manualEstimate) refreshReferencePrice(mealId, line.id, line.ingredient)
            }
            shortages.filter { it.key !in existing }.forEach { (id, quantity) ->
                insertPurchaseLine(batchId, id, quantity, ingredientUnit(id))
                changed = true
            }
            if (batch.second != batchState) {
                jdbc.update("UPDATE purchase_batches SET status=?,completed_at=? WHERE id=?", batchState, if (pending) null else LocalDateTime.now(), batchId)
                changed = true
            }
        }
        if (confirming || (currentState in editableStates && currentState != "DRAFT")) {
            val next = if (pending) "SHOPPING" else "READY"
            if (currentState != next) {
                if (currentState == "READY" && pending) clearSchedules(mealId)
                jdbc.update("UPDATE meals SET status=? WHERE id=?", next, mealId)
                changed = true
            }
        }
        return changed
    }

    private fun validPrice(price: BigDecimal?, label: String) { require(price == null || (price >= zero && price <= BigDecimal("99999999.9999") && price.stripTrailingZeros().scale() <= 4)) { "${label}须为非负数、不超过99999999.9999，且最多支持四位小数" } }
    private fun validKey(key: String) { require(key.isNotBlank() && key.length <= 80) { "操作标识不能为空且不得超过80字符" } }
    private fun validQuantity(quantity: BigDecimal) { require(quantity > zero && quantity <= BigDecimal("99999999999.999") && quantity.stripTrailingZeros().scale() <= 3) { "数量必须大于零，且最多支持三位小数" } }
    private fun hash(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private data class LegacyBatch(val mealId: Long, val status: String, val key: String?, val hash: String?)
    private data class StoredPurchaseOperation(val mealId: Long, val lineId: Long, val hash: String, val response: String?)
    private data class PurchaseEditRow(val ingredientId: Long, val unit: String, val bought: BigDecimal, val price: BigDecimal?, val version: Long, val batchId: Long, val batchStatus: String)
    private data class CurrentShoppingLine(val id: Long, val ingredient: Long, val requested: BigDecimal, val current: Boolean, val bought: BigDecimal, val manualEstimate: Boolean)
    private class ShoppingCoverage(val ingredientId: Long, val name: String, val category: String, val unit: String, val required: BigDecimal) {
        var missing: BigDecimal = required
        var household: BigDecimal = BigDecimal.ZERO
    }

    private fun balance(id: Long): BigDecimal = jdbc.query("SELECT quantity FROM inventory_balances WHERE ingredient_id=? AND workspace_id=?", { rs, _ -> rs.getBigDecimal(1) }, id, WorkspaceRequestContext.workspaceId()).firstOrNull() ?: zero
    private fun lockedMeal(id: Long): LockedMeal = jdbc.query("SELECT status,version,restrictions_confirmed,start_operation_key FROM meals WHERE id=? AND workspace_id=? FOR UPDATE", { rs, _ -> LockedMeal(rs.getString(1), rs.getLong(2), rs.getBoolean(3), rs.getString(4)) }, id, WorkspaceRequestContext.workspaceId()).firstOrNull() ?: throw NoSuchElementException("聚餐 #$id 不存在")
    private fun insert(sql: String, vararg values: Any?): Long { val holder = GeneratedKeyHolder(); jdbc.update({ connection -> connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).apply { values.forEachIndexed { index, value -> setObject(index + 1, value) } } }, holder); return requireNotNull(holder.key).toLong() }
    private fun split(value: String?) = value.orEmpty().split('|').map(String::trim).filter(String::isNotBlank)
    private fun join(value: List<String>) = value.map(String::trim).filter(String::isNotBlank).distinct().joinToString("|")
    private data class LockedMeal(val status: String, val version: Long, val restrictionsConfirmed: Boolean, val startKey: String?)
    private data class PurchaseLine(val id: Long, val ingredientId: Long, val requested: BigDecimal, val unit: String)
    private data class DemandPart(val servings: BigDecimal, val baseServings: BigDecimal, val ingredientId: Long?, val quantity: BigDecimal, val unit: String, val baseUnit: String?)
}

