package com.yanxu.api.phasethree

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

internal val COOKING_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

internal fun equipmentDemand(type: String?): Set<String> = when (type?.uppercase()) {
    null, "" -> emptySet()
    "炒锅", "WOK" -> setOf("WOK", "BURNER")
    "蒸锅", "STEAMER" -> setOf("STEAMER", "BURNER")
    "灶台", "炉灶", "BURNER" -> setOf("BURNER")
    "电饭煲", "RICE_COOKER" -> setOf("RICE_COOKER")
    "烤箱", "OVEN" -> setOf("OVEN")
    else -> throw IllegalArgumentException("不支持的设备类型：$type")
}
internal fun resourceLabel(resource: String) = when (resource) {
    "WOK" -> "炒锅"; "BURNER" -> "炉灶"; "STEAMER" -> "蒸锅"; "RICE_COOKER" -> "电饭煲"; "OVEN" -> "烤箱"; else -> resource
}

internal data class CookingTaskSnapshot(
    val id: Long, val menuItemId: Long, val stepOrder: Int, val dishName: String, val instruction: String,
    val durationSeconds: Int, val activeCook: Boolean, val equipmentType: String?, val continuousGroup: String?,
    val dependsOnOrders: List<Int>, val reminderNote: String?, val state: String,
    val actualStartedAt: LocalDateTime?, val actualCompletedAt: LocalDateTime?, val version: Long,
    val startedEpochMillis: Long? = null, val completedEpochMillis: Long? = null,
    val shortTitle: String? = null, val heatLevel: String? = null, val technique: String? = null,
    val completionCriteria: String? = null, val troubleshooting: String? = null, val safetyNote: String? = null,
    val minDurationSeconds: Int? = null, val maxDurationSeconds: Int? = null,
) {
    val groupKey: Pair<Long, String>? get() = continuousGroup?.takeIf { it.isNotBlank() }?.let { menuItemId to it }
    // New facts are epoch based. A legacy wall time has an explicit, labelled Shanghai interpretation.
    val startInstant: Instant? get() = startedEpochMillis?.let(Instant::ofEpochMilli) ?: actualStartedAt?.atZone(COOKING_ZONE)?.toInstant()
    val completeInstant: Instant? get() = completedEpochMillis?.let(Instant::ofEpochMilli) ?: actualCompletedAt?.atZone(COOKING_ZONE)?.toInstant()
    fun remaining(now: Instant): Int = when (state) {
        "COMPLETED" -> 0
        "RUNNING" -> (durationSeconds.toLong() - (startInstant?.let { Duration.between(it, now).seconds.coerceAtLeast(0) } ?: 0)).coerceIn(0, durationSeconds.toLong()).toInt()
        else -> durationSeconds
    }
    fun toScheduleTask(now: Instant) = ScheduleTask(id, menuItemId, stepOrder, durationSeconds, activeCook, equipmentType, continuousGroup, dependsOnOrders, state, remaining(now))
}

