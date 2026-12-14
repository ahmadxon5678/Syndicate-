package com.syndicate.app.ui.profile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.syndicate.app.BuildConfig
import com.syndicate.app.data.game.Badge
import com.syndicate.app.data.game.EmberSkin
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.game.GameState
import com.syndicate.app.data.game.Progression
import com.syndicate.app.notify.Notifier
import com.syndicate.app.ui.design.ChoiceChip
import com.syndicate.app.ui.design.NightBackground
import com.syndicate.app.ui.design.PrimaryButton
import com.syndicate.app.ui.design.ProgressTrack
import com.syndicate.app.ui.design.SecondaryButton
import com.syndicate.app.ui.design.SectionTitle
import com.syndicate.app.ui.design.StatTile
import com.syndicate.app.ui.design.SynCard
import com.syndicate.app.ui.design.SynTextField
import com.syndicate.app.ui.ember.Ember
import com.syndicate.app.ui.ember.EmberMood
import com.syndicate.app.ui.ember.EmberStage
import com.syndicate.app.ui.ember.moodFor
import com.syndicate.app.ui.feedback.FeedbackInboxSheet
import com.syndicate.app.ui.share.ShareCards
import com.syndicate.app.ui.theme.Syn
import com.syndicate.app.widget.EmberWidget
import java.time.LocalDate

