package com.example.photos

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Deletes photos and videos from the phone itself (the camera roll), not just from this app.
 * Copies in the app's Backed up gallery are not touched.
 */
object PhoneDelete {
    /** Only items that still come from the phone can be deleted from it. */
    fun phoneUris(items: List<Photo>): List<Uri> =
        items.map { it.uri }.filter { it.scheme == "content" }.distinct()

    /** Thousands of items don't fit in one request to Android, so they go in groups of this many. */
    const val GROUP = 1000

    /** Android 11 and newer have their own "Allow Photos to delete…" confirmation. Older phones use [deleteDirect]. */
    val systemAsks get() = Build.VERSION.SDK_INT >= 30

    /** That confirmation for at most [GROUP] items, or null if Android refuses, such as for an item that is already gone. */
    @RequiresApi(30)
    fun systemRequest(ctx: Context, uris: List<Uri>): IntentSender? = try {
        MediaStore.createDeleteRequest(ctx.contentResolver, uris).intentSender
    } catch (e: IllegalArgumentException) {
        null
    }

    /**
     * Android 10 and older: deletes directly. On Android 10 the system may first ask for
     * permission for a single file; that request is returned so the caller can show it and
     * then call this again with the files that are left.
     */
    suspend fun deleteDirect(ctx: Context, uris: List<Uri>): Pair<IntentSender?, List<Uri>> =
        withContext(Dispatchers.IO) {
            val left = uris.toMutableList()
            while (left.isNotEmpty()) {
                val uri = left.first()
                try {
                    ctx.contentResolver.delete(uri, null, null)
                    left.removeAt(0)
                } catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                        return@withContext e.userAction.actionIntent.intentSender to left.toList()
                    }
                    left.removeAt(0) // Can't delete this one; skip it.
                }
            }
            null to emptyList()
        }
}
