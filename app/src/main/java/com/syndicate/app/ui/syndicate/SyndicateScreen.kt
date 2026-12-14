package com.syndicate.app.ui.syndicate

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.syndicate.app.data.game.EmberSkin
import com.syndicate.app.data.model.Task
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.ui.common.AiAuditBadge
import com.syndicate.app.ui.common.ProofImage
import com.syndicate.app.ui.design.Avatar
import com.syndicate.app.ui.design.NightBackground
import com.syndicate.app.ui.design.Pill
import com.syndicate.app.ui.design.PrimaryButton
import com.syndicate.app.ui.design.ProgressTrack
import com.syndicate.app.ui.design.SecondaryButton
import com.syndicate.app.ui.design.SectionTitle
import com.syndicate.app.ui.design.SynCard
import com.syndicate.app.ui.design.SynTextField
import com.syndicate.app.ui.theme.Syn
import java.time.LocalDate

private enum class SyndicateDialog { NONE, CREATE, JOIN, LEAVE }

private val REACTIONS = listOf("🔥", "💪", "👏", "😂")

@Composable
fun SyndicateScreen(
    modifier: Modifier = Modifier,
    viewModel: SyndicateViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var dialog by rememberSaveable { mutableStateOf(SyndicateDialog.NONE) }
    var reportTask by remember { mutableStateOf<Task?>(null) }

    NightBackground(modifier = modifier, glow = Syn.Violet) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("YOUR SYNDICATE", style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
                        Text(state.syndicate.name, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
                    }
                    Pill("${state.syndicate.sharedStreakDays}", color = Syn.Ember, leading = "🔥")
                }
            }

            message?.let { text ->
                item {
                    SynCard(padding = 12.dp, onClick = viewModel::clearMessage) {
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (state.solo) {
                item { InviteHero(state, context) }
            } else {
                item { HealthCard(state) }
            }

            item { RaidCard(state) }

            if (!state.solo) {
                item { LeaderboardCard(state, onNudge = viewModel::nudge) }
                item {
                    InviteStrip(state, context)
                }
            }

            items(state.members.filter { it.lockRecentlyDisabled && !it.isYou }, key = { "lock-" + it.uid }) { member ->
                SynCard(color = Syn.Rose.copy(alpha = 0.10f), borderColor = Syn.Rose.copy(alpha = 0.35f), padding = 14.dp) {
                    Text(
                        "⚠️ ${member.name} went through the friction challenge and turned OFF their Friction Lock!",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            item { SectionTitle("Proof feed") }

            if (state.feed.isEmpty()) {
                item {
                    Text(
                        "Nothing yet. Proofs from the last two days show up here.",
                        color = Syn.InkSoft,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            items(state.feed, key = { it.id }) { task ->
                FeedCard(
                    task = task,
                    uid = state.currentUid,
                    skin = state.members.firstOrNull { it.uid == task.userId }?.skin ?: EmberSkin.EMBER,
                    showSimulate = state.demoEnabled,
                    onVerify = { viewModel.verify(task.id) },
                    onCallBs = { viewModel.callBullshit(task.id) },
                    onSimulateVerify = { viewModel.simulateVerify(task.id) },
                    onSimulateBs = { viewModel.simulateBsFlag(task.id) },
                    onReact = { emoji -> viewModel.react(task.id, emoji) },
                    onReport = { reportTask = task }
                )
            }

            item {
                SectionTitle("Manage")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Join by code", { dialog = SyndicateDialog.JOIN }, Modifier.weight(1f), enabled = !busy)
                    SecondaryButton("Create new", { dialog = SyndicateDialog.CREATE }, Modifier.weight(1f), enabled = !busy)
                }
                if (!state.solo) {
                    TextButton(onClick = { dialog = SyndicateDialog.LEAVE }, modifier = Modifier.fillMaxWidth()) {
                        Text("Leave this Syndicate", color = Syn.InkFaint)
                    }
                }
            }
        }
    }

    when (dialog) {
        SyndicateDialog.CREATE -> TextInputDialog(
            title = "Create a new Syndicate",
            hint = "Syndicate name",
            confirmLabel = "Create",
            allowEmpty = true,
            onConfirm = {
                viewModel.createSyndicate(it)
                dialog = SyndicateDialog.NONE
            },
            onDismiss = { dialog = SyndicateDialog.NONE }
        )

        SyndicateDialog.JOIN -> TextInputDialog(
            title = "Join with a code",
            hint = "6-character code",
            confirmLabel = "Join",
            transform = { raw -> raw.uppercase().filter { it.isLetterOrDigit() }.take(6) },
            onConfirm = {
                viewModel.joinByCode(it)
                dialog = SyndicateDialog.NONE
            },
            onDismiss = { dialog = SyndicateDialog.NONE }
        )

        SyndicateDialog.LEAVE -> AlertDialog(
            onDismissRequest = { dialog = SyndicateDialog.NONE },
            containerColor = Syn.SurfaceHigh,
            title = { Text("Leave ${state.syndicate.name}?") },
            text = { Text("Your personal streak and XP stay with you. Your teammates will no longer see your proofs.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.leave()
                    dialog = SyndicateDialog.NONE
                }) { Text("Leave", color = Syn.Rose) }
            },
            dismissButton = { TextButton(onClick = { dialog = SyndicateDialog.NONE }) { Text("Stay") } }
        )

        SyndicateDialog.NONE -> Unit
    }

    reportTask?.let { task ->
        TextInputDialog(
            title = "Report ${task.userDisplayName}",
            hint = "What's wrong with this post?",
            confirmLabel = "Report and hide",
            onConfirm = {
                viewModel.report(task, it)
                reportTask = null
            },
            onDismiss = { reportTask = null }
        )
    }
}

@Composable
private fun InviteHero(state: SyndicateUiState, context: Context) {
    SynCard(borderColor = Syn.Violet.copy(alpha = 0.5f)) {
        Text("🤝", fontSize = 34.sp)
        Spacer(Modifier.height(6.dp))
        Text("Add 2 friends and this gets real", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "They review your proofs, you review theirs, and you race each week. Until then, the AI checks your photos so your streak still counts.",
            style = MaterialTheme.typography.bodyMedium,
            color = Syn.InkSoft
        )
        Spacer(Modifier.height(12.dp))
        CodeBox(state.syndicate.inviteCode, context)
        Spacer(Modifier.height(10.dp))
        PrimaryButton(
            "Invite friends",
            { shareCode(context, state.syndicate.name, state.syndicate.inviteCode) },
            Modifier.fillMaxWidth(),
            icon = Icons.Default.PersonAdd,
            brush = Syn.VioletGradient,
            contentColor = androidx.compose.ui.graphics.Color.White
        )
    }
}

@Composable
private fun CodeBox(code: String, context: Context) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Syn.SurfaceHigh)
            .clickable { copyCode(context, code) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(code, style = MaterialTheme.typography.headlineSmall, letterSpacing = 5.sp, modifier = Modifier.weight(1f))
        Icon(Icons.Default.ContentCopy, contentDescription = "Copy code", tint = Syn.InkSoft, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun InviteStrip(state: SyndicateUiState, context: Context) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { CodeBox(state.syndicate.inviteCode, context) }
        IconButton(onClick = { shareCode(context, state.syndicate.name, state.syndicate.inviteCode) }) {
            Icon(Icons.Default.Share, contentDescription = "Share invite", tint = Syn.Ink)
        }
    }
}

@Composable
private fun HealthCard(state: SyndicateUiState) {
    val sameDay = state.syndicate.integrityDay == LocalDate.now().toString()
    val hp = if (sameDay) state.syndicate.integrityHp else 100
    val breaches = if (sameDay) state.syndicate.breachCount else 0
    val label = when {
        hp >= 75 -> "Ironclad"
        hp >= 40 -> "Compromised"
        else -> "Critical"
    }
    val brush: Brush = when {
        hp >= 75 -> Syn.MintGradient
        hp >= 40 -> Syn.EmberGradient
        else -> Syn.RoseGradient
    }
    SynCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Squad health", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(label, style = MaterialTheme.typography.labelLarge, color = Syn.InkSoft)
            Spacer(Modifier.width(8.dp))
            Text("$hp%", style = MaterialTheme.typography.titleSmall, color = Syn.Ink)
        }
        Spacer(Modifier.height(8.dp))
        ProgressTrack(hp / 100f, brush = brush)
        if (breaches > 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                "$breaches breach${if (breaches == 1) "" else "es"} today. Verified proofs heal the squad.",
                style = MaterialTheme.typography.labelMedium,
                color = Syn.InkFaint
            )
        }
    }
}

