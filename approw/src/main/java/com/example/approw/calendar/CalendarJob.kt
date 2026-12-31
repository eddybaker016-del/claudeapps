package com.example.approw.calendar

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlin.concurrent.thread

/** Gets new events about every 15 minutes, and right away when a widget is added or its title is tapped. */
class CalendarJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            CalendarStore.fetch(this)
            CalendarWidgets.updateAll(this)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = params.jobId == NOW

    companion object {
        private const val EVERY = 71
        private const val NOW = 72

        private fun job(ctx: Context, id: Int) = JobInfo.Builder(id, ComponentName(ctx, CalendarJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)

        fun now(ctx: Context) {
            ctx.getSystemService(JobScheduler::class.java).schedule(job(ctx, NOW).build())
        }

        /** Android forgets the job after a restart; the widgets' own update then starts it again. */
        fun keepGoing(ctx: Context) {
            val jobs = ctx.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(EVERY) == null) {
                jobs.schedule(job(ctx, EVERY).setPeriodic(15 * 60_000L).build())
                now(ctx)
            }
        }

        fun stop(ctx: Context) {
            ctx.getSystemService(JobScheduler::class.java).cancel(EVERY)
        }
    }
}
