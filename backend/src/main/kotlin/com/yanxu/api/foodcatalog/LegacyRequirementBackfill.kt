package com.yanxu.api.foodcatalog

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class LegacyBackfillSummary(val processed: Int, val confirmedTokens: Int, val pendingTokens: Int, val staleFields: Int)

/** Explicit operator action, never run automatically at application startup. */
@Service
class LegacyRequirementBackfill(private val jdbc: JdbcTemplate, private val catalog: FoodCatalogService) {
    private data class LegacyField(val id: Long, val profile: Long?, val participant: Long?, val source: String, val raw: String)
    private data class StagedToken(val text: String, val status: String, val concept: Long?)

    @Transactional
    fun process(limit: Int): LegacyBackfillSummary {
        require(limit in 1..1000) { "每批处理数量须在 1 到 1000 之间" }
        catalog.lockRelease()
        val knowledge = catalog.knowledgeSnapshot()
        val fields = jdbc.query("""SELECT id,profile_id,participant_id,source_type,original_text FROM food_legacy_requirement_fields
            WHERE migration_status='PENDING' ORDER BY id LIMIT ? FOR UPDATE""", { rs, _ ->
            LegacyField(rs.getLong(1), rs.getLong(2).takeUnless { rs.wasNull() },
                rs.getLong(3).takeUnless { rs.wasNull() }, rs.getString(4), rs.getString(5))
        }, limit)
        var processed = 0; var confirmed = 0; var pending = 0; var stale = 0
        for (field in fields) {
            val ownerTable = if (field.profile != null) "person_profiles" else "meal_participants"
            val ownerColumn = if (field.profile != null) "profile_id" else "participant_id"
            val ownerId = field.profile ?: requireNotNull(field.participant)
            val sourceColumn = if (field.source == "ALLERGY") "allergies" else "dietary_restrictions"
            val current = jdbc.query("SELECT $sourceColumn FROM $ownerTable WHERE id=? FOR UPDATE", { rs, _ -> rs.getString(1) }, ownerId).firstOrNull()
            val fieldState = jdbc.query("SELECT version,field_state FROM food_requirement_field_states WHERE $ownerColumn=? AND source_type=? FOR UPDATE", { rs, _ -> rs.getLong(1) to rs.getString(2) }, ownerId, field.source).firstOrNull()
            val existing = jdbc.query("SELECT original_text,resolution_status,concept_id FROM food_requirement_records WHERE $ownerColumn=? AND source_type=? FOR UPDATE", { rs, _ ->
                StagedToken(rs.getString(1), rs.getString(2), rs.getLong(3).takeUnless { rs.wasNull() })
            }, ownerId, field.source)
            val initialRecords = if (fieldState?.second == "HAS_RECORDS") existing.size == 1 && existing.single().text == field.raw &&
                existing.single().status == "PENDING" && existing.single().concept == null else existing.isEmpty()
            if (current != field.raw || fieldState?.first != 0L || !initialRecords) {
                jdbc.update("UPDATE food_legacy_requirement_fields SET migration_status='STALE' WHERE id=?", field.id)
                stale++; continue
            }
            val result = resolveLegacyRequirement(listOf(field.raw), knowledge)
            jdbc.update("DELETE FROM food_requirement_records WHERE $ownerColumn=? AND source_type=?", ownerId, field.source)
            for (token in result.tokens) {
                jdbc.update("INSERT INTO food_requirement_records($ownerColumn,source_type,concept_id,original_text,resolution_status) VALUES(?,?,?,?,?)",
                    ownerId, field.source, token.conceptId, token.original, token.status)
                if (token.status == "CONFIRMED") confirmed++ else pending++
            }
            jdbc.update("UPDATE food_requirement_field_states SET field_state=?,version=version+1 WHERE $ownerColumn=? AND source_type=?",
                result.fieldState, ownerId, field.source)
            jdbc.update("UPDATE food_legacy_requirement_fields SET migration_status='REVIEWED' WHERE id=?", field.id)
            processed++
        }
        return LegacyBackfillSummary(processed, confirmed, pending, stale)
    }
}
