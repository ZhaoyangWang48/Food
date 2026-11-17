package com.yanxu.android.ui.meal

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class MealArrangementDefaultsTest {
    @Test
    fun todayUsesUsualDinnerTimeWhenStillAhead() {
        val now = LocalDateTime.parse("2026-11-09T12:25")
        assertEquals(LocalDateTime.parse("2026-11-09T18:30"), mealDayTime(MealDay.TODAY, now))
    }

    @Test
    fun todayOffersLaterTimeAfterDinner() {
        val now = LocalDateTime.parse("2026-11-09T20:25:18")
        assertEquals(LocalDateTime.parse("2026-11-09T20:55"), mealDayTime(MealDay.TODAY, now))
    }

    @Test
    fun todayRollsToTomorrowIfLate() {
        val now = LocalDateTime.parse("2026-11-09T23:45")
        assertEquals(LocalDateTime.parse("2026-11-10T18:30"), mealDayTime(MealDay.TODAY, now))
        assertEquals(LocalDateTime.parse("2026-11-10T18:30"), mealDayTime(MealDay.TOMORROW, now))
    }

    @Test
    fun weekendUsesSaturdayAfterWeekdayAndSundayAfterLateSaturday() {
        val friday = LocalDateTime.parse("2026-11-13T23:45")
        val saturday = LocalDateTime.parse("2026-11-14T23:45")
        assertEquals(LocalDateTime.parse("2026-11-14T18:30"), mealDayTime(MealDay.WEEKEND, friday))
        assertEquals(LocalDateTime.parse("2026-11-15T18:30"), mealDayTime(MealDay.WEEKEND, saturday))
    }

    @Test
    fun weekendKeepsSundayBeforeDinnerAndMovesLateSundayToNextSaturday() {
        val sunday = LocalDateTime.parse("2026-11-15T12:00")
        val lateSunday = LocalDateTime.parse("2026-11-15T23:45")
        assertEquals(LocalDateTime.parse("2026-11-15T18:30"), mealDayTime(MealDay.WEEKEND, sunday))
        assertEquals(LocalDateTime.parse("2026-11-21T18:30"), mealDayTime(MealDay.WEEKEND, lateSunday))
    }
}
