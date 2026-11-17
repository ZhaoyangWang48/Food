package com.yanxu.api

import com.yanxu.api.foodcatalog.FoodCatalogRequestInput
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.LegacyRequirementBackfill
import com.yanxu.api.foodcatalog.FoodCatalogCuration
import com.yanxu.api.foodcatalog.FoodMatch
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.foodcatalog.FoodRequirementOwner
import com.yanxu.api.foodcatalog.FoodRequirementStorage
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@Transactional
internal class FoodCatalogApiIntegrationTests @Autowired constructor(private val catalog: FoodCatalogService, private val jdbc: JdbcTemplate,
    private val backfill: LegacyRequirementBackfill, private val curation: FoodCatalogCuration, private val storage: FoodRequirementStorage) {
    @Test fun publishedFactsAreSearchableAndCompoundCompositionRemainsUnknown() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val shrimpMeat = catalog.search("虾仁", "INGREDIENT", 0, 30).items.single { it.name == "虾仁" }
        assertTrue(catalog.detail(shrimpMeat.id).relations.any { it.type == "DERIVED_FROM" && it.targetId == shrimp.id })
        val shellfish = catalog.search("甲壳类", "CATEGORY", 0, 30).items.single { it.name == "甲壳类" }
        val knowledge = catalog.knowledgeSnapshot()
        assertEquals(FoodMatch.CONFLICT, knowledge.check(shrimp.id, listOf(shrimpMeat.id)))
        assertEquals(FoodMatch.CONFLICT, knowledge.check(shellfish.id, listOf(shrimpMeat.id)))
        assertEquals("番茄", catalog.search("西红柿", "INGREDIENT", 0, 30).items.single().name)
        val soySauce = catalog.search("生抽", "INGREDIENT", 0, 30).items.single()
        assertEquals("COMPOSITE", soySauce.compositionKind)
        assertEquals("UNKNOWN", soySauce.compositionCoverage)
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(shrimp.id, listOf(soySauce.id)))
        assertTrue(catalog.search("", null, 0, 1).catalogVersion > 0)
    }

    @Test fun newLegacyIngredientAndSubmittedNameDoNotBecomeApprovedFacts() {
        val name = "待审核食材-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,?,?,?)", name, "", "其他", "克")
        val ingredientId = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, name)!!
        catalog.registerLegacyIngredient(ingredientId, name)
        assertTrue(catalog.search(name, null, 0, 30).items.isEmpty())
        val receipt = catalog.request(FoodCatalogRequestInput("需要补充的食材", "测试说明"))
        assertEquals("PENDING", receipt.status)
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM food_catalog_requests WHERE id=?", String::class.java, receipt.id))
        assertThrows(IllegalArgumentException::class.java) { catalog.search("", "NOT_A_TYPE", 0, 30) }
    }

    @Test fun reviewedRequestsAndNewIngredientsHaveTraceableReleases() {
        val newName = "新审食材-${UUID.randomUUID()}"
        val newId = curation.createIngredient(newName, "其他", "克", "核实新食材", "测试审核人")
        assertEquals(newId, catalog.search(newName, "INGREDIENT", 0, 30).items.single().id)
        val categoryName = "新审类别-${UUID.randomUUID()}"
        val categoryId = curation.createCategory(categoryName, "核实新类别", "测试审核人")
        curation.publishRelation(newId, categoryId, "MEMBER_OF", "核实分类", "测试审核人")
        assertTrue(catalog.detail(newId).relations.any { it.targetId == categoryId })
        val name = "审核食材-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,?,?,?)", name, "", "其他", "克")
        val ingredientId = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, name)!!
        catalog.registerLegacyIngredient(ingredientId, name)
        val conceptId = jdbc.queryForObject("SELECT id FROM food_concepts WHERE ingredient_id=?", Long::class.java, ingredientId)!!
        val receipt = catalog.request(FoodCatalogRequestInput(name, "测试申请"))
        val release = curation.publishIngredient(conceptId, "核实食材名称", "测试审核人")
        assertEquals("UNKNOWN", catalog.search(name, null, 0, 30).items.single().compositionKind)
        val alias = "审核别名-${UUID.randomUUID()}"
        curation.addAlias(conceptId, alias, "核实别名", "测试审核人")
        assertEquals(conceptId, catalog.search(alias, null, 0, 30).items.single().id)
        curation.resolveRequest(receipt.id, conceptId, "已核实对应食材", "测试审核人")
        assertEquals("APPROVED", jdbc.queryForObject("SELECT status FROM food_catalog_requests WHERE id=?", String::class.java, receipt.id))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM food_catalog_audit WHERE release_id=? AND reviewed_by='测试审核人'", Int::class.java, release))
    }

    @Test fun legacyMappingPreservesOriginalTextAndDoesNotOverwriteChangedFields() {
        jdbc.update("UPDATE food_legacy_requirement_fields SET migration_status='REVIEWED' WHERE migration_status='PENDING'")
        val name = "迁移测试-${UUID.randomUUID()}"
        val raw = "虾|私人食材|无"
        jdbc.update("INSERT INTO person_profiles(display_name,age_group,allergies) VALUES(?,?,?)", name, "成人", raw)
        val id = jdbc.queryForObject("SELECT id FROM person_profiles WHERE display_name=?", Long::class.java, name)!!
        jdbc.update("INSERT INTO food_legacy_requirement_fields(profile_id,source_type,original_text) VALUES(?,'ALLERGY',?)", id, raw)
        jdbc.update("INSERT INTO food_requirement_field_states(profile_id,source_type,field_state) VALUES(?,'ALLERGY','HAS_RECORDS')", id)
        jdbc.update("INSERT INTO food_requirement_records(profile_id,source_type,original_text) VALUES(?,'ALLERGY',?)", id, raw)

        val otherName = "已变更-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO person_profiles(display_name,age_group,allergies) VALUES(?,?,?)", otherName, "成人", "花生")
        val otherId = jdbc.queryForObject("SELECT id FROM person_profiles WHERE display_name=?", Long::class.java, otherName)!!
        jdbc.update("INSERT INTO food_legacy_requirement_fields(profile_id,source_type,original_text) VALUES(?,'ALLERGY','虾')", otherId)
        jdbc.update("INSERT INTO food_requirement_field_states(profile_id,source_type,field_state) VALUES(?,'ALLERGY','HAS_RECORDS')", otherId)
        jdbc.update("INSERT INTO food_requirement_records(profile_id,source_type,original_text) VALUES(?,'ALLERGY','虾')", otherId)
        val result = backfill.process(1000)
        assertEquals(1, result.processed)
        assertEquals(1, result.staleFields)
        val actual = jdbc.query("SELECT original_text,resolution_status FROM food_requirement_records WHERE profile_id=? ORDER BY id", { rs, _ -> rs.getString(1) to rs.getString(2) }, id)
        assertEquals(listOf("虾" to "PENDING", "私人食材" to "PENDING", "无" to "PENDING"), actual)
        assertEquals(raw, jdbc.queryForObject("SELECT allergies FROM person_profiles WHERE id=?", String::class.java, id))
        assertEquals("STALE", jdbc.queryForObject("SELECT migration_status FROM food_legacy_requirement_fields WHERE profile_id=?", String::class.java, otherId))
        assertEquals("虾", jdbc.queryForObject("SELECT original_text FROM food_requirement_records WHERE profile_id=?", String::class.java, otherId))
        assertEquals(0, backfill.process(1000).processed)
    }

    @Test fun catalogChangesRequireEvidenceRejectCyclesAndAdvanceVersion() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val shellfish = catalog.search("甲壳类", "CATEGORY", 0, 30).items.single { it.name == "甲壳类" }
        val before = catalog.search("", null, 0, 1).catalogVersion
        assertThrows(IllegalArgumentException::class.java) { curation.publishRelation(shellfish.id, shrimp.id, "MEMBER_OF", "关系说明", "审核人") }
        val sauce = catalog.search("生抽", "INGREDIENT", 0, 30).items.single()
        assertThrows(IllegalArgumentException::class.java) { curation.reviewComposition(sauce.id, "COMPOSITE", "COMPLETE", "通用名称", "审核人") }
        assertEquals(before, catalog.search("", null, 0, 1).catalogVersion)
        val alias = "审校别名-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO food_concept_aliases(concept_id,alias_name,status) VALUES(?,?,'DRAFT')", shrimp.id, alias)
        val aliasId = jdbc.queryForObject("SELECT id FROM food_concept_aliases WHERE concept_id=? AND alias_name=?", Long::class.java, shrimp.id, alias)!!
        assertThrows(IllegalArgumentException::class.java) { curation.publishAlias(aliasId, "", "审核人") }
        val newVersion = curation.publishAlias(aliasId, "审核依据", "审核人")
        assertTrue(newVersion > before)
        assertEquals(shrimp.id, catalog.search(alias, null, 0, 30).items.single().id)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM food_catalog_audit WHERE release_id=? AND action='PUBLISH_ALIAS'", Int::class.java, newVersion))
    }

    @Test fun explicitSelectionsAndPendingNamesCannotBeConfusedWithNone() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val result = catalog.prepareRequirement("ALLERGY", FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id), listOf("待补充食材")))
        assertEquals(listOf("CONFIRMED", "PENDING"), result.records.map { it.status })
        assertEquals(listOf("虾", "待补充食材"), result.legacyValues)
        assertEquals(listOf("无"), catalog.prepareRequirement("ALLERGY", FoodRequirementSelection("EXPLICIT_NONE")).legacyValues)
        assertThrows(IllegalArgumentException::class.java) { catalog.prepareRequirement("ALLERGY", FoodRequirementSelection("EXPLICIT_NONE", listOf(shrimp.id))) }
        assertThrows(IllegalArgumentException::class.java) { catalog.prepareRequirement("ALLERGY", FoodRequirementSelection("HAS_RECORDS", listOf(Long.MAX_VALUE))) }
        assertThrows(IllegalArgumentException::class.java) { catalog.prepareRequirement("ALLERGY", FoodRequirementSelection("HAS_RECORDS", pendingText = listOf("无"))) }
    }

    @Test fun selectionStorageRetainsPriorInformationInAudit() {
        val name = "结构化测试-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO person_profiles(display_name,age_group) VALUES(?,?)", name, "成人")
        val id = jdbc.queryForObject("SELECT id FROM person_profiles WHERE display_name=?", Long::class.java, name)!!
        val owner = FoodRequirementOwner.Profile(id)
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val first = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id), listOf("待确认食材"))
        storage.replace(owner, "ALLERGY", catalog.prepareRequirement("ALLERGY", first), "PROFILE_SAVE")
        assertEquals(first, storage.read(owner, "ALLERGY"))
        val none = FoodRequirementSelection("EXPLICIT_NONE")
        storage.replace(owner, "ALLERGY", catalog.prepareRequirement("ALLERGY", none), "PROFILE_SAVE")
        assertEquals(none, storage.read(owner, "ALLERGY"))
        assertEquals(2, jdbc.queryForObject("""SELECT COUNT(*) FROM food_requirement_change_entries e
            JOIN food_requirement_changes c ON c.id=e.change_id WHERE c.profile_id=?""", Int::class.java, id))
        assertEquals(2L, jdbc.queryForObject("SELECT version FROM food_requirement_field_states WHERE profile_id=? AND source_type='ALLERGY'", Long::class.java, id))
    }
}