/** One rule set serves both the UI projection and all mutation entry points. Planned offsets are priorities, not actual execution facts. */
internal class CookingRuntimeRules(
    private val tasks: List<CookingTaskSnapshot>, private val kitchen: KitchenCapacity,
    private val mealStatus: String, private val planState: String?, private val planKitchen: String?,
    private val offsets: Map<Long, Pair<Int, Int>>,
    private val owners: Map<Long, Long>? = null, private val memberId: Long? = null,
) {
    private val limits = mapOf("BURNER" to kitchen.burners, "WOK" to kitchen.woks, "STEAMER" to kitchen.steamers, "RICE_COOKER" to kitchen.riceCookers, "OVEN" to kitchen.ovens)
    private val groups = tasks.filter { it.groupKey != null }.groupBy { it.groupKey!! }
    private val openGroups = groups.filterValues { group -> group.any { it.state != "NOT_STARTED" } && group.any { it.state != "COMPLETED" } }
    private val running = tasks.filter { it.state == "RUNNING" }
    private val priority = compareBy<CookingTaskSnapshot>({ offsets[it.id]?.first ?: Int.MAX_VALUE }, { if (it.activeCook) 1 else 0 }, { it.menuItemId }, { it.stepOrder }, { it.id })
    private val continuing = openGroups.values.filter { group -> group.none { it.state == "RUNNING" } }
        .mapNotNull { group -> group.filter { it.state == "NOT_STARTED" }.minByOrNull { it.stepOrder } }
        .filter { basicBlockedReason(it) == null }.minWithOrNull(priority)

    fun startBlockedReason(task: CookingTaskSnapshot): String? {
        basicBlockedReason(task)?.let { return it }
        // A released cook must continue an already started continuous action before switching dishes.
        if (task.activeCook && continuing != null && continuing.id != task.id) return "先继续${continuing.dishName}：${continuing.shortTitle ?: "步骤 ${continuing.stepOrder}"}"
        return null
    }

    fun candidate(): CookingTaskSnapshot? = continuing ?: tasks.filter { startBlockedReason(it) == null }.minWithOrNull(priority)

    fun afterCompletion(taskId: Long): CookingTaskSnapshot? = CookingRuntimeRules(
        tasks.map { if (it.id == taskId) it.copy(state = "COMPLETED") else it }, kitchen, mealStatus, planState, planKitchen, offsets, owners, memberId,
    ).candidate()

    fun missingEquipmentReason(): String? {
        val unfinished = tasks.filter { it.state != "COMPLETED" } + openGroups.values.flatten()
        val missing = unfinished.flatMap { equipmentDemand(it.equipmentType) }.toSet()
            .filter { limits.getValue(it) == 0 }.map(::resourceLabel)
        return if (missing.isEmpty()) null else "本餐缺少${missing.joinToString("、")}，请调整厨具数量或菜单。"
    }

    fun blockedSummary(): String? {
        if (tasks.isNotEmpty() && tasks.all { it.state == "COMPLETED" }) return "本餐所有步骤已完成"
        if (mealStatus != "COOKING" || planState != "ACTIVE") return "请先开始本餐并采用排程"
        if (planKitchen != kitchen.snapshot()) return "厨房设备已变化，请重新排程"
        val waiting = running.filter { !it.activeCook }
        if (waiting.isNotEmpty()) return "等待${waiting.joinToString("、") { "${it.dishName}的${it.shortTitle ?: "步骤 ${it.stepOrder}"}" }}；到时检查后再继续"
        return tasks.filter { it.state == "NOT_STARTED" }.sortedWith(priority).firstOrNull()?.let(::startBlockedReason)
    }

    private fun basicBlockedReason(task: CookingTaskSnapshot): String? {
        if (task.state != "NOT_STARTED") return if (task.state == "COMPLETED") "步骤已完成" else "步骤正在进行"
        if (owners != null && (memberId == null || owners[task.id] != memberId)) return "此步骤由搭档负责"
        if (mealStatus != "COOKING" || planState != "ACTIVE") return "请先开始本餐并采用排程"
        if (task.id !in offsets) return "当前排程未包含此步骤，请重新排程"
        if (planKitchen != kitchen.snapshot()) return "厨房设备已变化，请重新排程"
        val missing = task.dependsOnOrders.filter { order -> tasks.none { it.menuItemId == task.menuItemId && it.stepOrder == order && it.state == "COMPLETED" } }
        if (missing.isNotEmpty()) return "先完成本菜步骤 ${missing.joinToString("、")}"
        val group = task.groupKey?.let(groups::get)
        if (group?.any { it.stepOrder < task.stepOrder && it.state != "COMPLETED" } == true) return "先完成本菜连续操作的前一步"
        if (task.activeCook && running.any { it.activeCook && (owners == null || owners[it.id] == memberId || owners[it.id] == null) }) return "请先完成当前主动操作"
        // A continuous group owns each required vessel until its final step is explicitly complete.
        val demand = group?.flatMap { equipmentDemand(it.equipmentType) }?.toSet() ?: equipmentDemand(task.equipmentType)
        demand.forEach { resource ->
            val heldGroups = openGroups.count { (key, values) -> key != task.groupKey && values.any { resource in equipmentDemand(it.equipmentType) } }
            val heldSingle = running.count { it.groupKey == null && resource in equipmentDemand(it.equipmentType) }
            if (heldGroups + heldSingle >= limits.getValue(resource)) return "${resourceLabel(resource)}正在占用或数量不足，先完成占用中的操作"
        }
        return null
    }
}
