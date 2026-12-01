package com.diego.stepsapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SUNDAY
import java.time.LocalDate

class StepPeriodsTest {
    private val today = LocalDate.of(2026, 11, 25) // a wednesday

    @Test fun weekStartsOnLocaleFirstDay() {
        assertEquals(LocalDate.of(2026, 11, 22), periodContaining(today, Span.Week, SUNDAY).start)
        assertEquals(LocalDate.of(2026, 11, 23), periodContaining(today, Span.Week, MONDAY).start)
        assertEquals(LocalDate.of(2026, 11, 30), periodContaining(today, Span.Month, SUNDAY).end)
    }

    @Test fun navigationStopsAtFirstRecordedPeriod() {
        assertEquals(1, periodsThrough(null, today, Span.Week, SUNDAY).size)
        assertEquals(1, periodsThrough(today.minusDays(1), today, Span.Week, SUNDAY).size)
        val weeks = periodsThrough(LocalDate.of(2026, 11, 1), today, Span.Week, SUNDAY)
        assertEquals(LocalDate.of(2026, 11, 1), weeks.first().start)
        assertEquals(4, weeks.size)
        assertEquals(3, periodsThrough(LocalDate.of(2026, 9, 30), today, Span.Month, SUNDAY).size)
    }

    @Test fun sparseHistoryAveragesOnlyFinishedTrackedDays() {
        val week = periodContaining(today, Span.Week, SUNDAY)
        // Tracking began yesterday; today is half done.
        val stats = periodStats(week, mapOf(today.minusDays(1) to 9000L, today to 2000L), today, today.minusDays(1), 8000)
        assertEquals(listOf(today.minusDays(1), today), stats.trackedDays)
        assertEquals(9000L, stats.average)
        assertEquals(1, stats.averageDays)
        assertEquals(11000L, stats.total)
        assertEquals(today.minusDays(1), stats.bestDay)
        assertEquals(1, stats.goalDays)
    }

    @Test fun missingDayAfterTrackingStartedCountsAsZero() {
        val week = periodContaining(today, Span.Week, SUNDAY)
        val first = week.start
        val stats = periodStats(week, mapOf(first to 6000L), today, first, 8000)
        assertEquals(2000L, stats.average) // sun 6000, mon 0, tue 0
        assertEquals(3, stats.averageDays)
    }

    @Test fun onlyTodayHasNoAverageAndNoHistoryHasNothing() {
        val week = periodContaining(today, Span.Week, SUNDAY)
        assertNull(periodStats(week, mapOf(today to 10L), today, today, 8000).average)
        val empty = periodStats(week, emptyMap(), today, null, 8000)
        assertEquals(0, empty.trackedDays.size)
        assertNull(empty.bestDay)
    }

    @Test fun bestTieGoesToLaterDay() {
        val week = periodContaining(today, Span.Week, SUNDAY)
        val stats = periodStats(week, mapOf(week.start to 5000L, week.start.plusDays(1) to 5000L), today, week.start, 8000)
        assertEquals(week.start.plusDays(1), stats.bestDay)
    }

    @Test fun titles() {
        val week = periodContaining(today, Span.Week, SUNDAY)
        assertEquals("this week", periodTitle(week, today, SUNDAY))
        assertEquals("last week", periodTitle(periodContaining(today.minusDays(7), Span.Week, SUNDAY), today, SUNDAY))
        assertEquals("nov 8 – 14", periodTitle(periodContaining(today.minusDays(14), Span.Week, SUNDAY), today, SUNDAY))
        assertEquals("oct 25 – 31", periodRange(periodContaining(LocalDate.of(2026, 10, 27), Span.Week, SUNDAY), today))
        assertEquals("nov 29 – dec 5", periodRange(periodContaining(LocalDate.of(2026, 12, 1), Span.Week, SUNDAY), today))
        assertEquals("dec 27, 2026 – jan 2", periodRange(periodContaining(LocalDate.of(2027, 1, 1), Span.Week, SUNDAY), today))
        assertEquals("october", periodTitle(periodContaining(LocalDate.of(2026, 10, 3), Span.Month, SUNDAY), today, SUNDAY))
        assertEquals("december 2025", periodTitle(periodContaining(LocalDate.of(2025, 12, 3), Span.Month, SUNDAY), today, SUNDAY))
        assertEquals("this month", periodTitle(periodContaining(today, Span.Month, SUNDAY), today, SUNDAY))
    }
}
