package com.example.roadtrace

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Syncs in the background: right after a drive ends, and every hour.
 * Android only runs it when there's internet, and retries by itself if the
 * connection drops halfway, so a drive recorded with no signal uploads later.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        Recorder.keepAlive(applicationContext)
        if (Settings.token(applicationContext).isBlank()) return@withContext Result.success()
        if (inputData.getBoolean(ONLY_IF_WAITING, false) && Sync.waiting(applicationContext).isEmpty()) {
            return@withContext Result.success()
        }
        try {
            Sync.run(applicationContext, background = true) {}
            Events.changed()
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 8) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val ONLY_IF_WAITING = "onlyIfWaiting"
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Sync as soon as there's a connection. */
        fun soon(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("sync-now", ExistingWorkPolicy.REPLACE, req)
        }

        /** Look again in a few minutes, when GitHub has matched what was just uploaded. */
        fun later(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(online)
                .setInitialDelay(3, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("sync-later", ExistingWorkPolicy.REPLACE, req)
        }

        /** After the red line button: look a few times for Claude's answer, until it's here. */
        fun afterSignal(ctx: Context) {
            for (minutes in listOf(2L, 4L, 7L, 12L, 20L)) {
                val req = OneTimeWorkRequestBuilder<SyncWorker>()
                    .setConstraints(online)
                    .setInitialDelay(minutes, TimeUnit.MINUTES)
                    .setInputData(workDataOf(ONLY_IF_WAITING to true))
                    .build()
                WorkManager.getInstance(ctx).enqueueUniqueWork("sync-signal-$minutes", ExistingWorkPolicy.REPLACE, req)
            }
        }

        /** Also check every hour, so new red lines show up without tapping Sync. Only with internet; [Watchdog] keeps the recorder going. */
        fun hourly(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).setConstraints(online).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("sync-hourly", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
