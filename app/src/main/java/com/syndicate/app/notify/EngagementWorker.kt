package com.syndicate.app.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.widget.EmberWidget
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** Wakes up about every 30 minutes to settle the day, refresh the widget and send due notifications. */
class EngagementWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        SyndicateRepository.init(context)
        SyndicateRepository.ready.first { it }
        GameEngine.rollover()
        // Give Firestore a moment to deliver teammate updates when a connection is available.
        withTimeoutOrNull(8_000L) { SyndicateRepository.firebaseConnected.first { it } }
        delay(2_500L)
        Notifier.evaluate(context)
        EmberWidget.refresh(context)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "syndicate_engagement"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<EngagementWorker>(30, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
