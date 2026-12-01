package com.diego.stepsapp

import android.app.Activity
import android.graphics.Color
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The home screen widget's RemoteViews, inflated as a launcher would, at a 2x2 cell size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h886dp-560dpi")
class StepsWidgetScreenshotTest {

    @Test fun widgetLight() = capture("evidence/widget-light.png", steps = 4830, goal = 8000, goalText = "60% · 3,170 to go")

    @Test @Config(qualifiers = "+night")
    fun widgetDark() = capture("evidence/widget-dark.png", steps = 4830, goal = 8000, goalText = "60% · 3,170 to go")

    @Test fun widgetGoalReached() = capture("evidence/widget-goal-reached.png", steps = 10250, goal = 8000, goalText = "goal reached")

    private fun capture(path: String, steps: Long, goal: Int, goalText: String) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val frame = FrameLayout(activity).apply {
            setBackgroundColor(Color.rgb(0x7C, 0x6F, 0x64)) // stand-in wallpaper so the widget edge shows
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val widget = StepsWidget.views(activity, steps, goal).apply(activity, frame)
        val size = (180 * activity.resources.displayMetrics.density).toInt()
        frame.addView(widget, FrameLayout.LayoutParams(size, size))
        activity.setContentView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(goalText, widget.findViewById<TextView>(R.id.widget_goal).text.toString())
        frame.captureRoboImage(path)
    }
}
