package com.yanxu.android.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

enum class RehearsalResource(val label: String) {
    BURNER("灶眼"), WOK("炒锅"), STEAMER("蒸锅"), RICE_COOKER("电饭煲"), OVEN("烤箱"),
}

data class RehearsalDish(
    val id: Long, val recipeId: Long, val recipeVersion: Int, val name: String, val assetKey: String?,
)

data class RehearsalTask(
    val id: Long, val dishId: Long, val order: Int, val start: Int, val end: Int, val active: Boolean,
    val dependencies: List<Long>, val resources: Set<RehearsalResource>, val group: String?,
    val title: String, val instruction: String, val completion: String, val technique: String,
)

data class RehearsalReservation(
    val id: Long, val taskIds: List<Long>, val resources: Set<RehearsalResource>, val start: Int, val end: Int,
)

data class RehearsalPlan(
    val mealId: Long, val title: String, val mealVersion: Long, val planId: Long, val planVersion: Int,
    val basedOnMealVersion: Long, val state: String, val mode: String, val solver: String, val revision: String,
    val finish: Int, val capacity: Map<RehearsalResource, Int>, val dishes: List<RehearsalDish>,
    val tasks: List<RehearsalTask>, val reservations: List<RehearsalReservation>,
) {
    val bookmarkKey get() = "$mealId/$planId/$planVersion/$state/$revision"
}

private fun JSONArray.longs(): List<Long> = List(length(), ::getLong)
private fun JSONArray.resources(): Set<RehearsalResource> =
    List(length()) { RehearsalResource.valueOf(getString(it)) }.toSet()

internal fun JSONObject.toRehearsalPlan(): RehearsalPlan {
    val kitchen = getJSONObject("capacity")
    return RehearsalPlan(
        getLong("mealId"), getString("mealTitle"), getLong("mealVersion"), getLong("planId"),
        getInt("planVersion"), getLong("basedOnMealVersion"), getString("planState"), getString("mode"),
        getString("solverStatus"), getString("revision"), getInt("finishSeconds"),
        RehearsalResource.entries.associateWith { kitchen.getInt(it.name) },
        getJSONArray("dishes").objects().map {
            RehearsalDish(it.getLong("menuItemId"), it.getLong("recipeId"), it.getInt("recipeVersion"),
                it.getString("name"), it.str("assetKey").ifBlank { null })
        },
        getJSONArray("tasks").objects().map {
            val order = it.getInt("order")
            RehearsalTask(it.getLong("taskId"), it.getLong("menuItemId"), order, it.getInt("startSeconds"),
                it.getInt("endSeconds"), it.getBoolean("activeCook"), it.getJSONArray("dependencyTaskIds").longs(),
                it.getJSONArray("resourceTypes").resources(), it.str("continuousGroup").ifBlank { null },
                it.str("title").ifBlank { "步骤 $order" }, it.getString("instruction"),
                it.str("completionCriteria"), it.str("technique"))
        },
        getJSONArray("reservations").objects().map {
            RehearsalReservation(it.getLong("reservationId"), it.getJSONArray("taskIds").longs(),
                it.getJSONArray("resourceTypes").resources(), it.getInt("startSeconds"), it.getInt("endSeconds"))
        },
    )
}

data class RehearsalSlot(val resource: RehearsalResource, val number: Int)
data class RehearsalHold(val reservation: RehearsalReservation, val slots: Map<RehearsalResource, RehearsalSlot>)
enum class RehearsalDishState(val label: String) { UPCOMING("未开始"), IN_PROGRESS("制作中"), SERVED("已完成") }

data class RehearsalFrame(
    val active: RehearsalTask?, val waiting: List<RehearsalTask>, val occupied: List<RehearsalHold>,
    val dishes: Map<Long, RehearsalDishState>, val node: Int,
) {
    val featuredTask get() = active ?: waiting.firstOrNull()

    fun taskAt(slot: RehearsalSlot): RehearsalTask? {
        val hold = occupied.firstOrNull { it.slots[slot.resource] == slot } ?: return null
        return (listOfNotNull(active) + waiting).firstOrNull { it.id in hold.reservation.taskIds }
    }

    fun cookStation(stations: List<RehearsalSlot>): RehearsalSlot? {
        val task = featuredTask ?: return null
        return stations.firstOrNull { taskAt(it)?.id == task.id }
    }
}

/** All projections use the same half-open intervals, including at a same-second handoff. */
class RehearsalTimeline(val plan: RehearsalPlan) {
    private val invalid = "排程数据不完整，请重新生成并核对排程"
    val finishMs = plan.finish * 1000L
    val tasksById = plan.tasks.associateBy { it.id }
    val dishesById = plan.dishes.associateBy { it.id }
    private val dishLabels = plan.dishes.groupBy { it.name }.values.flatMap { matches ->
        matches.mapIndexed { index, dish -> dish.id to if (matches.size == 1) dish.name else "${dish.name}（${index + 1}）" }
    }.toMap()
    private val tasksByDish = plan.tasks.groupBy { it.dishId }
    val nodes: List<Long>
    val stations: List<RehearsalSlot>
    val firstVessels: Map<RehearsalSlot, Set<RehearsalResource>>
    val orderedTasks = plan.tasks.sortedWith(compareBy(RehearsalTask::start, RehearsalTask::id))
    // Give short recipes time to read, and compress longer menus to at most 45 seconds.
    val playbackDurationMs = minOf(finishMs, (15_000L + finishMs / 60).coerceAtMost(45_000L))
    private val frames: List<RehearsalFrame>

