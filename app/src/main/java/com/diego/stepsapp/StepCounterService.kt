package com.diego.stepsapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val CHANNEL_STEPS = "steps"
private const val NOTIFICATION_ID = 1
internal const val STEP_BATCH_LATENCY_US = 15 * 60 * 1_000_000

private fun ensureStepChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = NotificationChannel(
        CHANNEL_STEPS,
        "Step counting",
        NotificationManager.IMPORTANCE_MIN,
    ).apply {
        description = "Quiet indicator that Light Steps is counting steps"
        setShowBadge(false)
    }
    manager.createNotificationChannel(channel)
}

/**
 * Keeps the hardware counter activated while Android permits background sensor
 * delivery. A 15-minute maximum report latency lets the sensor hub batch events;
 * FIFO capacity and other clients may cause earlier delivery. No polling or wake
 * locks. Periodically unregistering is not reliable: TYPE_STEP_COUNTER is only
 * required to accumulate while activated.
 */
class StepCounterService : android.app.Service(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var stepCounter: Sensor? = null
    private var registered = false
    private val store get() = StepStore.get(this)
    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var dateReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        if (!hasActivityRecognition(this)) {
            // A sticky restart after the permission was revoked: a health-type
            // startForeground would throw SecurityException and crash-loop.
            stopSelf()
            return
        }
        ensureStepChannel(this)
        try {
            startInForeground()
        } catch (error: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (e.g. a sticky restart while
            // the app is battery-restricted): stop quietly, the next app open retries.
            Log.w("LightSteps", "Foreground start not allowed; stopping", error)
            stopSelf()
            return
        }
        sensorManager = getSystemService(SensorManager::class.java)
        stepCounter = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (stepCounter == null) {
            // No hardware step counter (common on emulators). Keep the service
            // cheap: nothing to listen to. The UI surfaces the missing sensor.
            stopSelf()
            return
        }
        registered = sensorManager.registerListener(
            this, stepCounter, SensorManager.SENSOR_DELAY_NORMAL, STEP_BATCH_LATENCY_US,
        )
        Log.i("LightSteps", "Step counter registered=$registered maxLatencyUs=$STEP_BATCH_LATENCY_US " +
            "fifoMax=${stepCounter?.fifoMaxEventCount}; FIFO/device policy determines actual delivery")
        if (!registered) {
            stopSelf()
            return
        }
        keepWidgetCurrent()
    }

    /**
     * Redraw the widget only when the saved total, goal or date changes. Saves
     * happen when a sensor batch is delivered, so the device is already awake.
     * DATE_CHANGED rides a non-wakeup alarm: after midnight the widget resets
     * at the next wake instead of waking the device itself.
     */
    private fun keepWidgetCurrent() {
        widgetScope.launch {
            store.snapshot
                .distinctUntilChangedBy { Triple(it.today, it.todaySteps, it.goal) }
                .collect { StepsWidget.push(this@StepCounterService, it) }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                widgetScope.launch { StepsWidget.push(context, store.snapshot.first()) }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        dateReceiver = receiver
    }

    private fun startInForeground() {
        val intent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_STEPS)
            .setSmallIcon(R.drawable.ic_stat_steps)
            .setContentTitle("light steps")
            .setContentText("counting steps")
            .setContentIntent(intent)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Repeated starts do not register another listener. Opening the app
        // flushes pending events so the UI needn't wait for the next batch.
        if (registered) sensorManager.flush(this)
        return START_STICKY
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor?.type == Sensor.TYPE_STEP_COUNTER) {
            val value = event.values[0]
            if (!value.isFinite() || value < 0f) {
                Log.w("LightSteps", "Rejected invalid step counter value: $value")
                return
            }
            store.onSensorSample(value.toLong(), event.timestamp / 1_000_000L)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        if (registered) sensorManager.unregisterListener(this)
        registered = false
        dateReceiver?.let { unregisterReceiver(it) }
        dateReceiver = null
        widgetScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/** True when this device exposes a hardware step-counter sensor. */
fun hasStepCounterSensor(context: Context): Boolean =
    context.getSystemService(SensorManager::class.java)
        ?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null

/** True when the ACTIVITY_RECOGNITION runtime permission is granted. */
fun hasActivityRecognition(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.ACTIVITY_RECOGNITION,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

fun startStepService(context: Context) {
    if (hasActivityRecognition(context) && hasStepCounterSensor(context)) {
        try {
            ContextCompat.startForegroundService(context, Intent(context, StepCounterService::class.java))
        } catch (error: IllegalStateException) {
            // Background-start restrictions (e.g. battery "Restricted"): the next app open retries.
            Log.w("LightSteps", "Could not start the step service", error)
        }
    }
}
