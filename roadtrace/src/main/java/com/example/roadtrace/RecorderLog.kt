package com.example.roadtrace

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What the recorder did lately, so a missing trip can be explained (shown when you long-press Sync). No places are kept. */
object RecorderLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "recorder-log.json")

    @Synchronized
    fun add(ctx: Context, text: String) {
        try {
            val old = read(ctx)
            val keep = JSONArray()
            for (e in old.takeLast(39)) keep.put(JSONObject().put("t", e.first).put("m", e.second))
            keep.put(JSONObject().put("t", System.currentTimeMillis()).put("m", text))
            writeWhole(file(ctx), keep.toString())
        } catch (e: Exception) {
            // Phone full: recording matters more than this log.
        }
    }

    private fun read(ctx: Context): List<Pair<Long, String>> = try {
        val arr = JSONArray(file(ctx).readText())
        List(arr.length()) { arr.getJSONObject(it) }.map { it.optLong("t") to it.optString("m") }
    } catch (e: Exception) {
        emptyList()
    }

    /** Newest first: what the recorder did, together with Android's own record of when and why it stopped the app. */
    fun entries(ctx: Context): List<Pair<Long, String>> = (read(ctx) + stops(ctx)).sortedByDescending { it.first }

    private fun stops(ctx: Context): List<Pair<Long, String>> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return try {
            ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 15)
                .map { it.timestamp to stopText(it.reason, it.description) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    internal fun stopText(reason: Int, detail: String?): String {
        val why = when (reason) {
            ApplicationExitInfo.REASON_USER_REQUESTED -> "it was force stopped, by you or by the phone"
            ApplicationExitInfo.REASON_USER_STOPPED -> "the phone's user was stopped"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone was low on memory"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android said it used too much battery"
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "it crashed"
            ApplicationExitInfo.REASON_ANR -> "it froze"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission was changed"
            else -> "reason $reason"
        }
        return "App stopped: $why" + if (detail.isNullOrBlank()) "" else " ($detail)"
    }
}
