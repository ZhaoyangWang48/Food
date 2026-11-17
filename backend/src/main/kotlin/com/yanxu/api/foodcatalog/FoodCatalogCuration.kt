package com.yanxu.api.foodcatalog

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Operator-facing primitives. No public HTTP endpoint is exposed until access control is available. */
@Service
class FoodCatalogCuration(private val jdbc: JdbcTemplate) {
    private fun lock() { jdbc.queryForObject("SELECT id FROM food_catalog_lock WHERE id=1 FOR UPDATE", Int::class.java) }
    private fun evidence(source: String, reviewer: String) {
        require(source.trim().isNotEmpty() && source.length <= 500 && reviewer.trim().isNotEmpty() && reviewer.length <= 120) {
            "发布目录资料需要注明来源和审核人"
        }
    }
    private fun release(action: String, subject: Long, detail: String, source: String, reviewer: String): Long {
        jdbc.update("INSERT INTO food_catalog_releases(description) VALUES(?)", action)
        val id = requireNotNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long::class.java))
        jdbc.update("INSERT INTO food_catalog_audit(release_id,action,subject_id,detail,source_note,reviewed_by) VALUES(?,?,?,?,?,?)",
            id, action, subject, detail, source.trim(), reviewer.trim())
        return id
    }

    /** A legacy-created ingredient remains unavailable until its identity is reviewed. */
    @Transactional
    fun createIngredient(name: String, category: String, unit: String, source: String, reviewer: String): Long {
        evidence(source, reviewer); lock()
        val clean = name.trim(); val cleanCategory = category.trim(); val cleanUnit = unit.trim()
        require(clean.isNotEmpty() && clean.length <= 120 && cleanCategory.isNotEmpty() && cleanCategory.length <= 50 && cleanUnit.isNotEmpty() && cleanUnit.length <= 20) { "食材名称、分类或单位不正确" }
        val duplicates = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE display_name=? AND status='PUBLISHED'", Int::class.java, clean) ?: 0
        require(duplicates == 0) { "已有同名标准食材或类别，请先确认是否重复" }
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,'',?,?)", clean, cleanCategory, cleanUnit)
        val ingredientId = requireNotNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long::class.java))
        jdbc.update("INSERT INTO food_concepts(concept_type,ingredient_id,display_name,status,source_note) VALUES('INGREDIENT',?,?,'PUBLISHED',?)", ingredientId, clean, source.trim())
        val id = requireNotNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long::class.java))
        release("CREATE_INGREDIENT", id, "ingredient=$ingredientId; name=$clean; composition=UNKNOWN", source, reviewer)
        return id
    }

    @Transactional
    fun publishIngredient(conceptId: Long, source: String, reviewer: String): Long {
        evidence(source, reviewer); lock()
        val name = jdbc.query("SELECT display_name FROM food_concepts WHERE id=? AND concept_type='INGREDIENT' AND status='DRAFT' FOR UPDATE",
            { rs, _ -> rs.getString(1) }, conceptId).firstOrNull() ?: throw IllegalArgumentException("待审核食材不存在或已经处理")
        val duplicates = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE id<>? AND display_name=? AND status='PUBLISHED'", Int::class.java, conceptId, name) ?: 0
        require(duplicates == 0) { "已有同名标准食材或类别，请先确认是否重复" }
        jdbc.update("UPDATE food_concepts SET status='PUBLISHED',source_note=?,version=version+1 WHERE id=?", source.trim(), conceptId)
        return release("PUBLISH_INGREDIENT", conceptId, "name=$name; composition=UNKNOWN", source, reviewer)
    }

    @Transactional
    fun createCategory(name: String, source: String, reviewer: String): Long {
        evidence(source, reviewer); lock()
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 120) { "类别名称不能为空且不能超过 120 字" }
        val duplicates = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE display_name=? AND status='PUBLISHED'", Int::class.java, clean) ?: 0
        require(duplicates == 0) { "已有同名标准食材或类别，请先确认是否重复" }
        jdbc.update("INSERT INTO food_concepts(concept_type,display_name,status,source_note) VALUES('CATEGORY',?,'PUBLISHED',?)", clean, source.trim())
        val id = requireNotNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long::class.java))
        release("CREATE_CATEGORY", id, "name=$clean", source, reviewer)
        return id
    }

    @Transactional
    fun addAlias(conceptId: Long, name: String, source: String, reviewer: String): Long {
        evidence(source, reviewer); lock()
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 120) { "别名不能为空且不能超过 120 字" }
        val published = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE id=? AND status='PUBLISHED'", Int::class.java, conceptId) ?: 0
        require(published == 1) { "只能给已发布概念添加别名" }
        jdbc.update("""INSERT INTO food_concept_aliases(concept_id,alias_name,status,source_note,reviewed_by,reviewed_at)
            VALUES(?,?,'PUBLISHED',?,?,CURRENT_TIMESTAMP)""", conceptId, clean, source.trim(), reviewer.trim())
        val id = requireNotNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long::class.java))
        release("PUBLISH_ALIAS", id, "concept=$conceptId; alias=$clean", source, reviewer)
        return id
    }

    /** Resolution never silently changes any person's pending original text. */
    @Transactional
    fun resolveRequest(requestId: Long, conceptId: Long?, reason: String, reviewer: String): Long {
        evidence(reason, reviewer); lock()
        val name = jdbc.query("SELECT requested_name FROM food_catalog_requests WHERE id=? AND status='PENDING' FOR UPDATE",
            { rs, _ -> rs.getString(1) }, requestId).firstOrNull() ?: throw IllegalArgumentException("申请不存在或已处理")
        if (conceptId != null) {
            val exists = jdbc.queryForObject("SELECT COUNT(*) FROM food_concepts WHERE id=? AND status='PUBLISHED'", Int::class.java, conceptId) ?: 0
            require(exists == 1) { "只能关联已发布的食材或类别" }
        }
        val status = if (conceptId == null) "REJECTED" else "APPROVED"
        jdbc.update("""UPDATE food_catalog_requests SET status=?,resolved_concept_id=?,reviewed_at=CURRENT_TIMESTAMP,
            reviewed_by=?,review_note=?,version=version+1 WHERE id=?""", status, conceptId, reviewer.trim(), reason.trim(), requestId)
        return release("RESOLVE_REQUEST", requestId, "name=$name; status=$status; concept=${conceptId ?: "none"}", reason, reviewer)
    }

    @Transactional
    fun publishAlias(aliasId: Long, source: String, reviewer: String): Long {
        evidence(source, reviewer); lock()
        val alias = jdbc.query("""SELECT a.alias_name,c.id FROM food_concept_aliases a JOIN food_concepts c ON c.id=a.concept_id
            WHERE a.id=? AND a.status='DRAFT' AND c.status='PUBLISHED' FOR UPDATE""", { rs, _ -> rs.getString(1) to rs.getLong(2) }, aliasId).firstOrNull()
            ?: throw IllegalArgumentException("别名不存在、已审核或所属食材未发布")
        jdbc.update("UPDATE food_concept_aliases SET status='PUBLISHED',source_note=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?", source.trim(), reviewer.trim(), aliasId)
        return release("PUBLISH_ALIAS", aliasId, "concept=${alias.second}; alias=${alias.first}", source, reviewer)
    }

    @Transactional
    fun publishRelation(from: Long, to: Long, type: String, source: String, reviewer: String): Long {
        evidence(source, reviewer); lock()
        require(type in setOf("MEMBER_OF", "DERIVED_FROM", "CONTAINS") && from != to) { "食材关系不正确" }
        val nodes = jdbc.query("SELECT id,concept_type FROM food_concepts WHERE id IN (?,?) AND status='PUBLISHED' FOR UPDATE", { rs, _ -> rs.getLong(1) to rs.getString(2) }, from, to).toMap()
        require(nodes.size == 2) { "关系两端都必须是已发布的食材或类别" }
        require((type == "MEMBER_OF" && nodes[from] in setOf("INGREDIENT", "CATEGORY") && nodes[to] == "CATEGORY") ||
            (type == "DERIVED_FROM" && nodes[from] == "INGREDIENT" && nodes[to] in setOf("INGREDIENT", "CATEGORY")) ||
            (type == "CONTAINS" && nodes[from] == "INGREDIENT" && nodes[to] == "INGREDIENT")) { "关系类型与食材类别不匹配" }
        val edges = jdbc.query("SELECT from_concept_id,to_concept_id FROM food_concept_relations WHERE status='PUBLISHED'", { rs, _ -> rs.getLong(1) to rs.getLong(2) }).groupBy({ it.first }, { it.second })
        val seen = mutableSetOf<Long>()
        fun reaches(node: Long): Boolean = node == from || (seen.add(node) && edges[node].orEmpty().any(::reaches))
        require(!reaches(to)) { "食材关系不能形成循环" }
        val updated = jdbc.update("""UPDATE food_concept_relations SET status='PUBLISHED',source_note=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,version=version+1
            WHERE from_concept_id=? AND to_concept_id=? AND relation_type=? AND status='DRAFT'""", source.trim(), reviewer.trim(), from, to, type)
        if (updated == 0) {
            val existing = jdbc.queryForObject("SELECT COUNT(*) FROM food_concept_relations WHERE from_concept_id=? AND to_concept_id=? AND relation_type=?", Int::class.java, from, to, type) ?: 0
            require(existing == 0) { "关系已发布或已停用，请先核对现有记录" }
            jdbc.update("""INSERT INTO food_concept_relations(from_concept_id,to_concept_id,relation_type,status,source_note,reviewed_by,reviewed_at)
                VALUES(?,?,?,'PUBLISHED',?,?,CURRENT_TIMESTAMP)""", from, to, type, source.trim(), reviewer.trim())
        }
        return release("PUBLISH_RELATION", from, "to=$to; type=$type", source, reviewer)
    }

    @Transactional
    fun reviewComposition(conceptId: Long, kind: String, coverage: String?, source: String, reviewer: String): Long {
        evidence(source, reviewer); lock()
        require(kind in setOf("ATOMIC", "COMPOSITE", "UNKNOWN")) { "成分类型不正确" }
        require((kind == "ATOMIC" && coverage == null) || (kind != "ATOMIC" && coverage in setOf("PARTIAL", "UNKNOWN"))) {
            "通用食材不能声明完整商品配方；请保留待核对状态"
        }
        val previous = jdbc.query("""SELECT c.composition_kind,r.coverage,r.source_note,r.reviewed_by FROM food_concepts c
            LEFT JOIN food_composition_reviews r ON r.concept_id=c.id WHERE c.id=? AND c.concept_type='INGREDIENT' AND c.status='PUBLISHED' FOR UPDATE""",
            { rs, _ -> listOf(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)).joinToString(" | ") { it.orEmpty() } }, conceptId).firstOrNull()
        require(previous != null) { "只能审核已发布的具体食材" }
        jdbc.update("UPDATE food_concepts SET composition_kind=?,source_note=?,version=version+1 WHERE id=?", kind, source.trim(), conceptId)
        if (coverage == null) jdbc.update("DELETE FROM food_composition_reviews WHERE concept_id=?", conceptId)
        else jdbc.update("""INSERT INTO food_composition_reviews(concept_id,coverage,source_note,reviewed_by,reviewed_at)
            VALUES(?,?,?,?,CURRENT_TIMESTAMP) ON DUPLICATE KEY UPDATE coverage=VALUES(coverage),source_note=VALUES(source_note),
            reviewed_by=VALUES(reviewed_by),reviewed_at=CURRENT_TIMESTAMP,version=version+1""", conceptId, coverage, source.trim(), reviewer.trim())
        return release("REVIEW_COMPOSITION", conceptId, "previous=$previous; kind=$kind; coverage=${coverage ?: "NOT_APPLICABLE"}", source, reviewer)
    }
}