private enum class Sheet { NONE, NAME, PRIVACY, DELETE, RECAP, API_KEY, INBOX }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    onFeedback: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val inbox by viewModel.feedback.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var sheet by rememberSaveable { mutableStateOf(Sheet.NONE) }
    val game = state.game

    NightBackground(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SynCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Ember(moodFor(game), EmberStage.forLevel(game.level), game.emberSkin, size = 92.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(state.user.displayName, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                        Text("Level ${game.level} · ${game.rank}", style = MaterialTheme.typography.labelLarge, color = Syn.Gold)
                        Spacer(Modifier.height(6.dp))
                        ProgressTrack(Progression.levelProgress(game.xp), height = 8.dp)
                        Spacer(Modifier.height(4.dp))
                        Text("${game.xp} XP total", style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("${game.streak}", "Day streak", Modifier.weight(1f), accent = Syn.Ember)
                StatTile("${game.longestStreak}", "Best streak", Modifier.weight(1f))
                StatTile("${game.freezes}", "Streak freezes", Modifier.weight(1f), accent = Syn.Sky)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("${game.totalProofs}", "Proofs", Modifier.weight(1f))
                StatTile("${game.totalFocusMinutes / 60}h ${game.totalFocusMinutes % 60}m", "Deep focus", Modifier.weight(1f))
                StatTile("${state.followThrough}%", "Follow-through", Modifier.weight(1f), accent = Syn.Mint)
            }

            SynCard(onClick = { sheet = Sheet.RECAP }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📊", fontSize = 24.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Your weekly recap", style = MaterialTheme.typography.titleSmall)
                        Text("See your last 7 days and share them", style = MaterialTheme.typography.bodySmall, color = Syn.InkSoft)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Syn.InkFaint)
                }
            }

            SectionTitle("Activity")
            SynCard { Heatmap(game) }

            SectionTitle("Badges") {
                Text("${game.badges.size}/${Badge.entries.size}", style = MaterialTheme.typography.labelLarge, color = Syn.Gold)
            }
            SynCard {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    maxItemsInEachRow = 4
                ) {
                    Badge.entries.forEach { badge ->
                        val earned = badge.id in game.badges
                        Column(
                            modifier = Modifier
                                .width(74.dp)
                                .clickable { Toast.makeText(context, badge.detail, Toast.LENGTH_SHORT).show() },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (earned) Syn.Gold.copy(alpha = 0.16f) else Syn.SurfaceHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(badge.icon, fontSize = 26.sp, modifier = Modifier.alpha(if (earned) 1f else 0.25f))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                badge.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (earned) Syn.Ink else Syn.InkFaint,
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                        }
                    }
                }
            }

            SectionTitle("Ember's flame")
            SynCard {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    maxItemsInEachRow = 3
                ) {
                    EmberSkin.entries.forEach { skin ->
                        val unlocked = game.level >= skin.requiredLevel
                        val selected = game.emberSkin == skin
                        Column(
                            modifier = Modifier
                                .width(98.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Syn.SurfaceHigh)
                                .border(1.5.dp, if (selected) Syn.Ember else Color.Transparent, RoundedCornerShape(16.dp))
                                .clickable(enabled = unlocked) { viewModel.selectSkin(skin) }
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Ember(
                                if (unlocked) EmberMood.READY else EmberMood.ASLEEP,
                                EmberStage.SPARK,
                                skin,
                                size = 62.dp
                            )
                            Text(skin.title, style = MaterialTheme.typography.labelMedium)
                            if (!unlocked) {
                                Text("Level ${skin.requiredLevel}", style = MaterialTheme.typography.labelSmall, color = Syn.InkFaint)
                            }
                        }
                    }
                }
            }

            SectionTitle("Shop")
            SynCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🧊", fontSize = 26.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Streak Freeze", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Covers one missed day. You hold ${game.freezes}/${GameEngine.MAX_FREEZES}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Syn.InkSoft
                        )
                    }
                    SecondaryButton(
                        "${GameEngine.FREEZE_COST_MINUTES}m",
                        {
                            val bought = viewModel.buyFreeze()
                            Toast.makeText(
                                context,
                                if (bought) "Streak Freeze added" else "You need ${GameEngine.FREEZE_COST_MINUTES} unlock minutes and a free slot",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        height = 40.dp,
                        tint = Syn.Gold
                    )
                }
            }

            SectionTitle("Reminders")
            SynCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Notifications", style = MaterialTheme.typography.titleSmall)
                        Text("Plan reminder and evening streak saver", style = MaterialTheme.typography.bodySmall, color = Syn.InkSoft)
                    }
                    Switch(
                        checked = game.notificationsOn,
                        onCheckedChange = viewModel::setNotifications,
                        colors = SwitchDefaults.colors(checkedTrackColor = Syn.Ember, checkedThumbColor = Syn.Night)
                    )
                }
                if (game.notificationsOn) {
                    Spacer(Modifier.height(10.dp))
                    Text("Morning plan", style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(7, 8, 9, 10, 12).forEach { hour ->
                            ChoiceChip("%02d:00".format(hour), game.reminderHour == hour, { viewModel.setReminderHours(hour, game.eveningHour) })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Evening streak saver", style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(18, 19, 20, 21, 22).forEach { hour ->
                            ChoiceChip("%02d:00".format(hour), game.eveningHour == hour, { viewModel.setReminderHours(game.reminderHour, hour) })
                        }
                    }
                }
            }

            SectionTitle("Account")
            SynCard(padding = 4.dp) {
                SettingRow("Change my name") { sheet = Sheet.NAME }
                SettingRow("Add Ember to my home screen") {
                    if (!EmberWidget.requestPin(context)) toast(context, "Long-press your home screen, then add the Syndicate widget")
                }
                SettingRow("Send feedback or report a bug", onClick = onFeedback)
                SettingRow("Privacy policy") { sheet = Sheet.PRIVACY }
                SettingRow("Delete my account", color = Syn.Rose) { sheet = Sheet.DELETE }
            }

            if (state.isFounder) {
                SectionTitle("Founder")
                SynCard {
                    Text(
                        "Follow-through ${state.followThrough}% · ${state.user.totalDistractionsBlocked} launches stopped · " +
                            "${state.user.totalMinutesEarned}m earned",
                        style = MaterialTheme.typography.bodySmall,
                        color = Syn.InkSoft
                    )
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("Tester feedback (${inbox.reports.size})", { sheet = Sheet.INBOX }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Check-in in 5s", { toast(context, viewModel.fireDemoCheckIn(context)) }, Modifier.weight(1f))
                        SecondaryButton("+15m / reset", { toast(context, viewModel.toggleDemoMinutes()) }, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Reset demo", { toast(context, viewModel.resetDemoTeammates()) }, Modifier.weight(1f))
                        SecondaryButton(
                            if (state.demoEnabled) "Hide demo" else "Show demo",
                            { viewModel.setDemoEnabled(!state.demoEnabled) },
                            Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("AI key on this phone", { sheet = Sheet.API_KEY }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Run reminders now", { Notifier.evaluate(context.applicationContext) }, Modifier.fillMaxWidth())
                }
            }

            Text(
                "Syndicate ${BuildConfig.VERSION_NAME}  ·  ID ${state.user.uid.take(8)}",
                style = MaterialTheme.typography.labelSmall,
                color = Syn.InkFaint,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { copyId(context, state.user.uid) }
                    .padding(vertical = 8.dp)
            )
            Spacer(Modifier.height(6.dp))
        }
    }

    when (sheet) {
        Sheet.NAME -> NameDialog(state.user.displayName, { viewModel.setName(it) }, { sheet = Sheet.NONE })
        Sheet.PRIVACY -> TextSheet("Privacy policy", PRIVACY_TEXT) { sheet = Sheet.NONE }
        Sheet.RECAP -> RecapDialog(game = game, onDismiss = { sheet = Sheet.NONE })
        Sheet.INBOX -> FeedbackInboxSheet(inbox = inbox, onDismiss = { sheet = Sheet.NONE })
        Sheet.API_KEY -> NameDialog("", { viewModel.setApiKey(it) }, { sheet = Sheet.NONE }, title = "AI key (blank removes it)", allowEmpty = true)
        Sheet.DELETE -> AlertDialog(
            onDismissRequest = { sheet = Sheet.NONE },
            containerColor = Syn.Surface,
            title = { Text("Delete your account?") },
            text = {
                Text(
                    "This permanently erases your tasks, proofs, XP, streaks and your place in your Syndicate. It can't be undone.",
                    color = Syn.InkSoft
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteAccount(context.applicationContext) }) { Text("Delete forever", color = Syn.Rose) }
            },
            dismissButton = { TextButton(onClick = { sheet = Sheet.NONE }) { Text("Keep my account", color = Syn.InkSoft) } }
        )

        Sheet.NONE -> Unit
    }
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

private fun copyId(context: Context, uid: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Syndicate ID", uid))
    toast(context, "Your ID was copied")
}

@Composable
private fun SettingRow(text: String, color: Color = Syn.Ink, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Syn.InkFaint)
    }
}

