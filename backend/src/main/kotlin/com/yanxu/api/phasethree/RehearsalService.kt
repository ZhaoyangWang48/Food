package com.yanxu.api.phasethree

import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasetwo.Conflict
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import tools.jackson.databind.json.JsonMapper

data class RehearsalDishView(
    val menuItemId: Long, val recipeId: Long, val recipeVersion: Int, val name: String, val assetKey: String?,
)

data class RehearsalTaskView(
    val taskId: Long, val menuItemId: Long, val order: Int, val startSeconds: Int, val endSeconds: Int,
    val activeCook: Boolean, val dependencyTaskIds: List<Long>, val resourceTypes: List<String>,
    val continuousGroup: String?, val title: String?, val instruction: String, val completionCriteria: String?,
    val technique: String?,
)

data class RehearsalReservationView(
    val reservationId: Long, val taskIds: List<Long>, val resourceTypes: List<String>,
    val startSeconds: Int, val endSeconds: Int,
)

data class RehearsalPlanView(
    val mealId: Long, val mealTitle: String, val mealVersion: Long, val planId: Long, val planVersion: Int,
    val basedOnMealVersion: Long, val planState: String, val mode: String, val solverStatus: String,
    val finishSeconds: Int, val capacity: Map<String, Int>, val dishes: List<RehearsalDishView>,
    val tasks: List<RehearsalTaskView>, val reservations: List<RehearsalReservationView>, val revision: String,
)

internal class RehearsalNotFound : RuntimeException("找不到这份计划，请返回本餐重新查看排程。")

@Service
class RehearsalService(private val jdbc: JdbcTemplate, private val json: JsonMapper) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun snapshot(mealId: Long, planId: Long): RehearsalPlanView {
        val row = jdbc.query(
            """SELECT m.title,m.version,m.status,m.active_plan_id,p.plan_version,p.based_on_meal_version,
                p.plan_state,p.mode,p.solver_status,p.estimated_finish_seconds,p.kitchen_snapshot
                FROM schedule_plans p JOIN meals m ON m.id=p.meal_id WHERE m.id=? AND p.id=? AND m.workspace_id=?""",
            { rs, _ -> PlanRow(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getObject(4, Long::class.javaObjectType),
                rs.getInt(5), rs.getLong(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getInt(10), rs.getString(11)) },
            mealId, planId, WorkspaceRequestContext.workspaceId(),
        ).singleOrNull() ?: throw RehearsalNotFound()
        if (row.mealStatus in setOf("COOKING", "COMPLETED"))
            throw Conflict("本餐已开始制作，完整计划彩排仅在开工前可用。", "REHEARSAL_MEAL_STARTED")
        if (row.mealStatus != "READY" || when (row.state) {
                "PROPOSED" -> row.basedOn != row.mealVersion
                "ACTIVE" -> row.activePlanId != planId
                else -> true
            }) throw Conflict("排程已变化，请返回本餐查看最新计划。", "REHEARSAL_PLAN_CHANGED")
        if (row.solver !in setOf("OPTIMAL", "FEASIBLE") || row.finish <= 0) unavailable()
        val kitchen = jdbc.query(
            "SELECT stove_burners,woks,steamers,rice_cookers,ovens FROM kitchen_configs WHERE workspace_id=(SELECT workspace_id FROM meals WHERE id=?) ORDER BY id LIMIT 1",
            { rs, _ -> KitchenCapacity(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)) },
            mealId,
        ).singleOrNull()
        if (kitchen == null || kitchen.snapshot() != row.kitchen)
            throw Conflict("厨房设备已变化，请重新生成排程后彩排。", "REHEARSAL_KITCHEN_CHANGED")
        val capacity = linkedMapOf("BURNER" to kitchen.burners, "WOK" to kitchen.woks, "STEAMER" to kitchen.steamers,
            "RICE_COOKER" to kitchen.riceCookers, "OVEN" to kitchen.ovens)
        val dishes = jdbc.query(
            """SELECT mi.id,r.id,r.version_number,r.name,r.asset_key FROM menu_items mi
                JOIN recipes r ON r.id=mi.recipe_id WHERE mi.meal_id=? ORDER BY mi.id""",
            { rs, _ -> RehearsalDishView(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4), rs.getString(5)) },
            mealId,
        )
        val dishById = dishes.associateBy { it.menuItemId }
        val source = jdbc.query(
            """SELECT t.id,t.menu_item_id,t.recipe_id,t.step_order,t.active_cook,t.equipment_type,t.continuous_group,
                t.depends_on_orders,t.short_title,t.instruction_text,t.completion_criteria,t.technique,t.state,
                s.start_offset_seconds,s.end_offset_seconds,t.duration_seconds FROM cooking_tasks t
                LEFT JOIN schedule_plan_tasks s ON s.cooking_task_id=t.id AND s.plan_id=?
                WHERE t.meal_id=? ORDER BY t.menu_item_id,t.step_order,t.id""",
            { rs, _ ->
                if (rs.getString(13) != "NOT_STARTED")
                    throw Conflict("本餐已有执行步骤，无法彩排完整计划。", "REHEARSAL_MEAL_STARTED")
                val start = rs.getObject(14, Int::class.javaObjectType) ?: unavailable()
                val end = rs.getObject(15, Int::class.javaObjectType) ?: unavailable()
                if (start < 0 || end <= start || end > row.finish || end - start != rs.getInt(16)) unavailable()
                val menuItemId = rs.getLong(2)
                if (dishById[menuItemId]?.recipeId != rs.getLong(3)) unavailable()
                val resources = try { equipmentDemand(rs.getString(6)).sorted() } catch (_: IllegalArgumentException) { unavailable() }
                val dependencies = rs.getString(8).orEmpty().takeIf { it.isNotBlank() }
                    ?.split(',')?.map { it.trim().toIntOrNull() ?: unavailable() }.orEmpty()
                TaskRow(RehearsalTaskView(rs.getLong(1), menuItemId, rs.getInt(4), start, end, rs.getBoolean(5),
                    emptyList(), resources, rs.getString(7)?.takeIf(String::isNotBlank), rs.getString(9),
                    rs.getString(10), rs.getString(11), rs.getString(12)), dependencies)
            }, planId, mealId,
        )
        val offsets = jdbc.queryForObject("SELECT COUNT(*) FROM schedule_plan_tasks WHERE plan_id=?", Int::class.java, planId)
        if (source.isEmpty() || offsets != source.size || source.map { it.task.menuItemId }.toSet() != dishById.keys ||
            source.maxOf { it.task.endSeconds } != row.finish) unavailable()
        val byStep = source.associateBy { it.task.menuItemId to it.task.order }
        if (byStep.size != source.size) unavailable()
        val tasks = source.map { (task, dependencies) ->
            task.copy(dependencyTaskIds = dependencies.distinct().map { order ->
                val previous = byStep[task.menuItemId to order]?.task ?: unavailable()
                if (previous.endSeconds > task.startSeconds) unavailable()
                previous.taskId
            })
        }
        val reservations = buildReservations(tasks, capacity)
        val revision = MessageDigest.getInstance("SHA-256").digest(
            json.writeValueAsBytes(listOf(row.mode, row.finish, capacity, dishes, tasks, reservations)),
        ).joinToString("") { "%02x".format(it) }
        return RehearsalPlanView(mealId, row.title, row.mealVersion, planId, row.version, row.basedOn, row.state,
            row.mode, row.solver, row.finish, capacity, dishes, tasks, reservations, revision)
    }

    private data class TaskRow(val task: RehearsalTaskView, val dependencyOrders: List<Int>)
    private data class PlanRow(
        val title: String, val mealVersion: Long, val mealStatus: String, val activePlanId: Long?,
        val version: Int, val basedOn: Long, val state: String, val mode: String, val solver: String,
        val finish: Int, val kitchen: String,
    )
}

