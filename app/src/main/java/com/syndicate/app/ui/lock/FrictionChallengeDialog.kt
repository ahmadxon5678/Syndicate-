package com.syndicate.app.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

const val LOCK_OFF_STATEMENT =
    "I am choosing short term distraction over my real goals today and I accept that my Syndicate teammates will see I turned my lock off"

const val APP_UNBLOCK_STATEMENT =
    "I am choosing short term distraction over my real goals today and I accept that my Syndicate teammates will see I unblocked this app"

private const val COOLDOWN_SECONDS = 10
private const val MAX_JUMP_PER_CHANGE = 5

/** Lowercases and keeps only letters and digits, so punctuation, spacing and case do not matter. */
private fun normalize(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

/**
 * Effortful friction before the lock is turned off or an app is unblocked: a 10-second cool-down,
 * then the user must type the whole commitment-breaker statement by hand. Pasting (any single change
 * that adds more than 5 characters) is rejected.
 */
@Composable
fun FrictionChallengeDialog(
    title: String,
    statement: String,
    confirmLabel: String = "Confirm Disable",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var secondsLeft by rememberSaveable { mutableStateOf(COOLDOWN_SECONDS) }
    var typed by rememberSaveable { mutableStateOf("") }
    var pasteRejected by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft -= 1
        }
    }

    val unlocked = secondsLeft == 0
    val matches = unlocked && normalize(typed) == normalize(statement)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!unlocked) {
                    Text(
                        "Breathe for $secondsLeft seconds and ask if this aligns with your goals.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    LinearProgressIndicator(
                        progress = { (COOLDOWN_SECONDS - secondsLeft) / COOLDOWN_SECONDS.toFloat() },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        "Type this statement exactly. Your Syndicate will be told.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Text(
                    statement,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = typed,
                    onValueChange = { next ->
                        if (next.length - typed.length > MAX_JUMP_PER_CHANGE) {
                            pasteRejected = true
                        } else {
                            pasteRejected = false
                            typed = next
                        }
                    },
                    enabled = unlocked,
                    label = { Text(if (unlocked) "Type the statement" else "Locked for $secondsLeft s") },
                    supportingText = {
                        Text(
                            if (pasteRejected) "Pasting is not allowed. Type it yourself."
                            else "${normalize(typed).length} / ${normalize(statement).length} characters"
                        )
                    },
                    isError = pasteRejected,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = matches,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep it on") } }
    )
}
