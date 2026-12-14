package com.syndicate.app.ui.lock

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.service.FrictionLock
import com.syndicate.app.ui.design.ChoiceChip
import com.syndicate.app.ui.design.NightBackground
import com.syndicate.app.ui.design.Pill
import com.syndicate.app.ui.design.SecondaryButton
import com.syndicate.app.ui.design.SectionTitle
import com.syndicate.app.ui.design.StatTile
import com.syndicate.app.ui.design.SynCard
import com.syndicate.app.ui.design.SynTextField
import com.syndicate.app.ui.theme.Syn

private data class SchedulePreset(val label: String, val start: Int, val end: Int)

private val PRESETS = listOf(
    SchedulePreset("School hours", 8 * 60, 15 * 60),
    SchedulePreset("Work hours", 9 * 60, 17 * 60),
    SchedulePreset("Evenings", 17 * 60, 23 * 60)
)

private enum class Disclosure { NONE, USAGE, OVERLAY }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LockEngineScreen(
    modifier: Modifier = Modifier,
    viewModel: LockEngineViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val installed by viewModel.installed.collectAsStateWithLifecycle()
    val distractedToday by viewModel.distractedToday.collectAsStateWithLifecycle()
    val distractedYesterday by viewModel.distractedYesterday.collectAsStateWithLifecycle()

    var usageGranted by remember { mutableStateOf(FrictionLock.hasUsageAccess(context)) }
    var overlayGranted by remember { mutableStateOf(FrictionLock.hasOverlayPermission(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        usageGranted = FrictionLock.hasUsageAccess(context)
        overlayGranted = FrictionLock.hasOverlayPermission(context)
        viewModel.refreshScreenTime()
    }

    var disclosure by remember { mutableStateOf(Disclosure.NONE) }
    var showLockChallenge by rememberSaveable { mutableStateOf(false) }
    var pendingUnblock by rememberSaveable { mutableStateOf<String?>(null) }
    var showAllApps by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }

    val ready = usageGranted && overlayGranted
    val blockedApps = installed.filter { it.packageName in state.blocklist }
    val otherApps = installed.filter {
        it.packageName !in state.blocklist &&
            (search.isBlank() || it.label.contains(search, ignoreCase = true))
    }

    NightBackground(modifier = modifier, glow = if (state.lockEnabled) Syn.Mint else Syn.Rose) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ShieldHero(
                    armed = state.lockEnabled && state.serviceRunning,
                    lockEnabled = state.lockEnabled,
                    unlockSeconds = state.unlockRemainingSeconds,
                    ready = ready,
                    onToggle = { enable ->
                        if (enable) viewModel.setLockEnabled(context, true) else showLockChallenge = true
                    }
                )
            }

            if (!ready) {
                item {
                    SynCard {
                        Text("Two steps to arm it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Android needs your OK before Syndicate can pause distracting apps.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Syn.InkSoft
                        )
                        Spacer(Modifier.height(12.dp))
                        SetupRow("1", "See which app is open", usageGranted) { disclosure = Disclosure.USAGE }
                        Spacer(Modifier.height(8.dp))
                        SetupRow("2", "Show the pause screen", overlayGranted) { disclosure = Disclosure.OVERLAY }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("${state.distractionsBlocked}", "Launches stopped", Modifier.weight(1f), accent = Syn.Mint)
                    StatTile("${state.game.totalResists}", "Walked away", Modifier.weight(1f), accent = Syn.Gold)
                    StatTile(
                        "${distractedToday}m",
                        when {
                            distractedYesterday == 0 -> "On blocked apps today"
                            distractedToday <= distractedYesterday -> "Today, ${distractedYesterday - distractedToday}m less than yesterday"
                            else -> "Today, ${distractedToday - distractedYesterday}m more than yesterday"
                        },
                        Modifier.weight(1f)
                    )
                }
            }

            item {
                SynCard {
                    Text("Your time bank", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${state.earnedMinutes}", style = MaterialTheme.typography.displaySmall, color = Syn.Gold)
                        Spacer(Modifier.width(6.dp))
                        Text("unlock minutes", style = MaterialTheme.typography.bodyMedium, color = Syn.InkSoft, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Text(
                        "Earn them with verified proofs and focus sessions. You also get one free 5-minute pass a day" +
                            if (GameEngine.freePassAvailable()) " (ready)." else " (used).",
                        style = MaterialTheme.typography.bodySmall,
                        color = Syn.InkSoft
                    )
                }
            }

            item {
                SynCard {
                    Text("When is the lock active?", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip("Always", state.game.scheduleAlways, { viewModel.setSchedule(true, state.game.scheduleStart, state.game.scheduleEnd) })
                        PRESETS.forEach { preset ->
                            ChoiceChip(
                                preset.label,
                                !state.game.scheduleAlways && state.game.scheduleStart == preset.start && state.game.scheduleEnd == preset.end,
                                { viewModel.setSchedule(false, preset.start, preset.end) }
                            )
                        }
                    }
                }
            }

            item {
                SectionTitle("Blocked apps") {
                    Pill("${blockedApps.size}", color = Syn.InkSoft)
                }
            }

            if (blockedApps.isEmpty()) {
                item {
                    Text(
                        "None of your blocked apps are installed yet. Add some below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Syn.InkSoft
                    )
                }
            }

            items(blockedApps, key = { "blocked-" + it.packageName }) { app ->
                AppRow(app.label, app.icon, checked = true) { pendingUnblock = app.packageName }
            }

            item {
                SecondaryButton(
                    if (showAllApps) "Hide other apps" else "Block more apps",
                    { showAllApps = !showAllApps },
                    Modifier.fillMaxWidth()
                )
            }

            if (showAllApps) {
                item { SynTextField(search, { search = it }, "Search apps") }
                items(otherApps, key = { "other-" + it.packageName }) { app ->
                    AppRow(app.label, app.icon, checked = false) { viewModel.setBlocked(app.packageName, true) }
                }
            }
        }
    }

    when (disclosure) {
        Disclosure.USAGE -> DisclosureDialog(
            title = "Usage access",
            body = "Syndicate uses Android's Usage Access to notice when you open an app on your blocked list, and to " +
                "show you how long you spent in those apps. This data stays on your phone and is never uploaded or shared.",
            onContinue = {
                disclosure = Disclosure.NONE
                launchSettings(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            },
            onDismiss = { disclosure = Disclosure.NONE }
        )

        Disclosure.OVERLAY -> DisclosureDialog(
            title = "Display over other apps",
            body = "Syndicate uses this permission only to show its pause screen on top of an app on your blocked list. " +
                "It doesn't read anything on your screen, and you can turn it off at any time.",
            onContinue = {
                disclosure = Disclosure.NONE
                launchSettings(
                    context,
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                )
            },
            onDismiss = { disclosure = Disclosure.NONE }
        )

        Disclosure.NONE -> Unit
    }

    if (showLockChallenge) {
        FrictionChallengeDialog(
            title = "Turn off Friction Lock?",
            statement = LOCK_OFF_STATEMENT,
            onConfirm = {
                viewModel.setLockEnabled(context, false)
                showLockChallenge = false
            },
            onDismiss = { showLockChallenge = false }
        )
    }

    pendingUnblock?.let { packageName ->
        FrictionChallengeDialog(
            title = "Unblock this app?",
            statement = APP_UNBLOCK_STATEMENT,
            confirmLabel = "Confirm Unblock",
            onConfirm = {
                viewModel.setBlocked(packageName, false)
                pendingUnblock = null
            },
            onDismiss = { pendingUnblock = null }
        )
    }
}

@Composable
private fun ShieldHero(
    armed: Boolean,
    lockEnabled: Boolean,
    unlockSeconds: Long,
    ready: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val pulse = rememberInfiniteTransition(label = "shield")
    val scale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (armed) 1.07f else 1f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "shieldPulse"
    )
    val tint = if (lockEnabled) Syn.Mint else Syn.InkFaint
    SynCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .scale(scale)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = tint, modifier = Modifier.size(38.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        unlockSeconds > 0 -> "Unlocked"
                        lockEnabled -> "Lock armed"
                        else -> "Lock off"
                    },
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    when {
                        unlockSeconds > 0 -> "%d:%02d left, then it re-arms".format(unlockSeconds / 60, unlockSeconds % 60)
                        lockEnabled -> "Blocked apps pause until you've earned time."
                        else -> "Your friends can see this."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Syn.InkSoft
                )
            }
            Switch(
                checked = lockEnabled,
                enabled = ready || lockEnabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Syn.Mint,
                    checkedThumbColor = Syn.Night,
                    uncheckedTrackColor = Syn.SurfaceTop,
                    uncheckedThumbColor = Syn.InkSoft,
                    uncheckedBorderColor = Syn.Stroke
                )
            )
        }
    }
}

