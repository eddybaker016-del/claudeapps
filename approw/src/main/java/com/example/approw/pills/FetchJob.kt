package com.example.approw.pills

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.approw.Cloud
import com.example.approw.CloudProblem
import kotlin.concurrent.thread

/**
 * Gets the list Claude writes in Eddy's private GitHub repo, about every 15 minutes and when the app opens.
 * Reminders don't need it: they ring from the phone's own copy, also without internet.
 */
class FetchJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            fetch(this)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val EVERY = 81

        fun keepGoing(ctx: Context) {
            val jobs = ctx.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(EVERY) == null) {
                jobs.schedule(
                    JobInfo.Builder(EVERY, ComponentName(ctx, FetchJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPeriodic(15 * MINUTE)
                        .build(),
                )
            }
        }

        /** Offline or on any failure the last list stays. Not for the main thread. */
        @Synchronized
        fun fetch(ctx: Context) {
            val problem = try {
                Pills.save(ctx, Cloud.read(ctx, Cloud.PILLS))
                null
            } catch (e: CloudProblem) {
                e.message
            } catch (e: Exception) {
                "Couldn't get your pills yet"
            }
            Pills.setProblem(ctx, problem)
            Pills.update(ctx)
        }
    }
}
