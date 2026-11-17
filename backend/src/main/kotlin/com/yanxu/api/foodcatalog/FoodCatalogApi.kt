package com.yanxu.api.foodcatalog

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.sql.Statement

data class FoodCatalogItem(val id: Long, val type: String, val ingredientId: Long?, val name: String,
    val aliases: List<String>, val compositionKind: String, val compositionCoverage: String?, val version: Long,
    val assetKey: String? = null, val category: String? = null, val baseUnit: String? = null)
data class FoodCatalogPage(val items: List<FoodCatalogItem>, val total: Int, val offset: Int, val catalogVersion: Long)
data class FoodCatalogRelation(val type: String, val targetId: Long, val targetName: String, val source: String?)
data class FoodCatalogDetail(val item: FoodCatalogItem, val relations: List<FoodCatalogRelation>, val catalogVersion: Long)
data class FoodCatalogRequestInput(@field:NotBlank @field:Size(max = 120) val name: String,
    @field:Size(max = 500) val note: String? = null)
data class FoodCatalogRequestReceipt(val id: Long, val status: String)
data class FoodRequirementSelection(val state: String, val conceptIds: List<Long> = emptyList(), val pendingText: List<String> = emptyList())
internal data class PreparedFoodRequirement(val state: String, val records: List<RequirementToken>, val legacyValues: List<String>)
internal data class FoodEvaluationCatalog(val knowledge: FoodKnowledge, val byId: Map<Long, FoodCatalogItem>, val ingredientConcepts: Map<Long, Long>)

@Service
class FoodCatalogService(private val jdbc: JdbcTemplate) {
    private data class Row(val id: Long, val type: String, val ingredientId: Long?, val name: String,
        val kind: String, val coverage: String?, val version: Long, val assetKey: String?, val category: String?, val baseUnit: String?)

    fun catalogVersion(): Long = jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM food_catalog_releases", Long::class.java) ?: 0

    @Transactional(readOnly = true)
    fun requirePublishedIngredients(ids: List<Long>) {
        val unique = ids.distinct()
        require(unique.isNotEmpty() && unique.all { it > 0 }) { "菜谱须选择已发布的标准食材" }
        val marks = unique.joinToString(",") { "?" }
        val found = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE ingredient_id IN ($marks) AND concept_type='INGREDIENT' AND status='PUBLISHED'", Int::class.java, *unique.toTypedArray()) ?: 0
        require(found == unique.size) { "菜谱含未发布或待审核的食材，请先核对食材库" }
    }

    @Transactional(readOnly = true)
    fun requireIngredientNames(entries: List<Pair<Long, String>>) {
        val byIngredient = published().filter { it.ingredientId != null }.associateBy { it.ingredientId }
        require(entries.all { (id, display) -> byIngredient[id]?.let { item ->
            item.name.equals(display.trim(), true) || item.aliases.any { it.equals(display.trim(), true) }
        } == true }) { "菜谱中有食材名称与所选标准食材不一致，请重新选择后发布" }
    }

    /** Serialize safety-sensitive writes with publication of catalog facts. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    internal fun lockRelease() { jdbc.queryForObject("SELECT id FROM food_catalog_lock WHERE id=1 FOR UPDATE", Int::class.java) }

    /** Called in the same transaction as the legacy ingredient insert. */
    @Transactional
    fun registerLegacyIngredient(id: Long, name: String) {
        jdbc.update("INSERT INTO food_concepts(concept_type,ingredient_id,display_name,status,source_note) VALUES('INGREDIENT',?,?,'DRAFT','旧接口新增食材，待审核')", id, name)
    }

