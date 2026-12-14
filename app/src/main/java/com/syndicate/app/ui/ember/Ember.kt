package com.syndicate.app.ui.ember

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.syndicate.app.data.game.EmberSkin
import com.syndicate.app.data.game.GameState
import java.time.LocalDate
import java.time.LocalTime

/** The living mascot. Its flame flickers, blinks, and reflects how today is going. */
@Composable
fun Ember(
    mood: EmberMood,
    stage: EmberStage,
    skin: EmberSkin,
    modifier: Modifier = Modifier,
    size: Dp = 140.dp
) {
    val transition = rememberInfiniteTransition(label = "ember")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "emberPhase"
    )
    Canvas(modifier = modifier.size(size)) {
        drawIntoCanvas { canvas ->
            EmberArt.draw(canvas.nativeCanvas, this.size.minDimension, phase, mood, stage, skin)
        }
    }
}

/** Ember is blazing once today is banked and grows hungry as an unprotected evening arrives. */
fun moodFor(state: GameState): EmberMood {
    val creditedToday = state.lastStreakDay == LocalDate.now().toString()
    return when {
        creditedToday -> EmberMood.BLAZING
        state.streak == 0 && state.totalProofs == 0 -> EmberMood.READY
        state.streak == 0 -> EmberMood.ASLEEP
        LocalTime.now().hour >= 17 -> EmberMood.HUNGRY
        else -> EmberMood.READY
    }
}

fun moodLine(state: GameState, name: String): String {
    val creditedToday = state.lastStreakDay == LocalDate.now().toString()
    return when {
        creditedToday && state.streak >= 7 -> "${state.streak} days strong. Ember has never burned brighter."
        creditedToday -> "Today is banked, $name. Anything more is pure bonus."
        state.streak > 0 && LocalTime.now().hour >= 17 -> "Your ${state.streak}-day streak ends at midnight. One proof saves it."
        state.streak > 0 -> "Keep the ${state.streak}-day streak alive with one proof today."
        state.totalProofs == 0 -> "Ember is waiting for your first proof, $name."
        else -> "Ember went out. One proof relights it."
    }
}
