package com.diego.stepsapp

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSensorManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingSensorManager::class])
class StepCounterServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun withStepSensor(): RecordingSensorManager =
        (shadowOf(app.getSystemService(SensorManager::class.java)) as RecordingSensorManager)
            .also { it.addSensor(ShadowSensor.newInstance(Sensor.TYPE_STEP_COUNTER)) }

    @Test fun repeatedStartsRegisterOnceWithLongBatchAndDestroyUnregisters() {
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        val shadow = withStepSensor()
        val controller = Robolectric.buildService(StepCounterService::class.java).create()
        try {
            controller.startCommand(0, 1).startCommand(0, 2)
            assertEquals(1, shadow.registrations)
            assertEquals(1, shadow.listeners.size)
            assertEquals(SensorManager.SENSOR_DELAY_NORMAL, shadow.requestedPeriod)
            assertEquals(15 * 60 * 1_000_000, shadow.requestedLatency)
        } finally {
            controller.destroy()
        }
        assertTrue(shadow.listeners.isEmpty())
    }

    // F7: a sticky restart after a permission revoke must stop, not crash-loop.
    @Test fun restartWithoutPermissionStopsWithoutListening() {
        val shadow = withStepSensor()
        val controller = Robolectric.buildService(StepCounterService::class.java).create()
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertTrue(shadow.listeners.isEmpty())
        controller.destroy()
    }

    // F5: installing an update kills the process; the receiver must restart counting.
    @Test fun appUpdateRestartsCounting() {
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        withStepSensor()
        StepBootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(StepCounterService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        StepBootReceiver().onReceive(app, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun sensorlessDeviceDoesNotKeepAListener() {
        val manager = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(SensorManager::class.java)
        val controller = Robolectric.buildService(StepCounterService::class.java).create()
        assertTrue(shadowOf(manager).listeners.isEmpty())
        controller.destroy()
    }
}

@Implements(SensorManager::class)
class RecordingSensorManager : ShadowSensorManager() {
    var registrations = 0
    var requestedPeriod = -1
    var requestedLatency = -1

    @Implementation
    override fun registerListener(listener: SensorEventListener, sensor: Sensor, samplingPeriodUs: Int, maxReportLatencyUs: Int): Boolean {
        registrations++
        requestedPeriod = samplingPeriodUs
        requestedLatency = maxReportLatencyUs
        return super.registerListener(listener, sensor, samplingPeriodUs, maxReportLatencyUs)
    }
}
