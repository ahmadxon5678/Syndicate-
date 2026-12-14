package com.syndicate.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.syndicate.app.MainActivity

/** Heads-up notification and vibration for the random mid-task check-in. */
object FocusNotifier {

    private const val CHANNEL_ID = "syndicate_focus_checkin"
    private const val NOTIFICATION_ID = 2001
    private const val TIMEOUT_MILLIS = 90_000L

    fun postCheckIn(context: Context, taskTitle: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Focus check-ins", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Random check-ins during focus sessions."
                enableVibration(true)
            }
        )

        val openApp = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("RANDOM CHECK-IN!")
            .setContentText("Tap within 90 seconds to prove you're locked in on $taskTitle!")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Tap within 90 seconds to prove you're locked in on $taskTitle!"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MILLIS)
            .build()

        val compat = NotificationManagerCompat.from(context)
        if (compat.areNotificationsEnabled()) {
            try {
                compat.notify(NOTIFICATION_ID, notification)
            } catch (e: SecurityException) {
                // Notification permission revoked mid-session; the in-app banner still shows.
            }
        }
        vibrate(context)
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    @Suppress("DEPRECATION")
    private fun vibrate(context: Context) {
        val vibrator = ContextCompat.getSystemService(context, Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400), -1))
        } else {
            vibrator.vibrate(longArrayOf(0, 400, 200, 400, 200, 400), -1)
        }
    }
}
