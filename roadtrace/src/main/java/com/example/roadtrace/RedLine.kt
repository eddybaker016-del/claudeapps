package com.example.roadtrace

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The "Make the red line" button. It uploads what's new, then publishes a small release in the private
 * repo: that starts Claude's scheduled task, which matches the waiting drives to the streets right away.
 * The press is remembered, so with no internet the signal goes out with the next sync that works.
 */
object RedLine {
    /** The scheduled task looks for this tag; Tournée's buttons use other ones. */
    const val REQUEST = "redline-request-"
    private const val AGAIN_AFTER_MS = 10 * 60_000L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("redline", Context.MODE_PRIVATE)

    fun wanted(ctx: Context): Boolean = prefs(ctx).getBoolean("wanted", false)
    fun want(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("wanted", on).apply()

    /** No second signal for the same drives while Claude is probably still working on the first. */
    fun shouldAsk(now: Long, lastAt: Long, lastDrives: Set<String>, waiting: Set<String>): Boolean =
        waiting.isNotEmpty() && (now - lastAt !in 0 until AGAIN_AFTER_MS || !lastDrives.containsAll(waiting))

    fun tag(now: Long): String = REQUEST + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))

    /** Sends the signal for the [waiting] drives and says what happened. */
    fun ask(ctx: Context, gh: GitHub, waiting: Set<String>): String {
        if (waiting.isEmpty()) return "Every finished drive already has its red line."
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        if (!shouldAsk(now, p.getLong("at", 0), p.getStringSet("drives", emptySet()).orEmpty(), waiting)) {
            return "Claude already got the signal and is working on it."
        }
        gh.release(tag(now), "Make the red line", "Asked from RoadTrace. Drives waiting: ${waiting.size}")
        p.edit().putLong("at", now).putStringSet("drives", waiting).apply()
        SyncWorker.afterSignal(ctx)
        return "Signal sent to Claude for ${waiting.size} drive(s). The red line comes by itself in a few minutes."
    }
}
