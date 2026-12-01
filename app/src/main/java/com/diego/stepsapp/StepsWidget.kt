package com.diego.stepsapp

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val PROGRESS_MAX = 1000

/**
 * Home screen widget: today's steps and goal progress. No update period and no
 * alarms. It is redrawn only when something already awake has news: the step
 * service after a sensor batch is saved, the app on screen, the service's
 * date-change receiver (a non-wakeup broadcast) at the next wake after midnight,
 * and the launcher when the widget is placed or the device boots.
 */
class StepsWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                render(context, StepStore.get(context).snapshot.first(), manager, appWidgetIds)
            } catch (error: Exception) {
                Log.w("LightSteps", "Widget update failed", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Redraws every placed widget; a no-op binder call when none are placed. */
        fun push(context: Context, snapshot: StepsSnapshot) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, StepsWidget::class.java))
            if (ids.isNotEmpty()) render(context, snapshot, manager, ids)
        }

        private fun render(context: Context, snapshot: StepsSnapshot, manager: AppWidgetManager, ids: IntArray) {
            manager.updateAppWidget(ids, views(context, snapshot.todaySteps, snapshot.goal))
        }

        internal fun views(context: Context, steps: Long, goal: Int): RemoteViews {
            val fraction = if (goal <= 0) 0f else (steps.toFloat() / goal).coerceIn(0f, 1f)
            val done = goal > 0 && steps >= goal
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            // Colours stay in the layout XML so the launcher re-resolves them on a light/dark switch.
            return RemoteViews(context.packageName, R.layout.steps_widget).apply {
                setTextViewText(R.id.widget_steps, formatSteps(steps))
                setContentDescription(R.id.widget_steps, "${formatSteps(steps)} steps today")
                setProgressBar(R.id.widget_progress, PROGRESS_MAX, (fraction * PROGRESS_MAX).toInt(), false)
                setTextViewText(
                    R.id.widget_goal,
                    when {
                        goal <= 0 -> "no daily goal"
                        done -> "goal reached"
                        else -> "${(fraction * 100).toInt()}% · ${formatSteps(goal - steps)} to go"
                    },
                )
                setOnClickPendingIntent(R.id.widget_root, open)
            }
        }
    }
}
