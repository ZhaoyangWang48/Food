package com.yanxu.api.foodcatalog

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Statement

internal sealed class FoodRequirementOwner(val id: Long, val column: String, val table: String) {
    class Profile(id: Long) : FoodRequirementOwner(id, "profile_id", "person_profiles")
    class Participant(id: Long) : FoodRequirementOwner(id, "participant_id", "meal_participants")
}

/** Storage is called only inside the parent profile/meal transaction that also saves legacy text. */
@Service
class FoodRequirementStorage(private val jdbc: JdbcTemplate) {
    private data class Record(val id: Long?, val text: String, val status: String)

    @Transactional(propagation = Propagation.MANDATORY)
    internal fun replace(owner: FoodRequirementOwner, source: String, prepared: PreparedFoodRequirement, reason: String) {
        require(owner.id > 0 && source in setOf("ALLERGY", "DIETARY_RESTRICTION", "DISLIKE")) { "饮食信息目标不正确" }
        require(reason in setOf("PROFILE_SAVE", "PARTICIPANT_SAVE", "PROFILE_SNAPSHOT")) { "饮食信息来源不正确" }
        val ownerExists = jdbc.query("SELECT id FROM ${owner.table} WHERE id=? FOR UPDATE", { rs, _ -> rs.getLong(1) }, owner.id).isNotEmpty()
        require(ownerExists) { "人员信息不存在" }
        jdbc.update("INSERT IGNORE INTO food_requirement_field_states(${owner.column},source_type,field_state) VALUES(?,?,'UNSPECIFIED')", owner.id, source)
        val current = jdbc.query("SELECT field_state,version FROM food_requirement_field_states WHERE ${owner.column}=? AND source_type=? FOR UPDATE", { rs, _ -> rs.getString(1) to rs.getLong(2) }, owner.id, source).single()
        val records = jdbc.query("SELECT concept_id,original_text,resolution_status FROM food_requirement_records WHERE ${owner.column}=? AND source_type=? ORDER BY id FOR UPDATE", { rs, _ ->
            Record(rs.getLong(1).takeUnless { rs.wasNull() }, rs.getString(2), rs.getString(3))
        }, owner.id, source)
        val newRecords = prepared.records.map { Record(it.conceptId, it.original, it.status) }
        if (current.first == prepared.state && records == newRecords) return

        val holder = GeneratedKeyHolder()
        jdbc.update({ connection -> connection.prepareStatement("INSERT INTO food_requirement_changes(${owner.column},source_type,previous_state,previous_version,reason) VALUES(?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS).apply {
            setLong(1, owner.id); setString(2, source); setString(3, current.first); setLong(4, current.second); setString(5, reason)
        } }, holder)
        val changeId = requireNotNull(holder.key).toLong()
        records.forEach { record -> jdbc.update("INSERT INTO food_requirement_change_entries(change_id,concept_id,original_text,resolution_status) VALUES(?,?,?,?)", changeId, record.id, record.text, record.status) }
        jdbc.update("DELETE FROM food_requirement_records WHERE ${owner.column}=? AND source_type=?", owner.id, source)
        newRecords.forEach { record -> jdbc.update("INSERT INTO food_requirement_records(${owner.column},source_type,concept_id,original_text,resolution_status) VALUES(?,?,?,?,?)", owner.id, source, record.id, record.text, record.status) }
        jdbc.update("UPDATE food_requirement_field_states SET field_state=?,version=version+1 WHERE ${owner.column}=? AND source_type=?", prepared.state, owner.id, source)
        if (source != "DISLIKE") jdbc.update("UPDATE food_legacy_requirement_fields SET migration_status='STALE' WHERE ${owner.column}=? AND source_type=? AND migration_status='PENDING'", owner.id, source)
    }