/** Sixteen weeks of effort, one square per day. */
@Composable
private fun Heatmap(game: GameState) {
    val today = LocalDate.now()
    val daysFromMonday = today.dayOfWeek.value - 1L
    val firstMonday = today.minusDays(daysFromMonday + 7L * 15)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        (0L until 16L).forEach { week ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                (0L until 7L).forEach { dayIndex ->
                    val day = firstMonday.plusDays(week * 7 + dayIndex)
                    val xp = game.dayXp[day.toString()] ?: 0
                    val color = when {
                        day.isAfter(today) -> Color.Transparent
                        day.toString() in game.frozenDays -> Syn.Sky.copy(alpha = 0.55f)
                        xp == 0 -> Syn.SurfaceHigh
                        xp < 40 -> Syn.Ember.copy(alpha = 0.35f)
                        xp < 100 -> Syn.Ember.copy(alpha = 0.65f)
                        else -> Syn.Ember
                    }
                    Box(
                        Modifier
                            .size(15.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(color)
                    )
                }
            }
        }
    }
}

@Composable
private fun NameDialog(
    initial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Your name",
    allowEmpty: Boolean = false
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Syn.Surface,
        title = { Text(title) },
        text = { SynTextField(value, { value = it }, "") },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(value)
                    onDismiss()
                },
                enabled = allowEmpty || value.isNotBlank()
            ) { Text("Save", color = Syn.Ember) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Syn.InkSoft) } }
    )
}

@Composable
private fun TextSheet(title: String, body: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        NightBackground {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close", color = Syn.Ember) }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Syn.InkSoft,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

/** The week in review, with a one-tap shareable image. */
@Composable
fun RecapDialog(game: GameState, onDismiss: () -> Unit) {
    val stats = remember(game) { recapFor(game) }
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        NightBackground {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Ember(EmberMood.BLAZING, EmberStage.forLevel(game.level), game.emberSkin, size = 130.dp)
                Text("Your week", style = MaterialTheme.typography.displaySmall)
                Text(
                    when {
                        stats.activeDays >= 6 -> "An outstanding week."
                        stats.activeDays >= 3 -> "Solid progress."
                        stats.activeDays >= 1 -> "You showed up. Build on it."
                        else -> "A fresh week starts now."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = Syn.InkSoft
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("${stats.proofs}", "Proofs", Modifier.weight(1f), accent = Syn.Gold)
                    StatTile("${stats.focusMinutes / 60}h ${stats.focusMinutes % 60}m", "Deep focus", Modifier.weight(1f), accent = Syn.Gold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("${stats.resisted}", "Distractions beaten", Modifier.weight(1f), accent = Syn.Mint)
                    StatTile("${stats.activeDays}/7", "Days you showed up", Modifier.weight(1f), accent = Syn.Mint)
                }
                Spacer(Modifier.weight(1f))
                PrimaryButton("Share my week", { ShareCards.shareRecap(context, stats) }, Modifier.fillMaxWidth())
                TextButton(onClick = onDismiss) {
                    Text("Close", color = Syn.InkSoft, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private const val PRIVACY_TEXT = """Syndicate helps you keep promises to yourself and your friends. This policy explains what the app handles.

What we store
• Your display name, and an anonymous account ID created automatically. We don't ask for your email or phone number.
• Your missions, proof photos, reviews, reactions, XP, streaks and lock status. These are stored in Google Firebase so your Syndicate can see them.
• Feedback you choose to send, including any screenshot you attach, plus your device model and Android version.

Who can see it
Your name, missions, proof photos, level, streak and lock status are visible to the members of your Syndicate. Nothing is public. We never sell your data and there are no ads.

Proof photos and AI checks
Proofs are taken live in the app. A small copy of each photo is stored with your mission. To check that a proof matches the mission, that copy may be sent to an AI provider (Google Gemini or Groq) for analysis.

Usage access and overlay
Syndicate uses Android Usage Access to notice when you open an app on your blocked list and to show your time on those apps. That data stays on your phone and is never uploaded. The overlay permission is used only to show the pause screen over apps you chose to block.

Children
Syndicate is not intended for children under 13.

Your choices
You can leave a Syndicate at any time. You can delete your account in the You tab under Account. Deleting removes your tasks, proofs, profile and sign-in. Feedback you sent is kept until you ask us to remove it through the in-app feedback form.

Changes
If this policy changes we'll update it here and show the new version in the app."""
