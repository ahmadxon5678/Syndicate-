package com.syndicate.app.ui.daily

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.game.GameState
import com.syndicate.app.data.game.LootReward
import com.syndicate.app.data.game.Progression
import com.syndicate.app.data.game.QuestProgress
import com.syndicate.app.data.model.Task
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.ui.celebrate.Confetti
import com.syndicate.app.ui.common.AiAuditBadge
import com.syndicate.app.ui.common.ProofImage
import com.syndicate.app.ui.design.ChoiceChip
import com.syndicate.app.ui.design.EmptyCard
import com.syndicate.app.ui.design.NightBackground
import com.syndicate.app.ui.design.Pill
import com.syndicate.app.ui.design.PrimaryButton
import com.syndicate.app.ui.design.ProgressTrack
import com.syndicate.app.ui.design.SecondaryButton
import com.syndicate.app.ui.design.SectionTitle
import com.syndicate.app.ui.design.SynCard
import com.syndicate.app.ui.design.SynTextField
import com.syndicate.app.ui.ember.Ember
import com.syndicate.app.ui.ember.EmberStage
import com.syndicate.app.ui.ember.moodFor
import com.syndicate.app.ui.ember.moodLine
import com.syndicate.app.ui.theme.Syn
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home screen: Ember, today's quests, and the missions to prove. */
@Composable
fun DailyViewScreen(
    onSubmitProof: (taskId: String) -> Unit,
    onOpenFocus: () -> Unit,
    onOpenLock: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DailyViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val aiState by viewModel.ai.collectAsStateWithLifecycle()
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var showAi by rememberSaveable { mutableStateOf(false) }
    var focusPickId by rememberSaveable { mutableStateOf<String?>(null) }
    var loot by remember { mutableStateOf<LootReward?>(null) }

    NightBackground(modifier = modifier) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 140.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { TopRow(name = state.user.displayName, game = state.game, minutes = state.user.earnedMinutes) }
            item { HeroCard(game = state.game, name = state.user.displayName) }

            if (state.repairAvailable) {
                item {
                    SynCard(borderColor = Syn.Gold.copy(alpha = 0.5f)) {
                        Text("Buy back your ${state.game.lostStreak}-day streak?", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Costs ${GameEngine.REPAIR_COST_MINUTES} unlock minutes. You have ${state.user.earnedMinutes}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Syn.InkSoft
                        )
                        Spacer(Modifier.height(10.dp))
                        SecondaryButton(
                            "Restore streak",
                            { viewModel.repairStreak() },
                            Modifier.fillMaxWidth(),
                            enabled = state.user.earnedMinutes >= GameEngine.REPAIR_COST_MINUTES,
                            tint = Syn.Gold
                        )
                    }
                }
            }

            item {
                QuestsCard(
                    quests = state.quests,
                    chestReady = state.chestReady,
                    chestOpened = state.game.chestDay == LocalDate.now().toString(),
                    onOpenChest = { loot = viewModel.openChest() }
                )
            }

            item {
                SectionTitle("Today's missions") {
                    Pill("${state.activeCount}/${state.maxActive} open", color = Syn.InkSoft)
                }
            }

            if (state.todayTasks.isEmpty()) {
                item {
                    EmptyCard(
                        emoji = "🎯",
                        title = "What will you prove today?",
                        text = "Pick one small, specific mission. Ember lights up when you prove it."
                    ) {
                        PrimaryButton("New mission", { showAdd = true }, Modifier.fillMaxWidth(), icon = Icons.Default.Add)
                    }
                }
            }

            items(state.todayTasks, key = { it.id }) { task ->
                TaskCard(
                    task = task,
                    focusRunning = state.focusTaskId == task.id,
                    focusBlocked = state.focusTaskId != null,
                    solo = state.solo,
                    onStartFocus = { if (state.focusTaskId == task.id) onOpenFocus() else focusPickId = task.id },
                    onSubmitProof = { onSubmitProof(task.id) },
                    onRetake = { viewModel.retakeProof(task.id); onSubmitProof(task.id) },
                    onDelete = { viewModel.deleteTask(task.id) },
                    onMarkFailed = { viewModel.markFailed(task.id) }
                )
            }

            if (!state.lockEnabled) {
                item {
                    SynCard(onClick = onOpenLock) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Shield, contentDescription = null, tint = Syn.Violet, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Your lock is off", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Arm it and distracting apps pause until you've earned time.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Syn.InkSoft
                                )
                            }
                        }
                    }
                }
            }
        }

        if (state.canAddTask && state.todayTasks.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(Syn.EmberGradient)
                    .clickable { showAdd = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = if (state.nextIsBonus) "Add bonus mission" else "New mission",
                    tint = Color(0xFF1A0A02),
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }

    if (showAdd) {
        AddMissionSheet(
            onDismiss = { showAdd = false },
            onAiPlan = {
                showAdd = false
                showAi = true
            },
            onSubmit = { action, window, proof ->
                val error = viewModel.addTask(action, window, proof)
                if (error == null) showAdd = false
                error
            }
        )
    }

    focusPickId?.let { pickedId ->
        val pickedTask = state.todayTasks.firstOrNull { it.id == pickedId }
        if (pickedTask == null) {
            focusPickId = null
        } else {
            FocusSessionDialog(
                task = pickedTask,
                onStart = { minutes ->
                    if (viewModel.startFocus(context, pickedId, minutes)) onOpenFocus()
                    focusPickId = null
                },
                onDismiss = { focusPickId = null }
            )
        }
    }

    if (showAi) {
        AiGoalBreakdownDialog(
            remainingSlots = state.remainingSlots,
            defaultWindow = viewModel.defaultWindow(),
            state = aiState,
            onGenerate = { goal, window, count -> viewModel.generateTasks(goal, window, count) },
            onCommit = { chosen ->
                viewModel.commitGenerated(chosen)
                showAi = false
            },
            onBack = viewModel::resetAi,
            onDismiss = {
                viewModel.resetAi()
                showAi = false
            }
        )
    }

    loot?.let { reward -> LootDialog(reward = reward, onDismiss = { loot = null }) }
}