    private fun published(): List<FoodCatalogItem> {
        val rows = jdbc.query("""SELECT c.id,c.concept_type,c.ingredient_id,c.display_name,c.composition_kind,r.coverage,c.version,i.asset_key,i.category,i.base_unit
            FROM food_concepts c LEFT JOIN food_composition_reviews r ON r.concept_id=c.id LEFT JOIN ingredients i ON i.id=c.ingredient_id
            WHERE c.status='PUBLISHED' ORDER BY c.display_name,c.id""", { rs, _ ->
            Row(rs.getLong(1), rs.getString(2), rs.getLong(3).takeUnless { rs.wasNull() }, rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getLong(7), rs.getString(8), rs.getString(9), rs.getString(10))
        })
        val aliases = jdbc.query("""SELECT a.concept_id,a.alias_name FROM food_concept_aliases a
            JOIN food_concepts c ON c.id=a.concept_id WHERE a.status='PUBLISHED' AND c.status='PUBLISHED'
            ORDER BY a.alias_name,a.id""", { rs, _ -> rs.getLong(1) to rs.getString(2) })
            .groupBy({ it.first }, { it.second })
        return rows.map { FoodCatalogItem(it.id, it.type, it.ingredientId, it.name, aliases[it.id].orEmpty(), it.kind, it.coverage, it.version, it.assetKey, it.category, it.baseUnit) }
    }

    /** Only explicit selections become confirmed IDs. Unmatched text remains separately pending. */
    @Transactional(readOnly = true)
    internal fun prepareRequirement(source: String, selection: FoodRequirementSelection): PreparedFoodRequirement {
        require(source in setOf("ALLERGY", "DIETARY_RESTRICTION", "DISLIKE")) { "饮食信息类型不正确" }
        require(selection.state in setOf("UNSPECIFIED", "EXPLICIT_NONE", "HAS_RECORDS")) { "饮食信息状态不正确" }
        require(selection.conceptIds.size <= 200 && selection.conceptIds.distinct().size == selection.conceptIds.size && selection.conceptIds.all { it > 0 }) { "请选择不同的食材" }
        require(selection.pendingText.size <= 200 && selection.pendingText.all { it.trim().isNotEmpty() && it.length <= 120 && '|' !in it }) { "待补充食材名称不正确" }
        val pending = selection.pendingText.map(String::trim).distinct()
        require(pending.none { it in setOf("无", "没有", "无已知", "无过敏", "无禁忌", "无禁食", "无已知过敏") }) { "无已知限制请单独选择，不能与食材同时填写" }
        val hasItems = selection.conceptIds.isNotEmpty() || pending.isNotEmpty()
        require((selection.state == "HAS_RECORDS") == hasItems) { "请选择食材，或明确选择没有／不确定" }
        val byId = published().associateBy { it.id }
        val selected = selection.conceptIds.map { id -> byId[id] ?: throw IllegalArgumentException("所选食材不存在或尚未发布") }
        require(source == "DIETARY_RESTRICTION" || selected.none { it.type == "DIET_PATTERN" }) { "该饮食模式只能用于禁食要求" }
        val records = selected.map { RequirementToken(it.name, it.id, "CONFIRMED") } + pending.map { RequirementToken(it, null, "PENDING") }
        val legacy = when (selection.state) { "EXPLICIT_NONE" -> listOf("无"); "HAS_RECORDS" -> records.map { it.original }; else -> emptyList() }
        require(legacy.joinToString("|").length <= 500) { "饮食信息过长，请精简后保存" }
        return PreparedFoodRequirement(selection.state, records, legacy)
    }

    @Transactional(readOnly = true)
    internal fun prepareLegacy(values: List<String>): PreparedFoodRequirement {
        val legacy = values.map(String::trim).filter(String::isNotEmpty).distinct()
        require(legacy.joinToString("|").length <= 500) { "饮食信息过长，请精简后保存" }
        val tokens = legacy.flatMap { it.split('|', '、', ',', '，', ';', '；') }.map(String::trim).filter(String::isNotEmpty).distinct()
        val state = when {
            tokens.isEmpty() -> "UNSPECIFIED"
            tokens.all { com.yanxu.api.phasetwo.RestrictionEvaluator.isExplicitNone(it) } -> "EXPLICIT_NONE"
            else -> "HAS_RECORDS"
        }
        return PreparedFoodRequirement(state, if (state == "HAS_RECORDS") tokens.map { RequirementToken(it, null, "PENDING") } else emptyList(), legacy)
    }

