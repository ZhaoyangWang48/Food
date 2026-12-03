package com.yanxu.api.phasetwo

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.beans.factory.annotation.Value
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.foodcatalog.UnifiedRestrictionEvaluator
import com.yanxu.api.foodcatalog.FoodEvidenceStep

data class MenuConflictView(val recipeId: Long, val recipeName: String, val restriction: String, val participantName: String, val matchedIngredient: String, val source: String = "DIETARY_RESTRICTION", val severity: String = "HARD", val participantKey: String? = null, val profileId: Long? = null, val evidencePath: List<FoodEvidenceStep> = emptyList()) {
    val reason: String get() = if (source == "DISLIKE") "$participantName 不喜欢 $matchedIngredient；这是偏好提醒，可保留菜品" else if (matchedIngredient.contains("未标准化")) "$participantName 的限制“$restriction”尚无法对 $matchedIngredient 完成核对" else "$participantName 的限制“$restriction”与 $matchedIngredient 冲突"
}
data class UnresolvedRestrictionView(val restriction: String, val participantName: String, val source: String, val participantKey: String? = null, val profileId: Long? = null, val status: String = "UNKNOWN", val severity: String = "HARD", val recipeId: Long? = null, val recipeName: String? = null, val matchedIngredient: String? = null, val ingredientId: Long? = null, val issueType: String? = null)
data class RestrictionEvaluation(val conflicts: List<MenuConflictView>, val unresolvedRestrictions: List<String>, val warnings: List<MenuConflictView> = emptyList(), val unresolvedDetails: List<UnresolvedRestrictionView> = emptyList())

