package com.diego.stepsapp

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

/**
 * Adversarial tests. The "BUG" sections reproduced real defects (now fixed);
 * the "HELD UP" section documents attacks that did not break it.
 */
@RunWith(RobolectricTestRunner::class)
// Same shadow set as StepCounterServiceTest: Robolectric shares one sandbox per SDK here,
// and a different shadow set in it breaks that test's RecordingSensorManager cast.
@Config(sdk = [35], shadows = [RecordingSensorManager::class])
class BreakLogicTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun reopen() = StepStore.forTest(context, CoroutineScope(Dispatchers.Unconfined))
    private val store = reopen()
    private val today: LocalDate = LocalDate.now()
    private val minute = 60_000L
    private val hour = 60 * minute

    /** Wall-clock epoch of the boot that the next [at] calls belong to. */
    private var bootEpoch = 1_800_000_000_000L

    /** A sample exactly as the service would hand it over: event == delivery unless stated. */
    private suspend fun at(uptime: Long, counter: Long, day: LocalDate = today, delivered: Long = uptime) =
        store.applySensorSample(counter, uptime, day, deliveredElapsedMillis = delivered, wallMillis = bootEpoch + uptime)

    private fun setBootCount(n: Int) {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, n)
    }

    private fun reboot(downtime: Long, previousUptime: Long) {
        bootEpoch += previousUptime + downtime
        setBootCount(Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0) + 1)
    }

    @Before fun reset() = runBlocking {
        store.clearAll()
        setBootCount(7)
    }

    @After fun restoreClock() {
        clockToday = { LocalDate.now() }
    }

    // ------------------------------------------------------------------
    // BUG: a real reboot is only recognised while the new uptime is still
    // below the previous boot's last delivery uptime. The service is started
    // by BOOT_COMPLETED, which arrives after the first unlock, so a phone that
    // was carried locked for longer than the previous boot lasted hits this.
    // ------------------------------------------------------------------

    /** Counter already above the old boot's value: read as same-boot, old value subtracted. */
    @Test fun bug_rebootFirstSeenAfterOldUptime_higherCounter_undercounts() = runBlocking {
        at(1 * hour, 1000)
        at(3 * hour, 7000)                    // 6000 steps before the reboot
        reboot(downtime = 5 * minute, previousUptime = 3 * hour)
        at(4 * hour, 8000)                    // 8000 steps since boot, first unlock 4 h in
        assertEquals("6000 before + 8000 after the reboot", 14_000L, store.snapshot.first().todaySteps)
    }

    /** Counter below the old value: flagged as reboot, but rate-limited by the gap to the OLD boot's timestamp. */
    @Test fun bug_rebootFirstSeenAfterOldUptime_lowerCounter_dropsPostBootSteps() = runBlocking {
        at(10 * minute, 500)
        at(20 * minute, 1000)                 // 500 steps before the reboot
        reboot(downtime = 30 * minute, previousUptime = 20 * minute)
        at(21 * minute, 900)                  // 900 steps in 21 min of new uptime: plausible
        assertEquals("500 before + 900 after the reboot", 1400L, store.snapshot.first().todaySteps)
    }

    /** Batched post-boot events whose timestamps are below the old boot's last timestamp are "stale". */
    @Test fun bug_rebootBatchWithTimestampsBelowOldUptime_isRejectedAsStale() = runBlocking {
        at(10 * minute, 500)
        at(20 * minute, 1000)                 // 500 steps before the reboot
        reboot(downtime = 30 * minute, previousUptime = 20 * minute)
        at(5 * minute, 200, delivered = 25 * minute)
        at(15 * minute, 600, delivered = 25 * minute)
        at(22 * minute, 900, delivered = 25 * minute)
        assertEquals("500 before + 900 after the reboot", 1400L, store.snapshot.first().todaySteps)
    }

    // ------------------------------------------------------------------
    // BUG: the counter restarting from 0 without a reboot (sensor hub/HAL
    // restart, or a device that zeroes TYPE_STEP_COUNTER when no listener is
    // registered) is rejected forever: nothing is counted until the counter
    // climbs past the old high-water mark, the phone reboots, or the user
    // presses "reset today".
    // ------------------------------------------------------------------
    @Test fun bug_counterRestartWithoutReboot_stopsCountingIndefinitely() {
        val day = LocalDate.of(2026, 3, 3)
        var s = foldSample(StepCounterState(), StepSample(50_000, day, 1 * hour, 1 * hour)).state
        s = foldSample(s, StepSample(50_100, day, 2 * hour, 2 * hour)).state
        // Sensor restarts at 0; the user keeps walking 600 steps every 10 minutes for 3 hours.
        var rejected = 0
        for (i in 1..18) {
            val t = 2 * hour + i * 10 * minute
            val r = foldSample(s, StepSample(i * 600L, day, t, t))
            if (r.rejection != null) rejected++
            s = r.state
        }
        assertTrue(
            "10 800 steps walked after the sensor restarted; counted ${s.currentDaySteps - 100}, rejected $rejected/18 samples",
            s.currentDaySteps > 100L,
        )
    }

    /** A value re-sent with fresh timestamps (e.g. a 0 on each registration) is not a restart. */
    @Test fun ok_repeatedLowValueNeverRebaselines() {
        val day = LocalDate.of(2026, 3, 3)
        var s = foldSample(StepCounterState(), StepSample(50_000, day, 1 * hour, 1 * hour)).state
        s = foldSample(s, StepSample(50_100, day, 2 * hour, 2 * hour)).state
        for (i in 1..6) {
            val t = 2 * hour + i * 30 * minute
            s = foldSample(s, StepSample(0, day, t, t)).state
        }
        // The real counter speaks again five hours later: only its true delta counts.
        val r = foldSample(s, StepSample(50_150, day, 7 * hour, 7 * hour))
        assertEquals(50L, r.added)
        assertEquals(150L, r.state.currentDaySteps)
    }

    /**
     * BOOT_COUNT also changes on a runtime restart, where uptime and the counter
     * keep running. A wall-clock correction at the same time must not pass as a
     * reboot and credit the whole since-boot counter.
     */
    @Test fun ok_softRestartPlusClockChangeIsNotAReboot() = runBlocking {
        val uptime = 72 * hour
        at(uptime, 60_000)
        at(uptime + 10 * minute, 60_100)                  // 100 steps today
        setBootCount(8)                                    // runtime restart: no real reboot
        for (shift in listOf(10 * minute, -10 * minute, 5 * hour)) {
            bootEpoch += shift                             // clock corrected by the user or NTP
            at(uptime + 20 * minute, 60_110)
            assertEquals("clock shift of ${shift / minute} min", 110L, store.snapshot.first().todaySteps)
        }
    }

    // ------------------------------------------------------------------
    // BUG: pruning is relative to the wall clock. One sample taken while the
    // clock is wrong (set ahead by more than a year) erases the whole history.
    // ------------------------------------------------------------------
    @Test fun bug_oneSampleWithClockFarAhead_wipesAllHistory() = runBlocking {
        val yesterday = today.minusDays(1)
        at(1 * hour, 1000, yesterday)
        at(2 * hour, 6000, yesterday)         // 5000 steps of real history
        val wrong = today.plusYears(2)
        clockToday = { wrong }
        at(3 * hour, 6010, wrong)             // one batch arrives while the clock is wrong
        clockToday = { LocalDate.now() }
        at(4 * hour, 6020)                    // clock fixed
        val totals = store.snapshot.first().dayTotals
        assertEquals("history must survive a temporary clock error: $totals", 5000L, totals[yesterday])
    }

    // ------------------------------------------------------------------
    // HELD UP
    // ------------------------------------------------------------------

    @Test fun ok_rebootWithShorterNewUptimeCountsBothSides() = runBlocking {
        at(1 * hour, 1000)
        at(3 * hour, 7000)
        reboot(downtime = 5 * minute, previousUptime = 3 * hour)
        at(30 * minute, 2000)
        at(40 * minute, 2100)
        assertEquals(8100L, store.snapshot.first().todaySteps)
    }

    @Test fun ok_batchedMidnightRolloverAcrossRebootKeepsDaysApart() = runBlocking {
        val yesterday = today.minusDays(1)
        at(1 * hour, 1000, yesterday)
        at(2 * hour, 3000, yesterday)
        reboot(downtime = minute, previousUptime = 2 * hour)
        at(10 * minute, 300, yesterday, delivered = 40 * minute)
        at(30 * minute, 700, today, delivered = 40 * minute)
        val totals = store.snapshot.first().dayTotals
        assertEquals(2300L, totals[yesterday])
        assertEquals(400L, totals[today])
    }

    @Test fun ok_zoneHopBackAndForthNeverLosesOrDoublesSteps() = runBlocking {
        val yesterday = today.minusDays(1)
        at(1 * hour, 1000, yesterday)
        at(2 * hour, 1500, yesterday)
        at(3 * hour, 1600, today)
        at(4 * hour, 1700, yesterday)
        at(5 * hour, 1900, today)
        at(6 * hour, 1950, today)
        val totals = store.snapshot.first().dayTotals
        assertEquals(600L, totals[yesterday])
        assertEquals(350L, totals[today])
        assertEquals(950L, totals.values.sum())
    }

    @Test fun ok_extremeValuesNeverCreditOrCrash() {
        val day = LocalDate.of(2026, 3, 3)
        val base = foldSample(StepCounterState(), StepSample(1000, day, hour, hour)).state
        for (value in listOf(Long.MAX_VALUE, Long.MAX_VALUE - 1, Int.MAX_VALUE.toLong() + 1, -1L, Long.MIN_VALUE)) {
            val r = foldSample(base, StepSample(value, day, hour + minute, hour + minute))
            assertEquals("value=$value", 0L, r.added)
            assertEquals("value=$value", 0L, r.state.currentDaySteps)
        }
        val r = foldSample(base, StepSample(1010, day, Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(10L, r.added)
        assertEquals(20L, maximumPlausibleSteps(Long.MIN_VALUE))
        assertTrue(maximumPlausibleSteps(Long.MAX_VALUE) > 0)
    }

    @Test fun ok_sampleDayFollowsDstTransitionsAndZones() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val zone = ZoneId.of("America/New_York")
            // Fall back: Nov 2 2025 lasts 25 h, so 00:30 on Nov 3 is 25.5 h after Nov 2 began.
            val afterFallBack = ZonedDateTime.of(2025, 11, 3, 0, 30, 0, 0, zone).toInstant().toEpochMilli()
            assertEquals(LocalDate.of(2025, 11, 2), StepStore.sampleDay(0, hour, afterFallBack))
            assertEquals(LocalDate.of(2025, 11, 2), StepStore.sampleDay(0, 25 * hour + 29 * minute, afterFallBack))
            assertEquals(LocalDate.of(2025, 11, 1), StepStore.sampleDay(0, 25 * hour + 31 * minute, afterFallBack))
            // Spring forward (23 h day).
            val afterSpring = ZonedDateTime.of(2026, 3, 9, 0, 30, 0, 0, zone).toInstant().toEpochMilli()
            assertEquals(LocalDate.of(2026, 3, 8), StepStore.sampleDay(0, 23 * hour, afterSpring))
            assertEquals(LocalDate.of(2026, 3, 7), StepStore.sampleDay(0, 24 * hour, afterSpring))
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test fun ok_periodBoundaries() {
        val leap = LocalDate.of(2028, 2, 29)
        assertEquals(Period(Span.Month, LocalDate.of(2028, 2, 1), leap), periodContaining(leap, Span.Month, DayOfWeek.MONDAY))
        assertEquals(29, periodContaining(leap, Span.Month, DayOfWeek.MONDAY).days.size)
        assertEquals(LocalDate.of(2027, 2, 28), periodContaining(LocalDate.of(2027, 2, 10), Span.Month, DayOfWeek.MONDAY).end)
        // Week across the year boundary, for every possible week start.
        val newYear = LocalDate.of(2027, 1, 1)
        for (first in DayOfWeek.values()) {
            val week = periodContaining(newYear, Span.Week, first)
            assertEquals(first, week.start.dayOfWeek)
            assertEquals(7, week.days.size)
            assertTrue(newYear in week)
        }
        // History in the "future" (clock set back) never produces an empty or runaway list.
        val future = periodsThrough(newYear.plusYears(3), newYear, Span.Week, DayOfWeek.SUNDAY)
        assertEquals(1, future.size)
        assertTrue(newYear in future.single())
        val months = periodsThrough(LocalDate.of(2025, 12, 31), newYear, Span.Month, DayOfWeek.MONDAY)
        assertEquals(14, months.size)
        assertEquals("december 2025", periodTitle(months.first(), newYear, DayOfWeek.MONDAY))
        assertEquals("this month", periodTitle(months.last(), newYear, DayOfWeek.MONDAY))
    }

    @Test fun ok_periodStatsWithAbsurdGoalsAndValues() {
        val monday = LocalDate.of(2026, 11, 23)
        val week = periodContaining(monday, Span.Week, DayOfWeek.MONDAY)
        val totals = mapOf(monday to Long.MAX_VALUE / 4, monday.plusDays(1) to -50L, monday.plusDays(2) to 0L)
        for (goal in listOf(0, -1, Int.MIN_VALUE, Int.MAX_VALUE)) {
            val stats = periodStats(week, totals, monday.plusDays(2), monday, goal)
            assertEquals(monday, stats.bestDay)
            assertEquals(if (goal == Int.MAX_VALUE) 1 else 0, stats.goalDays)
            assertEquals(3, stats.trackedDays.size)
        }
        // Today before the first recorded day (clock set back): nothing tracked, nothing thrown.
        val stats = periodStats(week, totals, monday.minusDays(30), monday, 8000)
        assertTrue(stats.trackedDays.isEmpty())
        assertNull(stats.average)
    }

    @Test fun ok_goalIsStoredUnvalidatedButWidgetSurvivesIt() = runBlocking {
        for (goal in listOf(0, -8000, Int.MAX_VALUE)) {
            store.setGoal(goal)
            assertEquals(goal, store.snapshot.first().goal)
        }
        val frame = FrameLayout(context)
        fun goalLine(steps: Long, goal: Int) =
            StepsWidget.views(context, steps, goal).apply(context, frame).findViewById<TextView>(R.id.widget_goal).text.toString()
        assertEquals("0% · 8,000 to go", goalLine(0, 8000))          // widget with no data
        assertEquals("no daily goal", goalLine(500, 0))
        assertEquals("no daily goal", goalLine(500, -8000))
        assertEquals("goal reached", goalLine(Long.MAX_VALUE, Int.MAX_VALUE))
        assertEquals("99% · 1 to go", goalLine(7999, 8000))
        assertEquals("0% · 8,100 to go", goalLine(-100, 8000))       // corrupt negative total: odd but no crash
    }

    @Test fun ok_bootReceiverWithoutPermissionOrSensorStartsNothing() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        StepBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(shadowOf(app).nextStartedService)
        shadowOf(app).grantPermissions(android.Manifest.permission.ACTIVITY_RECOGNITION)
        StepBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED)) // permission but no sensor
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun ok_concurrentCallbacksResetAndGoalChangesStayConsistent() = runBlocking {
        val base = android.os.SystemClock.elapsedRealtime() + hour
        val threads = (0 until 4).map { n ->
            Thread {
                runBlocking {
                    repeat(25) { i ->
                        when (n) {
                            0 -> store.onSensorSample(10_000L + i, base + i * 1000L)
                            1 -> store.setGoal(4000 + i)
                            2 -> store.snapshot.first()
                            else -> if (i == 24) store.resetToday(elapsedMillis = base - 1)
                        }
                    }
                }
            }.also { it.start() }
        }
        threads.forEach { it.join() }
        // After the dust settles: a strictly newer pair of samples counts exactly its delta on top
        // of whatever survived the reset race (0 if the reset landed last, 100 if it landed first).
        store.onSensorSample(10_100, base + 2 * hour)
        store.onSensorSample(10_107, base + 2 * hour + minute)
        val snap = withTimeout(5000) { store.snapshot.first { it.goal == 4024 && it.todaySteps >= 7L } }
        assertTrue("today=${snap.todaySteps}", snap.todaySteps in 7L..107L)
        kotlinx.coroutines.delay(600)
        assertEquals(snap.todaySteps, store.snapshot.first().todaySteps)
    }
}