    @Transactional(readOnly = true)
    internal fun read(owner: FoodRequirementOwner, source: String): FoodRequirementSelection? {
        require(source in setOf("ALLERGY", "DIETARY_RESTRICTION", "DISLIKE")) { "饮食信息类型不正确" }
        val state = jdbc.query("SELECT field_state FROM food_requirement_field_states WHERE ${owner.column}=? AND source_type=?", { rs, _ -> rs.getString(1) }, owner.id, source).firstOrNull() ?: return null
        val records = jdbc.query("SELECT concept_id,original_text,resolution_status FROM food_requirement_records WHERE ${owner.column}=? AND source_type=? ORDER BY id", { rs, _ ->
            Record(rs.getLong(1).takeUnless { rs.wasNull() }, rs.getString(2), rs.getString(3))
        }, owner.id, source)
        return FoodRequirementSelection(state, records.filter { it.status == "CONFIRMED" }.mapNotNull { it.id }, records.filter { it.status == "PENDING" }.map { it.text })
    }

    /** Copy an already persisted profile field without turning unreviewed legacy text into a selection. */
    @Transactional(propagation = Propagation.MANDATORY)
    internal fun copyProfileToParticipant(profileId: Long, participantId: Long, source: String): Boolean {
        require(source in setOf("ALLERGY", "DIETARY_RESTRICTION")) { "饮食信息类型不正确" }
        val state = jdbc.query("SELECT field_state FROM food_requirement_field_states WHERE profile_id=? AND source_type=?", { rs, _ -> rs.getString(1) }, profileId, source).firstOrNull() ?: return false
        val records = jdbc.query("SELECT concept_id,original_text,resolution_status FROM food_requirement_records WHERE profile_id=? AND source_type=? ORDER BY id", { rs, _ ->
            RequirementToken(rs.getString(2), rs.getLong(1).takeUnless { rs.wasNull() }, rs.getString(3))
        }, profileId, source)
        replace(FoodRequirementOwner.Participant(participantId), source, PreparedFoodRequirement(state, records, emptyList()), "PROFILE_SNAPSHOT")
        return true
    }

    @Transactional(readOnly = true)
    fun readProfiles(ids: List<Long>): Map<Long, Map<String, FoodRequirementSelection>> = readOwners(ids, "profile_id")

    @Transactional(readOnly = true)
    fun readParticipants(ids: List<Long>): Map<Long, Map<String, FoodRequirementSelection>> = readOwners(ids, "participant_id")

    private fun readOwners(ids: List<Long>, column: String): Map<Long, Map<String, FoodRequirementSelection>> {
        if (ids.isEmpty()) return emptyMap()
        val unique = ids.distinct()
        val placeholders = unique.joinToString(",") { "?" }
        val fields = jdbc.query("SELECT $column,source_type,field_state FROM food_requirement_field_states WHERE $column IN ($placeholders) AND source_type IN ('ALLERGY','DIETARY_RESTRICTION')", { rs, _ ->
            Triple(rs.getLong(1), rs.getString(2), rs.getString(3))
        }, *unique.toTypedArray())
        val values = jdbc.query("SELECT $column,source_type,concept_id,original_text,resolution_status FROM food_requirement_records WHERE $column IN ($placeholders) AND source_type IN ('ALLERGY','DIETARY_RESTRICTION') ORDER BY id", { rs, _ ->
            val profile = rs.getLong(1); val source = rs.getString(2)
            (profile to source) to Record(rs.getLong(3).takeUnless { rs.wasNull() }, rs.getString(4), rs.getString(5))
        }, *unique.toTypedArray()).groupBy({ it.first }, { it.second })
        return fields.groupBy { it.first }.mapValues { (_, entries) -> entries.associate { (id, source, state) ->
            val records = values[id to source].orEmpty()
            source to FoodRequirementSelection(state, records.filter { it.status == "CONFIRMED" }.mapNotNull { it.id }, records.filter { it.status == "PENDING" }.map { it.text })
        } }
    }
}