private fun unavailable(): Nothing =
    throw Conflict("排程为空、不可行或数据不完整，请重新生成并核对排程。", "REHEARSAL_PLAN_UNAVAILABLE")

internal fun buildReservations(tasks: List<RehearsalTaskView>, capacity: Map<String, Int>): List<RehearsalReservationView> {
    val active = tasks.filter { it.activeCook }.sortedBy { it.startSeconds }
    if (active.zipWithNext().any { (a, b) -> a.endSeconds > b.startSeconds }) unavailable()
    val (ungrouped, grouped) = tasks.partition { it.continuousGroup == null }
    val groups = ungrouped.map(::listOf) + grouped.groupBy { it.menuItemId to it.continuousGroup }
        .values.map { it.sortedBy(RehearsalTaskView::order) }
    val reservations = groups.mapNotNull { members ->
        if (members.zipWithNext().any { (a, b) -> a.endSeconds != b.startSeconds }) unavailable()
        val resources = members.flatMap { it.resourceTypes }.distinct().sorted()
        if (resources.isEmpty()) null else RehearsalReservationView(members.first().taskId,
            members.map { it.taskId }, resources, members.first().startSeconds, members.last().endSeconds)
    }.sortedWith(compareBy({ it.startSeconds }, { it.reservationId }))
    for (resource in reservations.flatMap { it.resourceTypes }.distinct()) {
        val intervals = reservations.filter { resource in it.resourceTypes }
        val limit = capacity[resource] ?: unavailable()
        if (intervals.any { point -> intervals.count { it.startSeconds <= point.startSeconds && point.startSeconds < it.endSeconds } > limit })
            unavailable()
    }
    return reservations
}
