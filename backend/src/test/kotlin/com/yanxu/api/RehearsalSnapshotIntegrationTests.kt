package com.yanxu.api

import com.yanxu.api.phasethree.*
import com.yanxu.api.phasetwo.Conflict
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@Transactional
class RehearsalSnapshotIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val cooking: CookingService,
    private val rehearsal: RehearsalService,
) {
    private fun ready(): Long {
        val name = "彩排测试 ${UUID.randomUUID()}"
        jdbc.update("UPDATE kitchen_configs SET stove_burners=2,woks=1 ORDER BY id LIMIT 1")
        jdbc.update("INSERT INTO meals(title,occasion,status,restrictions_confirmed) VALUES(?,'家庭聚餐','READY',TRUE)", name)
        val mealId = jdbc.queryForObject("SELECT id FROM meals WHERE title=?", Long::class.java, name)!!
        repeat(2) { index ->
            jdbc.update("""INSERT INTO recipes(name,category,cuisine,difficulty,servings,status,source_note)
                VALUES(?,'热菜','家常','初级',1,'USABLE',?)""", name, "$name-$index")
            val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE source_note=?", Long::class.java, "$name-$index")!!
            jdbc.update("INSERT INTO menu_items(meal_id,recipe_id,servings) VALUES(?,?,1)", mealId, recipeId)
            val equipment = if (index == 0) "WOK" else "BURNER"
            jdbc.update("""INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,equipment_type,continuous_group,depends_on_orders)
                VALUES(?,1,'开火',10,TRUE,?,'共用锅',''),(?,2,'等待',40,FALSE,NULL,'共用锅','1')""",
                recipeId, equipment, recipeId)
        }
        return mealId
    }

    private fun propose(mealId: Long, version: Long = 0): Long =
        requireNotNull(cooking.propose(mealId, ProposeScheduleInput(version, "SPEED")).planId)

    private fun error(code: String, block: () -> Unit) = assertEquals(code, assertThrows(Conflict::class.java, block).code)

    @Test fun sameNameDishesAndGroupsAreIndependentAndReadDoesNotWrite() {
        val id = ready()
        val planId = propose(id)
        val before = cooking.active(id)
        val snapshot = rehearsal.snapshot(id, planId)
        assertEquals(snapshot, rehearsal.snapshot(id, planId))
        assertEquals("PROPOSED", snapshot.planState)
        assertEquals(1, snapshot.dishes.map { it.name }.distinct().size)
        assertEquals(2, snapshot.dishes.map { it.menuItemId }.distinct().size)
        assertEquals(2, snapshot.reservations.size)
        assertTrue(snapshot.reservations.any { it.resourceTypes.toSet() == setOf("BURNER", "WOK") })
        snapshot.tasks.groupBy { it.menuItemId }.values.forEach { steps ->
            assertEquals(listOf(steps[0].taskId), steps[1].dependencyTaskIds)
            val hold = snapshot.reservations.single { steps[0].taskId in it.taskIds }
            assertEquals(steps[1].endSeconds, hold.endSeconds)
        }
        val after = cooking.active(id)
        assertEquals(before.mealVersion, after.mealVersion)
        assertEquals(before.planId, after.planId)
        assertEquals(before.tasks, after.tasks)
        assertThrows(RehearsalNotFound::class.java) { rehearsal.snapshot(id + 10000, planId) }
    }

    @Test fun adoptedPlanStaysValidUntilReplacedKitchenChangedOrMealStarted() {
        val id = ready()
        val older = propose(id)
        val selected = propose(id)
        cooking.adopt(id, selected, AdoptScheduleInput(0))
        assertEquals("ACTIVE", rehearsal.snapshot(id, selected).planState)
        error("REHEARSAL_PLAN_CHANGED") { rehearsal.snapshot(id, older) }
        val newest = propose(id, 1)
        cooking.adopt(id, newest, AdoptScheduleInput(1))
        error("REHEARSAL_PLAN_CHANGED") { rehearsal.snapshot(id, selected) }
        jdbc.update("UPDATE kitchen_configs SET woks=woks+1")
        error("REHEARSAL_KITCHEN_CHANGED") { rehearsal.snapshot(id, newest) }
        jdbc.update("UPDATE kitchen_configs SET woks=woks-1")
        assertEquals(newest, rehearsal.snapshot(id, newest).planId)
        jdbc.update("UPDATE meals SET status='COOKING' WHERE id=?", id)
        error("REHEARSAL_MEAL_STARTED") { rehearsal.snapshot(id, newest) }
    }

    @Test fun detectsIncompleteOffsetsAndInvalidDependencies() {
        val id = ready()
        val plan = propose(id)
        jdbc.update("UPDATE cooking_tasks SET depends_on_orders='99' WHERE meal_id=? AND step_order=2", id)
        error("REHEARSAL_PLAN_UNAVAILABLE") { rehearsal.snapshot(id, plan) }
        jdbc.update("UPDATE cooking_tasks SET depends_on_orders='1' WHERE meal_id=? AND step_order=2", id)
        jdbc.update("DELETE FROM schedule_plan_tasks WHERE plan_id=? LIMIT 1", plan)
        error("REHEARSAL_PLAN_UNAVAILABLE") { rehearsal.snapshot(id, plan) }
    }
}