    @Transactional(readOnly = true)
    internal fun evaluationSnapshot(): FoodEvaluationCatalog {
        val items = published()
        val facts = items.map { FoodConceptFact(it.id, it.name, it.aliases.toSet(),
            it.type == "INGREDIENT" && it.compositionKind != "ATOMIC", it.type) }
        val relations = jdbc.query("""SELECT r.from_concept_id,r.to_concept_id,r.relation_type,r.source_note FROM food_concept_relations r
            JOIN food_concepts f ON f.id=r.from_concept_id JOIN food_concepts t ON t.id=r.to_concept_id
            WHERE r.status='PUBLISHED' AND f.status='PUBLISHED' AND t.status='PUBLISHED'""", { rs, _ ->
            FoodRelationFact(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4))
        })
        val coverage = items.mapNotNull { item -> item.compositionCoverage?.let { item.id to FoodCoverage.valueOf(it) } }.toMap()
        return FoodEvaluationCatalog(FoodKnowledge(facts, relations, coverage), items.associateBy { it.id },
            items.mapNotNull { item -> item.ingredientId?.let { it to item.id } }.toMap())
    }

    @Transactional(readOnly = true)
    internal fun knowledgeSnapshot(): FoodKnowledge = evaluationSnapshot().knowledge

    @Transactional(readOnly = true)
    fun search(text: String, type: String?, offset: Int, limit: Int): FoodCatalogPage {
        require(text.length <= 120 && offset >= 0 && limit in 1..100) { "搜索条件不正确" }
        require(type == null || type in setOf("INGREDIENT", "CATEGORY", "DIET_PATTERN")) { "不支持的食材类型" }
        val query = text.trim()
        val matches = published().filter { item -> (type == null || item.type == type) &&
            (query.isEmpty() || item.name.contains(query, true) || item.aliases.any { it.contains(query, true) }) }
            .sortedWith(compareBy<FoodCatalogItem> { if (it.name.equals(query, true)) 0 else if (it.aliases.any { a -> a.equals(query, true) }) 1 else 2 }.thenBy { it.name }.thenBy { it.id })
        return FoodCatalogPage(matches.drop(offset).take(limit), matches.size, offset, catalogVersion())
    }

    @Transactional(readOnly = true)
    fun detail(id: Long): FoodCatalogDetail {
        val item = published().firstOrNull { it.id == id } ?: throw NoSuchElementException("食材资料不存在或尚未发布")
        val relations = jdbc.query("""SELECT r.relation_type,t.id,t.display_name,r.source_note FROM food_concept_relations r
            JOIN food_concepts t ON t.id=r.to_concept_id WHERE r.from_concept_id=? AND r.status='PUBLISHED'
            AND t.status='PUBLISHED' ORDER BY r.relation_type,t.display_name,t.id""", { rs, _ ->
            FoodCatalogRelation(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4))
        }, id)
        return FoodCatalogDetail(item, relations, catalogVersion())
    }

    @Transactional
    fun request(input: FoodCatalogRequestInput): FoodCatalogRequestReceipt {
        val name = input.name.trim()
        val note = input.note?.trim()?.ifBlank { null }
        require(name.isNotEmpty() && name.length <= 120 && (note?.length ?: 0) <= 500) { "请填写食材名称，说明不超过 500 字" }
        val holder = GeneratedKeyHolder()
        jdbc.update({ connection -> connection.prepareStatement("INSERT INTO food_catalog_requests(requested_name,context_note) VALUES(?,?)", Statement.RETURN_GENERATED_KEYS).apply {
            setString(1, name); setString(2, note)
        } }, holder)
        return FoodCatalogRequestReceipt(requireNotNull(holder.key).toLong(), "PENDING")
    }
}

@RestController
@RequestMapping("/api/v1/food-catalog")
class FoodCatalogController(private val catalog: FoodCatalogService) {
    @GetMapping fun search(@RequestParam(defaultValue = "") q: String, @RequestParam(required = false) type: String?,
        @RequestParam(defaultValue = "0") offset: Int, @RequestParam(defaultValue = "30") limit: Int) = catalog.search(q, type, offset, limit)
    @GetMapping("/{id}") fun detail(@PathVariable id: Long) = catalog.detail(id)
    @PostMapping("/requests") @ResponseStatus(HttpStatus.CREATED) fun request(@Valid @RequestBody input: FoodCatalogRequestInput) = catalog.request(input)
}
