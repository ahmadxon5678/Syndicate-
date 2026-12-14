package com.syndicate.app.ui.daily

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.syndicate.app.BuildConfig
import com.syndicate.app.data.ai.GoalDecomposer
import com.syndicate.app.data.model.Task

private const val DEMO_MINUTES = 2

/** Picks how long a deep-work session on [task] lasts, then starts it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FocusSessionDialog(
    task: Task,
    onStart: (minutes: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val autoMinutes = GoalDecomposer.windowMinutes(task.timeWindow)?.coerceIn(5, 180)
    val options = buildList {
        add("15m" to 15)
        add("25m" to 25)
        add("45m" to 45)
        add("60m" to 60)
        if (autoMinutes != null && autoMinutes !in listOf(15, 25, 45, 60)) {
            add("Auto: ${autoMinutes}m" to autoMinutes)
        }
        if (BuildConfig.DEBUG) add("2m test" to DEMO_MINUTES)
    }
    var selected by rememberSaveable { mutableStateOf(25) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start Focus Session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(task.action, style = MaterialTheme.typography.titleSmall)
                Text(
                    "Distracting apps stay locked and earned-minute unlocks are disabled. " +
                        "At a random moment you must tap \"I'm Here & Working\" within 90 seconds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    options.forEach { (label, minutes) ->
                        FilterChip(
                            selected = selected == minutes,
                            onClick = { selected = minutes },
                            label = { Text(label) }
                        )
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onStart(selected) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
