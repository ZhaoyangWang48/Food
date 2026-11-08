package com.yanxu.api

import com.yanxu.api.phasethree.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

class CookingRuntimeRulesTests {
    private val kitchen = KitchenCapacity(1, 1, 0, 0, 1)
    private fun task(id: Long, dish: Long, order: Int = 1, active: Boolean = true, equipment: String? = null, group: String? = null, dependencies: List<Int> = emptyList(), state: String = "NOT_STARTED") =
        CookingTaskSnapshot(id, dish, order, "菜$dish", "步骤$order", 60, active, equipment, group, dependencies, null, state, null, null, 0)
    private fun rules(tasks: List<CookingTaskSnapshot>, offsets: Map<Long, Pair<Int, Int>> = tasks.associate { it.id to (0 to 60) }) = CookingRuntimeRules(tasks, kitchen, "COOKING", "ACTIVE", kitchen.snapshot(), offsets)

    @Test fun memberAvailabilityIsIndependentWhileEquipmentStaysShared() {
        val running = task(1, 1, equipment = "WOK", state = "RUNNING")
        val otherOwn = task(2, 2)
        val ownSecond = task(3, 3)
        val otherWok = task(4, 4, equipment = "WOK")
        val tasks = listOf(running, otherOwn, ownSecond, otherWok)
        val owners = mapOf(1L to 10L, 2L to 20L, 3L to 10L, 4L to 20L)
        val offsets = tasks.associate { it.id to (0 to 60) }
        val partner = CookingRuntimeRules(tasks, kitchen, "COOKING", "ACTIVE", kitchen.snapshot(), offsets, owners, 20L)
        val first = CookingRuntimeRules(tasks, kitchen, "COOKING", "ACTIVE", kitchen.snapshot(), offsets, owners, 10L)
        assertNull(partner.startBlockedReason(otherOwn))
        assertTrue(partner.startBlockedReason(otherWok)!!.contains("占用"))
        assertTrue(partner.startBlockedReason(ownSecond)!!.contains("搭档"))
        assertTrue(first.startBlockedReason(ownSecond)!!.contains("当前主动操作"))
    }

    @Test fun unavailableFirstUnstartedTaskDoesNotHideAnIndependentExecutableDish() {
        val tasks = listOf(task(1, 1, active = false, equipment = "OVEN", state = "RUNNING"), task(2, 1, 2, dependencies = listOf(1)), task(3, 2))
        val runtime = rules(tasks, mapOf(1L to (0 to 60), 2L to (60 to 120), 3L to (120 to 180)))
        assertEquals(3L, runtime.candidate()?.id)
        assertNotNull(runtime.startBlockedReason(tasks[1]))
        assertNull(runtime.startBlockedReason(tasks[2]))
    }

    @Test fun continuousGroupKeepsVesselWhileWaitingAndResumesBeforeChangingDishes() {
        val complete = task(1, 1, equipment = "WOK", group = "翻炒", state = "COMPLETED")
        val wait = task(2, 1, 2, active = false, group = "翻炒", dependencies = listOf(1), state = "RUNNING")
        val finish = task(3, 1, 3, equipment = "WOK", group = "翻炒", dependencies = listOf(2))
        val other = task(4, 2, equipment = "WOK")
        val independent = task(5, 3)
        val runtime = rules(listOf(complete, wait, finish, other, independent))
        assertTrue(runtime.startBlockedReason(other)!!.contains("占用"))
        assertEquals(5L, runtime.candidate()?.id)
        val after = rules(listOf(complete, wait.copy(state = "COMPLETED"), finish, other, independent))
        assertEquals(3L, after.candidate()?.id)
        assertTrue(after.startBlockedReason(independent)!!.contains("先继续"))
        assertNull(after.startBlockedReason(finish))
    }

    @Test fun missingDependencyEquipmentAndChangedKitchenAllBlockMutation() {
        val missing = task(1, 1, dependencies = listOf(99))
        assertNotNull(rules(listOf(missing)).startBlockedReason(missing))
        val steamer = task(2, 2, equipment = "STEAMER")
        assertTrue(rules(listOf(steamer)).startBlockedReason(steamer)!!.contains("蒸锅"))
        val normal = task(3, 3)
        val changed = CookingRuntimeRules(listOf(normal), kitchen, "COOKING", "ACTIVE", "old kitchen", mapOf(3L to (0 to 60)))
        assertTrue(changed.startBlockedReason(normal)!!.contains("厨房设备已变化"))
        assertNull(changed.candidate())
    }

    @Test fun epochElapsedIsAuthoritativeAndCompletedStepsHaveNoRemainingCountdown() {
        val instant = Instant.parse("2026-10-05T10:00:00Z")
        val running = task(1, 1, state = "RUNNING").copy(startedEpochMillis = instant.toEpochMilli(), actualStartedAt = LocalDateTime.parse("1999-01-01T00:00:00"))
        assertEquals(23, running.remaining(instant.plusSeconds(37)))
        assertEquals(0, running.remaining(instant.plusSeconds(60)))
        assertEquals("RUNNING", running.state)
        assertEquals(0, running.copy(state = "COMPLETED").remaining(instant))
        val legacy = running.copy(startedEpochMillis = null, actualStartedAt = LocalDateTime.parse("2026-10-05T18:00:00"))
        assertEquals(23, legacy.remaining(instant.plusSeconds(37)))
    }

    @Test fun continuationOrderIsEnforcedEvenWhenRecipeForgotExplicitDependency() {
        val first = task(1, 1, group = "连续")
        val second = task(2, 1, 2, group = "连续")
        assertNotNull(rules(listOf(first, second)).startBlockedReason(second))
        assertEquals(1L, rules(listOf(first, second)).candidate()?.id)
    }
}
