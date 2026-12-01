package com.diego.stepsapp

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StepStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun reopen() = StepStore.forTest(context, CoroutineScope(Dispatchers.Unconfined))
    private val store = reopen()
    private var time = 0L
    private suspend fun sample(value: Long, day: LocalDate = LocalDate.now()) {
        time += 600_000
        store.applySensorSample(value, time, day, deliveredElapsedMillis = time)
    }
    private fun setBootCount(n: Int) {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, n)
    }

    @Before fun reset() = runBlocking {
        store.clearAll()
        time = 0L
        setBootCount(7)
    }

    @Test fun firstSampleIsBaselineOnly() = runBlocking {
        sample(250000)
        assertEquals(0L, store.snapshot.first().todaySteps)
    }

    @Test fun samplesAccumulateIntoToday() = runBlocking {
        sample(1000)
        sample(1060)
        sample(1100)
        assertEquals(100L, store.snapshot.first().todaySteps)
    }

    @Test fun rebootResetViaBootCountSurvivesStoreReopen() = runBlocking {
        sample(1000)
        sample(1200)
        setBootCount(8)
        reopen().applySensorSample(50, 60_000, deliveredElapsedMillis = 60_000)
        assertEquals(250L, store.snapshot.first().todaySteps)
    }

    @Test fun dayKeysPersistIndependentlyThroughBatchedMidnightDelivery() = runBlocking {
        val yesterday = LocalDate.now().minusDays(1)
        sample(1000, yesterday)
        sample(1500, yesterday)
        sample(1510)
        val snap = store.snapshot.first()
        assertEquals(500L, snap.dayTotals[yesterday])
        assertEquals(10L, snap.todaySteps)
        assertEquals(DEFAULT_GOAL, snap.goal)
    }

    @Test fun delayedEventUsesItsOccurrenceDateNotDeliveryDate() {
        val today = LocalDate.now()
        val wall = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 60_000
        assertEquals(today.minusDays(1), StepStore.sampleDay(1_000, 121_000, wall))
        assertEquals(today, StepStore.sampleDay(121_000, 121_000, wall))
    }

    @Test fun goalRoundTrips() = runBlocking {
        store.setGoal(10000)
        assertEquals(10000, store.snapshot.first().goal)
    }

    @Test fun demoSeedFillsHistory() = runBlocking {
        store.seedDemoDataNow()
        val snap = store.snapshot.first()
        assertEquals(4830L, snap.todaySteps)
        assertEquals(14, snap.dayTotals.size)
    }

    @Test fun firstRealSampleAfterSeedRebaselinesToday() = runBlocking {
        store.seedDemoDataNow()
        sample(30)
        assertEquals(0L, store.snapshot.first().todaySteps)
    }

    @Test fun bootCompletedWithoutRebootDoesNotRecount() = runBlocking {
        sample(1000)
        sample(1077)
        StepBootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        sample(1077)
        assertEquals(77L, store.snapshot.first().todaySteps)
    }

    @Test fun rebootIsCountedOnceAcrossSamples() = runBlocking {
        sample(1000)
        setBootCount(8)
        store.applySensorSample(100, 30_000, deliveredElapsedMillis = 30_000)
        store.applySensorSample(150, 40_000, deliveredElapsedMillis = 40_000)
        assertEquals(150L, store.snapshot.first().todaySteps)
    }

    // BOOT_COUNT moved but the clock and counter kept going: same boot, plain delta.
    @Test fun bootCountChangeWithoutClockRestartCountsOnlyNewSteps() = runBlocking {
        sample(200_000)
        setBootCount(8)
        sample(200_030)
        sample(200_050)
        assertEquals(50L, store.snapshot.first().todaySteps)
    }

    // Audit repro (F1): went red on 2a2660e, the earlier day was overwritten with 50.
    @Test fun backwardDayDoesNotOverwriteThatDaysHistory() = runBlocking {
        val d1 = LocalDate.now().minusDays(1)
        val d2 = LocalDate.now()
        store.applySensorSample(1000, 1_000_000, d1)
        store.applySensorSample(9000, 3_000_000, d1) // 8000 on d1
        store.applySensorSample(9100, 3_100_000, d2) // 100 on d2
        store.applySensorSample(9150, 3_200_000, d1) // clock/zone goes back: +50 on d1
        val totals = store.snapshot.first().dayTotals
        assertEquals("d1 history must keep its 8000 and add 50", 8050L, totals[d1])
        assertEquals(100L, totals[d2])
    }

    // Real values read off the phone running the 2026-10-04 build.
    @Test fun poisonedHistoryIsDroppedOnceAndTodayRebaselines() = runBlocking {
        fun day(d: String) = longPreferencesKey("day_$d")
        val phone = mutablePreferencesOf(
            day("2026-10-17") to 101_874_744L,
            day("2026-11-15") to 198_819L,
            day("2026-11-23") to 1_781_277L,
            day("2026-11-01") to 7_500L, // synthetic plausible day: must survive
            booleanPreferencesKey("has_baseline") to true,
            longPreferencesKey("last_sensor_value") to 29_109L,
            stringPreferencesKey("current_day") to "2026-11-23",
            longPreferencesKey("current_day_steps") to 1_781_277L,
            intPreferencesKey("boot_count") to 29,
            intPreferencesKey("goal") to 8000,
        )
        val cleanup = StepStore.poisonedHistoryCleanup
        assertTrue(cleanup.shouldMigrate(phone))
        val cleaned = cleanup.migrate(phone)
        assertNull(cleaned[day("2026-10-17")])
        assertNull(cleaned[day("2026-11-15")])
        assertNull(cleaned[day("2026-11-23")])
        assertEquals(7_500L, cleaned[day("2026-11-01")])
        assertEquals(0L, cleaned[longPreferencesKey("current_day_steps")])
        assertEquals(false, cleaned[booleanPreferencesKey("has_baseline")])
        assertEquals(8000, cleaned[intPreferencesKey("goal")])
        assertFalse("runs once", cleanup.shouldMigrate(cleaned))
    }

    @Test fun cleanupLeavesAPlausibleTodayAlone() = runBlocking {
        val healthy = mutablePreferencesOf(
            booleanPreferencesKey("has_baseline") to true,
            longPreferencesKey("current_day_steps") to MAX_PLAUSIBLE_DAY_STEPS,
            longPreferencesKey("last_sample_elapsed_ms") to 5_000L,
        )
        val cleaned = StepStore.poisonedHistoryCleanup.migrate(healthy)
        assertEquals(true, cleaned[booleanPreferencesKey("has_baseline")])
        assertEquals(MAX_PLAUSIBLE_DAY_STEPS, cleaned[longPreferencesKey("current_day_steps")])
        assertEquals(5_000L, cleaned[longPreferencesKey("last_sample_elapsed_ms")])
    }

    @Test fun temporarilyUnavailableBootCountDoesNotResetCounter() = runBlocking {
        sample(249900)
        setBootCount(-1)
        sample(249950)
        setBootCount(7)
        sample(249960)
        assertEquals(60L, store.snapshot.first().todaySteps)
    }

    @Test fun staleLowerSampleAndReopenCannotReapplyLifetimeCounter() = runBlocking {
        sample(249900)
        sample(249950)
        reopen().applySensorSample(249940, time - 1_000)
        sample(249960)
        assertEquals(60L, store.snapshot.first().todaySteps)
        assertTrue(ShadowLog.getLogsForTag("LightSteps").any { it.msg.contains("stale_timestamp") })
    }

    @Test fun duplicateServiceDeliveriesAreIdempotent() = runBlocking {
        sample(249900)
        sample(249950)
        reopen().applySensorSample(249950, time)
        sample(249950)
        sample(249960)
        assertEquals(60L, store.snapshot.first().todaySteps)
    }

    @Test fun spikeIsLoggedAndNextSampleCanRecover() = runBlocking {
        sample(1000)
        store.applySensorSample(251000, time + 1000)
        store.applySensorSample(251010, time + 11_000)
        assertEquals(10L, store.snapshot.first().todaySteps)
        assertTrue(ShadowLog.getLogsForTag("LightSteps").any { it.msg.contains("implausible_delta") })
    }

    @Test fun resetTodayPreservesHistoryGoalAndRejectsAlreadyQueuedSteps() = runBlocking {
        store.seedDemoDataNow()
        store.setGoal(10000)
        sample(249900)
        sample(249950)
        store.resetToday(elapsedMillis = time + 1000)
        // Read before the reset, folded after it: stale, not a clock restart.
        store.applySensorSample(249960, time + 500, deliveredElapsedMillis = time + 600)
        assertEquals(0L, store.snapshot.first().todaySteps)
        store.applySensorSample(249970, time + 2000) // establish a post-reset baseline
        store.applySensorSample(249980, time + 12_000)
        val snap = store.snapshot.first()
        assertEquals(10L, snap.todaySteps)
        assertEquals(14, snap.dayTotals.size)
        assertEquals(10000, snap.goal)
        assertEquals(10L, reopen().snapshot.first().todaySteps)
    }

    @Test fun resetWithUnavailableBootIdentityDoesNotRetainAnOldBoot() = runBlocking {
        sample(249900)
        setBootCount(-1)
        store.resetToday(elapsedMillis = time + 1000)
        sample(249950) // post-reset baseline while boot identity is still unknown
        setBootCount(8)
        sample(249960)
        assertEquals(10L, store.snapshot.first().todaySteps)
    }

    @Test fun callbackQueuePreservesOrderAndRejectsStaleEvents() = runBlocking {
        // Exercise the actual listener-facing ingestion seam, not just direct edits.
        val now = SystemClock.elapsedRealtime()
        store.onSensorSample(249900, now)
        store.onSensorSample(249950, now + 60_000)
        store.onSensorSample(249940, now + 50_000)
        store.onSensorSample(249960, now + 70_000)
        val snap = withTimeout(5000) { store.snapshot.first { it.dayTotals.values.sum() == 60L } }
        assertEquals(60L, snap.dayTotals.values.sum())
    }
}
