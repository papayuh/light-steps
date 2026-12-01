package com.diego.stepsapp

import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsSelected
import android.Manifest
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.test.core.app.ApplicationProvider.getApplicationContext
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSensor

/**
 * Compose screenshot tests (Roborazzi + Robolectric), written to app/evidence/;
 * no emulator needed. Drives the real
 * MainActivity with ACTIVITY_RECOGNITION granted and a deterministic seeded
 * store. A shadow step-counter sensor is added so screens look as on a phone;
 * [todayNoSensor] leaves it out to show the counting-unavailable state.
 * Methods marked `+night` render the dark theme.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h886dp-560dpi")
class StepsScreensScreenshotTest {

    private val composeRule = createAndroidComposeRule<MainActivity>()

    // Grant before the compose rule launches the activity (per-test: Robolectric
    // builds the Application per method, so @BeforeClass is too early).
    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(TestRule { base, description ->
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
            if (description.methodName.endsWith("LargeFont")) RuntimeEnvironment.setFontScale(1.5f)
            if (description.methodName != "todayNoSensor") {
                shadowOf(app.getSystemService(SensorManager::class.java))
                    .addSensor(ShadowSensor.newInstance(Sensor.TYPE_STEP_COUNTER))
            }
            object : org.junit.runners.model.Statement() {
                override fun evaluate() {
                    // Late-month Saturday: week and month pages show full seeded history.
                    val day = java.time.LocalDate.of(2026, 10, 24)
                    clockToday = { day }
                    clockMillis = { day.atTime(9, 41).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
                    try { base.evaluate() } finally {
                        clockToday = { java.time.LocalDate.now() }
                        clockMillis = System::currentTimeMillis
                    }
                }
            }
        })
        .around(composeRule)

    private val store = StepStore.forTest(
        getApplicationContext(),
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    )

    @Test
    fun todaySeeded() {
        runBlocking {
            store.clearAll()
            store.seedDemoDataNow()
        }
        composeRule.waitForIdle()
        Thread.sleep(300) // let the snapshot flow reach composition
        composeRule.onRoot().captureRoboImage("evidence/today-seeded.png")
    }

    @Test
    fun todayZero() {
        runBlocking { store.clearAll() }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onRoot().captureRoboImage("evidence/today-zero.png")
    }

    @Test
    fun historySeeded() {
        runBlocking {
            store.clearAll()
            store.seedDemoDataNow()
        }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onNodeWithText("history").performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("evidence/history-seeded.png")
    }

    @Test
    fun settingsGoalSelection() {
        runBlocking {
            store.clearAll()
            store.setGoal(10000)
        }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("evidence/settings-goal-10k.png")
    }

    @Test
    @Config(qualifiers = "+night")
    fun settingsGoalSelectionDark() {
        runBlocking {
            store.clearAll()
            store.setGoal(10000)
        }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("evidence/settings-goal-10k-dark.png")
    }

    @Test
    fun resetTodayRequiresConfirmationAndPreservesHistory() {
        runBlocking {
            store.clearAll()
            store.seedDemoDataNow()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithText("reset today").performScrollTo().performClick()
        assertEquals(4830L, runBlocking { store.snapshot.first().todaySteps })
        composeRule.onNodeWithText("cancel").performScrollTo().performClick()
        assertEquals(4830L, runBlocking { store.snapshot.first().todaySteps })
        composeRule.onNodeWithText("reset today").performScrollTo().performClick()
        composeRule.onNodeWithText("reset to 0").performScrollTo().performClick()
        composeRule.waitUntil(5000) { runBlocking { store.snapshot.first().todaySteps == 0L } }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("today reset").assertIsDisplayed()
        assertEquals(14, runBlocking { store.snapshot.first().dayTotals.size })
        composeRule.onRoot().captureRoboImage("evidence/settings-reset-today.png")
    }

    @Test
    fun permissionGate() {
        runBlocking { store.clearAll() }
        shadowOf(RuntimeEnvironment.getApplication())
            .denyPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        composeRule.activityRule.scenario.onActivity { it.recreate() }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onRoot().captureRoboImage("evidence/permission-gate.png")
    }

    private fun seeded(days: Int = 14) {
        runBlocking {
            store.clearAll()
            if (days > 0) store.seedDemoDataNow(days)
        }
        composeRule.waitForIdle()
        Thread.sleep(300)
    }

    private fun openHistory(span: String = "week") {
        composeRule.onNodeWithText("history").performClick()
        composeRule.waitForIdle()
        if (span != "week") {
            composeRule.onNodeWithText(span).performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun todayNoSensor() {
        seeded()
        composeRule.onNodeWithText("no step counter on this phone · counting unavailable").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/today-no-sensor.png")
    }

    @Test
    @Config(qualifiers = "+night")
    fun todaySeededDark() {
        seeded()
        composeRule.onNodeWithText("3,170 to go").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/today-seeded-dark.png")
    }

    @Test
    fun weekSeeded() {
        seeded()
        openHistory()
        composeRule.onNodeWithText("this week").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/week-seeded.png")
    }

    @Test
    @Config(qualifiers = "+night")
    fun weekSeededDark() {
        seeded()
        openHistory()
        composeRule.onRoot().captureRoboImage("evidence/week-seeded-dark.png")
    }

    @Test
    fun weekNavigatesBackToFirstRecordedWeekOnly() {
        seeded(days = 14)
        openHistory()
        composeRule.onNodeWithText("last week").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("previous week").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("last week").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/week-previous.png")
    }

    @Test
    fun monthSeeded() {
        seeded(days = 60)
        openHistory("month")
        composeRule.onNodeWithText("this month").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/month-seeded.png")
    }

    @Test
    @Config(qualifiers = "+night")
    fun monthSeededDark() {
        seeded(days = 60)
        openHistory("month")
        composeRule.onRoot().captureRoboImage("evidence/month-seeded-dark.png")
    }

    @Test
    fun weekSparseHistory() {
        // Yesterday and today only: what most phones see right after the history wipe.
        seeded(days = 2)
        openHistory()
        composeRule.onRoot().captureRoboImage("evidence/week-sparse.png")
    }

    @Test
    fun monthSparseHistory() {
        // Today only: with yesterday too, the 1st of a month has a previous month.
        seeded(days = 1)
        openHistory("month")
        composeRule.onNodeWithContentDescription("previous month").assertIsNotEnabled()
        composeRule.onRoot().captureRoboImage("evidence/month-sparse.png")
    }

    @Test
    fun historyEmpty() {
        seeded(days = 0)
        openHistory()
        composeRule.onNodeWithText("nothing recorded yet").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/history-empty.png")
    }

    @Test
    @Config(qualifiers = "+night")
    fun permissionGateDark() {
        runBlocking { store.clearAll() }
        shadowOf(RuntimeEnvironment.getApplication())
            .denyPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        composeRule.activityRule.scenario.onActivity { it.recreate() }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onRoot().captureRoboImage("evidence/permission-gate-dark.png")
    }

    // ------------------------------------------------ small screens and large fonts

    private fun textLayout(node: androidx.compose.ui.test.SemanticsNodeInteraction): androidx.compose.ui.text.TextLayoutResult {
        val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(out)
        return out.first()
    }

    private fun assertOneUnclippedLine(what: String, node: androidx.compose.ui.test.SemanticsNodeInteraction) {
        val layout = textLayout(node)
        assertEquals("$what must stay on one line", 1, layout.lineCount)
        // With softWrap off the paragraph is laid out unbounded; compare the ink to the box.
        val inkWidth = layout.getLineRight(0) - layout.getLineLeft(0)
        assertTrue("$what must not be clipped: $inkWidth px of text in ${layout.size.width} px", inkWidth <= layout.size.width + 1f)
    }

    private fun walk(steps: Long) = runBlocking {
        store.clearAll()
        store.applySensorSample(1_000, 3_600_000)
        store.applySensorSample(1_000 + steps, 3 * 3_600_000)
    }

    private fun assertTodayFits(evidence: String) {
        walk(12_345)
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(evidence)
        assertOneUnclippedLine("the history tab", composeRule.onNodeWithText("history"))
        assertOneUnclippedLine("the step count", composeRule.onNodeWithContentDescription("12,345 steps today"))
    }

    private fun goalField() = composeRule.onNodeWithContentDescription("daily goal in steps")

    private fun openSettings() {
        runBlocking { store.clearAll() }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.waitForIdle()
    }

    private fun savedGoal() = runBlocking { store.snapshot.first().goal }

    @Test
    fun customGoalIsSavedAsTyped() {
        openSettings()
        goalField().performTextReplacement("7500")
        composeRule.waitUntil(5000) { savedGoal() == 7500 }
        composeRule.onNodeWithText("steps a day").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/settings-custom-goal.png")
    }

    @Test
    fun customGoalRejectsJunkAndKeepsTheLastValidGoal() {
        openSettings()
        goalField().performTextReplacement("9000")
        composeRule.waitUntil(5000) { savedGoal() == 9000 }
        // Empty, zero and over the limit are shown as invalid and never saved.
        for (bad in listOf("", "0", "000", "100001", "999999")) {
            goalField().performTextReplacement(bad)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("enter 1 to 100,000").assertIsDisplayed()
            assertEquals("after typing '$bad'", 9000, savedGoal())
        }
        // Signs, separators, letters and overlong pastes are reduced to their digits.
        goalField().performTextReplacement("-12,5oo steps")
        composeRule.waitUntil(5000) { savedGoal() == 125 }
        goalField().performTextReplacement("123456789")
        composeRule.waitForIdle()
        assertEquals("an overlong paste is cut to six digits, still over the limit", 125, savedGoal())
        composeRule.onNodeWithText("enter 1 to 100,000").assertIsDisplayed()
        goalField().performTextReplacement("100000")
        composeRule.waitUntil(5000) { savedGoal() == 100_000 }
        composeRule.onRoot().captureRoboImage("evidence/settings-custom-goal-max.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-320dpi")
    fun narrowGoalFieldFitsLargeFont() {
        openSettings()
        goalField().performTextReplacement("100000")
        composeRule.waitForIdle()
        goalField().assertIsDisplayed()
        composeRule.onNodeWithText("steps a day").assertIsDisplayed()
        composeRule.onRoot().captureRoboImage("evidence/narrow-settings-large-font.png")
    }

    @Test
    fun historyPositionSurvivesSettingsAndTabSwitch() {
        runBlocking {
            store.clearAll()
            store.seedDemoDataNow(days = 70)
        }
        composeRule.waitForIdle()
        Thread.sleep(300)
        composeRule.onNodeWithText("history").performClick()
        composeRule.onNodeWithText("month").performClick()
        composeRule.onNodeWithContentDescription("previous month").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("september").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("month").assertIsSelected()
        composeRule.onNodeWithText("september").assertIsDisplayed()
        composeRule.onNodeWithText("today").performClick()
        composeRule.onNodeWithText("history").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("month").assertIsSelected()
        composeRule.onNodeWithText("september").assertIsDisplayed()
    }
}
