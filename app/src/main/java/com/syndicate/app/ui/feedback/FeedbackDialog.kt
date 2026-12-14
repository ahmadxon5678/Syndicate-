package com.syndicate.app.ui.feedback

import android.app.Activity
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import com.syndicate.app.ui.common.ZoomableImageDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.syndicate.app.data.model.FeedbackCategory
import com.syndicate.app.data.repository.SyndicateRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything the feedback dialog edits, hoisted so it survives hiding the dialog to re-capture the screen. */
class FeedbackState {
    var visible by mutableStateOf(false)
    var category by mutableStateOf(FeedbackCategory.BUG)
    var message by mutableStateOf("")
    var screenshot by mutableStateOf<Bitmap?>(null)
    var sending by mutableStateOf(false)

    /** Captures the current screen first, then opens the dialog with it already attached. */
    fun open(activity: Activity?) {
        if (activity == null) {
            visible = true
            return
        }
        ScreenCapture.capture(activity) { bitmap ->
            screenshot = bitmap
            visible = true
        }
    }

    fun reset() {
        visible = false
        category = FeedbackCategory.BUG
        message = ""
        screenshot = null
        sending = false
    }
}

@Composable
fun rememberFeedbackState(): FeedbackState = remember { FeedbackState() }

class FeedbackViewModel : ViewModel() {
    suspend fun send(category: FeedbackCategory, message: String, screenshot: Bitmap?) {
        val encoded = screenshot?.let { ScreenCapture.encode(it) }
        SyndicateRepository.submitFeedback(category.label, message, encoded)
    }
}

/** Renders the feedback dialog for [state]; place it once near the root of the UI. */
@Composable
fun FeedbackHost(state: FeedbackState, viewModel: FeedbackViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                ScreenCapture.load(context, uri)?.let { state.screenshot = it }
            }
        }
    }

    if (!state.visible) return

    FeedbackDialog(
        state = state,
        onRecapture = {
            val activity = context.findActivity()
            scope.launch {
                // Hide the dialog first so it does not end up in the screenshot.
                state.visible = false
                delay(350)
                if (activity != null) {
                    ScreenCapture.capture(activity) { bitmap ->
                        if (bitmap != null) state.screenshot = bitmap
                        state.visible = true
                    }
                } else {
                    state.visible = true
                }
            }
        },
        onPick = { picker.launch("image/*") },
        onSend = {
            scope.launch {
                state.sending = true
                viewModel.send(state.category, state.message, state.screenshot)
                Toast.makeText(context, "Thanks! Feedback sent to the founder.", Toast.LENGTH_LONG).show()
                state.reset()
            }
        },
        onDismiss = { state.reset() }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackDialog(
    state: FeedbackState,
    onRecapture: () -> Unit,
    onPick: () -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit
) {
    var showLightbox by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!state.sending) onDismiss() },
        title = { Text("Feedback / Bug") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FeedbackCategory.entries.forEach { category ->
                        FilterChip(
                            selected = state.category == category,
                            onClick = { state.category = category },
                            label = { Text(category.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = state.message,
                    onValueChange = { state.message = it },
                    label = { Text("What happened or what should we improve?") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                val screenshot = state.screenshot
                if (screenshot != null) {
                    val preview = remember(screenshot) { screenshot.asImageBitmap() }
                    Image(
                        bitmap = preview,
                        contentDescription = "Attached screenshot",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showLightbox = true }
                    )
                    Text(
                        "Tap the screenshot to inspect it fullscreen",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (showLightbox) {
                        // The original, unscaled capture is shown; only the sent copy is compressed.
                        ZoomableImageDialog(image = preview, onDismiss = { showLightbox = false })
                    }
                    TextButton(onClick = { state.screenshot = null }) { Text("Remove screenshot") }
                } else {
                    Text(
                        "No screenshot attached.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(onClick = onRecapture, modifier = Modifier.fillMaxWidth()) {
                    Text("Capture Current Screen")
                }
                OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                    Text("Pick Screenshot from Gallery")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSend,
                enabled = state.message.isNotBlank() && !state.sending
            ) { Text(if (state.sending) "Sending..." else "Send") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.sending) { Text("Cancel") }
        }
    )
}
