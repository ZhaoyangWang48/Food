package com.yanxu.api.menusession

import com.yanxu.api.market.MarketPriceService
import com.yanxu.api.phaseone.FeaturedRecipes
import com.yanxu.api.phasethree.CpSatScheduler
import com.yanxu.api.phasethree.KitchenCapacity
import com.yanxu.api.phasethree.ScheduleTask
import com.yanxu.api.phasetwo.MealView
import com.yanxu.api.phasetwo.RestrictionEvaluator
import com.yanxu.api.phasetwo.unresolvedMessage
import com.yanxu.api.foodcatalog.FoodCatalogService
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate

private val spicePreference = Regex("不?(?:可以辣|允许辣|能吃辣|想吃辣)|不辣|少辣")

internal data class PlanningIngredient(val id: Long?, val name: String, val category: String, val quantity: BigDecimal, val unit: String, val optional: Boolean)
internal data class PlanningRecipe(
    val id: Long, val familyId: Long, val version: Int, val recordVersion: Long, val name: String,
    val category: String, val cuisine: String, val flavors: List<String>, val difficulty: String,
    val servings: BigDecimal, val ingredients: List<PlanningIngredient>, val steps: List<ScheduleTask>, val assetKey: String? = null, val catalogKey: String? = null, val status: String = "USABLE",
) {
    val role: String get() = when {
        category.contains("主食") || category.contains("粥") || name in setOf("白米饭", "米饭", "小米粥", "蛋炒饭") -> "主食"
        category.contains("汤") || name.endsWith("汤") -> "汤品"
        ingredients.any { !it.optional && (it.category.contains("肉") || it.category.contains("禽") || it.category.contains("水产")) } -> "主菜"
        else -> "配菜"
    }
    fun card(item: MenuDraftItem) = MenuRecipeCard(id, name, role, item.servings, item.locked, item.reason,
        category, flavors, difficulty, ingredients.filter { it.category != "调味料" }.map { it.name }.distinct().take(3),
        steps.sumOf { it.durationSeconds }, steps.filter { it.activeCook }.sumOf { it.durationSeconds }, assetKey)
}
internal data class PlanningContext(
    val recipes: List<PlanningRecipe>, val available: List<PlanningRecipe>, val kitchen: KitchenCapacity?,
    val kitchenVersion: Long?, val restrictionProblems: List<String>, val conflictIds: Set<Long>, val unknownIds: Set<Long>,
    val preferences: List<String>, val seasonalIds: Set<Long>,
    val softWarnings: List<com.yanxu.api.phasetwo.MenuConflictView> = emptyList(),
)

