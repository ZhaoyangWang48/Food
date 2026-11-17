package com.yanxu.api

import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phaseone.ProfileRequest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@Transactional
class FoodProfileIntegrationTests @Autowired constructor(private val api: PhaseOneController,
    private val catalog: FoodCatalogService, private val jdbc: JdbcTemplate) {
    @Test fun profileUsesStableIdsAndOldClientCannotEraseUnchangedSelections() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val selection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id), listOf("尚待补充"))
        val name = "档案选项-${UUID.randomUUID()}"
        val created = api.createProfile(ProfileRequest(name, "成人", allergySelection = selection))
        assertEquals(listOf("虾", "尚待补充"), created.allergies)
        assertEquals(selection, created.allergySelection)
        assertEquals("UNSPECIFIED", created.dietarySelection?.state)

        // Legacy clients send existing text, but cannot represent its selected concept ID.
        val unchanged = api.updateProfile(created.id, ProfileRequest(name, "成人", allergies = created.allergies,
            expectedVersion = created.version, notes = "只修改备注"))
        assertEquals(selection, unchanged.allergySelection)
        assertEquals(selection, api.listProfiles().single { it.id == created.id }.allergySelection)

        // Two different concepts can share a display name; changing only the ID is still a versioned edit.
        jdbc.update("INSERT INTO food_concepts(concept_type,display_name,composition_kind,status) VALUES('CATEGORY','虾','ATOMIC','PUBLISHED')")
        val other = jdbc.queryForObject("SELECT MAX(id) FROM food_concepts WHERE concept_type='CATEGORY' AND display_name='虾'", Long::class.java)!!
        val replacement = FoodRequirementSelection("HAS_RECORDS", listOf(other), listOf("尚待补充"))
        val updated = api.updateProfile(created.id, ProfileRequest(name, "成人", allergies = unchanged.allergies,
            expectedVersion = unchanged.version, notes = "只修改备注", allergySelection = replacement))
        assertEquals(unchanged.allergies, updated.allergies)
        assertEquals(replacement, updated.allergySelection)
        assertTrue(updated.version > unchanged.version)
        assertThrows(com.yanxu.api.phasetwo.Conflict::class.java) {
            api.updateProfile(created.id, ProfileRequest(name, "成人", expectedVersion = unchanged.version))
        }
    }

    @Test fun legacyFreeTextWritesRemainPendingUntilAnExplicitSelection() {
        val name = "旧格式写入-${UUID.randomUUID()}"
        val created = api.createProfile(ProfileRequest(name, "成人", allergies = listOf("虾"), dietaryRestrictions = listOf("无")))
        assertEquals("HAS_RECORDS", created.allergySelection?.state)
        assertTrue(created.allergySelection!!.conceptIds.isEmpty())
        assertEquals(listOf("虾"), created.allergySelection!!.pendingText)
        assertEquals("EXPLICIT_NONE", created.dietarySelection?.state)
        val updated = api.updateProfile(created.id, ProfileRequest(name, "成人", allergies = listOf("番茄"),
            dietaryRestrictions = listOf("无"), expectedVersion = created.version))
        assertTrue(updated.allergySelection!!.conceptIds.isEmpty())
        assertEquals(listOf("番茄"), updated.allergySelection!!.pendingText)
    }
}
