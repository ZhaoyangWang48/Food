package com.yanxu.api.phasethree

import java.time.LocalDateTime
import java.time.OffsetDateTime

data class ProposeScheduleInput(val expectedMealVersion: Long, val mode: String)
data class AdoptScheduleInput(val expectedMealVersion: Long)
data class TaskActionInput(val expectedVersion: Long, val operationKey: String? = null, val expectedMealVersion: Long? = null)
data class CookingStartInput(val operationKey: String, val expectedMealVersion: Long)
data class CookingAdvanceInput(
    val operationKey: String, val expectedMealVersion: Long, val taskId: Long,
    val expectedTaskVersion: Long, val startNext: Boolean = true,
)
data class CookingTaskView(
    val id: Long, val dishName: String, val stepOrder: Int, val instruction: String,
    val durationSeconds: Int, val remainingSeconds: Int, val activeCook: Boolean,
    val equipmentType: String?, val reminderNote: String?, val state: String, val version: Long,
    val actualStartedAt: LocalDateTime?, val actualCompletedAt: LocalDateTime?,
    val plannedStartSeconds: Int?, val plannedEndSeconds: Int?,
    val canStart: Boolean, val blockedReason: String?, val dependsOnOrders: List<Int>,
    val shortTitle: String? = null, val heatLevel: String? = null, val technique: String? = null,
    val completionCriteria: String? = null, val troubleshooting: String? = null, val safetyNote: String? = null,
    val minDurationSeconds: Int? = null, val maxDurationSeconds: Int? = null, val continuousGroup: String? = null,
    val actualStartedEpochMillis: Long? = null, val actualCompletedEpochMillis: Long? = null,
    val dueAtEpochMillis: Long? = null, val timerSource: String = "NOT_STARTED",
    val menuItemId: Long? = null,
)
data class CookingActionView(val task: CookingTaskView, val action: String, val label: String, val canExecute: Boolean, val reason: String? = null)
data class ScheduleView(
    val mealId: Long, val mealVersion: Long, val planId: Long?, val planVersion: Int?,
    val mode: String?, val solverStatus: String?, val planState: String?,
    val estimatedFinishSeconds: Int?, val anchorAt: LocalDateTime?, val serveAt: LocalDateTime?,
    val suggestedStartAt: LocalDateTime?, val estimatedFinishAt: LocalDateTime?,
    val latenessSeconds: Long?, val kitchenSnapshot: String?, val tasks: List<CookingTaskView>,
    val currentAction: CookingActionView? = null, val nextAction: CookingActionView? = null,
    val parallelWaiting: List<CookingActionView> = emptyList(), val blockedReason: String? = null,
    val serverNow: OffsetDateTime? = null, val serverNowEpochMillis: Long? = null,
    val completedTaskCount: Int = 0, val totalTaskCount: Int = 0, val kitchenChanged: Boolean = false,
)
data class CookingOperationReceipt(
    val operationKey: String, val action: String, val completedTaskId: Long?, val startedTaskId: Long?,
    val message: String, val schedule: ScheduleView,
)
