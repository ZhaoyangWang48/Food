package com.yanxu.api.phasethree

import com.google.ortools.Loader
import com.google.ortools.sat.CpModel
import com.google.ortools.sat.CpSolver
import com.google.ortools.sat.CpSolverStatus
import com.google.ortools.sat.IntVar
import com.google.ortools.sat.IntervalVar
import com.google.ortools.sat.LinearExpr
import com.yanxu.api.menusession.PlanningAiProvider
import com.yanxu.api.menusession.TimingRequest
import com.yanxu.api.menusession.planningAdvice
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

data class KitchenCapacity(val burners: Int, val woks: Int, val steamers: Int, val riceCookers: Int, val ovens: Int)
fun KitchenCapacity.snapshot(): String = "burners=$burners,woks=$woks,steamers=$steamers,riceCookers=$riceCookers,ovens=$ovens"
data class ScheduleTask(
    val id: Long, val menuItemId: Long, val stepOrder: Int, val durationSeconds: Int,
    val activeCook: Boolean, val equipmentType: String?, val continuousGroup: String?,
    val dependsOnOrders: List<Int>, val state: String, val remainingSeconds: Int = durationSeconds,
)
data class ScheduledTask(val taskId: Long, val startSeconds: Int, val endSeconds: Int)
data class SolveResult(val status: String, val tasks: List<ScheduledTask>, val finishSeconds: Int?)

/** The solver is deliberately independent of persistence and Android presentation. */
@Component
class CpSatScheduler @Autowired constructor(private val planningAi: PlanningAiProvider?) {
    constructor() : this(null)

    init { Loader.loadNativeLibraries() }

