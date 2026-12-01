package com.diego.stepsapp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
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
import java.util.Locale

private val GOAL_CHOICES = listOf(4000, 6000, 8000, 10000, 12000)

@OptIn(ExperimentalLayoutApi::class)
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GOAL_CHOICES.forEach { choice ->
                    TextChip(
                        label = "%,d".format(Locale.ENGLISH, choice),
                        selected = goal == choice,
                        onClick = { onGoalChange(choice) },
                    )
                }
            }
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
        SettingsSection(title = "about") {
            Text(
                text = "light steps counts with the phone's step-counter sensor. " +
                    "everything stays on this phone: no internet, no account, no location.",
                style = StepsType.Body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

@Composable
private fun TextChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick),
    ) {
        Text(
            text = label,
            style = StepsType.Meta,
            maxLines = 1,
            softWrap = false,
            color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
            modifier = Modifier
                .background(if (selected) colors.primary else colors.background, RoundedCornerShape(4.dp))
                .border(1.dp, if (selected) colors.primary else colors.outline, RoundedCornerShape(4.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}
