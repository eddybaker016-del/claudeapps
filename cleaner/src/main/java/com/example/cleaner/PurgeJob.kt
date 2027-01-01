package com.example.cleaner

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.core.app.NotificationCompat
import kotlin.concurrent.thread

/** What Cleaner may do without you. Both are off until you turn them on. */
class Auto(ctx: Context) {
    private val p = ctx.getSharedPreferences("auto", Context.MODE_PRIVATE)
    var weekly get() = p.getBoolean("weekly", false); set(v) = p.edit().putBoolean("weekly", v).apply()
    var warn get() = p.getBoolean("warn", false); set(v) = p.edit().putBoolean("warn", v).apply()
    var lastRun get() = p.getLong("lastRun", 0); set(v) = p.edit().putLong("lastRun", v).apply()
    var lastFreed get() = p.getLong("lastFreed", 0); set(v) = p.edit().putLong("lastFreed", v).apply()
    var lastWarned get() = p.getLong("lastWarned", 0); set(v) = p.edit().putLong("lastWarned", v).apply()
}

/** Once a day: empties what has been in the trash for 30 days and, only if turned on, weekly junk and the "almost full" reminder. */
class PurgeJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        if (!Environment.isExternalStorageManager()) return false
        thread { runCatching { daily() }; jobFinished(p, false) }
        return true
    }

    private fun daily() {
        val now = System.currentTimeMillis()
        val root = Environment.getExternalStorageDirectory()
        val trash = Trash(root); val auto = Auto(this); val phone = Phone(this)
        trash.purge(now)
        if (auto.weekly && now - auto.lastRun !in 0..7 * Rules.DAY - 3_600_000) {
            val all = ArrayList<Entry>(); Rules.walk(root) { all += it }
            val left = Rules.leftovers(root, phone.appNames(), emptyList())
            auto.lastFreed = (Rules.junk(root, all, left, now) + Rules.emptyFolders(root, now)).filter { trash.throwAway(it) }.sumOf { it.size }
            auto.lastRun = now
        }
        if (auto.warn && phone.free() < phone.total() / 10 && now - auto.lastWarned !in 0..7 * Rules.DAY) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("full", "Storage almost full", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            nm.notify(
                1,
                NotificationCompat.Builder(this, "full").setSmallIcon(R.drawable.ic_launcher_monochrome).setAutoCancel(true).setContentIntent(open)
                    .setContentTitle("Your phone is almost full").setContentText("${size(phone.free())} left. Tap to clean.").build(),
            )
            auto.lastWarned = now
        }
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
