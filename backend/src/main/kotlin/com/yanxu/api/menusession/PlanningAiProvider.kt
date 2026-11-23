package com.yanxu.api.menusession

import com.yanxu.api.phasethree.KitchenCapacity
import com.yanxu.api.phasethree.ScheduleTask

data class DishCandidate(val id: Long, val name: String, val role: String, val seconds: Int)
data class DishPlanningRequest(
    val candidates: List<DishCandidate>, val occasion: String, val style: String,
    val targetCount: Int?, val lockedIds: Set<Long>,
)
data class TimingRequest(
    val tasks: List<ScheduleTask>, val kitchen: KitchenCapacity, val mode: String,
    val owners: Map<Long, Long>?,
)

/** Register one Spring bean to supply model suggestions. IDs must refer to the supplied candidates. */
interface PlanningAiProvider {
    fun recommend(request: DishPlanningRequest): List<Long> = emptyList()
    fun selectDishes(request: DishPlanningRequest): List<Long> = emptyList()
    fun startOffsets(request: TimingRequest): Map<Long, Int> = emptyMap()
}

internal fun <T> planningAdvice(fallback: T, request: () -> T): T = try {
    request()
} catch (e: java.util.concurrent.CancellationException) {
    throw e
} catch (e: InterruptedException) {
    Thread.currentThread().interrupt()
    throw e
} catch (_: Exception) {
    fallback
}
