package com.syndicate.app.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.syndicate.app.data.game.EmberSkin
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.ui.celebrate.Confetti
import com.syndicate.app.ui.design.ChoiceChip
import com.syndicate.app.ui.design.NightBackground
import com.syndicate.app.ui.design.PrimaryButton
import com.syndicate.app.ui.design.ProgressTrack
import com.syndicate.app.ui.design.SynTextField
import com.syndicate.app.ui.ember.Ember
import com.syndicate.app.ui.ember.EmberMood
import com.syndicate.app.ui.ember.EmberStage
import com.syndicate.app.ui.theme.Syn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalTime

private data class GoalOption(val id: String, val icon: String, val label: String, val missions: List<String>)

private val GOALS = listOf(
    GoalOption("study", "📚", "Ace my studies", listOf("Study for 45 minutes with no phone", "Finish 10 practice problems", "Review today's notes")),
    GoalOption("fitness", "💪", "Get in shape", listOf("Complete a 30-minute workout", "Walk 8,000 steps", "Stretch for 15 minutes")),
    GoalOption("build", "🚀", "Build something", listOf("Work 60 minutes on my project", "Ship one small feature", "Write one page of my plan")),
    GoalOption("read", "📖", "Read more", listOf("Read 20 pages", "Read for 30 minutes", "Finish one chapter")),
    GoalOption("phone", "📵", "Beat my phone", listOf("Do 45 minutes of deep work", "Tidy my desk and plan tomorrow", "Spend an hour fully offline")),
    GoalOption("other", "🎯", "Something else", listOf("Do the one thing I've been avoiding", "Make progress for 30 minutes", "Finish today's top priority"))
)

private data class AppOption(val pkg: String, val label: String, val icon: String)

private val APPS = listOf(
    AppOption("com.instagram.android", "Instagram", "📸"),
    AppOption("com.zhiliaoapp.musically", "TikTok", "🎵"),
    AppOption("com.google.android.youtube", "YouTube", "▶️"),
    AppOption("org.telegram.messenger", "Telegram", "✈️"),
    AppOption("com.twitter.android", "X / Twitter", "𝕏"),
    AppOption("com.reddit.frontpage", "Reddit", "👽"),
    AppOption("com.snapchat.android", "Snapchat", "👻"),
    AppOption("com.facebook.katana", "Facebook", "📘")
)

private const val STEPS = 7

