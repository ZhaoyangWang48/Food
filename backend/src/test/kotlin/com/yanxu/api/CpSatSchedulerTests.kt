package com.yanxu.api

import com.yanxu.api.phasethree.CpSatScheduler
import com.yanxu.api.phasethree.KitchenCapacity
import com.yanxu.api.phasethree.ScheduleTask
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CpSatSchedulerTests {
    private val solver = CpSatScheduler()
    private val kitchen = KitchenCapacity(1, 1, 0, 0, 1)

    @Test fun assignedCooksCanWorkConcurrentlyButEachPersonAndSharedWokRemainExclusive() {
        val independent = listOf(
            ScheduleTask(1, 1, 1, 60, true, null, null, emptyList(), "NOT_STARTED"),
            ScheduleTask(2, 2, 1, 60, true, null, null, emptyList(), "NOT_STARTED"),
            ScheduleTask(3, 3, 1, 60, true, null, null, emptyList(), "NOT_STARTED"),
        )
        val result = solver.solve(independent, kitchen, "SPEED", mapOf(1L to 10L, 2L to 20L, 3L to 10L))
        assertTrue(result.status in setOf("OPTIMAL", "FEASIBLE"))
        assertEquals(120, result.finishSeconds)
        val a = result.tasks.single { it.taskId == 1L }; val b = result.tasks.single { it.taskId == 3L }
        assertFalse(a.startSeconds < b.endSeconds && b.startSeconds < a.endSeconds)
        val woks = independent.take(2).map { it.copy(equipmentType = "WOK") }
        val shared = solver.solve(woks, kitchen, "SPEED", mapOf(1L to 10L, 2L to 20L))
        assertEquals(120, shared.finishSeconds)
    }

    @Test fun assignedContinuousGroupCannotBeSplitBetweenPeople() {
        val group = listOf(
            ScheduleTask(1, 1, 1, 10, true, "WOK", "连炒", emptyList(), "NOT_STARTED"),
            ScheduleTask(2, 1, 2, 10, true, "WOK", "连炒", listOf(1), "NOT_STARTED"),
        )
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            solver.solve(group, kitchen, "SPEED", mapOf(1L to 10L, 2L to 20L))
        }
    }

    @Test
    fun respectsCookEquipmentDependenciesAndContinuousGroup() {
        val tasks = listOf(
            ScheduleTask(1, 11, 1, 60, true, "炒锅", "炒菜", emptyList(), "NOT_STARTED"),
            ScheduleTask(2, 11, 2, 90, true, "炒锅", "炒菜", listOf(1), "NOT_STARTED"),
            ScheduleTask(3, 22, 1, 120, true, "炒锅", null, emptyList(), "NOT_STARTED"),
            ScheduleTask(4, 22, 2, 300, false, "烤箱", null, listOf(1), "NOT_STARTED"),
        )
        for (mode in listOf("SPEED", "SIMPLE", "QUALITY")) {
            val solved = solver.solve(tasks, kitchen, mode)
            assertTrue(solved.status in setOf("OPTIMAL", "FEASIBLE"), "$mode: ${solved.status}")
            val byId = solved.tasks.associateBy { it.taskId }
            assertEquals(byId.getValue(1).endSeconds, byId.getValue(2).startSeconds)
            assertTrue(byId.getValue(4).startSeconds >= byId.getValue(3).endSeconds)
            val cook = solved.tasks.filter { it.taskId in setOf(1L, 2L, 3L) }
            for (a in cook) for (b in cook) if (a.taskId != b.taskId) assertFalse(a.startSeconds < b.endSeconds && b.startSeconds < a.endSeconds)
        }
    }

    @Test
    fun runningTaskIsPinnedAndCompletedTaskDoesNotReturn() {
        val solved = solver.solve(listOf(
            ScheduleTask(1, 11, 1, 60, true, "炒锅", null, emptyList(), "COMPLETED"),
            ScheduleTask(2, 11, 2, 120, false, "烤箱", null, listOf(1), "RUNNING", 70),
            ScheduleTask(3, 11, 3, 30, true, "炒锅", null, listOf(2), "NOT_STARTED"),
        ), kitchen, "SPEED")
        assertTrue(solved.status in setOf("OPTIMAL", "FEASIBLE"))
        assertEquals(setOf(2L, 3L), solved.tasks.map { it.taskId }.toSet())
        assertEquals(0, solved.tasks.single { it.taskId == 2L }.startSeconds)
        assertTrue(solved.tasks.single { it.taskId == 3L }.startSeconds >= 70)
    }

    @Test
    fun unavailableEquipmentIsInfeasible() {
        val solved = solver.solve(listOf(ScheduleTask(1, 11, 1, 60, false, "蒸锅", null, emptyList(), "NOT_STARTED")), kitchen, "SPEED")
        assertEquals("INFEASIBLE", solved.status)
    }

    @Test
    fun hundredTaskMealReturnsExecutablePlanWithinSolverBudget() {
        val tasks = (1..10).flatMap { dish -> (1..10).map { order ->
            ScheduleTask((dish * 100 + order).toLong(), dish.toLong(), order, 60,
                order % 2 == 1, if (order % 2 == 1) "炒锅" else "烤箱", null,
                if (order == 1) emptyList() else listOf(order - 1), "NOT_STARTED")
        } }
        val result = solver.solve(tasks, kitchen, "SPEED")
        assertTrue(result.status in setOf("OPTIMAL", "FEASIBLE"), result.status)
        assertEquals(100, result.tasks.size)
        val byId = result.tasks.associateBy { it.taskId }
        tasks.filter { it.stepOrder > 1 }.forEach { task ->
            assertTrue(byId.getValue(task.id).startSeconds >= byId.getValue(task.id - 1).endSeconds)
        }
    }
    @Test
    fun continuousVesselIsReservedThroughAnUnlabelledWaitAndAcrossReplanning() {
        for (started in listOf(false, true)) {
            val tasks = listOf(
                ScheduleTask(1, 11, 1, 20, true, "WOK", "一锅到底", emptyList(), if (started) "COMPLETED" else "NOT_STARTED"),
                ScheduleTask(2, 11, 2, 100, false, null, "一锅到底", listOf(1), if (started) "RUNNING" else "NOT_STARTED", if (started) 80 else 100),
                ScheduleTask(3, 11, 3, 20, true, "WOK", "一锅到底", listOf(2), "NOT_STARTED"),
                ScheduleTask(4, 22, 1, 60, true, "WOK", null, emptyList(), "NOT_STARTED"),
                ScheduleTask(5, 33, 1, 30, true, null, null, emptyList(), "NOT_STARTED"),
            )
            val result = solver.solve(tasks, kitchen, "SPEED")
            assertTrue(result.status in setOf("OPTIMAL", "FEASIBLE"), result.status)
            val byId = result.tasks.associateBy { it.taskId }
            val groupStart = if (started) 0 else byId.getValue(1).startSeconds
            val groupEnd = byId.getValue(3).endSeconds
            val otherWok = byId.getValue(4)
            assertFalse(otherWok.startSeconds < groupEnd && groupStart < otherWok.endSeconds)
            if (started) {
                assertEquals(0, byId.getValue(2).startSeconds)
                assertTrue(otherWok.startSeconds >= groupEnd)
            }
        }
    }

    @Test
    fun openContinuousGroupReservesEvenEquipmentOnlyMentionedByCompletedMember() {
        val result = solver.solve(listOf(
            ScheduleTask(1, 11, 1, 20, true, "WOK", "保留锅", emptyList(), "COMPLETED"),
            ScheduleTask(2, 11, 2, 90, false, null, "保留锅", listOf(1), "NOT_STARTED"),
            ScheduleTask(3, 22, 1, 30, true, "WOK", null, emptyList(), "NOT_STARTED"),
        ), kitchen, "SPEED")
        assertTrue(result.status in setOf("OPTIMAL", "FEASIBLE"), result.status)
        assertTrue(result.tasks.single { it.taskId == 3L }.startSeconds >= result.tasks.single { it.taskId == 2L }.endSeconds)
    }
}

