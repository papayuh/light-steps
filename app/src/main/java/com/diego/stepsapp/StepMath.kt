package com.diego.stepsapp

import java.time.LocalDate

/**
 * Persisted high-water mark. A counter reset is trusted only on proof of a real
 * reboot: elapsed realtime went backwards, or BOOT_COUNT changed and the counter
 * went down with it.
 */
data class StepCounterState(
    val hasBaseline: Boolean = false,
    val lastSensorValue: Long = 0L,
    val currentDay: LocalDate? = null,
    val currentDaySteps: Long = 0L,
    /** BOOT_COUNT changed since the last accepted sample. A hint, not proof. */
    val sensorResetPending: Boolean = false,
    /** SensorEvent.timestamp, converted from nanoseconds to elapsed-realtime milliseconds. */
    val lastSampleElapsedMillis: Long? = null,
    /** SystemClock.elapsedRealtime() when the last accepted sample was delivered. */
    val lastDeliveredElapsedMillis: Long? = null,
    /** Consecutive fresh samples whose counter was below the high-water mark. */
    val counterDecreaseStreak: Int = 0,
    /** Event time and counter of the newest sample in the current streak. */
    val lastDecreasedElapsedMillis: Long? = null,
    val lastDecreasedSensorValue: Long? = null,
)

/**
 * This many consecutive fresh (newer event time) samples below the high-water
 * mark mean the counter itself restarted (sensor hub restart), not a late callback.
 */
internal const val COUNTER_RESTART_STREAK = 3

/** [deliveredElapsedMillis] is SystemClock.elapsedRealtime() at callback time; null when unknown. */
data class StepSample(
    val sensorSteps: Long,
    val day: LocalDate,
    val elapsedMillis: Long,
    val deliveredElapsedMillis: Long? = null,
    /**
     * The caller proved a real reboot independently of the uptime clocks:
     * BOOT_COUNT changed and the boot wall-time (wall - elapsed) moved.
     */
    val rebootProven: Boolean = false,
)

data class StepFoldResult(
    val state: StepCounterState,
    val added: Long,
    val dayChanged: Boolean,
    /** Non-null means the caller must log the rejected delta and its context. */
    val rejection: String? = null,
)

/** Missing/negative BOOT_COUNT values, including legacy stored -1, are not identities. */
internal fun bootCountChanged(previous: Int?, current: Int?): Boolean =
    previous != null && current != null && previous >= 0 && current >= 0 && previous != current

// 300 steps/minute plus a small timestamp/counter quantization allowance.
// Deliberately above a sustained human walking/running cadence.
internal fun maximumPlausibleSteps(elapsedMillis: Long): Long =
    (elapsedMillis.coerceIn(0L, 365L * 24 * 60 * 60 * 1000) / 1000L) * 5L + 20L

fun foldSample(prev: StepCounterState, sample: StepSample): StepFoldResult {
    fun reject(reason: String) = StepFoldResult(prev, 0L, false, reason)
    if (sample.sensorSteps < 0L || sample.elapsedMillis < 0L) return reject("invalid_sample")

    val lastTime = prev.lastSampleElapsedMillis
    // Elapsed realtime restarts only on a real reboot, and deliveries are folded
    // in callback order, so within one boot "now" never precedes the previous
    // delivery. A stale callback cannot fake this. Stores written before the
    // delivery time was kept fall back to the last event time (never later).
    val deliveryFloor = prev.lastDeliveredElapsedMillis ?: lastTime
    // A reboot first seen after the old uptime (phone carried locked past it)
    // does not rewind the delivery clock; the caller's boot wall-time proof does.
    val clockRestarted = sample.rebootProven || (sample.deliveredElapsedMillis != null && deliveryFloor != null &&
        sample.deliveredElapsedMillis < deliveryFloor)
    if (!clockRestarted && lastTime != null && sample.elapsedMillis <= lastTime) {
        return reject("stale_timestamp")
    }
    // A BOOT_COUNT change alone (e.g. a runtime restart) is not proof the counter
    // reset; trust it only when the counter actually went down.
    val rebooted = clockRestarted || (prev.sensorResetPending && sample.sensorSteps < prev.lastSensorValue)
    var counterRestarted = false
    if (prev.hasBaseline && !rebooted && sample.sensorSteps < prev.lastSensorValue) {
        // A late callback is not proof of a reboot. Keep the high-water mark so
        // neither it nor a subsequent replay can re-add the lifetime counter.
        // But a run of fresh lower samples is the counter restarting on its own:
        // re-baseline (crediting nothing) instead of rejecting until it catches up.
        // Only a counter that keeps climbing from its new low at newer event times
        // counts: a repeated value (e.g. a 0 re-sent on each registration) or a
        // replay never builds the streak.
        val lastLowTime = prev.lastDecreasedElapsedMillis
        val lastLowValue = prev.lastDecreasedSensorValue
        val streak = when {
            prev.counterDecreaseStreak == 0 || lastLowTime == null || lastLowValue == null -> 1
            sample.sensorSteps < lastLowValue -> 1
            sample.elapsedMillis > lastLowTime && sample.sensorSteps > lastLowValue -> prev.counterDecreaseStreak + 1
            else -> return reject("counter_decreased_without_reboot")
        }
        if (streak < COUNTER_RESTART_STREAK) {
            val state = prev.copy(
                counterDecreaseStreak = streak,
                lastDecreasedElapsedMillis = sample.elapsedMillis,
                lastDecreasedSensorValue = sample.sensorSteps,
            )
            return StepFoldResult(state, 0L, false, "counter_decreased_without_reboot")
        }
        counterRestarted = true
    }

    val dayChanged = prev.currentDay != null && prev.currentDay != sample.day
    val previousTotal = if (dayChanged) 0L else prev.currentDaySteps
    // Old installations have no event timestamp: migrate by baselining once,
    // not by trusting an unbounded delta from the old fold state.
    val baselineOnly = !prev.hasBaseline || lastTime == null || counterRestarted
    val delta = when {
        baselineOnly -> 0L
        rebooted -> sample.sensorSteps
        else -> sample.sensorSteps - prev.lastSensorValue
    }
    // Only a proven clock restart may spend the whole time since boot. Anything
    // else is bounded by the time since the last sample, so a false reboot can
    // never credit a lifetime counter.
    val window = if (clockRestarted) sample.elapsedMillis else sample.elapsedMillis - (lastTime ?: sample.elapsedMillis)
    val implausible = delta > maximumPlausibleSteps(window)
    val added = if (implausible) 0L else delta
    // Advance the baseline even after a spike; otherwise every following event
    // would retry the same bad delta. The existing day total is preserved.
    val state = prev.copy(
        hasBaseline = true,
        lastSensorValue = sample.sensorSteps,
        lastSampleElapsedMillis = sample.elapsedMillis,
        lastDeliveredElapsedMillis = sample.deliveredElapsedMillis ?: prev.lastDeliveredElapsedMillis,
        currentDay = sample.day,
        currentDaySteps = previousTotal + added,
        sensorResetPending = false,
        counterDecreaseStreak = 0,
        lastDecreasedElapsedMillis = null,
        lastDecreasedSensorValue = null,
    )
    val note = when {
        implausible -> "implausible_delta"
        counterRestarted -> "counter_restart_rebaselined"
        else -> null
    }
    return StepFoldResult(state, added, dayChanged, note)
}
