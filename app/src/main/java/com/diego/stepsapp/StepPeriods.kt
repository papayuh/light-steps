package com.diego.stepsapp

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToLong

/** Week and month views over the stored per-day totals; no other data is read. */
enum class Span { Week, Month }

data class Period(val span: Span, val start: LocalDate, val end: LocalDate) {
    val days: List<LocalDate>
        get() = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.toList()

    operator fun contains(day: LocalDate) = !day.isBefore(start) && !day.isAfter(end)
}

fun periodContaining(day: LocalDate, span: Span, firstDayOfWeek: DayOfWeek): Period = when (span) {
    Span.Week -> day.with(TemporalAdjusters.previousOrSame(firstDayOfWeek)).let { Period(span, it, it.plusDays(6)) }
    Span.Month -> Period(span, day.withDayOfMonth(1), day.withDayOfMonth(day.lengthOfMonth()))
}

/**
 * Every period from the one holding the first recorded day through the one
 * holding today, oldest first. Never empty: with no history it is just the
 * current period, so navigation cannot wander into time with no data.
 */
fun periodsThrough(firstRecorded: LocalDate?, today: LocalDate, span: Span, firstDayOfWeek: DayOfWeek): List<Period> {
    val current = periodContaining(today, span, firstDayOfWeek)
    if (firstRecorded == null || !firstRecorded.isBefore(current.start)) return listOf(current)
    return generateSequence(periodContaining(firstRecorded, span, firstDayOfWeek)) {
        periodContaining(it.end.plusDays(1), span, firstDayOfWeek)
    }.takeWhile { !it.start.isAfter(current.start) }.toList()
}

data class PeriodStats(
    /** Days in the period from the first recorded day through today; a missing key reads as 0. */
    val trackedDays: List<LocalDate>,
    val total: Long,
    /** Mean over tracked days before today, so a half-finished today never drags it down. */
    val average: Long?,
    val averageDays: Int,
    val bestDay: LocalDate?,
    val bestSteps: Long,
    val goalDays: Int,
)

fun periodStats(
    period: Period,
    totals: Map<LocalDate, Long>,
    today: LocalDate,
    firstRecorded: LocalDate?,
    goal: Int,
): PeriodStats {
    val tracked = if (firstRecorded == null) {
        emptyList()
    } else {
        period.days.filter { !it.isBefore(firstRecorded) && !it.isAfter(today) }
    }
    val steps = { day: LocalDate -> totals[day] ?: 0L }
    val complete = tracked.filter { it.isBefore(today) }
    // Ties go to the later day: the most recent time you hit that number.
    val best = tracked.filter { steps(it) > 0 }.maxWithOrNull(compareBy<LocalDate>({ steps(it) }, { it }))
    return PeriodStats(
        trackedDays = tracked,
        total = tracked.sumOf(steps),
        average = if (complete.isEmpty()) null else (complete.sumOf(steps).toDouble() / complete.size).roundToLong(),
        averageDays = complete.size,
        bestDay = best,
        bestSteps = best?.let(steps) ?: 0L,
        goalDays = if (goal > 0) tracked.count { steps(it) >= goal } else 0,
    )
}

private val MONTH_DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
private val MONTH_NAME = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** "this week", "last week", "nov 9 – 15"; "this month", "october", "october 2025". */
fun periodTitle(period: Period, today: LocalDate, firstDayOfWeek: DayOfWeek): String {
    val current = periodContaining(today, period.span, firstDayOfWeek)
    val previous = periodContaining(current.start.minusDays(1), period.span, firstDayOfWeek)
    return when {
        period == current -> if (period.span == Span.Week) "this week" else "this month"
        period == previous && period.span == Span.Week -> "last week"
        period.span == Span.Month ->
            (if (period.start.year == today.year) MONTH_NAME else MONTH_YEAR).format(period.start).lowercase()
        else -> periodRange(period, today)
    }
}

/** Mono subtitle: the exact dates, "nov 22 – 28", "oct 26 – nov 1", "dec 28, 2025 – jan 3". */
fun periodRange(period: Period, today: LocalDate): String {
    val start = MONTH_DAY.format(period.start).lowercase()
    val end = if (period.end.month == period.start.month) {
        period.end.dayOfMonth.toString()
    } else {
        MONTH_DAY.format(period.end).lowercase()
    }
    val startYear = if (period.start.year != period.end.year || period.start.year != today.year) ", ${period.start.year}" else ""
    return "$start$startYear – $end"
}