/** Read-only tools for the bounded agent. This never calls CookingService.propose or writes execution tasks. */
@Service
class MenuPlanningTools(
    private val jdbc: JdbcTemplate, private val restrictions: RestrictionEvaluator,
    private val prices: MarketPriceService, private val scheduler: CpSatScheduler, private val foodCatalog: FoodCatalogService,
    private val planningAi: PlanningAiProvider? = null,
) {
    fun initialAnswers(meal: MealView): MenuAnswers {
        val place = prices.mealContext(meal.id)
        return MenuAnswers(occasion = meal.occasion, serveAt = meal.serveAt, budgetAmount = meal.budgetAmount,
            regionCode = place.regionCode, channel = place.channel, targetDishCount = meal.targetDishCount)
    }

    internal fun context(state: MenuSessionState, meal: MealView): PlanningContext {
        val selected = state.items.map { it.recipeId }.toSet() + meal.items.map { it.recipeId }
        val ingredients = jdbc.query("SELECT ri.recipe_id,ri.ingredient_id,ri.display_name,COALESCE(i.category,''),ri.quantity,ri.unit,ri.optional_item FROM recipe_ingredients ri LEFT JOIN ingredients i ON i.id=ri.ingredient_id WHERE ri.used_in_recipe=TRUE", { r, _ ->
            r.getLong(1) to PlanningIngredient(r.getLong(2).takeUnless { r.wasNull() }, r.getString(3), r.getString(4), r.getBigDecimal(5), r.getString(6), r.getBoolean(7))
        }).groupBy({ it.first }, { it.second })
        val steps = jdbc.query("SELECT id,recipe_id,step_order,duration_seconds,active_cook,equipment_type,continuous_group,depends_on_orders FROM recipe_steps", { r, _ ->
            r.getLong(2) to ScheduleTask(r.getLong(1), r.getLong(2), r.getInt(3), r.getInt(4), r.getBoolean(5), r.getString(6), r.getString(7),
                r.getString(8).orEmpty().split(',').mapNotNull(String::toIntOrNull), "NOT_STARTED")
        }).groupBy({ it.first }, { it.second })
        val selectedClause = if (selected.isEmpty()) "" else " OR id IN (${selected.joinToString(",") { "?" }})"
        val all = jdbc.query("SELECT id,COALESCE(parent_recipe_id,id),version_number,record_version,name,category,cuisine,flavor_tags,difficulty,servings,catalog_origin,asset_key,catalog_key,status FROM recipes WHERE (catalog_origin='BUILTIN' OR workspace_id=(SELECT workspace_id FROM meals WHERE id=?)) AND (status='USABLE'$selectedClause) ORDER BY version_number DESC,id DESC", { r, _ ->
            val id = r.getLong(1)
            PlanningRecipe(id, r.getLong(2), r.getInt(3), r.getLong(4), r.getString(5), r.getString(6), r.getString(7),
                r.getString(8).orEmpty().split('|').filter(String::isNotBlank), r.getString(9), r.getBigDecimal(10), ingredients[id].orEmpty(), steps[id].orEmpty(), r.getString(12), r.getString(13), r.getString(14)) to r.getString(11)
        }, meal.id, *selected.toTypedArray()).filter { it.second != "TEST_FIXTURE" || it.first.id in selected }.map { it.first }
        val latest = all.filter { it.status == "USABLE" }.distinctBy { it.familyId }.filter { FeaturedRecipes.includes(state.recipeScope, it.catalogKey) }
        val recipes = (latest + all.filter { it.id in selected }).distinctBy { it.id }
        val evaluation = restrictions.evaluate(recipes.map { it.id }, meal.participants, meal.id)
        val blocked = evaluation.conflicts.map { it.recipeId }.toSet()
        val unknown = evaluation.unresolvedDetails.mapNotNull { it.recipeId }.toSet()
        val kitchen = jdbc.query("SELECT stove_burners,woks,steamers,rice_cookers,ovens,version FROM kitchen_configs WHERE workspace_id=(SELECT workspace_id FROM meals WHERE id=?) ORDER BY id LIMIT 1", { r, _ ->
            KitchenCapacity(r.getInt(1), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5)) to r.getLong(6)
        }, meal.id).firstOrNull()
        val preferences = meal.participants.flatMap { it.cuisinePreferences + it.flavorPreferences }.distinct()
        val selectedFamilies = recipes.filter { it.id in state.items.map { item -> item.recipeId } }.associate { it.familyId to it.id }
        val usable = latest.filter { it.id !in blocked && it.id !in unknown && it.steps.isNotEmpty() && it.ingredients.isNotEmpty() && it.ingredients.all { ingredient -> ingredient.id != null } && unavailableEquipment(it, kitchen?.first).isEmpty() && (it.familyId !in selectedFamilies || selectedFamilies[it.familyId] == it.id) }
        val draftIds = state.items.map { it.recipeId }.toSet()
        val relevant = evaluation.unresolvedDetails.filter { it.recipeId == null || it.recipeId in draftIds }.map(::unresolvedMessage).distinct()
        val problems = if (evaluation.unresolvedDetails.isEmpty()) evaluation.unresolvedRestrictions else relevant
        return PlanningContext(recipes, usable, kitchen?.first, kitchen?.second, problems,
            blocked, unknown, preferences, prices.seasonalIngredientIds(state.answers.regionCode, LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).monthValue), evaluation.warnings)
    }

    internal fun available(state: MenuSessionState, meal: MealView): List<PlanningRecipe> = ranked(state, context(state, meal))

    internal fun recommendations(state: MenuSessionState, meal: MealView): List<PlanningRecipe> =
        recommendations(state, context(state, meal), meal.targetDishCount)

    private fun recommendations(state: MenuSessionState, ctx: PlanningContext, mealTarget: Int?): List<PlanningRecipe> {
        val eligible = ranked(state, ctx)
        val provider = planningAi ?: return eligible
        val recommended = advisedRecipes(eligible, state, state.answers.targetDishCount ?: mealTarget, provider::recommend)
        return (recommended + eligible).distinctBy { it.id }
    }

    private fun advisedRecipes(
        eligible: List<PlanningRecipe>, state: MenuSessionState, target: Int?,
        advise: (DishPlanningRequest) -> List<Long>,
    ): List<PlanningRecipe> {
        if (eligible.isEmpty()) return emptyList()
        val request = DishPlanningRequest(
            eligible.map { DishCandidate(it.id, it.name, it.role, it.steps.sumOf { step -> step.durationSeconds }) },
            state.answers.occasion, state.answers.style, target, state.items.filter { it.locked }.map { it.recipeId }.toSet(),
        )
        val ids = planningAdvice(emptyList()) { advise(request) }
        val byId = eligible.associateBy { it.id }
        return ids.distinct().mapNotNull(byId::get)
    }

    internal fun care(state: MenuSessionState, meal: MealView, recipeId: Long?): CareContent {
        val people = MenuCareProjection.identified(meal)
        val evaluation = restrictions.evaluate(state.items.map { it.recipeId }, people, meal.id)
        val participants = MenuCareProjection.participants(people, evaluation)
        val issues = MenuCareProjection.issues(participants, evaluation)
        val ctx = context(state, meal.copy(participants = people))
        val byId = ctx.recipes.associateBy { it.id }
        // Keep every draft slot even if an externally damaged/imported catalog lost its recipe.
        val items = state.items.map { item ->
            val card = byId[item.recipeId]?.card(item) ?: MenuRecipeCard(item.recipeId,
                "菜谱 #${item.recipeId}（已不可用）", "待核对", item.servings, item.locked,
                "无法读取原菜谱，请返回菜单调整并替换；尚不能核对食材", "", emptyList(), "", emptyList(), 0, 0)
            CareDish(card, issues.filter { it.recipeId == item.recipeId || it.recipeId == null })
        }
        val reasons = mutableListOf<String>()
        val selected = recipeId?.let { id -> state.items.firstOrNull { it.recipeId == id }
            ?: throw IllegalArgumentException("草稿中没有这道菜") }
        if (selected?.locked == true) reasons += "这道菜已锁定，请先明确解锁"
        if (people.isEmpty()) reasons += "尚未添加参与人员，请先完善人员"
        if (evaluation.unresolvedDetails.any { it.severity == "HARD" && it.recipeId == null }) reasons += "全桌存在无法识别的过敏或禁食限制，请核对后再推荐替换"
        if (ctx.kitchen == null) reasons += "尚未配置厨房，无法可靠推荐替换"
        val candidates = if (selected == null || reasons.isNotEmpty()) emptyList() else {
            val families = state.items.mapNotNull { byId[it.recipeId]?.familyId }.toSet()
            val role = byId[selected.recipeId]?.role
            val ranked = ranked(state, ctx)
            ranked.filter { it.familyId !in families }
                .sortedWith(compareBy<PlanningRecipe> { r -> ctx.softWarnings.filter { it.recipeId == r.id }.map { it.participantKey }.distinct().size }
                    .thenBy { if (it.role == role) 0 else 1 }.thenBy { ranked.indexOf(it) }.thenBy { it.id })
                .take(3).map { candidate ->
                    val ids = state.items.map { if (it.recipeId == selected.recipeId) candidate.id else it.recipeId }
                    val after = restrictions.evaluate(ids, people, meal.id)
                    CareDish(candidate.card(MenuDraftItem(candidate.id, selected.servings, false, "替换原菜，保留原份量")),
                        MenuCareProjection.issues(MenuCareProjection.participants(people, after), after))
                }
        }
        if (selected != null && reasons.isEmpty() && candidates.isEmpty()) reasons += "当前范围没有符合全桌限制、厨房与菜谱族条件的替换候选；可明确切换全部菜谱"
        return CareContent(participants, items, issues, candidates, reasons)
    }

    /** Scope is a candidate boundary, never a command to erase a historical selection. */
    private fun preservedItems(state: MenuSessionState, ctx: PlanningContext): List<MenuDraftItem> {
        val byId = ctx.recipes.associateBy { it.id }
        return state.items.filter { it.locked || !FeaturedRecipes.includes(state.recipeScope, byId[it.recipeId]?.catalogKey) }
    }

    internal fun protectedItems(state: MenuSessionState, meal: MealView): List<MenuDraftItem> = preservedItems(state, context(state, meal))

    private fun unavailableEquipment(recipe: PlanningRecipe, kitchen: KitchenCapacity?): List<String> {
        if (kitchen == null) return listOf("尚未配置厨房")
        return recipe.steps.mapNotNull { step -> when (step.equipmentType?.uppercase()) {
            "炒锅", "WOK" -> if (kitchen.woks < 1 || kitchen.burners < 1) "缺少炒锅或灶眼" else null
            "蒸锅", "STEAMER" -> if (kitchen.steamers < 1 || kitchen.burners < 1) "缺少蒸锅或灶眼" else null
            "灶台", "炉灶", "BURNER" -> if (kitchen.burners < 1) "缺少灶眼" else null
            "电饭煲", "RICE_COOKER" -> if (kitchen.riceCookers < 1) "缺少电饭煲" else null
            "烤箱", "OVEN" -> if (kitchen.ovens < 1) "缺少烤箱" else null
            null, "" -> null
            else -> "不支持的设备 ${step.equipmentType}"
        } }.distinct()
    }

    internal fun recognizedText(text: String): Boolean = text.isBlank() || listOf("便宜", "预算", "省钱", "少炒锅", "少用炒锅", "少炒", "省锅", "省时", "快手", "补蔬菜", "补充蔬菜", "多蔬菜", "清淡", "不辣", "少辣", "可以辣", "允许辣", "能吃辣", "想吃辣", "少一道", "减少一道", "精简", "丰盛").any(text::contains)

    private fun ranked(state: MenuSessionState, ctx: PlanningContext, recentFamilies: Set<Long> = emptySet()): List<PlanningRecipe> {
        val request = state.answers.occasion + " " + state.answers.style + " " + state.answers.notes + " " + state.lastText
        val spiceChoice = spicePreference.findAll(request).lastOrNull()?.value
        val noSpice = spiceChoice?.startsWith("不") == true || spiceChoice == "少辣"
        val lowCost = listOf("便宜", "预算", "省钱").any(request::contains) || state.answers.budgetAmount != null
        val fewerWoks = listOf("省锅", "少炒", "少用炒锅").any(request::contains)
        val faster = state.answers.style.contains("省时") || state.answers.availableMinutes != null || (!state.answers.style.contains("丰盛") && listOf("省时", "快手").any(request::contains))
        val veggie = listOf("清爽", "清淡", "蔬菜").any(request::contains)
        val eligible = ctx.available.filter { recipe ->
            !noSpice || recipe.flavors.none { tag -> '辣' in tag.replace("不辣", "").replace("无辣", "") }
        }
        val cost = if (lowCost) prices.candidateUsageCosts(eligible.associate { it.id to it.servings },
            state.answers.regionCode, state.answers.channel).mapValues { it.value?.toDouble() } else emptyMap()
        fun score(recipe: PlanningRecipe): Double {
            var value = if (recipe.familyId in recentFamilies) -3.0 else 0.0
            value -= ctx.softWarnings.count { it.recipeId == recipe.id } * 100.0
            value += ctx.preferences.count { preference -> recipe.cuisine.contains(preference) || recipe.flavors.any { it.contains(preference) } } * 4.0
            value += recipe.ingredients.count { it.id in ctx.seasonalIds } * 2.0
            if (veggie && recipe.role == "配菜") value += 6
            if (fewerWoks) value -= recipe.steps.count { it.equipmentType in setOf("炒锅", "WOK") } * 5.0
            if (faster) value -= recipe.steps.sumOf { it.durationSeconds } / 180.0
            if (lowCost) value -= cost[recipe.id]?.div(3.0) ?: 15.0
            return value
        }
        val availableSeconds = state.answers.availableMinutes?.times(60)
        return eligible.sortedWith(compareBy<PlanningRecipe> { recipe ->
            availableSeconds != null && recipe.steps.sumOf { it.durationSeconds } > availableSeconds
        }.thenByDescending(::score).thenBy { it.name }.thenBy { it.id })
    }

    internal fun targetDishCount(state: MenuSessionState, meal: MealView, protectedCount: Int): Int {
        val count = meal.participants.size.takeIf { it > 0 } ?: 2
        val occasion = state.answers.occasion
        val quick = (state.answers.availableMinutes ?: Int.MAX_VALUE) <= 30 || state.answers.style.contains("省时") || (!state.answers.style.contains("丰盛") && listOf("快手", "日常").any(occasion::contains))
        val hosting = state.answers.style.contains("丰盛") || (!quick && listOf("生日", "春节", "中秋", "聚会", "家宴", "朋友聚餐", "宴请").any(occasion::contains))
        var target = if (state.hasProposal && state.items.isNotEmpty()) state.proposalTargetCount ?: state.items.size else state.answers.targetDishCount ?: meal.targetDishCount ?: ((count / 2 + 2) + if (hosting) 1 else if (quick && count <= 2) -1 else 0).coerceIn(2, 8)
        if (listOf("少一道", "减少一道", "精简").any(state.lastText::contains)) target = ((if (state.hasProposal) state.items.size else target) - 1).coerceAtLeast(1)
        if (state.lastText.contains("丰盛")) target = (target + 1).coerceAtMost(12)
        return maxOf(target, protectedCount).coerceIn(1, 12)
    }

    internal fun suggest(state: MenuSessionState, meal: MealView): MenuSessionState {
        val ctx = context(state, meal)
        val locked = preservedItems(state, ctx)
        val count = meal.participants.size.takeIf { it > 0 } ?: 2
        val target = targetDishCount(state, meal, locked.size)
        // Compare the last draft from each of the three preceding meals in this workspace.
        val recentFamilies = jdbc.query("""
            SELECT DISTINCT COALESCE(r.parent_recipe_id, r.id)
            FROM (
                SELECT s.state_json FROM meals m JOIN menu_planning_sessions s
                  ON s.id = (SELECT MAX(prev.id) FROM menu_planning_sessions prev WHERE prev.meal_id=m.id)
                WHERE m.workspace_id=(SELECT workspace_id FROM meals WHERE id=?) AND m.id<?
                  AND JSON_LENGTH(s.state_json, '$.items') > 0
                ORDER BY m.id DESC LIMIT 3
            ) recent
            JOIN JSON_TABLE(recent.state_json, '$.items[*]' COLUMNS(recipe_id BIGINT PATH '$.recipeId')) dishes
            JOIN recipes r ON r.id=dishes.recipe_id
        """.trimIndent(), { rs, _ -> rs.getLong(1) }, meal.id, meal.id).toSet()
        val localOrder = ranked(state, ctx, recentFamilies)
        if (state.hasProposal && state.items.isNotEmpty() && state.lastText in setOf("精简一道", "少一道", "减少一道")) {
            val rankedIds = localOrder.mapIndexed { index, recipe -> recipe.id to index }.toMap()
            val removable = state.items.filterNot { it in locked }
            val remove = if (state.items.size > 1) removable.maxByOrNull { rankedIds[it.recipeId] ?: Int.MAX_VALUE } else null
            val kept = state.items.filterNot { it == remove }
            return state.copy(items = kept, proposalTargetCount = kept.size)
        }
        val chosen = locked.toMutableList()
        val portions = BigDecimal(count)
        val priorities = if (listOf("蔬菜", "清淡").any(state.lastText::contains)) listOf("配菜", "配菜", "主菜", "主食", "汤品") else listOf("主菜", "配菜", "主食", "汤品")
        fun add(recipe: PlanningRecipe) { chosen += MenuDraftItem(recipe.id, portions, false, recipeReason(recipe, state, ctx)) }
        planningAi?.let { provider ->
            val availableSlots = (target - chosen.size).coerceAtLeast(0)
            if (availableSlots > 0) {
                val candidates = if (recentFamilies.isEmpty()) localOrder else ranked(state, ctx)
                advisedRecipes(candidates, state, target, provider::selectDishes)
                    .filter { recipe -> chosen.none { it.recipeId == recipe.id } }
                    .take(availableSlots).forEach(::add)
            }
        }
        val wantedRoles = mutableMapOf<String, Int>()
        val recipeRoles = ctx.recipes.associate { it.id to it.role }
        priorities.forEach { role ->
            val desiredCount = (wantedRoles[role] ?: 0) + 1
            wantedRoles[role] = desiredCount
            val existingCount = chosen.count { recipeRoles[it.recipeId] == role }
            if (chosen.size < target && existingCount < desiredCount) localOrder.firstOrNull { it.role == role && chosen.none { c -> c.recipeId == it.id } }?.let(::add)
        }
        localOrder.filter { candidate -> chosen.none { it.recipeId == candidate.id } }.take((target - chosen.size).coerceAtLeast(0)).forEach(::add)
        return state.copy(items = chosen, hasProposal = true, proposalTargetCount = target)
    }

    internal fun suggestionSummary(state: MenuSessionState, meal: MealView): String =
        when {
            state.lastText in setOf("精简一道", "少一道", "减少一道") -> "保留原菜的顺序和份量，当前共 ${state.items.size} 道。"
            else -> buildList {
                add("${state.answers.occasion} · ${meal.participants.size} 位 · ${state.items.size} 道")
                val preferences = meal.participants.flatMap { it.flavorPreferences + it.cuisinePreferences }.distinct().take(3)
                if (preferences.isNotEmpty()) add("参考口味：" + preferences.joinToString("、"))
                if (state.answers.budgetAmount != null) add("优先考虑采购成本")
                state.answers.availableMinutes?.let { add("优先考虑 ${it} 分钟内能做的菜") }
            }.joinToString("。")
        }

    private fun recipeReason(recipe: PlanningRecipe, state: MenuSessionState, ctx: PlanningContext): String {
        val parts = mutableListOf("作为${recipe.role}补充菜单结构")
        val main = recipe.ingredients.filter { it.category != "调味料" }.map { it.name }.distinct().take(2)
        if (main.isNotEmpty()) parts += main.joinToString("、") + "为主"
        val matchedPreferences = ctx.preferences.filter { preference -> recipe.cuisine.contains(preference) || recipe.flavors.any { it.contains(preference) } }.take(2)
        if (matchedPreferences.isNotEmpty()) parts += "匹配${matchedPreferences.joinToString("、")}偏好"
        if (recipe.ingredients.any { it.id in ctx.seasonalIds }) parts += "含有本地区已有季节依据的食材"
        val request = state.answers.occasion + state.answers.style + state.lastText
        if (listOf("快手", "省时").any(request::contains) || state.answers.availableMinutes != null) parts += "累计步骤约${(recipe.steps.sumOf { it.durationSeconds } + 59) / 60}分钟，含等待"
        if (listOf("省锅", "少炒", "少用炒锅").any(request::contains)) parts += if (recipe.steps.none { it.equipmentType in setOf("炒锅", "WOK") }) "不占用炒锅" else "使用炒锅，已计入排程约束"
        if (state.answers.occasion.contains("自带菜")) parts += "自带菜场景仍需按详情核对保温、冷藏和运输条件"
        if (ctx.restrictionProblems.isNotEmpty()) parts += "未识别人员限制仍待核对"
        return parts.joinToString(" · ").take(200)
    }

    internal fun recompute(state: MenuSessionState, meal: MealView): MenuSessionState {
        val ctx = context(state, meal)
        val byId = ctx.recipes.associateBy { it.id }
        val blockers = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        warnings += ctx.softWarnings.filter { warning -> state.items.any { it.recipeId == warning.recipeId } }.map { it.reason }
        val outside = state.items.count { !FeaturedRecipes.includes(state.recipeScope, byId[it.recipeId]?.catalogKey) }
        if (outside > 0) warnings += "已保留 $outside 道范围外已选菜；范围仅限制新候选，可手动移出未锁定菜"
        val target = state.proposalTargetCount ?: state.answers.targetDishCount ?: meal.targetDishCount
        val safeSelected = state.items.mapNotNull { byId[it.recipeId] }.filter { recipe ->
            recipe.status == "USABLE" && recipe.id !in ctx.conflictIds && recipe.id !in ctx.unknownIds && recipe.steps.isNotEmpty() &&
                recipe.ingredients.isNotEmpty() && recipe.ingredients.all { it.id != null } && unavailableEquipment(recipe, ctx.kitchen).isEmpty()
        }
        val possible = (ranked(state, ctx) + safeSelected).distinctBy { it.familyId }.size
        if (target != null && possible < target) warnings += "当前${if (state.recipeScope == com.yanxu.api.phaseone.RecipeScope.FEATURED) "精选" else "完整"}范围内符合人员限制、厨房及口味条件的菜品不足目标 $target 道；不会自动扩大范围"
        if (meal.participants.isEmpty()) blockers += "本餐尚未添加人员，请先完善参与人员"
        blockers += ctx.restrictionProblems.map { "限制需要明确：$it" }
        if (state.items.isEmpty()) blockers += "请至少选择一道菜"
        if (state.items.size > 12) blockers += "本版菜单向导最多支持 12 道菜"
        if (state.items.mapNotNull { byId[it.recipeId]?.familyId }.let { it.distinct().size != it.size }) blockers += "菜单包含同一道菜的多个版本，请只保留一个版本"
        state.items.forEach { item ->
            val recipe = byId[item.recipeId]
            if (recipe == null) blockers += "菜谱 #${item.recipeId} 已不可用，请替换"
            else {
                if (recipe.status != "USABLE") blockers += "${recipe.name} 已归档或尚未发布；已选记录保留，请替换后再采用"
                if (item.recipeId in ctx.conflictIds) blockers += "${recipe.name} 与已确认的人员限制冲突，请替换"
                if (recipe.steps.isEmpty()) blockers += "${recipe.name} 缺少制作步骤"
                if (recipe.ingredients.isEmpty() || recipe.ingredients.any { it.id == null }) blockers += "${recipe.name} 缺少可计算的标准食材，请补充菜谱或替换"
                blockers += unavailableEquipment(recipe, ctx.kitchen).map { "${recipe.name}：$it" }
            }
        }
        val selected = state.items.mapNotNull { byId[it.recipeId] }
        val cards = state.items.mapNotNull { item -> byId[item.recipeId]?.card(item)?.copy(warnings = ctx.softWarnings.filter { it.recipeId == item.recipeId }) }
        val portions = state.items.filter { item -> byId[item.recipeId]?.ingredients?.let { ingredients -> ingredients.isNotEmpty() && ingredients.all { it.id != null } } == true }.associate { it.recipeId to it.servings }
        val cost = prices.estimate(portions, state.answers.regionCode, state.answers.channel)
        val basis = cost.lines.mapNotNull { line -> line.sourceName?.let { source -> "$source · ${line.observedAt ?: "日期未提供"}" } }.distinct()
        if (cost.missingIngredientIds.isNotEmpty()) warnings += "${cost.missingIngredientIds.size} 项食材缺少匹配地区/渠道的有效参考价；展示的是已知小计"
        val missingPurchase = cost.lines.count { (it.unitPrice == null && it.purchaseQuantity > BigDecimal.ZERO) || it.status == "UNIT_UNMATCHED" }
        val quotedPurchase = cost.lines.count { it.purchaseQuantity > BigDecimal.ZERO && it.purchaseCost != null }
        val budgetExceeded = state.answers.budgetAmount?.let { budget -> when {
            cost.knownPurchaseCost > budget -> true
            missingPurchase > 0 -> null
            else -> false
        } }
        if (budgetExceeded == true) warnings += "已知采购小计已超过预算，可换便宜些的菜或修改预算"
        if (state.answers.budgetAmount != null && budgetExceeded == null) warnings += "价格不完整，暂时无法判断是否超出预算"
        val tasks = selected.flatMap { it.steps }
        val result = if (tasks.isNotEmpty() && ctx.kitchen != null && selected.size == state.items.size) {
            try { scheduler.solve(tasks, ctx.kitchen, "SPEED") }
            catch (e: IllegalArgumentException) { blockers += "菜谱步骤无法排程：${e.message}"; null }
        } else null
        if (result?.status == "INFEASIBLE") blockers += "厨房资源与步骤约束没有可行排程，请更换菜品或厨房配置"
        if (result != null && result.status !in setOf("OPTIMAL", "FEASIBLE", "INFEASIBLE")) blockers += "本次尚未求得可行排程，请精简菜单后重试"
        val active = tasks.filter { it.activeCook }.sumOf { it.durationSeconds }
        val timeExceeded = state.answers.availableMinutes?.let { available -> result?.finishSeconds?.let { it > available * 60 } }
        if (timeExceeded == true) warnings += "预计制作时间超过可投入时间，可换快手菜或减少菜数"
        if (selected.count { recipe -> recipe.steps.any { it.equipmentType in setOf("炒锅", "WOK") } } > 1) warnings += "多道菜使用炒锅，时间预估已计入同一炒锅与做饭者的顺序占用"
        if (cards.none { it.role == "配菜" } && cards.isNotEmpty()) warnings += "菜单尚无独立配菜，可考虑补充蔬菜"
        warnings += "时间为当前菜谱与厨房的准备阶段预估；正式排程在备妥后生成，份量变化不等于烹饪时间线性变化"
        val review = MenuReview(blockers.isEmpty(), blockers.distinct(), warnings.distinct(), cost.knownUsageCost, cost.knownPurchaseCost,
            cost.missingIngredientIds.size, basis, state.answers.budgetAmount, budgetExceeded, result?.status ?: "NOT_EVALUATED",
            result?.finishSeconds, active, meal.participants.size, state.answers.availableMinutes, timeExceeded, missingPurchase, quotedPurchase)
        val signature = digest(ctx.recipes.sortedBy { it.id }.joinToString("|") { "${it.id}:${it.version}:${it.recordVersion}" })
        val candidates = recommendations(state, ctx, meal.targetDishCount).take(50).map { recipe -> recipe.card(
            state.items.firstOrNull { it.recipeId == recipe.id } ?: MenuDraftItem(recipe.id, BigDecimal(meal.participants.size.takeIf { it > 0 } ?: 2), reason = if (ctx.restrictionProblems.isEmpty()) "按人员限制与厨房设备自动筛选" else "按已识别条件筛选；尚未识别的限制仍需补充")).copy(warnings = ctx.softWarnings.filter { it.recipeId == recipe.id }) }
        return state.copy(cards = cards, candidates = candidates, review = review,
            context = MenuContextSnapshot(ctx.kitchenVersion, signature, basis, foodCatalog.catalogVersion()))
    }

    fun contextChangeReason(state: MenuSessionState, meal: MealView): String? {
        if (state.context.foodCatalogVersion != foodCatalog.catalogVersion()) return "食材资料已更新，请同步条件后重新核对"
        val ctx = context(state, meal)
        if (ctx.kitchenVersion != state.context.kitchenVersion) return "厨房配置已变化，请更新条件后重新回顾"
        val signature = digest(ctx.recipes.sortedBy { it.id }.joinToString("|") { "${it.id}:${it.version}:${it.recordVersion}" })
        if (signature != state.context.catalogSignature) return "可用菜谱版本已变化，请更新条件后重新回顾"
        val byId = ctx.recipes.associateBy { it.id }
        val portions = state.items.filter { item -> byId[item.recipeId]?.ingredients?.let { ingredients -> ingredients.isNotEmpty() && ingredients.all { it.id != null } } == true }.associate { it.recipeId to it.servings }
        val cost = prices.estimate(portions, state.answers.regionCode, state.answers.channel)
        val basis = cost.lines.mapNotNull { line -> line.sourceName?.let { source -> "$source · ${line.observedAt ?: "日期未提供"}" } }.distinct()
        if (cost.knownUsageCost.compareTo(state.review.knownUsageCost) != 0 || cost.knownPurchaseCost.compareTo(state.review.knownPurchaseCost) != 0 ||
            cost.missingIngredientIds.size != state.review.missingPriceCount || basis != state.context.priceBasis) return "参考价格或库存已变化，请更新条件后重新回顾"
        return null
    }

    fun saveMarketContext(mealId: Long, answers: MenuAnswers) { prices.saveMealContext(mealId, answers.regionCode, answers.channel) }
}

internal fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }









