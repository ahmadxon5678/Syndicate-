package com.syndicate.app.ui.celebrate

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.game.GameEvent
import com.syndicate.app.ui.design.PrimaryButton
import com.syndicate.app.ui.design.SecondaryButton
import com.syndicate.app.ui.ember.Ember
import com.syndicate.app.ui.ember.EmberMood
import com.syndicate.app.ui.ember.EmberStage
import com.syndicate.app.ui.share.ShareCards
import com.syndicate.app.ui.theme.Syn
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private class Piece(val x: Float, val delay: Float, val speed: Float, val drift: Float, val spin: Float, val color: Color, val w: Float)

@Composable
fun Confetti(modifier: Modifier = Modifier) {
    val pieces = remember {
        val colors = listOf(Syn.Ember, Syn.Gold, Syn.Mint, Syn.Sky, Syn.Violet, Syn.Rose)
        List(90) {
            Piece(
                x = Random.nextFloat(),
                delay = Random.nextFloat() * 0.35f,
                speed = 0.7f + Random.nextFloat() * 0.8f,
                drift = (Random.nextFloat() - 0.5f) * 0.3f,
                spin = Random.nextFloat() * 720f,
                color = colors.random(),
                w = 6f + Random.nextFloat() * 10f
            )
        }
    }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(2800, easing = LinearEasing)) }
    Canvas(modifier = modifier.fillMaxSize()) {
        val t = progress.value
        pieces.forEach { piece ->
            val local = ((t - piece.delay) / (1f - piece.delay)).coerceIn(0f, 1f)
            if (local <= 0f || local >= 1f) return@forEach
            val y = -30f + size.height * 1.1f * local * piece.speed
            val x = size.width * (piece.x + piece.drift * sin(local * 6f))
            rotate(piece.spin * local, pivot = Offset(x, y)) {
                drawRect(
                    color = piece.color.copy(alpha = (1.2f - local).coerceIn(0f, 1f)),
                    topLeft = Offset(x, y),
                    size = Size(piece.w, piece.w * (0.5f + 0.5f * cos(local * 14f + piece.spin)).coerceAtLeast(0.2f))
                )
            }
        }
    }
}

private data class Moment(
    val mood: EmberMood,
    val big: String?,
    val title: String,
    val detail: String,
    val confetti: Boolean,
    val cta: String,
    val icon: String? = null,
    val shareStreak: Int? = null,
    val rowIcon: String = icon ?: "✨"
)

private fun momentFor(event: GameEvent): Moment = when (event) {
    is GameEvent.LevelUp -> Moment(
        EmberMood.BLAZING, "${event.level}", "Level ${event.level}",
        if (event.rankChanged) "You've been promoted to ${event.rank}." else "Rank: ${event.rank}. Keep climbing.",
        true, "Keep going", rowIcon = "⭐"
    )

    is GameEvent.StreakUp -> Moment(
        EmberMood.BLAZING, "${event.days}",
        if (event.days == 1) "Day one. Fire lit." else "${event.days}-day streak",
        if (event.earnedFreeze) "A full week! You earned a Streak Freeze." else streakLine(event.days),
        event.days == 1 || event.days % 7 == 0 || event.days in listOf(3, 14, 30, 50, 100),
        "Keep it burning",
        shareStreak = event.days.takeIf { it >= 3 },
        rowIcon = "🔥"
    )

    is GameEvent.BadgeEarned -> Moment(
        EmberMood.BLAZING, null, event.badge.title, event.badge.detail, true, "Nice", icon = event.badge.icon
    )

    is GameEvent.FreezeUsed -> Moment(
        EmberMood.READY, null,
        "Streak protected",
        "A Streak Freeze covered ${if (event.days == 1) "the day" else "${event.days} days"} you missed. Your streak is safe.",
        false, "Back to it", icon = "🧊"
    )

    is GameEvent.StreakLost -> Moment(
        EmberMood.ASLEEP, null,
        "Your ${event.days}-day streak ended",
        "It happens. What counts is never missing twice. You can start again today, or buy it back from the You tab.",
        false, "Start again", icon = "🕯️"
    )

    is GameEvent.SkinUnlocked -> Moment(
        EmberMood.BLAZING, null, "New flame: ${event.skin.title}", "Equip it from the You tab.", true, "Sweet", icon = "🎨"
    )
}

