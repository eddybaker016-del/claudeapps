package com.example.approw

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/** A reason Eddy can read, shown on the widgets and in the app. */
open class CloudProblem(message: String) : Exception(message)

/**
 * Reads what Claude wrote for the calendar and the pills, straight from Eddy's private GitHub repo.
 *
 * The app has its own key to that repo, pasted once in [ConnectCard]. It has nothing to do with RoadTrace.
 */
object Cloud {
    const val EVENTS = "events"
    const val PILLS = "pills"
    const val CONNECT = "Open Widget and connect it to Claude"
    private const val REPO = "eddybaker016-del/Claude-apps"
    private val FILES = mapOf(EVENTS to "calendar/events.json", PILLS to "pills/pills.json")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    private fun key(ctx: Context): String? = prefs(ctx).getString("key", null)
    private fun saveKey(ctx: Context, key: String) = prefs(ctx).edit().putString("key", key).putBoolean("refused", false).apply()

    /** False when there is no key yet, or GitHub stopped accepting it. */
    fun connected(ctx: Context) = key(ctx) != null && !prefs(ctx).getBoolean("refused", false)

    /** The file Claude wrote. Throws [CloudProblem] with the reason, or an IOException when offline. Not for the main thread. */
    fun read(ctx: Context, what: String): String {
        val key = key(ctx) ?: throw CloudProblem(CONNECT)
        return try {
            download(key, what).also { prefs(ctx).edit().putBoolean("refused", false).apply() }
        } catch (e: Refused) {
            prefs(ctx).edit().putBoolean("refused", true).apply()
            throw e
        }
    }

    /** Tries a pasted key and keeps it only when it works. */
    fun connect(ctx: Context, key: String) {
        FILES.keys.forEach { download(key, it) }
        saveKey(ctx, key)
    }

    private class Refused : CloudProblem("GitHub refused the key. $CONNECT again")

    private fun download(key: String, what: String): String {
        val conn = URL("https://api.github.com/repos/$REPO/contents/${FILES.getValue(what)}").openConnection() as HttpURLConnection
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        conn.useCaches = false
        conn.setRequestProperty("Authorization", "Bearer $key")
        conn.setRequestProperty("Accept", "application/vnd.github.raw")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.setRequestProperty("User-Agent", "Widget-Android")
        try {
            return when (val code = conn.responseCode) {
                200 -> conn.inputStream.use { String(it.readBytes()) }
                401 -> throw Refused()
                404 -> throw CloudProblem("The key can't open Claude-apps. On GitHub, pick that repository for it")
                else -> throw CloudProblem("GitHub answered $code, trying again later")
            }
        } finally {
            conn.disconnect()
        }
    }
}
