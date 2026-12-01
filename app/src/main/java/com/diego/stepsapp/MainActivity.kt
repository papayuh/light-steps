package com.diego.stepsapp

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.flowWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = StepStore.get(applicationContext)
        setContent {
            LightAppsTheme {
                val context = LocalContext.current
                var granted by remember { mutableStateOf(hasActivityRecognition(context)) }
                var denied by rememberSaveable { mutableStateOf(false) }
                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { ok ->
                    granted = ok
                    // After a first "don't allow" the system will still ask again; only
                    // send people to app settings once it won't.
                    denied = !ok && !shouldShowRequestPermissionRationale(Manifest.permission.ACTIVITY_RECOGNITION)
                }

                // Granting in system Settings doesn't restart the process; re-read on return.
                LifecycleResumeEffect(Unit) {
                    granted = hasActivityRecognition(context)
                    onPauseOrDispose {}
                }

                LaunchedEffect(granted) {
                    if (granted) startStepService(context)
                }

                val sensorPresent = remember { hasStepCounterSensor(context) }
                when {
                    !granted -> PermissionGate(
                        denied = denied,
                        onRequest = { launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION) },
                        onOpenSettings = { context.openAppSettings() },
                    )

                    else -> StepsApp(store = store, sensorPresent = sensorPresent)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Belt-and-braces: if the system killed the service, bring it back.
        if (hasActivityRecognition(this)) startStepService(this)
    }
}

private fun Context.openAppSettings() {
    startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        ),
    )
}

@Composable
private fun PermissionGate(denied: Boolean, onRequest: () -> Unit, onOpenSettings: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .padding(horizontal = ScreenInset, vertical = 32.dp),
    ) {
        Text(
            text = "steps",
            style = WordmarkStyle,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.offset(x = (-4).dp),
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = if (denied) "counting is off" else "count your steps with the phone's own step sensor",
            style = StepsType.Title,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = if (denied) {
                "physical activity permission was declined, so the step sensor can't be read. turn it on in app settings."
            } else {
                "needs the physical activity permission. nothing else: no internet, no location, no account. every number stays on this phone."
            },
            style = StepsType.Body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = if (denied) onOpenSettings else onRequest,
            shape = RoundedCornerShape(4.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(if (denied) "open settings" else "allow physical activity", style = StepsType.Body)
        }
        Spacer(Modifier.weight(1.4f))
        Text(
            text = "permission · activity recognition",
            style = StepsType.Meta,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StepsApp(store: StepStore, sensorPresent: Boolean) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val visibleSnapshot = remember(store, lifecycleOwner) {
        store.snapshot.flowWithLifecycle(lifecycleOwner.lifecycle)
    }
    val loaded by visibleSnapshot.collectAsState(initial = null)
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    // Draw nothing until the first disk read, never a fake "0 steps". The
    // window background matches, so this is a blank page, not a flash.
    val snapshot: StepsSnapshot = loaded ?: return

    // The app on screen keeps the widget honest too (goal change, reset, a
    // device without the service running).
    LaunchedEffect(snapshot.today, snapshot.todaySteps, snapshot.goal) {
        withContext(Dispatchers.IO) { StepsWidget.push(context, snapshot) }
    }

    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(240)) }

    BackHandler(enabled = !showSettings && selectedTab != 0) { selectedTab = 0 }
    // History keeps its span and period across tab switches and a visit to settings.
    val tabState = rememberSaveableStateHolder()

    AnimatedContent(
        targetState = showSettings,
        transitionSpec = {
            if (targetState) {
                (slideInVertically(tween(260)) { it / 16 } + fadeIn(tween(220))) togetherWith fadeOut(tween(120))
            } else {
                fadeIn(tween(220)) togetherWith (slideOutVertically(tween(200)) { it / 16 } + fadeOut(tween(160)))
            }
        },
        label = "settings",
        modifier = Modifier.graphicsLayer { alpha = enter.value },
    ) { settings ->
        if (settings) {
            SettingsScreen(
                goal = snapshot.goal,
                onGoalChange = { goal ->
                    scope.launch {
                        try {
                            store.setGoal(goal)
                        } catch (error: java.io.IOException) {
                            android.util.Log.w("LightSteps", "Could not save the goal", error)
                        }
                    }
                },
                onResetToday = { store.resetToday() },
                onClose = { showSettings = false },
            )
        } else {
            StepsScaffold(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                onOpenSettings = { showSettings = true },
            ) { padding ->
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(tween(260)) { dir * it / 6 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(200)) { -dir * it / 6 } + fadeOut(tween(140)))
                    },
                    label = "tab",
                    modifier = padding,
                ) { tab ->
                    if (tab == 0) {
                        TodayScreen(snapshot = snapshot, sensorPresent = sensorPresent)
                    } else {
                        // Keyed on the date: a new day opens on the current period, not a stale page.
                        tabState.SaveableStateProvider("history-${snapshot.today}") { HistoryScreen(snapshot = snapshot) }
                    }
                }
            }
        }
    }
}