private fun streakLine(days: Int): String = when {
    days >= 30 -> "This is who you are now."
    days >= 14 -> "Two weeks in. Most people never get here."
    days >= 7 -> "A whole week of proof."
    days >= 3 -> "Momentum is building."
    else -> "Today counts. See you tomorrow."
}

/** Bad news gets its own screen; wins that land together share one. */
private fun GameEvent.isWin(): Boolean = this !is GameEvent.StreakLost && this !is GameEvent.FreezeUsed

private fun headlineOrder(event: GameEvent): Int = when (event) {
    is GameEvent.LevelUp -> 0
    is GameEvent.StreakUp -> 1
    is GameEvent.BadgeEarned -> 2
    else -> 3
}

/**
 * Shows queued big moments and the small "+XP" pill. Place once at the app root. Wins that arrive
 * together are merged into one screen. While [suppressToast] is set the pill waits, so XP earned
 * on the camera doesn't cover the shot but still shows once the user is back.
 */
@Composable
fun CelebrationHost(
    modifier: Modifier = Modifier,
    level: Int,
    paused: Boolean = false,
    suppressToast: Boolean = false,
    skinProvider: () -> com.syndicate.app.data.game.EmberSkin
) {
    val events by GameEngine.events.collectAsStateWithLifecycle()
    val toast by GameEngine.toast.collectAsStateWithLifecycle()
    var toastText by remember { mutableStateOf("") }
    var toastVisible by remember { mutableStateOf(false) }

    LaunchedEffect(toast?.id, suppressToast) {
        val current = toast ?: return@LaunchedEffect
        if (suppressToast) return@LaunchedEffect
        toastText = "+${current.amount} XP  ·  ${current.label}"
        toastVisible = true
        delay(1900)
        toastVisible = false
        GameEngine.clearToast(current.id)
    }

    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = toastVisible && !suppressToast,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.statusBarsPadding()
        ) {
            Text(
                toastText,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .background(Syn.SurfaceTop, RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                color = Syn.Gold,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }

    val batch = events.takeWhile { it.isWin() }.ifEmpty { events.take(1) }
    if (!paused && batch.isNotEmpty()) {
        MomentDialog(events = batch, level = level, skinProvider = skinProvider, onDone = { GameEngine.consumeEvents(batch.size) })
    }
}

@Composable
private fun MomentDialog(
    events: List<GameEvent>,
    level: Int,
    skinProvider: () -> com.syndicate.app.data.game.EmberSkin,
    onDone: () -> Unit
) {
    val moments = remember(events) { events.sortedBy(::headlineOrder).map(::momentFor) }
    val moment = moments.first()
    val context = LocalContext.current
    val pop = remember(moment) { Animatable(0.5f) }
    LaunchedEffect(moment) {
        pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
    }
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Syn.Night.copy(alpha = 0.94f)),
            contentAlignment = Alignment.Center
        ) {
            if (moments.any { it.confetti }) Confetti()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.scale(pop.value), contentAlignment = Alignment.Center) {
                    if (moment.icon != null) {
                        Text(moment.icon, fontSize = 96.sp)
                    } else {
                        Ember(moment.mood, EmberStage.forLevel(level), skinProvider(), size = 170.dp)
                    }
                }
                moment.big?.let {
                    Text(it, style = MaterialTheme.typography.displayLarge, color = Syn.Gold)
                }
                Text(
                    moment.title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    color = Syn.Ink
                )
                Text(
                    moment.detail,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Syn.InkSoft,
                    textAlign = TextAlign.Center
                )
                moments.drop(1).forEach { extra -> AlsoEarnedRow(extra) }
                PrimaryButton(moment.cta, onDone, modifier = Modifier.fillMaxWidth().padding(top = 14.dp))
                moments.firstNotNullOfOrNull { it.shareStreak }?.let { days ->
                    SecondaryButton(
                        "Share this",
                        { ShareCards.shareStreak(context, days) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/** A smaller win that landed with the headline one. */
@Composable
private fun AlsoEarnedRow(moment: Moment) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Syn.SurfaceTop, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(moment.rowIcon, fontSize = 24.sp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(moment.title, style = MaterialTheme.typography.titleSmall, color = Syn.Ink)
            Text(moment.detail, style = MaterialTheme.typography.bodySmall, color = Syn.InkSoft)
        }
    }
}