/** Resolves user restrictions to known ingredient IDs; unknown wording is never treated as safe. */
@Service
class RestrictionEvaluator(private val jdbc: JdbcTemplate, private val unified: UnifiedRestrictionEvaluator,
    @Value("\${yanxu.food-catalog.enforce:false}") private val enforceUnified: Boolean) {
    fun requiresVerifiedPeople(): Boolean = enforceUnified
    private data class Ingredient(val id: Long, val name: String, val aliases: List<String>, val category: String)
    private data class RecipeIngredient(val recipeId: Long, val recipeName: String, val ingredientId: Long?, val displayName: String)
    private val groups = mapOf(
        "甲壳类" to listOf("虾", "蟹", "龙虾", "小龙虾"),
        "甲壳类海鲜" to listOf("虾", "蟹", "龙虾", "小龙虾"),
        "贝类" to listOf("蛤", "贝", "蚝", "牡蛎", "贻贝", "鲍鱼"),
        "海鲜" to listOf("虾", "蟹", "鱼", "蛤", "贝", "蚝", "鱿鱼", "墨鱼", "海参"),
        "鱼类" to listOf("鱼", "鱼露"),
        "坚果" to listOf("核桃", "腰果", "杏仁", "榛子", "开心果", "松子", "碧根果", "夏威夷果"),
        "花生" to listOf("花生", "花生油", "花生酱"),
        "蛋类" to listOf("蛋", "蛋黄酱"),
        "鸡蛋" to listOf("鸡蛋", "蛋黄酱", "蛋液"),
        "乳制品" to listOf("牛奶", "奶酪", "黄油", "奶油", "酸奶", "乳粉", "炼乳"),
        "牛奶" to listOf("牛奶", "奶酪", "黄油", "奶油", "酸奶", "乳粉", "炼乳"),
        "大豆" to listOf("大豆", "黄豆", "豆腐", "豆浆", "豆干", "腐竹", "豆瓣酱", "生抽", "老抽", "酱油", "豆豉"),
        "豆制品" to listOf("大豆", "黄豆", "豆腐", "豆浆", "豆干", "腐竹", "豆瓣酱", "生抽", "老抽", "酱油", "豆豉"),
        "小麦" to listOf("小麦", "面粉", "面条", "馒头", "面包", "生抽", "老抽", "酱油", "豆瓣酱"),
        "麸质" to listOf("小麦", "面粉", "面条", "馒头", "面包", "大麦", "黑麦", "生抽", "老抽", "酱油", "豆瓣酱"),
        "芝麻" to listOf("芝麻", "香油", "麻油", "芝麻酱"),
        "猪肉" to listOf("猪", "排骨", "培根", "猪油", "火腿", "肉松", "香肠"),
        "牛肉" to listOf("牛肉", "牛腩", "牛排", "牛筋"),
        "羊肉" to listOf("羊肉", "羊排"),
    )
    private val animalTerms = listOf("猪", "牛肉", "牛腩", "羊", "鸡肉", "鸡胸", "鸡翅", "鸡腿", "鸭", "鹅", "排骨", "虾", "蟹", "鱼", "贝", "蛤", "蚝", "鱿鱼", "墨鱼", "培根", "火腿", "香肠", "肉松", "动物油", "猪油", "明胶", "蚝油", "鱼露")
    private val strictVeganTerms = animalTerms + listOf("蛋", "奶", "黄油", "乳", "蜂蜜")
    companion object {
        private val emptyRestrictions = setOf("无", "没有", "无已知", "无过敏", "无禁忌", "无禁食", "无已知过敏")
        fun isExplicitNone(text: String) = text in emptyRestrictions
        fun restrictionTokens(values: List<String>) = values.flatMap { it.split('、', ',', '，', ';', '；') }.map(String::trim).filter(String::isNotEmpty).distinct()
    }

    fun evaluate(recipeIds: List<Long>, participants: List<ParticipantView>, mealId: Long? = null): RestrictionEvaluation {
        if (enforceUnified) return evaluateCatalog(recipeIds, participants, mealId)
        fun hasCatalogSelection(selection: FoodRequirementSelection?) = selection?.conceptIds?.isNotEmpty() == true

        // A catalog choice already has a stable identity, even while old free-text records use legacy matching.
        val structured = participants.filter { hasCatalogSelection(it.allergySelection) || hasCatalogSelection(it.dietarySelection) }
            .map { person ->
                person.copy(
                    allergies = person.allergies.takeIf { hasCatalogSelection(person.allergySelection) }.orEmpty(),
                    allergySelection = person.allergySelection.takeIf(::hasCatalogSelection),
                    dietaryRestrictions = person.dietaryRestrictions.takeIf { hasCatalogSelection(person.dietarySelection) }.orEmpty(),
                    dietarySelection = person.dietarySelection.takeIf(::hasCatalogSelection),
                    dislikedIngredientIds = emptyList(),
                )
            }
        if (structured.isEmpty()) return evaluateLegacy(recipeIds, participants)
        val legacy = evaluateLegacy(recipeIds, participants.map { person ->
            person.copy(
                allergies = person.allergies.takeUnless { hasCatalogSelection(person.allergySelection) }.orEmpty(),
                dietaryRestrictions = person.dietaryRestrictions.takeUnless { hasCatalogSelection(person.dietarySelection) }.orEmpty(),
            )
        })
        val catalog = evaluateCatalog(recipeIds, structured, mealId)
        return RestrictionEvaluation(
            catalog.conflicts + legacy.conflicts,
            (catalog.unresolvedRestrictions + legacy.unresolvedRestrictions).distinct(),
            legacy.warnings,
            catalog.unresolvedDetails + legacy.unresolvedDetails,
        )
    }

    private fun evaluateCatalog(recipeIds: List<Long>, participants: List<ParticipantView>, mealId: Long?): RestrictionEvaluation {
        val issues = unified.evaluate(recipeIds, participants, mealId).issues.filter { enforceUnified || it.source != "RECIPE" }
        val conflicts = issues.filter { it.status == "CONFLICT" && it.severity == "HARD" && it.recipeId != null }.map {
            MenuConflictView(it.recipeId!!, it.recipeName.orEmpty(), it.restriction, it.participantName, it.ingredient.orEmpty(), it.source, it.severity, it.participantKey, it.profileId, it.evidencePath)
        }
        val warnings = issues.filter { it.status == "CONFLICT" && it.severity == "SOFT" && it.recipeId != null }.map {
            MenuConflictView(it.recipeId!!, it.recipeName.orEmpty(), it.restriction, it.participantName, it.ingredient.orEmpty(), it.source, it.severity, it.participantKey, it.profileId, it.evidencePath)
        }
        val details = issues.filter { it.severity == "HARD" && it.status != "CONFLICT" && it.status != "MISSING" }.map {
            UnresolvedRestrictionView(it.restriction, it.participantName, it.source, it.participantKey, it.profileId, it.status, it.severity, it.recipeId, it.recipeName, it.ingredient, it.ingredientId, it.issueType)
        }
        return RestrictionEvaluation(conflicts.distinct(), details.map(::unresolvedMessage).distinct(), warnings.distinct(), details.distinct())
    }

    private fun evaluateLegacy(recipeIds: List<Long>, participants: List<ParticipantView>): RestrictionEvaluation {
        val restrictions = participants.flatMap { person -> listOf("ALLERGY" to person.allergies, "DIETARY_RESTRICTION" to person.dietaryRestrictions).flatMap { (source, texts) -> restrictionTokens(texts).filterNot(::isExplicitNone).map { Triple(person, it, source) } } }
        if (restrictions.isEmpty() && participants.all { it.dislikedIngredientIds.isEmpty() }) return RestrictionEvaluation(emptyList(), emptyList())
        val ingredients = jdbc.query("SELECT id,name,aliases,category FROM ingredients", { rs, _ -> Ingredient(rs.getLong(1), rs.getString(2), rs.getString(3).orEmpty().split('|').filter(String::isNotBlank), rs.getString(4)) })
        val rows = if (recipeIds.isEmpty()) emptyList() else jdbc.query("SELECT r.id,r.name,ri.ingredient_id,ri.display_name FROM recipes r JOIN recipe_ingredients ri ON ri.recipe_id=r.id AND ri.used_in_recipe=TRUE WHERE r.id IN (${recipeIds.distinct().joinToString(",") { "?" }})", { rs, _ -> RecipeIngredient(rs.getLong(1), rs.getString(2), rs.getLong(3).takeUnless { rs.wasNull() }, rs.getString(4)) }, *recipeIds.distinct().toTypedArray())
        val conflicts = mutableListOf<MenuConflictView>()
        val unresolved = mutableListOf<String>()
        val details = mutableListOf<UnresolvedRestrictionView>()
        restrictions.forEach { (person, original, source) ->
            val normalized = original.removePrefix("不吃").removePrefix("禁食").removePrefix("忌").removeSuffix("过敏").trim()
            val groupTerms = when (normalized) {
                "全素", "纯素", "严格素食", "vegan" -> strictVeganTerms
                "素食", "蛋奶素", "素食主义" -> animalTerms
                "海产品" -> groups.getValue("海鲜")
                "奶制品", "乳" -> groups.getValue("乳制品")
                "无麸质" -> groups.getValue("麸质")
                else -> groups[normalized]
            }
            val ids = if (groupTerms != null) ingredients.filter { ingredient -> groupTerms.any { term -> (listOf(ingredient.name) + ingredient.aliases).any { it.contains(term, ignoreCase = true) } } }.map { it.id }.toSet()
                else ingredients.filter { it.name.equals(normalized, true) || it.aliases.any { alias -> alias.equals(normalized, true) } }.map { it.id }.toSet()
            if (groupTerms == null && ids.isEmpty()) {
                unresolved += "${person.displayName}：$original（尚不能映射到标准食材，请进一步说明）"
                details += UnresolvedRestrictionView(original, person.displayName, source, person.participantKey, person.profileId)
            } else {
                rows.filter { it.ingredientId in ids }.forEach { row -> conflicts += MenuConflictView(row.recipeId, row.recipeName, original, person.displayName, row.displayName, source, "HARD", person.participantKey, person.profileId) }
                rows.filter { it.ingredientId == null }.forEach { row -> conflicts += MenuConflictView(row.recipeId, row.recipeName, original, person.displayName, "${row.displayName}（未标准化，无法确认）", source, "HARD", person.participantKey, person.profileId) }
            }
        }
        val warnings = participants.flatMap { person -> rows.filter { it.ingredientId in person.dislikedIngredientIds }.map { row -> MenuConflictView(row.recipeId, row.recipeName, "不喜欢", person.displayName, row.displayName, "DISLIKE", "SOFT", person.participantKey, person.profileId) } }
        return RestrictionEvaluation(conflicts.distinct(), unresolved.distinct(), warnings.distinct(), details.distinct())
    }
}

fun unresolvedMessage(item: UnresolvedRestrictionView): String {
    val source = if (item.source == "ALLERGY") "过敏" else "禁食"
    return when {
        item.status == "MISSING" -> "${item.participantName}的${source}信息未填写，请核对"
        item.issueType == "IDENTITY" -> "${item.recipeName ?: "菜品"}中的${item.matchedIngredient ?: "食材"}与标准记录不一致，请编辑菜谱或换菜"
        item.issueType == "RECIPE_DATA" -> "${item.recipeName ?: "菜品"}的食材信息不完整，请编辑菜谱或换菜"
        item.matchedIngredient != null -> "${item.participantName}的${source}要求：${item.recipeName ?: "菜品"}中的${item.matchedIngredient}配料待核对"
        item.restriction.isNotBlank() -> "${item.participantName}的${source}记录“${item.restriction}”待核对"
        else -> "${item.participantName}的${source}信息待核对"
    }
}
