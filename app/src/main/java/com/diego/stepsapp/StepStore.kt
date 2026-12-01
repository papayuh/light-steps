package com.diego.stepsapp

import android.content.Context
import android.provider.Settings
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataMigration
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException

private val Context.stepsDataStore by preferencesDataStore(
    name = "steps",
    // An unreadable file would otherwise fail every write forever; start over instead.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    produceMigrations = { listOf(StepStore.poisonedHistoryCleanup) },
)

const val DEFAULT_GOAL = 8000
private const val DAYS_KEPT = 366

/** Allowance for clock-sync jitter when comparing boot wall-times. */
private const val BOOT_EPOCH_TOLERANCE_MS = 2 * 60_000L

/** No human walks this far in a day; a larger stored total is corrupt, not data. */
internal const val MAX_PLAUSIBLE_DAY_STEPS = 100_000L

/** The date the app treats as today. Test seam: screenshot tests pin it; the app never reassigns it. */
internal var clockToday: () -> LocalDate = { LocalDate.now() }

/** Wall clock for the demo seed. Test seam, pinned alongside [clockToday]. */
internal var clockMillis: () -> Long = System::currentTimeMillis

/** Day-total map for the UI, today included, ascending by date. */
data class StepsSnapshot(
    val goal: Int = DEFAULT_GOAL,
    val today: LocalDate = clockToday(),
    val todaySteps: Long = 0L,
    val dayTotals: Map<LocalDate, Long> = emptyMap(),
    /** When the newest counted sample happened; makes a silent sensor visible. */
    val lastSampleAt: Instant? = null,
)

/**
 * Local-only persistence: one DataStore holds the goal, the sensor-fold state,
 * and one key per recorded day. No network, no accounts, nothing leaves the
 * device (allowBackup=false).
 */
