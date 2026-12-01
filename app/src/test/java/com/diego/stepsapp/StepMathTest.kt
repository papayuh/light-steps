package com.diego.stepsapp

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM regression coverage: lifetime counters must never become daily deltas. */
class StepMathTest {
    private val mon = LocalDate.of(2025, 1, 6)
    private val tue = mon.plusDays(1)

    private val dayMs = 24L * 60 * 60 * 1000

    private fun fold(state: StepCounterState, value: Long, day: LocalDate = mon,
                     time: Long = (state.lastSampleElapsedMillis ?: 0L) + 600_000L, delivered: Long? = null) =
        foldSample(state, StepSample(value, day, time, delivered))

    @Test fun firstSampleEstablishesBaselineWithoutCountingHistory() {
        val result = fold(StepCounterState(), 249900)
        assertTrue(result.state.hasBaseline)
        assertEquals(0L, result.added)
        assertEquals(249900L, result.state.lastSensorValue)
    }

    @Test fun monotonicSamplesAccumulateOnTheSameDay() {
        var state = fold(StepCounterState(), 1000).state
        state = fold(state, 1050).state
        state = fold(state, 1100).state
        assertEquals(100L, state.currentDaySteps)
    }

    @Test fun dayRolloverStartsTheNewDayFromTheSampleDelta() {
        var state = fold(StepCounterState(), 1000).state
        state = fold(state, 2000).state
        val result = fold(state, 2010, tue)
        assertTrue(result.dayChanged)
        assertEquals(10L, result.state.currentDaySteps)
    }

    @Test fun confirmedRebootCountsFreshStepsBelowOldValue() {
        var state = fold(StepCounterState(), 5000).state
        state = fold(state, 6000).state
        val result = fold(state.copy(sensorResetPending = true), 250, time = 100_000, delivered = 100_000)
        assertEquals(1250L, result.state.currentDaySteps)
        assertFalse(result.state.sensorResetPending)
    }

    @Test fun confirmedRebootCountsFreshStepsAboveOldValue() {
        var state = fold(StepCounterState(), 5000, time = 10 * dayMs).state
        state = fold(state, 6000).state
        val result = fold(state.copy(sensorResetPending = true), 7000, time = 3_600_000, delivered = 3_600_000)
        assertEquals(8000L, result.state.currentDaySteps)
        assertFalse(result.state.sensorResetPending)
    }

    @Test fun rebootAcrossMidnightAttributesPostBootStepsToTheNewDay() {
        val state = fold(StepCounterState(), 6000).state.copy(sensorResetPending = true)
        val result = fold(state, 800, tue, time = 300_000, delivered = 300_000)
        assertTrue(result.dayChanged)
        assertEquals(800L, result.state.currentDaySteps)
    }

    @Test fun processDeathAcrossMidnightWithoutRebootAttributesWindowToNewDay() {
        var state = fold(StepCounterState(), 5000).state
        state = fold(state, 6000).state
        assertEquals(100L, fold(state, 6100, tue).state.currentDaySteps)
    }

    // This went red on the original production fold: expected 60, got 250010.
    @Test fun delayedSameBootSampleDoesNotAddLifetimeCounterToToday() {
        var state = fold(StepCounterState(), 249900).state
        state = fold(state, 249950).state
        state = fold(state, 249940).state
        state = fold(state, 249960).state
        assertEquals(60L, state.currentDaySteps)
    }

    @Test fun olderTimestampCannotRollBackDayOrHighWaterMark() {
        val state = fold(StepCounterState(), 249950, tue, time = 100_000).state
        val stale = fold(state, 249940, mon, time = 99_000)
        assertEquals(state, stale.state)
        assertEquals("stale_timestamp", stale.rejection)
    }

    @Test fun duplicateCallbacksNeverCountTwice() {
        var state = fold(StepCounterState(), 249900).state
        val sample = StepSample(249950, mon, 1_200_000)
        state = foldSample(state, sample).state
        state = foldSample(state, sample).state
        assertEquals(50L, state.currentDaySteps)
        assertEquals(0L, fold(state, 249950).added)
    }

    @Test fun implausibleMonotonicJumpIsRejectedAndRebaselined() {
        val state = fold(StepCounterState(), 1000, time = 100_000).state
        val spike = fold(state, 251000, time = 101_000)
        assertEquals(0L, spike.added)
        assertEquals("implausible_delta", spike.rejection)
        assertEquals(251000L, spike.state.lastSensorValue)
        assertEquals(10L, fold(spike.state, 251010, time = 111_000).added)
    }

