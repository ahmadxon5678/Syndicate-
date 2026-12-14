package com.syndicate.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.syndicate.app.data.model.Task
import com.syndicate.app.ui.theme.Syn

/** The AI check on a proof: green at 75 and up, amber from 40 to 74, red below 40. Draws nothing until audited. */
@Composable
fun AiAuditBadge(task: Task, modifier: Modifier = Modifier) {
    val score = task.aiConfidenceScore ?: return
    val (title, color) = when {
        score >= 75 -> "AI check: looks real ($score%)" to Syn.Mint
        score >= 40 -> "AI check: not sure ($score%)" to Syn.Gold
        else -> "AI check: looks like B.S. ($score%)" to Syn.Rose
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color)
        task.aiAuditReason?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = Syn.InkSoft)
        }
    }
}
