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
 * Lets Widget (App Row) get the calendar events and the medication list Claude wrote in the private repo.
 * Since January 2027 it takes the GitHub key once and then reads the repo itself; older versions ask for
 * the files here each time. Only for apps signed with the same key.
 */
class CalendarProvider : ContentProvider() {

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = requireNotNull(context)
        if (ctx.packageManager.checkSignatures(Process.myUid(), Binder.getCallingUid()) != PackageManager.SIGNATURE_MATCH) {
            throw SecurityException("Only for apps signed with the same key")
        }
        val out = Bundle()
        val token = Settings.token(ctx)
        if (method == "key") { // so Widget can go on without RoadTrace
            if (callingPackage == "com.example.approw") out.putString("key", token)
            return out
        }
        val file = FILES[method] ?: return out
        if (token.isBlank()) {
            out.putString("error", "Add your GitHub token in RoadTrace settings")
            return out
        }
        try {
            out.putString(method, String(GitHub(token, Settings.repo(ctx)).read(file)))
        } catch (e: SyncError) {
            out.putString("error", "RoadTrace couldn't read your $method from GitHub")
        } catch (e: Exception) {
            out.putString("error", "No internet yet")
        }
        return out
    }

    private companion object {
        val FILES = mapOf("events" to "calendar/events.json", "pills" to "pills/pills.json")
    }

    override fun onCreate() = true
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
