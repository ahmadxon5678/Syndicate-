package com.syndicate.app.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.syndicate.app.MainActivity
import com.syndicate.app.R
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.model.User
import com.syndicate.app.data.repository.SyndicateRepository
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * Every notification the app sends besides focus check-ins. The rule: at most one planning reminder
 * and one streak saver a day, and real teammate events only. Nothing here fires just to fill a quota.
 */
object Notifier {

    private const val CHANNEL_REMINDERS = "syndicate_reminders"
    private const val CHANNEL_SQUAD = "syndicate_squad"
    private const val ID_MORNING = 3001
    private const val ID_STREAK = 3002
    private const val ID_LAPSE = 3003
    private const val ID_NUDGE = 3004
    private const val ID_SQUAD_BASE = 3100

    private fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, "Reminders and streaks", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Your daily plan reminder and the evening streak saver." }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SQUAD, "Your Syndicate", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Proof reviews, verifications and nudges from teammates." }
        )
    }

    private fun post(context: Context, id: Int, channel: String, title: String, text: String) {
        ensureChannels(context)
        val compat = NotificationManagerCompat.from(context)
        if (!compat.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFF6A2B.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            compat.notify(id, notification)
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post; nothing to do.
        }
    }

    fun showNudgeIfNew(context: Context, user: User) {
        if (user.lastNudgeAt <= 0L || user.lastNudgeFrom.isBlank()) return
        if (System.currentTimeMillis() - user.lastNudgeAt > 24L * 60 * 60 * 1000) return
        if (!GameEngine.state.value.notificationsOn) return
        if (GameEngine.filterUnnotified(setOf("nudged-${user.lastNudgeAt}")).isEmpty()) return
        post(context, ID_NUDGE, CHANNEL_SQUAD, "${user.lastNudgeFrom} nudged you", "Your Syndicate is waiting on your proof today.")
    }

    /** Decides what, if anything, is worth saying right now. Runs from the background worker. */
    fun evaluate(context: Context) {
        val game = GameEngine.state.value
        if (!game.onboarded || !game.notificationsOn) return
        val today = LocalDate.now().toString()
        val hour = LocalTime.now().hour
        val user = SyndicateRepository.currentUser.value
        val myTasksToday = SyndicateRepository.tasksForToday(user.uid)
        val banked = game.lastStreakDay == today

        if (hour in game.reminderHour..(game.reminderHour + 2) && game.morningSentDay != today && myTasksToday.isEmpty()) {
            GameEngine.markMorningSent()
            post(context, ID_MORNING, CHANNEL_REMINDERS, morningTitle(), "Pick one thing you will prove today. Ember is ready.")
        }

        if (hour in game.eveningHour..23 && game.eveningSentDay != today && !banked) {
            GameEngine.markEveningSent()
            if (game.streak > 0) {
                post(
                    context, ID_STREAK, CHANNEL_REMINDERS,
                    "Your ${game.streak}-day streak ends at midnight",
                    if (game.freezes > 0) "One proof keeps it alive. A Streak Freeze is armed if you can't."
                    else "One proof keeps it alive. You have no Streak Freeze left."
                )
            } else if (myTasksToday.any { it.status == TaskStatus.PENDING }) {
                post(context, ID_STREAK, CHANNEL_REMINDERS, "One mission is still open", "Prove it before bed and light Ember up.")
            }
        }

        if (game.lastStreakDay.isNotEmpty() && game.streak == 0) {
            val away = ChronoUnit.DAYS.between(LocalDate.parse(game.lastStreakDay), LocalDate.now())
            if (away in 3..21 && hour in 16..20) {
                val fresh = GameEngine.filterUnnotified(setOf("lapse-${game.weekKey}"))
                if (fresh.isNotEmpty()) {
                    post(context, ID_LAPSE, CHANNEL_REMINDERS, "Ember kept a light on for you", "No guilt. One small mission today starts a new streak.")
                }
            }
        }

        squadEvents(context, user.uid)
    }

    private fun squadEvents(context: Context, uid: String) {
        val tasks = SyndicateRepository.tasks.value
        val recentCutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        var slot = 0
        tasks.filter { it.createdAt > recentCutoff }.forEach { task ->
            val mine = task.userId == uid
            val (key, title, text) = when {
                !mine && task.status == TaskStatus.AWAITING_PEER_REVIEW ->
                    Triple("rev-${task.id}", "${task.userDisplayName} needs a review", "\"${task.action}\". Real proof, or B.S.?")

                mine && task.status == TaskStatus.VERIFIED && task.verifiedByUid != uid ->
                    Triple("ver-${task.id}", "Your proof was verified", "\"${task.action}\" passed. Unlock minutes added.")

                mine && task.status == TaskStatus.BS_FLAGGED ->
                    Triple("bs-${task.id}", "A teammate called B.S.", "\"${task.action}\" was flagged. You lost 10 unlock minutes.")

                else -> return@forEach
            }
            if (GameEngine.filterUnnotified(setOf(key)).isNotEmpty() && slot < 3) {
                post(context, ID_SQUAD_BASE + slot, CHANNEL_SQUAD, title, text)
                slot++
            }
        }
    }

    private fun morningTitle(): String = listOf(
        "What will you prove today?",
        "Today's missions are empty",
        "Ember is awake. Are you?",
        "Name today's one thing"
    )[LocalDate.now().dayOfYear % 4]
}