/** First session: leads the user to their first public commitment in about a minute. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(0) }
    var name by rememberSaveable { mutableStateOf(SyndicateRepository.currentUser.value.displayName.takeIf { it != "You" }.orEmpty()) }
    var goalId by rememberSaveable { mutableStateOf("") }
    var apps by rememberSaveable { mutableStateOf(setOf("com.instagram.android", "com.zhiliaoapp.musically", "com.google.android.youtube")) }
    var mission by rememberSaveable { mutableStateOf("") }
    var reminderHour by rememberSaveable { mutableStateOf(9) }
    var code by rememberSaveable { mutableStateOf("") }
    var joinError by remember { mutableStateOf<String?>(null) }
    var joining by remember { mutableStateOf(false) }
    val goal = GOALS.firstOrNull { it.id == goalId }
    val scope = rememberCoroutineScope()

    /** Safe to repeat, and has to happen before joining so the squad sees the real name. */
    fun saveProfile() {
        SyndicateRepository.setDisplayName(name.ifBlank { "Friend" })
        val choices = apps
        SyndicateRepository.BLOCKLISTED_PACKAGES.filter { it !in choices }.forEach { SyndicateRepository.setBlocked(it, false) }
        choices.forEach { SyndicateRepository.setBlocked(it, true) }
    }

    /** Runs only when onboarding completes, so leaving and restarting it can't add the mission twice. */
    fun addFirstMission() {
        val start = LocalTime.now().withMinute(0).plusHours(1)
        val end = if (start.hour >= 22) LocalTime.of(23, 59) else start.plusHours(2)
        val window = if (start.hour < 2) "20:00 - 23:00" else "%02d:00 - %02d:%02d".format(start.hour, end.hour, end.minute)
        SyndicateRepository.addTask(mission.ifBlank { "Do the one thing that matters today" }, window, "Live photo of my work with today's date")
    }

    fun finish() {
        addFirstMission()
        GameEngine.completeOnboarding(goalId, reminderHour)
        onFinished()
    }

    fun proceed() {
        if (code.isEmpty()) {
            finish()
            return
        }
        if (code.length != 6) {
            joinError = "Syndicate invite codes must be exactly 6 characters."
            return
        }
        joining = true
        scope.launch {
            SyndicateRepository.joinSyndicateByCode(code)
                .onSuccess {
                    GameEngine.onJoinedSquad()
                    finish()
                }
                .onFailure { joinError = it.message ?: "That code didn't work." }
            joining = false
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        proceed()
    }

    BackHandler(enabled = step in 1..4) { step -= 1 }

    NightBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp, vertical = 14.dp)
        ) {
            if (step > 0) {
                ProgressTrack(step / (STEPS - 1f), height = 6.dp)
                Spacer(Modifier.height(18.dp))
            }
            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f),
                transitionSpec = { (slideInHorizontally { it / 4 } + fadeIn()) togetherWith fadeOut() },
                label = "onboarding"
            ) { current ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (current) {
                        0 -> {
                            Spacer(Modifier.height(40.dp))
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Ember(EmberMood.BLAZING, EmberStage.FLAME, EmberSkin.EMBER, size = 230.dp)
                            }
                            Text("Promises that\nactually stick.", style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                            Text(
                                "Commit to a mission. Prove it with a live photo. Your friends keep you honest, and your distracting apps stay locked until you've earned them.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = Syn.InkSoft,
                                textAlign = TextAlign.Center
                            )
                        }

                        1 -> {
                            Heading("I'm Ember. Who are you?", "I'll keep your streak burning. Your friends will see this name.")
                            SynTextField(name, { name = it.take(24) }, "Your first name")
                        }

                        2 -> {
                            Heading("What do you want to change?", "Pick your main goal. You can do anything later.")
                            GOALS.forEach { option ->
                                ChoiceChip(option.label, goalId == option.id, { goalId = option.id; mission = "" }, Modifier.fillMaxWidth(), leading = option.icon)
                            }
                        }

                        3 -> {
                            Heading("What steals your time?", "These get locked behind a pause screen until you earn time back. You stay in control.")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                APPS.forEach { app ->
                                    ChoiceChip(app.label, app.pkg in apps, { apps = if (app.pkg in apps) apps - app.pkg else apps + app.pkg }, leading = app.icon)
                                }
                            }
                        }

                        4 -> {
                            Heading("Name today's mission", "Small and specific beats big and vague. What will you prove today?")
                            goal?.missions?.forEach { text ->
                                ChoiceChip(text, mission == text, { mission = text }, Modifier.fillMaxWidth())
                            }
                            SynTextField(mission, { mission = it.take(90) }, "Or write your own", singleLine = false)
                        }

                        5 -> PledgeStep(name = name.ifBlank { "Friend" }, mission = mission, onPledged = { saveProfile(); step = 6 })

                        else -> {
                            Heading("Better with friends", "People you know make this work. Got a friend's invite code? You can also invite them later.")
                            SynTextField(code, { raw -> code = raw.uppercase().filter { it.isLetterOrDigit() }.take(6); joinError = null }, "6-character code (optional)", error = joinError != null)
                            val hint = if (code.isNotEmpty() && code.length != 6) "Codes have 6 characters. Clear this to skip." else null
                            joinError?.let { Text(it, color = Syn.Rose, style = MaterialTheme.typography.bodySmall) }
                                ?: hint?.let { Text(it, color = Syn.InkFaint, style = MaterialTheme.typography.bodySmall) }
                            Spacer(Modifier.height(10.dp))
                            Text("Daily reminder", style = MaterialTheme.typography.titleMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(7, 8, 9, 12, 15, 18).forEach { hour ->
                                    ChoiceChip("%02d:00".format(hour), reminderHour == hour, { reminderHour = hour })
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            when (step) {
                0 -> PrimaryButton("Light the fire", { step = 1 }, Modifier.fillMaxWidth())
                1 -> PrimaryButton("Continue", { step = 2 }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
                2 -> PrimaryButton("Continue", { step = 3 }, Modifier.fillMaxWidth(), enabled = goalId.isNotEmpty())
                3 -> PrimaryButton("Continue", { step = 4 }, Modifier.fillMaxWidth())
                4 -> PrimaryButton("Continue", { step = 5 }, Modifier.fillMaxWidth(), enabled = mission.isNotBlank())
                5 -> Unit
                else -> {
                    PrimaryButton(
                        if (joining) "Joining..." else if (code.isEmpty()) "Enter Syndicate" else "Join and enter",
                        {
                            GameEngine.setReminderHours(reminderHour, GameEngine.state.value.eveningHour)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                proceed()
                            }
                        },
                        Modifier.fillMaxWidth(),
                        enabled = !joining && (code.isEmpty() || code.length == 6)
                    )
                }
            }
        }
    }
}

@Composable
private fun Heading(title: String, detail: String) {
    Text(title, style = MaterialTheme.typography.headlineLarge, color = Syn.Ink)
    Text(detail, style = MaterialTheme.typography.bodyLarge, color = Syn.InkSoft)
    Spacer(Modifier.height(6.dp))
}

/** Holding to commit is deliberate: a small physical act that makes the promise feel real. */
@Composable
private fun PledgeStep(name: String, mission: String, onPledged: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var done by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    Box(Modifier.fillMaxSize()) {
        if (done) Confetti()
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Make it official", style = MaterialTheme.typography.headlineLarge)
            Text(
                "\"I, $name, commit to: $mission.\"",
                style = MaterialTheme.typography.titleLarge,
                color = Syn.Gold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(44.dp))
            Box(
                modifier = Modifier
                    .size(230.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            if (done) return@detectTapGestures
                            job = scope.launch {
                                progress.animateTo(1f, tween(1500, easing = LinearEasing))
                                done = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                kotlinx.coroutines.delay(650)
                                onPledged()
                            }
                            tryAwaitRelease()
                            if (!done) {
                                job?.cancel()
                                scope.launch { progress.animateTo(0f, tween(220)) }
                            }
                        })
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 12.dp.toPx()
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(stroke / 2, stroke / 2)
                    drawArc(Syn.SurfaceTop, -90f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
                    drawArc(Syn.Ember, -90f, 360f * progress.value, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Ember(if (done) EmberMood.BLAZING else EmberMood.READY, EmberStage.SPARK, EmberSkin.EMBER, size = 150.dp)
            }
            Text(
                if (done) "Committed." else "Press and hold Ember to commit",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (done) Syn.Gold else Syn.InkSoft
            )
        }
    }
}
