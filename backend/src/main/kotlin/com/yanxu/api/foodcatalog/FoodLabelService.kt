package com.yanxu.api.foodcatalog

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Statement

data class FoodLabelInput(val ingredientId: Long, val productName: String, val sourceNote: String,
    val labelText: String, val completeness: String, val allUsesSameProduct: Boolean,
    val componentIds: List<Long> = emptyList(), val unresolvedComponents: List<String> = emptyList())
data class FoodLabelView(val id: Long, val ingredientId: Long, val productName: String, val sourceNote: String,
    val labelText: String, val completeness: String, val allUsesSameProduct: Boolean,
    val componentIds: List<Long>, val unresolvedComponents: List<String>)

/** Labels are explicit user evidence for one meal, never promoted to universal ingredient facts. */
@Service
class FoodLabelService(private val jdbc: JdbcTemplate) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun saveForMeal(mealId: Long, mealVersion: Long, input: FoodLabelInput): FoodLabelView {
        val product = input.productName.trim(); val source = input.sourceNote.trim(); val label = input.labelText.trim()
        require(product.isNotEmpty() && product.length <= 160 && source.isNotEmpty() && source.length <= 500 && label.isNotEmpty() && label.length <= 2000) { "请填写商品名称和实际配料依据" }
        require(input.completeness in setOf("COMPLETE", "PARTIAL", "UNKNOWN")) { "配料核对状态不正确" }
        require(input.componentIds.size <= 200 && input.componentIds.distinct().size == input.componentIds.size && input.componentIds.all { it > 0 }) { "配料请选择不同的标准食材" }
        val unresolved = input.unresolvedComponents.map(String::trim)
        require(unresolved.size <= 200 && unresolved.all { it.isNotEmpty() && it.length <= 500 } && unresolved.distinct().size == unresolved.size) { "待核对配料不正确" }
        require(input.completeness != "COMPLETE" || (input.componentIds.isNotEmpty() && unresolved.isEmpty())) { "完整配料须逐项选择标准食材，不能包含待核对项" }
        val ingredientExists = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE ingredient_id=? AND concept_type='INGREDIENT' AND status='PUBLISHED'", Int::class.java, input.ingredientId) ?: 0
        require(ingredientExists == 1) { "请选择已发布的标准食材" }
        if (input.componentIds.isNotEmpty()) {
            val marks = input.componentIds.joinToString(",") { "?" }
            val found = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE id IN ($marks) AND concept_type='INGREDIENT' AND status='PUBLISHED'", Int::class.java, *input.componentIds.toTypedArray()) ?: 0
            require(found == input.componentIds.size) { "商品配料须选择已发布的具体食材；无法确定的配料请保留待核对" }
        }
        val holder = GeneratedKeyHolder()
        jdbc.update({ connection -> connection.prepareStatement("""INSERT INTO food_label_versions(meal_id,ingredient_id,product_name,source_note,label_text,completeness,all_uses_same_product)
            VALUES(?,?,?,?,?,?,?)""", Statement.RETURN_GENERATED_KEYS).apply {
            setLong(1, mealId); setLong(2, input.ingredientId); setString(3, product); setString(4, source); setString(5, label)
            setString(6, input.completeness); setBoolean(7, input.allUsesSameProduct)
        } }, holder)
        val labelId = requireNotNull(holder.key).toLong()
        input.componentIds.forEach { jdbc.update("INSERT INTO food_label_components(label_id,concept_id) VALUES(?,?)", labelId, it) }
        unresolved.forEach { jdbc.update("INSERT INTO food_label_unresolved_components(label_id,original_text) VALUES(?,?)", labelId, it) }
        val previous = jdbc.query("SELECT label_id FROM meal_food_label_choices WHERE meal_id=? AND ingredient_id=? FOR UPDATE", { rs, _ -> rs.getLong(1) }, mealId, input.ingredientId).firstOrNull()
        jdbc.update("""INSERT INTO meal_food_label_choices(meal_id,ingredient_id,label_id) VALUES(?,?,?)
            ON DUPLICATE KEY UPDATE label_id=VALUES(label_id),version=version+1""", mealId, input.ingredientId, labelId)
        jdbc.update("INSERT INTO meal_food_label_history(meal_id,ingredient_id,previous_label_id,next_label_id,meal_version) VALUES(?,?,?,?,?)", mealId, input.ingredientId, previous, labelId, mealVersion)
        return FoodLabelView(labelId, input.ingredientId, product, source, label, input.completeness, input.allUsesSameProduct, input.componentIds, unresolved)
    }

    @Transactional(readOnly = true)
    fun list(mealId: Long): List<FoodLabelView> {
        val rows = jdbc.query("""SELECT l.id,l.ingredient_id,l.product_name,l.source_note,l.label_text,l.completeness,l.all_uses_same_product
            FROM meal_food_label_choices c JOIN food_label_versions l ON l.id=c.label_id WHERE c.meal_id=? ORDER BY l.ingredient_id""", { rs, _ ->
            FoodLabelView(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7), emptyList(), emptyList())
        }, mealId)
        if (rows.isEmpty()) return rows
        val ids = rows.map { it.id }; val marks = ids.joinToString(",") { "?" }
        val components = jdbc.query("SELECT label_id,concept_id FROM food_label_components WHERE label_id IN ($marks) ORDER BY label_id,concept_id", { rs, _ -> rs.getLong(1) to rs.getLong(2) }, *ids.toTypedArray()).groupBy({ it.first }, { it.second })
        val pending = jdbc.query("SELECT label_id,original_text FROM food_label_unresolved_components WHERE label_id IN ($marks) ORDER BY label_id,id", { rs, _ -> rs.getLong(1) to rs.getString(2) }, *ids.toTypedArray()).groupBy({ it.first }, { it.second })
        return rows.map { it.copy(componentIds = components[it.id].orEmpty(), unresolvedComponents = pending[it.id].orEmpty()) }
    }

    @Transactional(readOnly = true)
    internal fun evidence(mealId: Long, snapshot: FoodEvaluationCatalog): Map<Long, FoodLabelEvidence> = list(mealId).mapNotNull { label ->
        snapshot.ingredientConcepts[label.ingredientId]?.let { concept ->
            val coverage = if (label.unresolvedComponents.isNotEmpty()) FoodCoverage.UNKNOWN else FoodCoverage.valueOf(label.completeness)
            concept to FoodLabelEvidence(label.componentIds, coverage, label.allUsesSameProduct, label.id, label.sourceNote)
        }
    }.toMap()
}
