package com.yanxu.api

import com.yanxu.api.foodcatalog.LegacyRequirementBackfill
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate

/** Writes only to a named restore clone. Normal builds never run this rehearsal. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "YANXU_CATALOG_REHEARSAL", matches = "true")
class LegacyBackfillRehearsalTests @Autowired constructor(private val jdbc: JdbcTemplate,
    private val env: Environment, private val backfill: LegacyRequirementBackfill) {
    @Test fun allLegacyFieldsAreMappedWithoutOverwritingOriginals() {
        val url = env.getProperty("spring.datasource.url").orEmpty()
        require(Regex("^jdbc:mysql://127\\.0\\.0\\.1:3517/yanxu_catalog_restore_[0-9a-f]{12}\\?.*$").matches(url)) {
            "旧数据映射演练只能写入专用恢复副本"
        }
        val total = jdbc.queryForObject("SELECT COUNT(*) FROM food_legacy_requirement_fields WHERE migration_status='PENDING'", Int::class.java)!!
        var processed = 0; var stale = 0; var confirmed = 0; var unresolved = 0
        repeat((total + 499) / 500 + 1) {
            val part = backfill.process(500)
            processed += part.processed; stale += part.staleFields; confirmed += part.confirmedTokens; unresolved += part.pendingTokens
        }
        assertEquals(total, processed + stale)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM food_legacy_requirement_fields WHERE migration_status='PENDING'", Int::class.java))
        assertEquals(0, stale, "静态恢复副本不应出现并发变更")
        val altered = jdbc.queryForObject("""SELECT COUNT(*) FROM food_legacy_requirement_fields f
            LEFT JOIN person_profiles p ON p.id=f.profile_id LEFT JOIN meal_participants m ON m.id=f.participant_id
            WHERE BINARY f.original_text <> BINARY CASE WHEN f.profile_id IS NOT NULL AND f.source_type='ALLERGY' THEN p.allergies
            WHEN f.profile_id IS NOT NULL THEN p.dietary_restrictions WHEN f.source_type='ALLERGY' THEN m.allergies ELSE m.dietary_restrictions END""", Int::class.java)
        assertEquals(0, altered)
        assertEquals(0, backfill.process(500).processed, "重复运行不得重复写入")
        println("Legacy rehearsal fields=$processed confirmedTokens=$confirmed pendingTokens=$unresolved stale=$stale")
    }
}