@Composable
private fun TopRow(name: String, game: GameState, minutes: Int) {
    val hour = LocalTime.now().hour
    val greeting = when {
        hour < 5 -> "Still up"
        hour < 12 -> "Good morning"
        hour < 18 -> "Good afternoon"
        else -> "Good evening"
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(greeting, style = MaterialTheme.typography.bodyMedium, color = Syn.InkSoft)
            Text(name, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
        }
        Pill("${game.streak}", color = Syn.Ember, leading = "🔥")
        Spacer(Modifier.width(6.dp))
        Pill("${game.freezes}", color = Syn.Sky, leading = "🧊")
        Spacer(Modifier.width(6.dp))
        Pill("${minutes}m", color = Syn.Gold, leading = "⏳")
    }
}

private val EMBER_POKE_LINES = listOf(
    "Hey! That tickles.",
    "Still burning.",
    "Careful, I'm hot.",
    "Feed me a proof.",
    "One mission at a time.",
    "Okay, back to work."
)

@Composable
private fun HeroCard(game: GameState, name: String) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val squash = remember { Animatable(1f) }
    var pokes by remember { mutableIntStateOf(0) }
    var pokeLine by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pokes) {
        if (pokes == 0) return@LaunchedEffect
        pokeLine = EMBER_POKE_LINES[(pokes - 1) % EMBER_POKE_LINES.size]
        delay(2600)
        pokeLine = null
    }
    SynCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ember(
                moodFor(game),
                EmberStage.forLevel(game.level),
                game.emberSkin,
                size = 112.dp,
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = squash.value
                        scaleY = 2f - squash.value
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = "Poke Ember"
                    ) {
                        pokes += 1
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            squash.snapTo(1.2f)
                            squash.animateTo(1f, spring(dampingRatio = 0.3f, stiffness = 500f))
                        }
                    }
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Level ${game.level}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Text(game.rank, style = MaterialTheme.typography.labelLarge, color = Syn.Gold)
                }
                ProgressTrack(Progression.levelProgress(game.xp))
                Text(
                    "${Progression.xpToNextLevel(game.xp)} XP to level ${game.level + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Syn.InkFaint
                )
                Text(pokeLine ?: moodLine(game, name), style = MaterialTheme.typography.bodyMedium, color = Syn.InkSoft, minLines = 2)
            }
        }
        Spacer(Modifier.height(12.dp))
        WeekStrip(game)
    }
}