    init {
        require(plan.state in setOf("PROPOSED", "ACTIVE") && plan.solver in setOf("FEASIBLE", "OPTIMAL") &&
            plan.revision.isNotBlank() && plan.finish > 0 && plan.tasks.isNotEmpty() && plan.dishes.isNotEmpty()) { invalid }
        require(tasksById.size == plan.tasks.size && dishesById.size == plan.dishes.size &&
            dishesById.keys == tasksByDish.keys && plan.tasks.maxOf { it.end } == plan.finish &&
            plan.capacity.keys == RehearsalResource.entries.toSet() && plan.capacity.values.all { it in 0..8 }) { invalid }
        require(plan.tasks.all { task ->
            task.start >= 0 && task.start < task.end && task.end <= plan.finish &&
                task.dependencies.all { id -> tasksById[id]?.let { it.dishId == task.dishId && it.end <= task.start } == true }
        }) { invalid }
        val active = plan.tasks.filter { it.active }.sortedBy { it.start }
        require(active.zipWithNext().none { (a, b) -> a.end > b.start }) { invalid }
        val holds = allocate()
        firstVessels = holds.flatMap { hold -> hold.slots.values.map { it to hold.reservation.resources } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.first() }
        val used = holds.flatMap { it.slots.values }.toSet()
        stations = listOf(RehearsalResource.BURNER, RehearsalResource.RICE_COOKER, RehearsalResource.OVEN)
            .flatMap { resource -> List(plan.capacity.getValue(resource)) { RehearsalSlot(resource, it + 1) } }
            .sortedWith(compareBy({ it !in used }, { it.number }, { it.resource.ordinal }))
        val boundaries = plan.tasks.flatMap { listOf(it.start, it.end) }.plus(0).distinct().sorted()
        nodes = boundaries.map { it * 1000L }
        frames = boundaries.mapIndexed { node, second ->
            val current = plan.tasks.filter { second >= it.start && second < it.end }
            RehearsalFrame(current.singleOrNull { it.active }, current.filterNot { it.active },
                holds.filter { second >= it.reservation.start && second < it.reservation.end },
                tasksByDish.mapValues { (_, tasks) ->
                    when {
                        second >= tasks.maxOf { it.end } -> RehearsalDishState.SERVED
                        second >= tasks.minOf { it.start } -> RehearsalDishState.IN_PROGRESS
                        else -> RehearsalDishState.UPCOMING
                    }
                }, node)
        }
    }

    private fun allocate(): List<RehearsalHold> {
        val (single, grouped) = plan.tasks.partition { it.group == null }
        val groups = single.map(::listOf) + grouped.groupBy { it.dishId to it.group }.values.map { it.sortedBy(RehearsalTask::order) }
        val expected = groups.mapNotNull { members ->
            require(members.zipWithNext().none { (a, b) -> a.end != b.start }) { invalid }
            val resources = members.flatMap { it.resources }.toSet()
            if (resources.isEmpty()) null else RehearsalReservation(members.first().id, members.map { it.id },
                resources, members.first().start, members.last().end)
        }.sortedBy { it.id }
        require(plan.reservations.sortedBy { it.id } == expected) { invalid }
        val freeAt = plan.capacity.mapValues { (_, limit) -> IntArray(limit) }
        return plan.reservations.sortedWith(compareBy({ it.start }, { it.id })).map { reservation ->
            val slots = reservation.resources.associateWith { resource ->
                val availability = freeAt.getValue(resource)
                val index = availability.indexOfFirst { it <= reservation.start }
                require(index >= 0) { invalid }
                availability[index] = reservation.end
                RehearsalSlot(resource, index + 1)
            }
            RehearsalHold(reservation, slots)
        }
    }

    fun frameAt(positionMs: Long): RehearsalFrame {
        val index = nodes.binarySearch(positionMs.coerceIn(0, finishMs))
        return frames[if (index >= 0) index else -index - 2]
    }

    fun dishLabel(id: Long): String = dishLabels.getValue(id)

    fun jump(positionMs: Long, forward: Boolean): Long {
        val index = nodes.binarySearch(positionMs.coerceIn(0, finishMs))
        val target = if (index >= 0) index + if (forward) 1 else -1 else -index - if (forward) 1 else 2
        return nodes[target.coerceIn(nodes.indices)]
    }

    fun positionFromFraction(fraction: Float): Long =
        (finishMs * fraction.coerceIn(0f, 1f).toDouble()).roundToLong()

    fun advance(fromMs: Long, realElapsedMs: Long, speed: Int = 1): Long {
        require(speed in setOf(1, 2, 4))
        val elapsed = realElapsedMs.coerceIn(0, playbackDurationMs)
        return (fromMs + (elapsed.toDouble() * speed * finishMs / playbackDurationMs).roundToLong())
            .coerceIn(0, finishMs)
    }
}
