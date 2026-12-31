package com.example.roadtrace

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/**
 * Gives App Row's calendar widgets the events Claude wrote in the private repo, so the GitHub token
 * stays in RoadTrace and Eddy doesn't have to enter it again. It can only read that one file.
 */
class CalendarProvider : ContentProvider() {

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = requireNotNull(context)
        if (ctx.packageManager.checkSignatures(Process.myUid(), Binder.getCallingUid()) != PackageManager.SIGNATURE_MATCH) {
            throw SecurityException("Only for apps signed with the same key")
        }
        val out = Bundle()
        if (method != "events") return out
        val token = Settings.token(ctx)
        if (token.isBlank()) {
            out.putString("error", "Add your GitHub token in RoadTrace settings")
            return out
        }
        try {
            out.putString("events", String(GitHub(token, Settings.repo(ctx)).read("calendar/events.json")))
        } catch (e: SyncError) {
            out.putString("error", "RoadTrace couldn't read your events from GitHub")
        } catch (e: Exception) {
            out.putString("error", "No internet yet")
        }
        return out
    }

    override fun onCreate() = true
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