/** This week at a glance: lit days, frozen days, and today. */
@Composable
private fun WeekStrip(game: GameState) {
    val today = LocalDate.now()
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        (0L..6L).forEach { offset ->
            val day = monday.plusDays(offset)
            val key = day.toString()
            val lit = (game.dayProofs[key] ?: 0) > 0 || (game.dayFocus[key] ?: 0) >= 10
            val frozen = key in game.frozenDays
            val isToday = day == today
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isToday) Syn.Ink else Syn.InkFaint
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                lit -> Syn.Ember.copy(alpha = 0.22f)
                                frozen -> Syn.Sky.copy(alpha = 0.18f)
                                else -> Syn.SurfaceHigh
                            }
                        )
                        .border(
                            1.5.dp,
                            if (isToday) Syn.Ember else Color.Transparent,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        lit -> Text("🔥", fontSize = 15.sp)
                        frozen -> Text("🧊", fontSize = 14.sp)
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestsCard(
    quests: List<QuestProgress>,
    chestReady: Boolean,
    chestOpened: Boolean,
    onOpenChest: () -> Unit
) {
    SynCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Daily quests", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(
                "${quests.count { it.done }}/${quests.size}",
                style = MaterialTheme.typography.labelLarge,
                color = Syn.Gold
            )
        }
        Spacer(Modifier.height(10.dp))
        quests.forEachIndexed { index, quest ->
            if (index > 0) Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (quest.done) Syn.Mint else Syn.SurfaceTop),
                    contentAlignment = Alignment.Center
                ) {
                    if (quest.done) Icon(Icons.Default.Check, null, tint = Color(0xFF01231A), modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        quest.type.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (quest.done) Syn.InkFaint else Syn.Ink
                    )
                    if (!quest.done && quest.type.goal > 1) {
                        Spacer(Modifier.height(4.dp))
                        ProgressTrack(quest.progress / quest.type.goal.toFloat(), height = 5.dp, brush = Syn.MintGradient)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text("+20 XP", style = MaterialTheme.typography.labelSmall, color = Syn.InkFaint)
            }
        }
        Spacer(Modifier.height(12.dp))
        when {
            chestReady -> PrimaryButton("Open your supply drop", onOpenChest, Modifier.fillMaxWidth(), brush = Syn.VioletGradient, contentColor = Color.White)
            chestOpened -> Text("Supply drop opened. A new one tomorrow.", style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
            else -> Text("Finish all three for a surprise supply drop 🎁", style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
        }
    }
}

@Composable
private fun TaskCard(
    task: Task,
    focusRunning: Boolean,
    focusBlocked: Boolean,
    solo: Boolean,
    onStartFocus: () -> Unit,
    onSubmitProof: () -> Unit,
    onRetake: () -> Unit,
    onDelete: () -> Unit,
    onMarkFailed: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    SynCard {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(task, solo)
                    Spacer(Modifier.width(8.dp))
                    Text(task.timeWindow, style = MaterialTheme.typography.labelMedium, color = Syn.InkFaint)
                }
                Spacer(Modifier.height(8.dp))
                Text(task.action, style = MaterialTheme.typography.titleMedium)
                if (task.status == TaskStatus.PENDING) {
                    Spacer(Modifier.height(2.dp))
                    Text(task.proofDescription, style = MaterialTheme.typography.bodySmall, color = Syn.InkSoft)
                }
            }
            if (task.status == TaskStatus.PENDING) {
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.MoreHoriz, contentDescription = "More", tint = Syn.InkFaint)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Mark as failed") }, onClick = { menuOpen = false; onMarkFailed() })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menuOpen = false; onDelete() })
                    }
                }
            }
        }
        if (task.passedMidTaskCheckIn) {
            Spacer(Modifier.height(6.dp))
            Pill("Check-in verified", color = Syn.Mint, leading = "⚡")
        } else if (task.missedMidTaskCheckIn) {
            Spacer(Modifier.height(6.dp))
            Pill("Missed check-in", color = Syn.Rose, leading = "⚠️")
        }
        if (task.status == TaskStatus.PENDING) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    if (focusRunning) "Focusing..." else "Focus",
                    onStartFocus,
                    Modifier.weight(1f),
                    enabled = !focusBlocked || focusRunning,
                    icon = Icons.Default.Timer
                )
                PrimaryButton(
                    "Prove it",
                    onSubmitProof,
                    Modifier
                        .weight(1.25f)
                        .height(50.dp),
                    icon = Icons.Default.CameraAlt
                )
            }
        }
        if (task.proofPhotoBase64 != null || task.proofPhotoUrl != null) {
            Spacer(Modifier.height(10.dp))
            ProofImage(
                task = task,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .clip(RoundedCornerShape(14.dp))
            )
        }
        if (task.aiConfidenceScore != null) {
            Spacer(Modifier.height(8.dp))
            AiAuditBadge(task)
        }
        if (solo && task.status == TaskStatus.AWAITING_PEER_REVIEW && (task.aiConfidenceScore ?: 100) < 50) {
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Retake proof", onRetake, Modifier.fillMaxWidth(), icon = Icons.Default.CameraAlt)
        }
    }
}

