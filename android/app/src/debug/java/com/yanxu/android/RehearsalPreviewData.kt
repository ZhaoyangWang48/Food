package com.yanxu.android

import org.json.JSONObject

internal enum class RehearsalResource(val label: String, val capacityKey: String) {
    BURNER("灶眼", "burners"),
    WOK("炒锅", "woks"),
    STEAMER("蒸锅", "steamers"),
    RICE_COOKER("电饭煲", "riceCookers"),
    OVEN("烤箱", "ovens");

    companion object {
        fun demand(equipment: String): Set<RehearsalResource> = when (equipment) {
            "WOK", "炒锅" -> setOf(BURNER, WOK)
            "STEAMER", "蒸锅" -> setOf(BURNER, STEAMER)
            "BURNER", "炉灶", "灶台" -> setOf(BURNER)
            "RICE_COOKER", "电饭煲" -> setOf(RICE_COOKER)
            "OVEN", "烤箱" -> setOf(OVEN)
            "" -> emptySet()
            else -> error("Unknown rehearsal equipment: $equipment")
        }
    }
}

internal data class RehearsalDish(val id: Long, val name: String, val asset: String)
internal data class RehearsalStep(
    val id: Long,
    val dish: RehearsalDish,
    val order: Int,
    val title: String,
    val start: Int,
    val end: Int,
    val active: Boolean,
    val group: String,
    val demand: Set<RehearsalResource>,
)

internal data class RehearsalSlot(val resource: RehearsalResource, val number: Int)
internal data class RehearsalHold(
    val slots: Map<RehearsalResource, RehearsalSlot>,
    val steps: List<RehearsalStep>,
) {
    val start = steps.first().start
    val end = steps.last().end
}

internal enum class RehearsalDishState(val label: String) {
    UPCOMING("未开始"), IN_PROGRESS("制作中"), SERVED("已完成")
}

internal data class RehearsalFrame(
    val active: RehearsalStep?,
    val waiting: List<RehearsalStep>,
    val occupied: List<RehearsalHold>,
    val dishes: List<Pair<RehearsalDish, RehearsalDishState>>,
)

/** Static debug projection. Dish identity in this fixture is a verified unique recipe ID. */
internal class RehearsalPreviewData(json: JSONObject) {
    val title = json.getString("title")
    val planVersion = json.getInt("planVersion")
    val finish = json.getInt("finishSeconds")
    val points = json.rows("points") { index -> getInt(index) }
    private val dishes = json.rows("dishes") { index ->
        val row = getJSONObject(index)
        RehearsalDish(row.getLong("id"), row.getString("name"), row.getString("assetKey"))
    }
    private val dishesByName = dishes.associateBy { it.name }
    private val steps = json.rows("tasks") { index ->
        val row = getJSONObject(index)
        RehearsalStep(
            row.getLong("id"), dishesByName.getValue(row.getString("dishName")), row.getInt("stepOrder"),
            row.text("shortTitle").ifBlank { row.getString("instruction").substringBefore('。') },
            row.getInt("plannedStartSeconds"), row.getInt("plannedEndSeconds"), row.getBoolean("activeCook"),
            row.text("continuousGroup"), RehearsalResource.demand(row.text("equipmentType")),
        )
    }
    private val kitchen = json.getJSONObject("kitchen")
    val stoveLabel = listOf(RehearsalResource.BURNER, RehearsalResource.WOK, RehearsalResource.STEAMER)
        .joinToString(" · ") { "${kitchen.getInt(it.capacityKey)} ${it.label}" }
    val stations = listOf(RehearsalResource.BURNER, RehearsalResource.RICE_COOKER, RehearsalResource.OVEN)
        .flatMap { resource -> List(kitchen.getInt(resource.capacityKey)) { RehearsalSlot(resource, it + 1) } }
    private val holds = allocate()

    private fun allocate(): List<RehearsalHold> {
        val groups = steps.groupBy { step ->
            val key = step.group.ifBlank { "#${step.id}" }
            step.dish.id to key
        }.values.map { it.sortedBy(RehearsalStep::order) }
            .sortedWith(compareBy({ it.first().start }, { it.first().id }))
        val freeAt = RehearsalResource.entries.associateWith { IntArray(kitchen.getInt(it.capacityKey)) }
        return groups.mapNotNull { group ->
            val demands = group.flatMap { it.demand }.distinct()
            if (demands.isEmpty()) return@mapNotNull null
            val slots = demands.associateWith { resource ->
                val availability = freeAt.getValue(resource)
                val index = availability.indexOfFirst { it <= group.first().start }
                check(index >= 0) { "Insufficient slots for $resource" }
                availability[index] = group.last().end
                RehearsalSlot(resource, index + 1)
            }
            RehearsalHold(slots, group)
        }
    }

    fun frame(at: Int): RehearsalFrame {
        val now = steps.filter { at >= it.start && at < it.end }
        return RehearsalFrame(
            active = now.filter { it.active }.singleOrNull(),
            waiting = now.filterNot { it.active },
            occupied = holds.filter { at >= it.start && at < it.end },
            dishes = dishes.map { dish ->
                val work = steps.filter { it.dish == dish }
                val state = when {
                    at >= work.maxOf { it.end } -> RehearsalDishState.SERVED
                    at >= work.minOf { it.start } -> RehearsalDishState.IN_PROGRESS
                    else -> RehearsalDishState.UPCOMING
                }
                dish to state
            },
        )
    }
}

private fun JSONObject.text(name: String) = if (isNull(name)) "" else getString(name)
private inline fun <T> JSONObject.rows(name: String, read: org.json.JSONArray.(Int) -> T): List<T> {
    val array = getJSONArray(name)
    return List(array.length()) { array.read(it) }
}
