package com.syndicate.app.ui.daily

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.model.CheckInState
import com.syndicate.app.data.model.FocusSession
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.ui.design.NightBackground
import com.syndicate.app.ui.design.Pill
import com.syndicate.app.ui.design.PrimaryButton
import com.syndicate.app.ui.design.SecondaryButton
import com.syndicate.app.ui.ember.Ember
import com.syndicate.app.ui.ember.EmberMood
import com.syndicate.app.ui.ember.EmberStage
import com.syndicate.app.ui.theme.Syn
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

data class FocusUiState(val session: FocusSession?, val now: Long)

class FocusViewModel : ViewModel() {

    private val repository = SyndicateRepository

    private val ticker = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(500)
        }
    }

    val state: StateFlow<FocusUiState> = combine(repository.focusSession, ticker) { session, now ->
        FocusUiState(session, now)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FocusUiState(repository.focusSession.value, System.currentTimeMillis())
    )

    fun confirmCheckIn() = repository.confirmCheckIn()

    fun finishSession() = repository.endFocusSession()

    fun giveUp() = repository.endFocusSession(rewarded = false)
}

private fun FocusUiState.remainingSeconds(session: FocusSession) =
    ((session.endsAt - now + 999) / 1000).coerceAtLeast(0)

private fun FocusUiState.prompted(session: FocusSession) =
    session.checkInState == CheckInState.PROMPTED && now <= session.checkInDeadline

private fun clock(seconds: Long) = "%d:%02d".format(seconds / 60, seconds % 60)

/** Slim strip shown above every tab while a session runs; tapping returns to the focus screen. */
@Composable
fun FocusSessionBanner(
    onOpenFocus: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FocusViewModel = viewModel()
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val session = ui.session ?: return
    val prompted = ui.prompted(session)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (prompted) Syn.Rose else Syn.SurfaceTop)
            .clickable(onClick = onOpenFocus)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (prompted) "⚡" else "🎯")
        Spacer(Modifier.width(8.dp))
        Text(
            if (prompted) "Random check-in! Tap to answer" else session.taskTitle,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = Syn.Ink
        )
        Spacer(Modifier.width(8.dp))
        Text(
            clock(ui.remainingSeconds(session)),
            style = MaterialTheme.typography.labelLarge,
            color = if (prompted) Syn.Ink else Syn.Gold
        )
    }
}

/** Immersive session view: the timer, Ember, and the random check-in. */
@Composable
fun FocusScreen(
    onProve: (taskId: String) -> Unit,
    onClose: () -> Unit,
    viewModel: FocusViewModel = viewModel()
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    var confirmGiveUp by remember { mutableStateOf(false) }
    val session = ui.session
    val game = GameEngine.state.value

    LaunchedEffect(session == null) { if (session == null) onClose() }
    if (session == null) return

    val total = (session.endsAt - session.startedAt).coerceAtLeast(1L)
    val remaining = ui.remainingSeconds(session)
    val finished = remaining <= 0L
    val prompted = ui.prompted(session)
    val fraction by animateFloatAsState(
        targetValue = (1f - (session.endsAt - ui.now).toFloat() / total).coerceIn(0f, 1f),
        animationSpec = tween(500),
        label = "focusRing"
    )

    NightBackground(glow = if (prompted) Syn.Rose else Syn.Ember) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Pill(if (finished) "Session complete" else "Focus session", color = Syn.Gold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Minimize", color = Syn.InkSoft) }
            }
            Spacer(Modifier.weight(0.5f))
            Text(
                session.taskTitle,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                color = Syn.Ink
            )
            Spacer(Modifier.height(20.dp))
            Box(modifier = Modifier.size(280.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 12.dp.toPx()
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(stroke / 2, stroke / 2)
                    drawArc(Syn.SurfaceTop, -90f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
                    drawArc(Syn.Ember, -90f, 360f * fraction, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Ember(
                        if (finished) EmberMood.BLAZING else EmberMood.READY,
                        EmberStage.forLevel(game.level),
                        game.emberSkin,
                        size = 130.dp
                    )
                    Text(clock(remaining), style = MaterialTheme.typography.displayMedium, color = Syn.Ink)
                }
            }
            Spacer(Modifier.height(18.dp))
            when (session.checkInState) {
                CheckInState.PASSED -> Pill("Check-in verified: +5 bonus minutes on verification", color = Syn.Mint, leading = "⚡")
                CheckInState.MISSED -> Pill("Missed the check-in", color = Syn.Rose, leading = "⚠️")
                else -> Text(
                    "Stay here. A random check-in can hit at any moment.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Syn.InkSoft,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.weight(1f))

            if (prompted) {
                val secondsLeft = ((session.checkInDeadline - ui.now + 999) / 1000).coerceAtLeast(0)
                Text("⚡ Random check-in!", style = MaterialTheme.typography.headlineSmall, color = Syn.Ink)
                Text(
                    "Tap within $secondsLeft seconds to prove you're locked in.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Syn.InkSoft
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    "I'm Here & Working",
                    { viewModel.confirmCheckIn() },
                    Modifier.fillMaxWidth(),
                    brush = Syn.RoseGradient,
                    contentColor = Color.White
                )
            } else if (finished) {
                PrimaryButton(
                    "Prove it",
                    {
                        viewModel.finishSession()
                        onProve(session.taskId)
                    },
                    Modifier.fillMaxWidth()
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(
                        "Finish early and prove it",
                        {
                            viewModel.finishSession()
                            onProve(session.taskId)
                        },
                        Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = { confirmGiveUp = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Give up", color = Syn.InkFaint, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    if (confirmGiveUp) {
        AlertDialog(
            onDismissRequest = { confirmGiveUp = false },
            containerColor = Syn.SurfaceHigh,
            title = { Text("Give up this session?") },
            text = { Text("You won't get any XP or unlock minutes for it. Ember would rather you stayed.") },
            confirmButton = { TextButton(onClick = { confirmGiveUp = false }) { Text("Keep going") } },
            dismissButton = {
                TextButton(onClick = {
                    confirmGiveUp = false
                    viewModel.giveUp()
                }) { Text("Give up", color = Syn.Rose) }
            }
        )
    }
}