    fun solve(tasks: List<ScheduleTask>, kitchen: KitchenCapacity, mode: String, owners: Map<Long, Long>? = null): SolveResult {
        require(mode in setOf("SPEED", "SIMPLE", "QUALITY")) { "排程模式只支持 SPEED、SIMPLE、QUALITY" }
        val remaining = tasks.filter { it.state != "COMPLETED" }
        if (remaining.isEmpty()) return SolveResult("OPTIMAL", emptyList(), 0)
        val horizon = remaining.sumOf { it.remainingSeconds.coerceAtLeast(1) }.toLong()
        val model = CpModel()
        data class Vars(val start: IntVar, val end: IntVar, val interval: IntervalVar)
        val vars = remaining.associate { task ->
            val duration = task.remainingSeconds.coerceAtLeast(1).toLong()
            val start = model.newIntVar(0, horizon, "start_${task.id}")
            val end = model.newIntVar(0, horizon, "end_${task.id}")
            val interval = model.newIntervalVar(start, LinearExpr.constant(duration), end, "task_${task.id}")
            if (task.state == "RUNNING") model.addEquality(start, 0)
            task.id to Vars(start, end, interval)
        }
        val hints = planningAdvice(emptyMap()) { planningAi?.startOffsets(TimingRequest(tasks, kitchen, mode, owners)).orEmpty() }
        for (task in remaining) {
            val hint = hints[task.id]?.toLong() ?: continue
            if (task.state != "RUNNING" && hint in 0..(horizon - task.remainingSeconds.coerceAtLeast(1))) {
                model.addHint(vars.getValue(task.id).start, hint)
            }
        }
        if (owners == null) {
            val cook = remaining.filter { it.activeCook }.map { vars.getValue(it.id).interval }
            if (cook.isNotEmpty()) model.addNoOverlap(cook)
        } else {
            require(remaining.all { owners[it.id] != null }) { "双人排程的每个剩余步骤都需要负责人" }
            tasks.filter { !it.continuousGroup.isNullOrBlank() }.groupBy { it.menuItemId to it.continuousGroup }
                .values.forEach { group ->
                    require(group.mapNotNull { owners[it.id] }.distinct().size <= 1) { "连续操作组不能分给不同成员" }
                }
            remaining.filter { it.activeCook }.groupBy { owners.getValue(it.id) }.values.forEach { memberTasks ->
                model.addNoOverlap(memberTasks.map { vars.getValue(it.id).interval })
            }
        }
        val resources = mapOf(
            "BURNER" to kitchen.burners, "WOK" to kitchen.woks,
            "STEAMER" to kitchen.steamers, "RICE_COOKER" to kitchen.riceCookers, "OVEN" to kitchen.ovens,
        )
        // A started continuous group keeps its vessels across waiting steps and across a replan.
        // Count the group once, including resources named only by already completed members.
        val allGroups = tasks.filter { !it.continuousGroup.isNullOrBlank() }.groupBy { it.menuItemId to it.continuousGroup }
        val groupSpans = allGroups.mapNotNull { (key, allMembers) ->
            val members = allMembers.filter { it.state != "COMPLETED" }.sortedBy { it.stepOrder }
            if (members.isEmpty()) null else {
                val start = if (allMembers.any { it.state != "NOT_STARTED" }) model.newConstant(0) else vars.getValue(members.first().id).start
                val end = vars.getValue(members.last().id).end
                val size = model.newIntVar(0, horizon, "group_size_${key.first}_${members.first().id}")
                val span = model.newIntervalVar(start, size, end, "group_${key.first}_${members.first().id}")
                span to allMembers.flatMap { equipmentDemand(it.equipmentType) }.toSet()
            }
        }
        resources.forEach { (name, capacity) ->
            val intervals = remaining.filter { it.continuousGroup.isNullOrBlank() && name in equipmentDemand(it.equipmentType) }.map { vars.getValue(it.id).interval } +
                groupSpans.filter { name in it.second }.map { it.first }
            if (intervals.isNotEmpty()) {
                if (capacity < 1) return SolveResult("INFEASIBLE", emptyList(), null)
                model.addCumulative(capacity.toLong()).apply { intervals.forEach { addDemand(it, 1L) } }
            }
        }
        val allTasks = tasks.associateBy { it.menuItemId to it.stepOrder }
        remaining.forEach { task ->
            task.dependsOnOrders.forEach { order ->
                val dependency = allTasks[task.menuItemId to order] ?: throw IllegalArgumentException("步骤 ${task.stepOrder} 缺少依赖步骤 $order")
                if (dependency.state != "COMPLETED") {
                    val before = vars.getValue(dependency.id)
                    val after = vars.getValue(task.id)
                    model.addGreaterOrEqual(after.start, before.end)
                }
            }
        }
        // A continuous group must remain adjacent in its recipe, even across a replan.
        remaining.filter { !it.continuousGroup.isNullOrBlank() }.groupBy { it.menuItemId to it.continuousGroup }
            .values.forEach { group -> group.sortedBy { it.stepOrder }.zipWithNext().forEach { (a, b) ->
                model.addEquality(vars.getValue(b.id).start, vars.getValue(a.id).end)
            } }
        val finish = model.newIntVar(0, horizon, "finish")
        model.addMaxEquality(finish, remaining.map { vars.getValue(it.id).end })
        when (mode) {
            "SPEED" -> model.minimize(finish)
            "SIMPLE" -> {
                // Earlier starts reduce idle waiting without overriding the finish time.
                val expression = LinearExpr.newBuilder().addTerm(finish, horizon * remaining.size + 1)
                remaining.forEach { expression.addTerm(vars.getValue(it.id).start, 1) }
                model.minimize(expression.build())
            }
            "QUALITY" -> {
                // Cluster dish completions near service while retaining a short overall schedule.
                val expression = LinearExpr.newBuilder().addTerm(finish, remaining.size.toLong() + 1)
                remaining.groupBy { it.menuItemId }.values.forEach { dish ->
                    val dishEnd = model.newIntVar(0, horizon, "dish_${dish.first().menuItemId}_end")
                    model.addMaxEquality(dishEnd, dish.map { vars.getValue(it.id).end })
                    val gap = model.newIntVar(0, horizon, "dish_${dish.first().menuItemId}_gap")
                    model.addEquality(LinearExpr.sum(arrayOf(dishEnd, gap)), finish)
                    expression.addTerm(gap, 1)
                }
                model.minimize(expression.build())
            }
        }
        val solver = CpSolver()
        solver.parameters.maxTimeInSeconds = 5.0
        solver.parameters.numSearchWorkers = 4
        val status = solver.solve(model)
        if (status != CpSolverStatus.OPTIMAL && status != CpSolverStatus.FEASIBLE) return SolveResult(status.name, emptyList(), null)
        val assignments = remaining.map { task ->
            val value = vars.getValue(task.id)
            ScheduledTask(task.id, solver.value(value.start).toInt(), solver.value(value.end).toInt())
        }.sortedWith(compareBy({ it.startSeconds }, { it.taskId }))
        return SolveResult(status.name, assignments, solver.value(finish).toInt())
    }
}

