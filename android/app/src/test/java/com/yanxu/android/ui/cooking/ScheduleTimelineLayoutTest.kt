package com.yanxu.android.ui.cooking

import com.yanxu.android.data.CookingTask
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ScheduleTimelineLayoutTest {
    @Test
    fun suggestedStartShowsTheDateOnlyWhenItIsNeeded() {
        val today = LocalDate.of(2026, 11, 29)
        assertEquals("18:57", formatSuggestedStart("2026-11-29T18:57:00", today))
        assertEquals("11月30日 00:15", formatSuggestedStart("2026-11-30T00:15:00", today))
        assertEquals("2027年1月1日 00:15", formatSuggestedStart("2027-01-01T00:15:00", today))
    }

    private fun task(id: Long, item: Long?, start: Int?, end: Int?, order: Int = 1) = CookingTask(
        id = id, dish = "同名家常菜", order = order, instruction = "处理食材", duration = 60,
        remaining = 60, active = true, equipment = "", reminder = "", state = "NOT_STARTED", version = 0,
        startedAt = "", start = start, end = end, menuItemId = item,
    )

    @Test
    fun identicalDishNamesKeepSeparateMenuItemTracks() {
        val tracks = scheduleTracks(listOf(task(1, 100, 0, 60), task(2, 200, 0, 60)))
        assertEquals(2, tracks.size)
        assertEquals(setOf("menu-100", "menu-200"), tracks.map { it.identity }.toSet())
    }

    @Test
    fun overlappingStepsWithinOneDishDoNotCoverEachOther() {
        val track = scheduleTracks(listOf(task(1, 100, 0, 120), task(2, 100, 60, 180, 2), task(3, 100, 120, 150, 3))).single()
        assertEquals(2, track.rows)
        assertNotEquals(track.slots.getValue(1), track.slots.getValue(2))
        assertEquals(track.slots.getValue(1), track.slots.getValue(3))
    }

    @Test
    fun oldResponsesWithoutIdentityNeverJoinByDisplayName() {
        val tracks = scheduleTracks(listOf(task(1, null, 0, 60), task(2, null, 60, 120, 2)))
        assertEquals(listOf("task-1", "task-2"), tracks.map { it.identity })
    }

    @Test
    fun incompleteOrReversedTimesAreNotInventedOnTheAxis() {
        val tracks = scheduleTracks(listOf(task(1, 100, null, null), task(2, 100, 60, 30), task(3, 100, -1, 10), task(4, 100, 0, 60)))
        assertEquals(listOf(4L), tracks.single().tasks.map { it.id })
    }
}
