package com.yanxu.api.phasetwo

import com.yanxu.api.ops.WorkspaceRequestContext
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

@Component
class HistoricalShoppingRepair(private val jdbc: JdbcTemplate, private val meals: MealService) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        val waitingMeals = jdbc.query("SELECT id,workspace_id FROM meals WHERE status IN ('READY','SHOPPING') ORDER BY id",
            { rs, _ -> rs.getLong(1) to rs.getLong(2) })
        waitingMeals.forEach { (mealId, workspaceId) ->
            WorkspaceRequestContext.withWorkspace(workspaceId) { meals.reconcileHistoricalStock(mealId) }
        }
    }
}
