package com.yanxu.android.data

import org.junit.Assert.*
import org.junit.Test

class RehearsalTimelineTest {
    private val burner = RehearsalResource.BURNER
    private val wok = RehearsalResource.WOK
    private val first = RehearsalTask(1, 101, 1, 0, 10, true, emptyList(), setOf(burner, wok), "same",
        "开火", "开火", "", "")
    private val simmer = first.copy(id = 2, order = 2, start = 10, end = 40, active = false,
        dependencies = listOf(1), resources = emptySet(), title = "炖煮")
    private val second = first.copy(id = 3, dishId = 102, start = 10, end = 30, resources = setOf(burner), title = "处理配菜")
    private val finish = second.copy(id = 4, order = 2, start = 40, end = 60, group = null,
        dependencies = listOf(3), resources = setOf(burner, wok), title = "出锅")
    private val plan = RehearsalPlan(20, "测试餐", 2, 30, 1, 2, "PROPOSED", "SIMPLE", "FEASIBLE", "abc",
        60, RehearsalResource.entries.associateWith { if (it == burner) 2 else 1 },
        listOf(RehearsalDish(101, 11, 1, "同名菜", null), RehearsalDish(102, 12, 2, "同名菜", null)),
        listOf(first, simmer, second, finish),
        listOf(RehearsalReservation(1, listOf(1, 2), setOf(burner, wok), 0, 40),
            RehearsalReservation(3, listOf(3), setOf(burner), 10, 30),
            RehearsalReservation(4, listOf(4), setOf(burner, wok), 40, 60)))

    @Test fun boundariesReleaseBeforeClaimAndKeepContinuousEquipmentDuringPassiveStep() {
        val timeline = RehearsalTimeline(plan)
        val initial = timeline.frameAt(0)
        assertEquals(1L, initial.active?.id)
        assertEquals(RehearsalDishState.UPCOMING, initial.dishes[102])
        val transition = timeline.frameAt(10_000)
        assertEquals(second, transition.active)
        assertEquals(listOf(simmer), transition.waiting)
        assertEquals(initial.occupied.single(), transition.occupied.first())
        assertEquals(listOf(1, 2), transition.occupied.map { it.slots.getValue(burner).number })
        assertEquals(2, timeline.frameAt(29_999).occupied.size)
        assertEquals(1, timeline.frameAt(30_000).occupied.size)
        val handoff = timeline.frameAt(40_000)
        assertEquals(finish, handoff.active)
        assertEquals(1, handoff.occupied.single().slots.getValue(burner).number)
        assertEquals(RehearsalDishState.SERVED, handoff.dishes[101])
        assertEquals(RehearsalDishState.IN_PROGRESS, handoff.dishes[102])
        val end = timeline.frameAt(Long.MAX_VALUE)
        assertNull(end.active)
        assertTrue(end.waiting.isEmpty() && end.occupied.isEmpty())
        assertTrue(end.dishes.values.all { it == RehearsalDishState.SERVED })
    }

    @Test fun equalTimesHaveOneNodeAndSameNameDishesHaveSeparateIdentity() {
        val timeline = RehearsalTimeline(plan)
        assertEquals(listOf(0L, 10_000, 30_000, 40_000, 60_000), timeline.nodes)
        assertEquals(10_000L, timeline.jump(30_000, false))
        assertEquals(40_000L, timeline.jump(30_000, true))
        assertEquals(10_000L, timeline.jump(24_000, false))
        assertEquals(30_000L, timeline.jump(24_000, true))
        assertEquals(0L, timeline.jump(0, false))
        assertEquals(60_000L, timeline.jump(60_000, true))
        assertNotEquals(timeline.dishLabel(101), timeline.dishLabel(102))
        assertEquals("同名菜（2）", timeline.dishLabel(102))
    }

    @Test fun adaptivePlaybackSpeedsSeekAndRestoreUseTheSameFrame() {
        val timeline = RehearsalTimeline(plan)
        val duration = timeline.playbackDurationMs
        assertEquals(16_000L, duration)
        val normal = timeline.advance(0, duration / 4)
        assertEquals(normal, timeline.advance(0, duration / 8, 2))
        assertEquals(normal, timeline.advance(0, duration / 16, 4))
        val dragged = timeline.positionFromFraction(.25f)
        assertEquals(15_000L, normal)
        assertEquals(timeline.frameAt(normal), timeline.frameAt(dragged))
        assertEquals(timeline.frameAt(normal), timeline.frameAt(timeline.advance(normal, 0)))
        assertEquals(timeline.frameAt(normal), RehearsalTimeline(plan).frameAt(dragged))
        assertTrue(timeline.advance(0, duration - 1) < timeline.finishMs)
        assertEquals(timeline.finishMs, timeline.advance(0, duration))
        assertEquals(timeline.finishMs, timeline.advance(normal, duration * 3 / 4))
        assertNotEquals(plan.bookmarkKey, plan.copy(state = "ACTIVE").bookmarkKey)
        assertNotEquals(plan.bookmarkKey, plan.copy(revision = "def").bookmarkKey)
    }

    @Test fun cookFollowsHandsOnThenSupervisesTheOccupiedHob() {
        val timeline = RehearsalTimeline(plan)
        fun stationAt(ms: Long) = timeline.frameAt(ms).cookStation(timeline.stations)
        assertEquals(RehearsalSlot(burner, 2), stationAt(10_000))
        assertEquals(RehearsalSlot(burner, 1), stationAt(30_000))
        assertEquals(simmer, timeline.frameAt(30_000).taskAt(RehearsalSlot(burner, 1)))
        assertNull(stationAt(timeline.finishMs))
        assertEquals(listOf(RehearsalSlot(burner, 1), RehearsalSlot(burner, 2)), timeline.stations.take(2))
    }

    @Test fun veryShortRecipeNeverSlowsDownAndLongRecipeHasBoundedDemo() {
        fun single(duration: Int): RehearsalTimeline {
            val task = first.copy(end = duration, group = null, resources = emptySet())
            return RehearsalTimeline(plan.copy(finish = duration, dishes = plan.dishes.take(1),
                tasks = listOf(task), reservations = emptyList()))
        }
        assertEquals(5_000L, single(5).playbackDurationMs)
        val long = single(7200)
        assertEquals(45_000L, long.playbackDurationMs)
        assertEquals(long.finishMs, long.advance(0, 11_250, 4))
        assertNull(long.frameAt(3_000).cookStation(long.stations))
    }

    @Test fun rejectsMissingDependenciesInvalidTimesEmptyAndOverCapacity() {
        val cases = listOf(
            plan.copy(tasks = emptyList()),
            plan.copy(tasks = plan.tasks.map { if (it.id == 2L) it.copy(dependencies = listOf(999)) else it }),
            plan.copy(tasks = plan.tasks.map { if (it.id == 4L) it.copy(start = it.end) else it }),
            plan.copy(tasks = plan.tasks.map { if (it.id == 3L) it.copy(start = 9) else it }),
            plan.copy(capacity = plan.capacity + (burner to 1)),
            plan.copy(reservations = plan.reservations.drop(1)),
            plan.copy(tasks = plan.tasks.map { if (it.id == 2L) it.copy(start = 11) else it }),
        )
        cases.forEach { assertThrows(IllegalArgumentException::class.java) { RehearsalTimeline(it) } }
    }
}