@Composable
private fun SetupRow(number: String, title: String, done: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Syn.SurfaceHigh)
            .clickable(enabled = !done, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (done) Syn.Mint else Syn.SurfaceTop),
            contentAlignment = Alignment.Center
        ) {
            if (done) {
                Icon(Icons.Default.Check, contentDescription = null, tint = Syn.Night, modifier = Modifier.size(18.dp))
            } else {
                Text(number, style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (!done) Text("Allow", style = MaterialTheme.typography.labelLarge, color = Syn.Ember)
    }
}

@Composable
private fun AppRow(label: String, icon: Drawable?, checked: Boolean, onToggle: () -> Unit) {
    val bitmap = remember(icon) { icon?.let { runCatching { it.toBitmap(96, 96).asImageBitmap() }.getOrNull() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Syn.Surface)
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.size(36.dp))
        } else {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Syn.SurfaceTop))
        }
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1)
        Text(
            if (checked) "Blocked" else "Block",
            style = MaterialTheme.typography.labelLarge,
            color = if (checked) Syn.Mint else Syn.Ember
        )
    }
}

/** Prominent disclosure shown before Android's settings screen, as Google Play requires. */
@Composable
private fun DisclosureDialog(title: String, body: String, onContinue: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Syn.Surface,
        title = { Text(title) },
        text = { Text(body, color = Syn.InkSoft) },
        confirmButton = { TextButton(onClick = onContinue) { Text("Continue", color = Syn.Ember) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now", color = Syn.InkSoft) } }
    )
}

private fun launchSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
