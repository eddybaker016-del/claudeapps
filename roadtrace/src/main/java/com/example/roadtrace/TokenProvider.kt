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
 * Lends the GitHub token to Eddy's other apps (the Tournée app reads its tours from the same
 * private repo), so it only has to be pasted once, here. Only apps signed with this same key
 * get it; anything else gets nothing.
 */
class TokenProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (method != "token") return null
        val caller = Binder.getCallingUid()
        if (caller != Process.myUid() &&
            ctx.packageManager.checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH
        ) return null
        return Bundle().apply {
            putString("token", Settings.token(ctx))
            putString("repo", Settings.repo(ctx))
        }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
