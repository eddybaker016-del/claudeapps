package com.example.approw.calendar

import android.content.Context
import android.net.Uri
import java.io.File
import java.time.YearMonth

/**
 * The events on the phone. Claude writes them in Eddy's private GitHub repo; RoadTrace, which already
 * has the key to it, fetches them and hands them over. App Row never sees the key.
 */
object CalendarStore {
    private val SOURCE = Uri.parse("content://com.example.roadtrace.calendar")

    private fun file(ctx: Context) = File(ctx.filesDir, "calendar.json")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("calendar", Context.MODE_PRIVATE)

    fun events(ctx: Context): List<Event> = try {
        Events.parse(file(ctx).readText())
    } catch (e: Exception) {
        emptyList()
    }

    /** Why there are no events yet, or why they are over a day old. Null when all is well. */
    fun problem(ctx: Context): String? {
        val saved = prefs(ctx).getString("problem", null)
        val fetched = file(ctx).lastModified() // 0 when there is no copy yet
        return when {
            fetched == 0L -> saved ?: "Getting your events"
            System.currentTimeMillis() - fetched > 24 * 3_600_000L -> saved
            else -> null
        }
    }

    /** Fetches the newest events. Offline or on any failure the last copy stays. Not for the main thread. */
    @Synchronized
    fun fetch(ctx: Context) {
        val problem = try {
            val answer = ctx.contentResolver.call(SOURCE, "events", null, null)
            val json = answer?.getString("events")
            if (json != null) {
                Events.parse(json) // throws when it isn't a real events file
                val tmp = File(ctx.filesDir, "calendar.tmp")
                tmp.writeText(json)
                tmp.renameTo(file(ctx))
                null
            } else {
                answer?.getString("error") ?: UPDATE_ROADTRACE
            }
        } catch (e: IllegalArgumentException) {
            UPDATE_ROADTRACE // RoadTrace is missing, or too old to hand over events
        } catch (e: Exception) {
            "Couldn't get your events yet"
        }
        prefs(ctx).edit().putString("problem", problem).apply()
    }

    private const val UPDATE_ROADTRACE = "Update RoadTrace so your events can show here"

    /** The month a widget shows. Goes back to the current month by itself on a new day. */
    fun month(ctx: Context, id: Int, today: java.time.LocalDate): YearMonth {
        val saved = prefs(ctx).getString("month_$id", null)?.split("|") ?: return YearMonth.from(today)
        return if (saved[0] == today.toString()) YearMonth.parse(saved[1]) else YearMonth.from(today)
    }

    fun setMonth(ctx: Context, id: Int, today: java.time.LocalDate, month: YearMonth) {
        prefs(ctx).edit().putString("month_$id", "$today|$month").apply()
    }

    fun forget(ctx: Context, ids: IntArray) {
        prefs(ctx).edit().apply { ids.forEach { remove("month_$it") } }.apply()
    }
}
