package com.syndicate.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.syndicate.app.MainActivity
import com.syndicate.app.R
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.ui.ember.EmberArt
import com.syndicate.app.ui.ember.EmberStage
import com.syndicate.app.ui.ember.moodFor
import java.time.LocalDate

/** Home-screen Ember: the streak and today's status stay in view without opening the app. */
class EmberWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        SyndicateRepository.init(context)
        render(context, manager, appWidgetIds)
    }

    companion object {
        /** Asks the launcher to add the widget. Returns false if this launcher can't do that. */
        fun requestPin(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context) ?: return false
            if (!manager.isRequestPinAppWidgetSupported) return false
            return manager.requestPinAppWidget(ComponentName(context, EmberWidget::class.java), null, null)
        }

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, EmberWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val game = GameEngine.state.value
            val user = SyndicateRepository.currentUser.value
            val open = SyndicateRepository.tasksForToday(user.uid).count { it.status == TaskStatus.PENDING }
            val banked = game.lastStreakDay == LocalDate.now().toString()
            val status = when {
                banked && open > 0 -> "$open mission${if (open == 1) "" else "s"} left"
                banked -> "Today is banked"
                open > 0 -> "$open open. Prove one"
                else -> "Plan today's mission"
            }
            val views = RemoteViews(context.packageName, R.layout.widget_ember).apply {
                setImageViewBitmap(
                    R.id.widget_ember,
                    EmberArt.bitmap(240, moodFor(game), EmberStage.forLevel(game.level), game.emberSkin)
                )
                setTextViewText(R.id.widget_streak, "${game.streak}")
                setTextViewText(R.id.widget_label, "day streak")
                setTextViewText(R.id.widget_status, status)
                setOnClickPendingIntent(
                    R.id.widget_root,
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