@Composable
private fun StatusPill(task: Task, solo: Boolean) {
    val (label, color) = when (task.status) {
        TaskStatus.PENDING -> "Open" to Syn.InkSoft
        TaskStatus.AWAITING_PEER_REVIEW -> (if (solo) "Checking" else "In review") to Syn.Violet
        TaskStatus.VERIFIED -> "Verified" to Syn.Mint
        TaskStatus.FAILED -> "Failed" to Syn.Rose
        TaskStatus.BS_FLAGGED -> "B.S. called" to Syn.Rose
    }
    Pill(label, color = color)
}

private const val DEFAULT_PROOF = "Live photo of my work with today's date"

private data class TimeOption(val label: String, val window: String)

private fun timeOptions(): List<TimeOption> {
    val hour = LocalTime.now().hour
    val nextStart = (hour + 1).coerceAtMost(22)
    return listOf(
        TimeOption("Next up", "%02d:00 - %02d:00".format(nextStart, nextStart + 1)),
        TimeOption("Morning", "09:00 - 12:00"),
        TimeOption("Afternoon", "13:00 - 17:00"),
        TimeOption("Evening", "18:00 - 21:00")
    )
}

/** One field is enough: time and proof come pre-filled, so a mission takes seconds to add. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddMissionSheet(
    onDismiss: () -> Unit,
    onAiPlan: () -> Unit,
    onSubmit: (action: String, window: String, proof: String) -> String?
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val options = remember { timeOptions() }
    var action by rememberSaveable { mutableStateOf("") }
    var window by rememberSaveable { mutableStateOf(options.first().window) }
    var proof by rememberSaveable { mutableStateOf(DEFAULT_PROOF) }
    var error by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = Syn.Surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("New mission", style = MaterialTheme.typography.headlineSmall)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Syn.Violet.copy(alpha = 0.14f))
                    .clickable(onClick = onAiPlan)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Syn.Violet)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Plan it for me", style = MaterialTheme.typography.titleSmall)
                    Text("Turn a big goal into concrete missions", style = MaterialTheme.typography.bodySmall, color = Syn.InkSoft)
                }
            }
            Text("What exactly will you do?", style = MaterialTheme.typography.labelLarge, color = Syn.InkSoft)
            SynTextField(action, { action = it.take(90) }, "Solve 15 calculus problems", singleLine = false)
            Text("When?", style = MaterialTheme.typography.labelLarge, color = Syn.InkSoft)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { option ->
                    ChoiceChip(option.label, window == option.window, { window = option.window })
                }
            }
            SynTextField(window, { window = it }, "16:00 - 17:30 or 5pm - 6pm")
            Text("How will you prove it?", style = MaterialTheme.typography.labelLarge, color = Syn.InkSoft)
            SynTextField(proof, { proof = it.take(120) }, DEFAULT_PROOF, singleLine = false)
            error?.let { Text(it, color = Syn.Rose, style = MaterialTheme.typography.bodySmall) }
            PrimaryButton(
                "Commit",
                { error = onSubmit(action, window, proof) },
                Modifier.fillMaxWidth(),
                enabled = action.isNotBlank()
            )
        }
    }
}

@Composable
private fun LootDialog(reward: LootReward, onDismiss: () -> Unit) {
    var opened by remember { mutableStateOf(false) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Syn.Night.copy(alpha = 0.95f)),
            contentAlignment = Alignment.Center
        ) {
            if (opened) Confetti()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(if (opened) "✨" else "🎁", fontSize = 110.sp)
                if (opened) {
                    Text(reward.title, style = MaterialTheme.typography.headlineMedium, color = Syn.Gold, textAlign = TextAlign.Center)
                    Text(reward.detail, style = MaterialTheme.typography.bodyLarge, color = Syn.InkSoft, textAlign = TextAlign.Center)
                    PrimaryButton("Collect", onDismiss, Modifier.fillMaxWidth())
                } else {
                    Text("Supply drop", style = MaterialTheme.typography.headlineMedium)
                    Text("You finished every quest today.", style = MaterialTheme.typography.bodyLarge, color = Syn.InkSoft)
                    PrimaryButton("Open it", { opened = true }, Modifier.fillMaxWidth(), brush = Syn.VioletGradient, contentColor = Color.White)
                }
            }
        }
    }
}