    // BOOT_COUNT changed and the counter dipped, but the clock never restarted:
    // the credit is bounded by time since the last sample, not time since boot.
    @Test fun falseRebootCannotAddWholeNonResetCounterInSeconds() {
        val state = fold(StepCounterState(), 249900, time = 5 * dayMs).state.copy(sensorResetPending = true)
        val result = fold(state, 249000, time = 5 * dayMs + 10_000, delivered = 5 * dayMs + 10_000)
        assertEquals(0L, result.added)
        assertEquals("implausible_delta", result.rejection)
        assertFalse(result.state.sensorResetPending)
    }

    @Test fun longHardwareBatchAllowsNormalWalking() {
        val state = fold(StepCounterState(), 1000).state
        assertEquals(1800L, fold(state, 2800, time = state.lastSampleElapsedMillis!! + 900_000).added)
    }

    @Test fun upgradeWithoutTimestampPreservesTodayAndBaselinesOnce() {
        val legacy = StepCounterState(true, 1000, mon, 123L)
        val result = fold(legacy, 250000)
        assertEquals(123L, result.state.currentDaySteps)
        assertEquals(0L, result.added)
        assertEquals(10L, fold(result.state, 250010).added)
    }

    @Test fun unknownBootIdentityIncludingLegacyMinusOneNeverFlagsReboot() {
        assertFalse(bootCountChanged(-1, 7))
        assertFalse(bootCountChanged(7, -1))
        assertFalse(bootCountChanged(null, 7))
        assertFalse(bootCountChanged(7, null))
        assertFalse(bootCountChanged(7, 7))
        assertTrue(bootCountChanged(7, 8))
    }

    // Audit repro (F2b): went red on 2a2660e with 200030.
    @Test fun bootCountChangeWithoutCounterResetDoesNotCreditLifetimeCounter() {
        val day = LocalDate.of(2026, 1, 5)
        var s = foldSample(StepCounterState(), StepSample(200_000, day, 5 * dayMs)).state
        s = foldSample(s, StepSample(200_010, day, 5 * dayMs + 10_000)).state
        val r = foldSample(s.copy(sensorResetPending = true), StepSample(200_030, day, 5 * dayMs + 20_000))
        assertEquals("only the 20 new steps", 20L, r.added)
    }

    // Audit repro (F2a): went red on 2a2660e, stuck at 100 with stale_timestamp.
    // BOOT_COUNT is unknown; the delivery clock going backwards proves the reboot.
    @Test fun rebootWithUnknownBootCountStillCountsAfterwards() {
        val day = LocalDate.of(2026, 1, 5)
        var s = foldSample(StepCounterState(), StepSample(50_000, day, 10 * dayMs, 10 * dayMs)).state
        s = foldSample(s, StepSample(50_100, day, 10 * dayMs + 60_000, 10 * dayMs + 60_000)).state
        s = foldSample(s, StepSample(40, day, 120_000, 120_000)).state
        val r = foldSample(s, StepSample(540, day, 420_000, 420_000))
        assertEquals("100 before, 40 + 500 after: rejection=${r.rejection}", 640L, r.state.currentDaySteps)
    }

    // A callback queued before the previous delivery is stale, never a reboot,
    // even though its event time is far behind.
    @Test fun staleCallbackDeliveredLaterIsNotAReboot() {
        val state = fold(StepCounterState(), 249900, time = 5 * dayMs, delivered = 5 * dayMs + 1_000).state
        val stale = fold(state, 249800, time = 5 * dayMs - 60_000, delivered = 5 * dayMs + 2_000)
        assertEquals("stale_timestamp", stale.rejection)
        assertEquals(state, stale.state)
    }

    // The clock-restart signal must not be spendable on a lifetime counter either:
    // after a real reboot the counter can't exceed 5 steps/s since boot.
    @Test fun realRebootStillRateGuardedSinceBoot() {
        val state = fold(StepCounterState(), 900_000, time = 30 * dayMs, delivered = 30 * dayMs).state
        val r = fold(state, 200_000, time = 60_000, delivered = 60_000)
        assertEquals(0L, r.added)
        assertEquals("implausible_delta", r.rejection)
    }

    @Test fun invalidSamplesDoNotPoisonBaseline() {
        val state = fold(StepCounterState(), 1000).state
        assertEquals(state, fold(state, -1).state)
        assertEquals(state, fold(state, 1001, time = -1).state)
        assertEquals("invalid_sample", fold(state, -1).rejection)
    }
}
