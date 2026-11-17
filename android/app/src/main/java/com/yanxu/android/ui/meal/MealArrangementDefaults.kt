package com.yanxu.android.ui.meal

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

internal enum class MealDay(val label: String) {
    TODAY("今天"),
    TOMORROW("明天"),
    WEEKEND("周末"),
}

private val dinnerTime = LocalTime.of(18, 30)

/** Offer a usable time even after today's usual dinner hour. */
internal fun mealDayTime(day: MealDay, now: LocalDateTime): LocalDateTime {
    val today = now.toLocalDate()
    val soon = now.plusMinutes(30).withSecond(0).withNano(0)
    val requested = when (day) {
        MealDay.TODAY -> today
        MealDay.TOMORROW -> today.plusDays(1)
        MealDay.WEEKEND -> when (today.dayOfWeek) {
            DayOfWeek.SATURDAY, DayOfWeek.SUNDAY -> today
            else -> today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))
        }
    }
    val dinner = requested.atTime(dinnerTime)
    if (dinner.isAfter(now)) return dinner
    if (soon.toLocalDate() == requested) return soon
    val next = today.plusDays(1)
    val nextDay = if (day != MealDay.WEEKEND || next.dayOfWeek == DayOfWeek.SUNDAY) next
    else next.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
    return nextDay.atTime(dinnerTime)
}
