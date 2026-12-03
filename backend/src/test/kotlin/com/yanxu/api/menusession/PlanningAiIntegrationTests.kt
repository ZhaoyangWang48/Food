package com.yanxu.api.menusession

import com.yanxu.api.phasethree.CpSatScheduler
import com.yanxu.api.phasethree.KitchenCapacity
import com.yanxu.api.phasethree.ScheduleTask
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.util.UUID

@SpringBootTest
@Transactional
@Import(PlanningAiIntegrationTests.AdviceConfiguration::class)
class PlanningAiIntegrationTests @Autowired constructor(
    private val meals: MealService, private val planning: MenuPlanningTools, private val scheduler: CpSatScheduler,
    private val sessions: MenuPlanningService,
) {
    @TestConfiguration(proxyBeanMethods = false)
    class AdviceConfiguration {
        @Bean
        fun planningAdviceProvider(): PlanningAiProvider = object : PlanningAiProvider {
            override fun recommend(request: DishPlanningRequest): List<Long> {
                if (request.occasion == "模拟不可用") error("unavailable")
                val ids = request.candidates.map { it.id }.reversed()
                return listOf(-1L, ids.first()) + ids
            }
            override fun selectDishes(request: DishPlanningRequest): List<Long> = recommend(request)
            override fun startOffsets(request: TimingRequest): Map<Long, Int> = mapOf(1L to 10, 2L to 0, 99L to -1)
        }
    }

    @Test fun menuUsesEligibleRecommendationsAndHonoursLockedPortions() {
        val base = MenuSessionState(answers = MenuAnswers(occasion = "家常便饭", targetDishCount = 2))
        // Recent-dish variation belongs to the local fallback. The provider receives the
        // same candidate ordering used by the recommendation and manual-selection paths.
        val previous = meals.createMeal(MealInput("上一餐", "家常便饭"))
        val priorDish = planning.available(base, previous).dropLast(1).last().id
        var draft = sessions.create(previous.id, CreateMenuSessionInput(UUID.randomUUID().toString(), previous.version))
        for (step in listOf("ANSWER", "ANSWER", "SELECT_ANCHOR")) {
            draft = sessions.turn(previous.id, draft.id, MenuTurnInput(UUID.randomUUID().toString(), draft.version, step,
                recipeId = priorDish.takeIf { step == "SELECT_ANCHOR" }))
        }
        val meal = meals.createMeal(MealInput("模型接口菜单", "家常便饭"))
        val eligible = planning.available(base, meal).map { it.id }
        assertTrue(eligible.size >= 3)
        assertEquals(eligible.reversed().take(50), planning.recompute(base, meal).candidates.map { it.recipeId })
        val locked = MenuDraftItem(eligible.first(), BigDecimal("3.5"), locked = true)
        val selected = planning.suggest(base.copy(items = listOf(locked)), meal).items
        assertEquals(locked, selected.first())
        assertEquals(listOf(locked.recipeId, eligible.last()), selected.map { it.recipeId })
    }

    @Test fun unavailableProviderKeepsTheRuleBasedCandidateOrderAndProducesAMenu() {
        val meal = meals.createMeal(MealInput("接口降级测试", "家常便饭"))
        val state = MenuSessionState(answers = MenuAnswers(occasion = "模拟不可用", targetDishCount = 2))
        val eligible = planning.available(state, meal).map { it.id }
        assertEquals(eligible.take(50), planning.recompute(state, meal).candidates.map { it.recipeId })
        val selected = planning.suggest(state, meal).items
        assertEquals(2, selected.size)
        assertTrue(selected.all { it.recipeId in eligible })
    }

    @Test fun contradictoryModelOffsetsCannotBreakDependenciesOrSupplyMissingEquipment() {
        val tasks = listOf(
            ScheduleTask(1, 1, 1, 10, true, "WOK", null, emptyList(), "NOT_STARTED"),
            ScheduleTask(2, 1, 2, 10, true, "WOK", null, listOf(1), "NOT_STARTED"),
        )
        val kitchen = KitchenCapacity(1, 1, 0, 0, 0)
        val result = scheduler.solve(tasks, kitchen, "SPEED")
        assertEquals(listOf(0, 10), result.tasks.sortedBy { it.taskId }.map { it.startSeconds })
        assertEquals("INFEASIBLE", scheduler.solve(tasks, kitchen.copy(burners = 0), "SPEED").status)
    }
}
