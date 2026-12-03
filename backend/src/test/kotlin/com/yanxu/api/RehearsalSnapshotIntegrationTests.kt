package com.yanxu.api

import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceRequestContext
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
    private val accounts: OperationsAccounts,
    private val workspaces: PersonalWorkspaces,
) {
    private fun ready(workspaceId: Long = 1): Long {
        val name = "彩排测试 ${UUID.randomUUID()}"
        if (workspaceId == 1L) jdbc.update("UPDATE kitchen_configs SET stove_burners=2,woks=1 WHERE workspace_id=1 ORDER BY id LIMIT 1")
        jdbc.update("INSERT INTO meals(title,occasion,status,restrictions_confirmed,workspace_id) VALUES(?,'家庭聚餐','READY',TRUE,?)", name, workspaceId)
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
        jdbc.update("UPDATE kitchen_configs SET woks=woks+1 WHERE workspace_id=1")
        error("REHEARSAL_KITCHEN_CHANGED") { rehearsal.snapshot(id, newest) }
        jdbc.update("UPDATE kitchen_configs SET woks=woks-1 WHERE workspace_id=1")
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

    @Test fun onlyChangesToTheMealWorkspaceKitchenInvalidateRehearsal() {
        fun workspace(burners: Int): Long {
            val account = accounts.register("rehearsal-${UUID.randomUUID().toString().take(12)}", "rehearsal-test-password")
            val id = workspaces.requireWorkspace(account.token).workspaceId
            jdbc.update("INSERT INTO kitchen_configs(name,stove_burners,woks,steamers,rice_cookers,ovens,workspace_id) VALUES('彩排厨房',?,1,0,0,0,?)", burners, id)
            return id
        }
        val firstWorkspace = workspace(1)
        val secondWorkspace = workspace(3)
        val firstMeal = ready(firstWorkspace)
        val secondMeal = ready(secondWorkspace)
        val firstPlan = propose(firstMeal)
        val secondPlan = propose(secondMeal)
        cooking.adopt(firstMeal, firstPlan, AdoptScheduleInput(0))
        cooking.adopt(secondMeal, secondPlan, AdoptScheduleInput(0))
        WorkspaceRequestContext.withWorkspace(firstWorkspace) {
            assertEquals(1, rehearsal.snapshot(firstMeal, firstPlan).capacity["BURNER"])
            assertThrows(RehearsalNotFound::class.java) { rehearsal.snapshot(secondMeal, secondPlan) }
            jdbc.update("UPDATE kitchen_configs SET stove_burners=2 WHERE workspace_id=?", firstWorkspace)
            error("REHEARSAL_KITCHEN_CHANGED") { rehearsal.snapshot(firstMeal, firstPlan) }
            val replacement = propose(firstMeal, 1)
            cooking.adopt(firstMeal, replacement, AdoptScheduleInput(1))
            assertEquals(2, rehearsal.snapshot(firstMeal, replacement).capacity["BURNER"])
        }
        WorkspaceRequestContext.withWorkspace(secondWorkspace) {
            assertEquals(3, rehearsal.snapshot(secondMeal, secondPlan).capacity["BURNER"])
            assertThrows(RehearsalNotFound::class.java) { rehearsal.snapshot(firstMeal, firstPlan) }
        }
    }
}