/** A shared weekly goal: everyone's proofs fill the same bar. */
@Composable
private fun RaidCard(state: SyndicateUiState) {
    SynCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Weekly raid", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                "${state.weekProofs.coerceAtMost(state.weekTarget)}/${state.weekTarget} proofs",
                style = MaterialTheme.typography.labelLarge,
                color = Syn.Gold
            )
        }
        Spacer(Modifier.height(8.dp))
        ProgressTrack(state.weekProofs / state.weekTarget.toFloat(), brush = Syn.VioletGradient)
        Spacer(Modifier.height(6.dp))
        Text(
            if (state.weekProofs >= state.weekTarget) "Raid cleared. Legendary week." else "Fill the bar together before Sunday night.",
            style = MaterialTheme.typography.labelMedium,
            color = Syn.InkFaint
        )
    }
}

@Composable
private fun LeaderboardCard(state: SyndicateUiState, onNudge: (MemberLine) -> Unit) {
    SynCard {
        Text("This week", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(10.dp))
        state.members.forEachIndexed { index, member ->
            if (index > 0) Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (index) {
                        0 -> "🥇"
                        1 -> "🥈"
                        2 -> "🥉"
                        else -> "${index + 1}"
                    },
                    modifier = Modifier.width(30.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = Syn.InkFaint
                )
                Avatar(member.name, member.skin, size = 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (member.isYou) "${member.name} (you)" else member.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Default.Shield,
                            contentDescription = if (member.lockArmed) "Lock armed" else "Lock off",
                            tint = if (member.lockArmed) Syn.Mint else Syn.Rose,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        when {
                            member.benched -> "Benched (inactive 48h+)"
                            member.provedToday -> "Proved today · 🔥 ${member.streak}"
                            else -> "Nothing yet today · 🔥 ${member.streak}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            member.benched -> Syn.Rose
                            member.provedToday -> Syn.Mint
                            else -> Syn.InkFaint
                        }
                    )
                }
                if (!member.isYou && !member.provedToday) {
                    TextButton(onClick = { onNudge(member) }) { Text("Nudge", color = Syn.Gold) }
                } else {
                    Text("${member.weeklyXp} XP", style = MaterialTheme.typography.labelLarge, color = Syn.InkSoft)
                }
            }
        }
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    hint: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    allowEmpty: Boolean = false,
    transform: (String) -> String = { it }
) {
    var value by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Syn.Surface,
        title = { Text(title) },
        text = { SynTextField(value, { value = transform(it) }, hint) },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim()) },
                enabled = allowEmpty || value.isNotBlank()
            ) { Text(confirmLabel, color = Syn.Ember) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Syn.InkSoft) } }
    )
}

