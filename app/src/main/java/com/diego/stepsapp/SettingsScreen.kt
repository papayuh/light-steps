package com.diego.stepsapp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import java.util.Locale

/** Largest goal the field accepts; matches the largest day total the store treats as real. */
internal const val MAX_GOAL = 100_000

@Composable
internal fun SettingsScreen(
    goal: Int,
    onGoalChange: (Int) -> Unit,
    onResetToday: suspend () -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    var resetMessage by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onClose)
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 8.dp, end = ScreenInset, top = 8.dp),
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("settings", style = WordmarkStyle.copy(fontSize = 40.sp, lineHeight = 48.sp), color = MaterialTheme.colorScheme.onBackground)
        }
        SettingsSection(title = "daily goal") {
            GoalField(goal = goal, onGoalChange = onGoalChange)
        }
        SettingsSection(title = "correct today's count") {
            Text(
                "sets today back to 0. history and goal stay as they are. " +
                    "counting resumes after the sensor's next reading sets a new baseline.",
                style = StepsType.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (confirmReset) {
                Text("reset today's steps? this can't be undone.", style = StepsType.Body, color = MaterialTheme.colorScheme.onBackground)
                Row(Modifier.offset(x = (-12).dp)) {
                    TextButton(enabled = !resetting, onClick = {
                        scope.launch {
                            resetting = true
                            try {
                                onResetToday()
                                confirmReset = false
                                resetMessage = "today reset"
                            } catch (_: IOException) {
                                resetMessage = "could not reset; try again"
                            } finally {
                                resetting = false
                            }
                        }
                    }) { Text(if (resetting) "resetting…" else "reset to 0", color = MaterialTheme.colorScheme.error) }
                    TextButton(enabled = !resetting, onClick = { confirmReset = false }) { Text("cancel") }
                }
            } else {
                TextButton(
                    onClick = { confirmReset = true; resetMessage = null },
                    modifier = Modifier.offset(x = (-12).dp),
                ) { Text("reset today") }
            }
            resetMessage?.let { Text(it, style = StepsType.Meta, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = ScreenInset, vertical = 16.dp)) {
        Text(title, style = StepsType.Meta, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.padding(top = 12.dp)) { content() }
    }
}

/** Any whole number of steps; saved as soon as it is a valid goal. */
@Composable
private fun GoalField(goal: Int, onGoalChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf(goal.toString()) }
    val valid = text.toIntOrNull()?.let { it in 1..MAX_GOAL } == true
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = text,
            onValueChange = { input ->
                // Digits only, so pasted text, minus signs and separators cannot get in.
                val digits = input.filter { it in '0'..'9' }.take(MAX_GOAL.toString().length)
                text = digits
                digits.toIntOrNull()?.takeIf { it in 1..MAX_GOAL }?.let(onGoalChange)
            },
            singleLine = true,
            textStyle = StepsType.Title.copy(color = colors.onBackground),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier
                .width(132.dp)
                .semantics { contentDescription = "daily goal in steps" }
                .border(1.dp, if (valid) colors.outline else colors.tertiary, RoundedCornerShape(4.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = if (valid) "steps a day" else "enter 1 to ${"%,d".format(Locale.ENGLISH, MAX_GOAL)}",
            style = StepsType.Meta,
            color = if (valid) colors.onSurfaceVariant else colors.tertiary,
        )
    }
}
