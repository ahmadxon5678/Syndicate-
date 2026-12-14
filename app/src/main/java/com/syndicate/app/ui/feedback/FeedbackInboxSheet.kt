package com.syndicate.app.ui.feedback

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.syndicate.app.data.model.FeedbackReport
import com.syndicate.app.data.model.toMarkdown
import com.syndicate.app.ui.common.Base64Image
import com.syndicate.app.ui.common.ZoomableBase64Dialog
import java.text.DateFormat
import java.util.Date

/** What the founder's inbox shows: the live list plus a load error such as "Not connected". */
data class FeedbackInbox(val reports: List<FeedbackReport> = emptyList(), val error: String? = null)

/** Full-screen inbox of tester feedback with zoomable screenshots and a Markdown export. */
@Composable
fun FeedbackInboxSheet(inbox: FeedbackInbox, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Plain remember: a screenshot string is far too large to put in saved instance state.
    var zoomed by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Tester Feedback (${inbox.reports.size})",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) { Text("Close") }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            val markdown = inbox.reports.toMarkdown()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Syndicate feedback", markdown))
                            Toast.makeText(context, "Markdown copied to clipboard", Toast.LENGTH_SHORT).show()
                        },
                        enabled = inbox.reports.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { Text("Export All Feedback as Markdown") }
                    OutlinedButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Syndicate tester feedback")
                                putExtra(Intent.EXTRA_TEXT, inbox.reports.toMarkdown())
                            }
                            context.startActivity(
                                Intent.createChooser(send, "Share feedback").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                        enabled = inbox.reports.isNotEmpty()
                    ) { Text("Share") }
                }

                inbox.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
                if (inbox.reports.isEmpty() && inbox.error == null) {
                    Text(
                        "No feedback yet.",
                        modifier = Modifier.padding(top = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    items(inbox.reports, key = { it.id }) { report ->
                        FeedbackItem(report = report, onZoom = { zoomed = it })
                    }
                }
            }
        }
    }

    zoomed?.let { image -> ZoomableBase64Dialog(base64 = image, onDismiss = { zoomed = null }) }
}

@Composable
private fun FeedbackItem(report: FeedbackReport, onZoom: (String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    report.userDisplayName,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    contentColor = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        report.category,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(report.createdAt))
            Text(
                "${report.deviceModel} • Android ${report.androidVersion} • $time",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "${report.earnedMinutesAtTime} earned min • lock ${if (report.isLockEnabledAtTime) "armed" else "off"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(report.message, style = MaterialTheme.typography.bodyMedium)
            report.screenshotBase64?.let { image ->
                Base64Image(
                    base64 = image,
                    contentDescription = "Screenshot from ${report.userDisplayName}",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onZoom(image) }
                )
                Text(
                    "Tap the screenshot to zoom",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
