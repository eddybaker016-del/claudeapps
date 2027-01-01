package com.example.cleaner

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Environment
import kotlin.concurrent.thread

/** Once a day, deletes what has been in the trash for 30 days. The only thing that ever runs on its own. */
class PurgeJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        if (!Environment.isExternalStorageManager()) return false
        thread {
            runCatching { Trash(Environment.getExternalStorageDirectory()).purge(System.currentTimeMillis()) }
            jobFinished(p, false)
        }
        return true
    }

    override fun onStopJob(p: JobParameters) = false

    companion object {
        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(1) == null) js.schedule(
                JobInfo.Builder(1, ComponentName(ctx, PurgeJob::class.java)).setPeriodic(Rules.DAY).setPersisted(true).build(),
            )
        }
    }
}