@Composable
private fun FeedCard(
    task: Task,
    uid: String,
    skin: EmberSkin,
    showSimulate: Boolean,
    onVerify: () -> Unit,
    onCallBs: () -> Unit,
    onSimulateVerify: () -> Unit,
    onSimulateBs: () -> Unit,
    onReact: (String) -> Unit,
    onReport: () -> Unit
) {
    val mine = task.userId == uid
    var menuOpen by remember { mutableStateOf(false) }
    SynCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(task.userDisplayName, skin, size = 36.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (mine) "You" else task.userDisplayName, style = MaterialTheme.typography.titleSmall)
                Text(task.timeWindow, style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
            }
            StatusPill(task)
            if (!mine) {
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.MoreHoriz, contentDescription = "More", tint = Syn.InkFaint)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Report and hide") }, onClick = { menuOpen = false; onReport() })
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(task.action, style = MaterialTheme.typography.titleMedium)
        Text(task.proofDescription, style = MaterialTheme.typography.bodySmall, color = Syn.InkSoft)

        if (task.proofPhotoBase64 != null || task.proofPhotoUrl != null) {
            Spacer(Modifier.height(10.dp))
            ProofImage(
                task = task,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(RoundedCornerShape(16.dp))
            )
        }

        if (task.passedMidTaskCheckIn || task.missedMidTaskCheckIn) {
            Spacer(Modifier.height(8.dp))
            if (task.passedMidTaskCheckIn) {
                Pill("Check-in verified", color = Syn.Mint, leading = "⚡")
            } else {
                Pill("Missed mid-task check-in", color = Syn.Rose, leading = "⚠️")
            }
        }
        if (task.aiConfidenceScore != null) {
            Spacer(Modifier.height(8.dp))
            AiAuditBadge(task)
        }

        Spacer(Modifier.height(10.dp))
        ReactionRow(task, uid, onReact)

        if (task.status == TaskStatus.AWAITING_PEER_REVIEW) {
            if (!mine) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Call B.S.", onCallBs, Modifier.weight(1f), tint = Syn.Rose)
                    PrimaryButton(
                        "Verify +15m",
                        onVerify,
                        Modifier
                            .weight(1.3f)
                            .height(50.dp),
                        brush = Syn.MintGradient
                    )
                }
            } else if (showSimulate) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Sim verify", onSimulateVerify, Modifier.weight(1f))
                    SecondaryButton("Sim B.S.", onSimulateBs, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ReactionRow(task: Task, uid: String, onReact: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        REACTIONS.forEach { emoji ->
            val count = task.reactions.values.count { it == emoji }
            val mineSelected = task.reactions[uid] == emoji
            val shape = RoundedCornerShape(50)
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(if (mineSelected) Syn.Ember.copy(alpha = 0.18f) else Syn.SurfaceHigh)
                    .border(1.dp, if (mineSelected) Syn.Ember else Syn.Stroke, shape)
                    .clickable { onReact(emoji) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(emoji, fontSize = 14.sp)
                if (count > 0) {
                    Spacer(Modifier.width(4.dp))
                    Text("$count", style = MaterialTheme.typography.labelMedium, color = Syn.InkSoft)
                }
            }
        }
    }
}

@Composable
private fun StatusPill(task: Task) {
    val verifiedByAi = task.verifiedByUid == SyndicateRepository.AI_AUDITOR_UID
    val (label, color) = when (task.status) {
        TaskStatus.PENDING -> "Open" to Syn.InkSoft
        TaskStatus.AWAITING_PEER_REVIEW -> "Needs review" to Syn.Violet
        TaskStatus.VERIFIED -> (if (verifiedByAi) "AI verified" else "Verified") to Syn.Mint
        TaskStatus.FAILED -> "Failed" to Syn.Rose
        TaskStatus.BS_FLAGGED -> "B.S. called" to Syn.Rose
    }
    Pill(label, color = color)
}

private fun copyCode(context: Context, code: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Syndicate invite code", code))
    Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
}

private fun shareCode(context: Context, syndicateName: String, code: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(
            Intent.EXTRA_TEXT,
            "Join my Syndicate \"$syndicateName\" and keep me honest. Get the Syndicate app, then enter code $code."
        )
    }
    context.startActivity(Intent.createChooser(send, "Invite friends").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