class StepStore private constructor(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val dataStore = context.applicationContext.stepsDataStore
    private val resolver = context.applicationContext.contentResolver

    private data class Reading(
        val steps: Long,
        val elapsedMillis: Long,
        val day: LocalDate,
        val boot: Int?,
        val deliveredElapsedMillis: Long?,
        val wallMillis: Long?,
    )
    private val readings = Channel<Reading>(Channel.UNLIMITED)

    init {
        // One consumer preserves callback order. Coalesce a hardware delivery
        // burst into one disk transaction, without losing midnight boundaries.
        scope.launch {
            for (first in readings) {
                delay(250)
                val batch = mutableListOf(first)
                while (batch.size < 4096) {
                    batch += readings.tryReceive().getOrNull() ?: break
                }
                try {
                    applyReadings(batch)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Do not kill the sole consumer on any failure, or the service
                    // keeps "counting" while nothing is saved. The next cumulative
                    // sample retries from the saved baseline.
                    Log.w("LightSteps", "Could not persist step batch; next sample will retry the delta", error)
                }
            }
        }
    }

    val snapshot: Flow<StepsSnapshot> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .combine(flow {
            // Collected only while the UI is STARTED; idle midnight rollover
            // requires no background alarm or sensor event.
            while (true) {
                // ponytail: midnight tick stays on the real clock; a pinned past date would spin the loop.
                val today = LocalDate.now()
                emit(today)
                val midnight = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                delay((midnight - System.currentTimeMillis()).coerceAtLeast(1L))
            }
        }) { prefs, _ ->
            val today = clockToday()
            val goal = prefs[Keys.Goal] ?: DEFAULT_GOAL
            val days = mutableMapOf<LocalDate, Long>()
            prefs.asMap().forEach { (key, value) ->
                val name = key.name
                if (name.startsWith(PREFIX_DAY) && value is Long) {
                    parseDay(name.removePrefix(PREFIX_DAY))?.let { days[it] = value }
                }
            }
            StepsSnapshot(
                goal = goal,
                today = today,
                todaySteps = days[today] ?: 0L,
                dayTotals = days,
                lastSampleAt = prefs[Keys.LastSampleWallMillis]?.let { Instant.ofEpochMilli(it) },
            )
        }

    /** Copy event data on the callback thread; never launch competing fold jobs. */
    fun onSensorSample(sensorSteps: Long, eventElapsedMillis: Long) {
        val now = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val day = sampleDay(eventElapsedMillis, now, nowWall)
        val wall = nowWall - (now - eventElapsedMillis)
        check(readings.trySend(Reading(sensorSteps, eventElapsedMillis, day, readBootCount(), now, wall)).isSuccess)
    }

    internal suspend fun applySensorSample(
        sensorSteps: Long,
        elapsedMillis: Long,
        day: LocalDate = clockToday(),
        boot: Int? = readBootCount(),
        deliveredElapsedMillis: Long? = null,
        wallMillis: Long? = null,
    ) = applyReadings(listOf(Reading(sensorSteps, elapsedMillis, day, boot, deliveredElapsedMillis, wallMillis)))

    private fun readBootCount(): Int? = try {
        Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    } catch (error: SecurityException) {
        Log.w("LightSteps", "BOOT_COUNT unavailable; counter decreases will not be trusted", error)
        null
    }

    private suspend fun applyReadings(batch: List<Reading>) {
        dataStore.edit { store ->
            for (reading in batch) {
                // Unknown (-1) is not a boot identity and must never trigger a reset.
                val rebooted = bootCountChanged(store[Keys.BootCount], reading.boot)
                val prev = store.toState().copy(sensorResetPending = rebooted)
                // Boot wall-time: constant within one boot, whatever the uptime.
                val bootEpoch = reading.wallMillis?.let { it - reading.elapsedMillis }
                val lastBootEpoch = store[Keys.BootEpochMillis]
                // A real reboot moves boot wall-time forward by at least the old uptime.
                // BOOT_COUNT also changes on a runtime restart, where the counter keeps
                // running: a clock correction then must not pass as a reboot.
                val lastUptime = store[Keys.LastDeliveredElapsedMillis]
                val rebootProven = rebooted && bootEpoch != null && lastBootEpoch != null && lastUptime != null &&
                    (bootEpoch - lastBootEpoch).let { it > BOOT_EPOCH_TOLERANCE_MS && it >= lastUptime - BOOT_EPOCH_TOLERANCE_MS }
                val sample = StepSample(
                    reading.steps, reading.day, reading.elapsedMillis, reading.deliveredElapsedMillis, rebootProven,
                )
                val result = foldSample(prev, sample)
                result.rejection?.let { reason ->
                    Log.w("LightSteps", "Rejected step sample: $reason counter=${reading.steps} last=${prev.lastSensorValue} " +
                        "eventMs=${reading.elapsedMillis} lastMs=${prev.lastSampleElapsedMillis} " +
                        "nowMs=${reading.deliveredElapsedMillis} boot=${reading.boot} bootChanged=$rebooted")
                }
                if (result.state == prev) continue
                store[Keys.CounterDecreaseStreak] = result.state.counterDecreaseStreak
                store.setOrRemove(Keys.LastDecreasedElapsedMillis, result.state.lastDecreasedElapsedMillis)
                store.setOrRemove(Keys.LastDecreasedSensorValue, result.state.lastDecreasedSensorValue)
                // A rejected sample changes nothing but the streak.
                if (result.rejection == "counter_decreased_without_reboot") continue
                reading.boot?.let { store[Keys.BootCount] = it }
                bootEpoch?.let { store[Keys.BootEpochMillis] = it }
                val day = result.state.currentDay ?: reading.day
                val dayKey = longPreferencesKey(dayKey(day))
                // Entering a day (forward, or back after a clock/zone change) adds to
                // whatever that day already holds instead of overwriting it.
                val total = if (result.dayChanged) (store[dayKey] ?: 0L) + result.added else result.state.currentDaySteps
                store[dayKey] = total
                store[Keys.HasBaseline] = result.state.hasBaseline
                store[Keys.LastSensorValue] = result.state.lastSensorValue
                store[Keys.LastSampleElapsedMillis] = result.state.lastSampleElapsedMillis!!
                result.state.lastDeliveredElapsedMillis?.let { store[Keys.LastDeliveredElapsedMillis] = it }
                reading.wallMillis?.let { store[Keys.LastSampleWallMillis] = it }
                store[Keys.CurrentDay] = day.toString()
                store[Keys.CurrentDaySteps] = total
                if (result.dayChanged) pruneOldDays(store)
            }
        }
    }

    /** Clears only today. Pending pre-reset sensor events cannot restore the bad total. */
    suspend fun resetToday(elapsedMillis: Long = SystemClock.elapsedRealtime(), day: LocalDate = clockToday()) {
        dataStore.edit { store ->
            store[longPreferencesKey(dayKey(day))] = 0L
            store[Keys.CurrentDay] = day.toString()
            store[Keys.CurrentDaySteps] = 0L
            store[Keys.HasBaseline] = false
            store[Keys.LastSampleElapsedMillis] = elapsedMillis
            val boot = readBootCount()
            if (boot == null) store.remove(Keys.BootCount) else store[Keys.BootCount] = boot
        }
    }

    suspend fun setGoal(goal: Int) {
        dataStore.edit { it[Keys.Goal] = goal }
    }

    /** Test seam: deterministic demo history for the screenshot and store tests. */
    internal suspend fun seedDemoDataNow(days: Int = 14) {
        val today = clockToday()
        dataStore.edit { store ->
            val pattern = longArrayOf(6120, 7440, 9310, 5230, 8010, 10250, 7480, 6890, 9420, 6150)
            for (i in days - 1 downTo 1) {
                store[longPreferencesKey(dayKey(today.minusDays(i.toLong())))] = pattern[i % pattern.size]
            }
            store[longPreferencesKey(dayKey(today))] = 4830L
            store[Keys.Goal] = DEFAULT_GOAL
            store[Keys.LastSampleWallMillis] = clockMillis()
        }
    }

    internal suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }

    /**
     * Keeps the newest [DAYS_KEPT] recorded days. Deliberately by count, not by
     * distance from today: one batch under a wrong clock must not erase history.
     */
    private fun pruneOldDays(store: MutablePreferences) {
        val dated = store.asMap().keys.mapNotNull { key ->
            if (!key.name.startsWith(PREFIX_DAY)) return@mapNotNull null
            parseDay(key.name.removePrefix(PREFIX_DAY))?.let { it to key }
        }
        dated.sortedByDescending { it.first }.drop(DAYS_KEPT).forEach { store.remove(it.second) }
    }

    private fun Preferences.toState() = StepCounterState(
        hasBaseline = this[Keys.HasBaseline] ?: false,
        lastSensorValue = this[Keys.LastSensorValue] ?: 0L,
        currentDay = this[Keys.CurrentDay]?.let { parseDay(it) },
        currentDaySteps = this[Keys.CurrentDaySteps] ?: 0L,
        lastSampleElapsedMillis = this[Keys.LastSampleElapsedMillis],
        lastDeliveredElapsedMillis = this[Keys.LastDeliveredElapsedMillis],
        counterDecreaseStreak = this[Keys.CounterDecreaseStreak] ?: 0,
        lastDecreasedElapsedMillis = this[Keys.LastDecreasedElapsedMillis],
        lastDecreasedSensorValue = this[Keys.LastDecreasedSensorValue],
    )

    private fun MutablePreferences.setOrRemove(key: Preferences.Key<Long>, value: Long?) {
        if (value == null) remove(key) else this[key] = value
    }

    private object Keys {
        val Goal = intPreferencesKey("goal")
        val HasBaseline = booleanPreferencesKey("has_baseline")
        val LastSensorValue = longPreferencesKey("last_sensor_value")
        val CurrentDay = stringPreferencesKey("current_day")
        val CurrentDaySteps = longPreferencesKey("current_day_steps")
        val BootCount = intPreferencesKey("boot_count")
        val LastSampleElapsedMillis = longPreferencesKey("last_sample_elapsed_ms")
        val LastDeliveredElapsedMillis = longPreferencesKey("last_delivered_elapsed_ms")
        val LastSampleWallMillis = longPreferencesKey("last_sample_wall_ms")
        val BootEpochMillis = longPreferencesKey("boot_epoch_ms")
        val CounterDecreaseStreak = intPreferencesKey("counter_decrease_streak")
        val LastDecreasedElapsedMillis = longPreferencesKey("last_decreased_elapsed_ms")
        val LastDecreasedSensorValue = longPreferencesKey("last_decreased_sensor_value")
        val PoisonCleaned = booleanPreferencesKey("poison_cleaned_v1")
    }

    companion object {
        private const val PREFIX_DAY = "day_"

        /**
         * One-time cleanup for stores written by the 2026-10-04 build, which
         * re-added the since-boot counter and saved days of 198k to 101M steps.
         * Those totals are unrecoverable: drop them, and if the fold state's day
         * is also impossible, re-baseline from scratch.
         */
        internal val poisonedHistoryCleanup = object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences) = currentData[Keys.PoisonCleaned] != true

            override suspend fun migrate(currentData: Preferences): Preferences {
                val store = currentData.toMutablePreferences()
                store.asMap().filter { (key, value) ->
                    key.name.startsWith(PREFIX_DAY) && value is Long && value > MAX_PLAUSIBLE_DAY_STEPS
                }.keys.forEach { store.remove(it) }
                if ((store[Keys.CurrentDaySteps] ?: 0L) > MAX_PLAUSIBLE_DAY_STEPS) {
                    store[Keys.CurrentDaySteps] = 0L
                    store[Keys.HasBaseline] = false
                    store.remove(Keys.LastSampleElapsedMillis)
                    store.remove(Keys.LastDeliveredElapsedMillis)
                }
                store[Keys.PoisonCleaned] = true
                return store.toPreferences()
            }

            override suspend fun cleanUp() = Unit
        }

        fun dayKey(day: LocalDate): String = PREFIX_DAY + day

        /** Batched events belong to their sensor time, not the delivery date. */
        internal fun sampleDay(eventElapsedMillis: Long, nowElapsedMillis: Long, nowWallMillis: Long): LocalDate =
            Instant.ofEpochMilli(nowWallMillis - (nowElapsedMillis - eventElapsedMillis))
                .atZone(ZoneId.systemDefault()).toLocalDate()

        fun parseDay(text: String): LocalDate? = try {
            LocalDate.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }

        @Volatile private var instance: StepStore? = null

        fun get(context: Context): StepStore =
            instance ?: synchronized(this) {
                instance ?: StepStore(context.applicationContext).also { instance = it }
            }

        /** Test seam: same on-disk store, controllable scope. */
        fun forTest(context: Context, scope: CoroutineScope): StepStore =
            StepStore(context.applicationContext, scope)
    }
}
