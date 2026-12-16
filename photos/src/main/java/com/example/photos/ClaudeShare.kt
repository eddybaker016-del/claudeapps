package com.example.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class ShareError(message: String, val retry: Boolean = false) : Exception(message)

/**
 * "Share with Claude": the photos of the albums you choose are copied to Eddy's
 * PRIVATE GitHub repo (Claude-apps), in photos/<album>-<id>/, so Claude can look
 * at them. Nothing else ever leaves the phone. Only pictures are sent (no videos),
 * resized to 2048 px JPEGs, which also drops their location data.
 * Stopping sharing deletes that album's files from the repo.
 */
object ClaudeShare {
    const val REPO = "eddybaker016-del/Claude-apps"
    private const val LIMIT_BYTES = 1_000_000_000L
    private const val MAX_SIDE = 2048

    data class Progress(val done: Int, val total: Int)

    data class Status(
        val shared: Set<Long> = emptySet(),
        val progress: Map<Long, Progress> = emptyMap(),
        val working: Boolean = false,
        val error: String? = null,
        val bytes: Long = 0,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("claude_share", Context.MODE_PRIVATE)

    fun token(ctx: Context): String = prefs(ctx).getString("token", "") ?: ""
    fun setToken(ctx: Context, token: String) {
        prefs(ctx).edit().putString("token", token.trim()).apply()
    }

    fun sharedIds(ctx: Context): Set<Long> =
        (prefs(ctx).getStringSet("shared", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()

    private fun saveShared(ctx: Context, ids: Set<Long>) {
        prefs(ctx).edit().putStringSet("shared", ids.map { it.toString() }.toSet()).apply()
        _status.value = _status.value.copy(shared = ids)
    }

    fun recordError(ctx: Context, error: String?) {
        prefs(ctx).edit().putString("error", error).apply()
        _status.value = _status.value.copy(error = error)
    }

    /** Called when the app opens: shows the saved state and finishes anything left to do. */
    fun init(ctx: Context) {
        val state = loadState(ctx)
        val shared = sharedIds(ctx)
        _status.value = _status.value.copy(
            shared = shared,
            error = prefs(ctx).getString("error", null),
            bytes = state.values.sumOf { a -> a.files.values.sumOf { it.bytes } },
            progress = state.filterKeys { it in shared }.mapValues { (_, a) -> Progress(a.files.size, a.files.size) },
        )
        if (shared.isNotEmpty() || state.isNotEmpty()) syncSoon(ctx)
    }

    fun share(ctx: Context, albumId: Long) {
        saveShared(ctx, sharedIds(ctx) + albumId)
        recordError(ctx, null)
        syncSoon(ctx)
    }

    fun unshare(ctx: Context, albumId: Long) {
        saveShared(ctx, sharedIds(ctx) - albumId)
        _status.value = _status.value.copy(progress = _status.value.progress - albumId)
        recordError(ctx, null)
        syncSoon(ctx)
    }

    fun isShared(ctx: Context, albumId: Long) = albumId in sharedIds(ctx)

    /** Runs the sync in the background as soon as there's internet. Runs queue up, never overlap. */
    fun syncSoon(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<ClaudeShareWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("claude-share", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    /** Checks a token before saving it. Returns a plain message when it won't work, null when it's good. */
    suspend fun checkToken(token: String): String? = withContext(Dispatchers.IO) {
        try {
            ShareGitHub(token.trim(), REPO).check()
            null
        } catch (e: ShareError) {
            e.message
        } catch (e: IOException) {
            "Couldn't reach GitHub. Make sure you're online and try again."
        }
    }

    // ------------------------------------------------------------ what's already in the repo

    private class Uploaded(val path: String, var sha: String, val bytes: Long)

    private class AlbumState(
        val folder: String,
        var indexSha: String?,
        var indexName: String?,
        val files: MutableMap<String, Uploaded>,
    )

    private fun stateFile(ctx: Context) = File(ctx.filesDir, "claude-share.json")

    private fun loadState(ctx: Context): MutableMap<Long, AlbumState> {
        val out = LinkedHashMap<Long, AlbumState>()
        try {
            val root = JSONObject(stateFile(ctx).readText())
            for (id in root.keys()) {
                val o = root.getJSONObject(id)
                val files = LinkedHashMap<String, Uploaded>()
                val fo = o.getJSONObject("files")
                for (k in fo.keys()) {
                    val f = fo.getJSONObject(k)
                    files[k] = Uploaded(f.getString("path"), f.getString("sha"), f.optLong("bytes"))
                }
                out[id.toLong()] = AlbumState(
                    o.getString("folder"),
                    o.optString("indexSha").ifBlank { null },
                    o.optString("indexName").ifBlank { null },
                    files,
                )
            }
        } catch (e: Exception) {
            // No file yet: nothing uploaded.
        }
        return out
    }

    private fun saveState(ctx: Context, state: Map<Long, AlbumState>) {
        val root = JSONObject()
        state.forEach { (id, a) ->
            val fo = JSONObject()
            a.files.forEach { (k, f) -> fo.put(k, JSONObject().put("path", f.path).put("sha", f.sha).put("bytes", f.bytes)) }
            root.put(
                id.toString(),
                JSONObject().put("folder", a.folder).put("indexSha", a.indexSha ?: "").put("indexName", a.indexName ?: "").put("files", fo),
            )
        }
        val tmp = File(ctx.filesDir, "claude-share.json.tmp")
        tmp.writeText(root.toString())
        tmp.renameTo(stateFile(ctx))
        _status.value = _status.value.copy(bytes = state.values.sumOf { s -> s.files.values.sumOf { it.bytes } })
    }

    // ------------------------------------------------------------ the sync

    /** Makes the repo match exactly the albums that are shared right now. */
    suspend fun run(ctx: Context) = withContext(Dispatchers.IO) {
        val dao = AppDb.get(ctx).dao()
        val albums = dao.albumsNow().associateBy { it.id }
        var shared = sharedIds(ctx)
        // A deleted album stops being shared, so its photos are removed too.
        if ((shared - albums.keys).isNotEmpty()) {
            shared = shared intersect albums.keys
            saveShared(ctx, shared)
        }
        val state = loadState(ctx)
        if (shared.isEmpty() && state.isEmpty()) return@withContext

        val token = token(ctx)
        if (token.isBlank()) throw ShareError("Add your GitHub token to share with Claude (album menu > Share with Claude).")
        val gh = ShareGitHub(token, REPO)
        _status.value = _status.value.copy(working = true)
        try {
            // 1. Albums no longer shared: delete their photos from the repo.
            for (id in state.keys.toList()) {
                if (id in shared) continue
                val a = state.getValue(id)
                for ((key, f) in a.files.toList()) {
                    gh.delete(f.path, f.sha, "Photos: stop sharing an album")
                    a.files.remove(key)
                    saveState(ctx, state)
                }
                a.indexSha?.let { gh.delete("${a.folder}/album.json", it, "Photos: stop sharing an album") }
                state.remove(id)
                saveState(ctx, state)
            }

            // 2. Shared albums: upload what's new, delete what was taken out of the album.
            val items = dao.albumItemsNow().groupBy { it.albumId }
            val backups = dao.backupsNow().associateBy { it.sourceUri }
            for (id in shared) {
                val album = albums[id] ?: continue
                val a = state.getOrPut(id) { AlbumState("photos/${slug(album.name)}-$id", null, null, LinkedHashMap()) }
                val wanted = items[id].orEmpty().map { it.uri }.filter { isImage(ctx, it, backups[it]) }.toSet()
                var changed = false
                for (key in a.files.keys - wanted) {
                    val f = a.files.getValue(key)
                    gh.delete(f.path, f.sha, "Photos: removed from ${album.name}")
                    a.files.remove(key)
                    saveState(ctx, state)
                    changed = true
                }
                var total = wanted.size
                fun publish() {
                    _status.value = _status.value.copy(progress = _status.value.progress + (id to Progress(a.files.size, total)))
                }
                publish()
                for (key in wanted - a.files.keys) {
                    val b = backups[key]
                    val jpeg = shrink(ctx, key, b)
                    if (jpeg == null) {
                        // The picture is gone from the phone and has no backup: nothing to send.
                        total--
                        publish()
                        continue
                    }
                    val used = state.values.sumOf { s -> s.files.values.sumOf { it.bytes } }
                    if (used + jpeg.size > LIMIT_BYTES) {
                        throw ShareError("Claude's copy is full (1 GB). Stop sharing an album or take some photos out to make room.")
                    }
                    val path = "${a.folder}/${fileName(key, b?.dateTaken ?: 0)}"
                    val sha = gh.put(path, jpeg, null, "Photos: share ${album.name}")
                    a.files[key] = Uploaded(path, sha, jpeg.size.toLong())
                    saveState(ctx, state)
                    changed = true
                    publish()
                }
                if (changed || a.indexSha == null || a.indexName != album.name) {
                    a.indexSha = gh.put("${a.folder}/album.json", index(album.name, a, backups), a.indexSha, "Photos: update ${album.name}")
                    a.indexName = album.name
                    saveState(ctx, state)
                }
            }
            recordError(ctx, null)
        } finally {
            _status.value = _status.value.copy(working = false)
        }
    }

    /** A small list of the album for Claude: its name and each photo's file and date. */
    private fun index(name: String, a: AlbumState, backups: Map<String, BackupEntity>): ByteArray {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val photos = JSONArray()
        a.files.entries.sortedBy { backups[it.key]?.dateTaken ?: 0 }.forEach { (key, f) ->
            val o = JSONObject().put("file", f.path.substringAfterLast('/'))
            val taken = backups[key]?.dateTaken ?: 0
            if (taken > 0) o.put("taken", iso.format(Date(taken)))
            photos.put(o)
        }
        return JSONObject()
            .put("album", name)
            .put("updated", iso.format(Date()))
            .put("count", a.files.size)
            .put("note", "Shared from the Photos app with 'Share with Claude'. Only this album's pictures are here.")
            .put("photos", photos)
            .toString(2).toByteArray()
    }

    private fun slug(name: String): String =
        name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trim('-').ifBlank { "album" }

    private fun fileName(key: String, taken: Long): String {
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
        val date = if (taken > 0) SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date(taken)) + "_" else ""
        return "$date$hash.jpg"
    }

    private fun isImage(ctx: Context, key: String, b: BackupEntity?): Boolean {
        if (b != null) return !b.isVideo
        if (key.contains("/video/")) return false
        return try {
            ctx.contentResolver.getType(Uri.parse(key))?.startsWith("image/") ?: key.contains("/images/")
        } catch (e: Exception) {
            key.contains("/images/")
        }
    }

    /** The picture from the phone, or from the backup copy if the original is gone. */
    private fun open(ctx: Context, key: String, b: BackupEntity?): InputStream? {
        try {
            ctx.contentResolver.openInputStream(Uri.parse(key))?.let { return it }
        } catch (e: Exception) {
            // Deleted from the phone or no access: try the backup.
        }
        val f = b?.vaultPath?.let { File(it) }
        return if (f != null && f.exists()) f.inputStream() else null
    }

    /** A JPEG at most 2048 px on its long side, turned the right way up. Re-encoding drops location and other metadata. */
    private fun shrink(ctx: Context, key: String, b: BackupEntity?): ByteArray? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(ctx, key, b)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
            val decoded = open(ctx, key, b)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
            if (decoded == null) {
                null
            } else {
                val orientation = try {
                    open(ctx, key, b)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
                } catch (e: Exception) {
                    null
                } ?: ExifInterface.ORIENTATION_NORMAL
                val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
                val m = Matrix()
                m.postScale(scale, scale)
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
                }
                val out = if (m.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
                val bytes = ByteArrayOutputStream().use { s ->
                    out.compress(Bitmap.CompressFormat.JPEG, 85, s)
                    s.toByteArray()
                }
                if (out !== decoded) out.recycle()
                decoded.recycle()
                bytes
            }
        }
    } catch (e: OutOfMemoryError) {
        null
    } catch (e: Exception) {
        null
    }
}

/** Runs the sync when there's internet; Android retries it by itself if the connection drops. */
class ClaudeShareWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        ClaudeShare.run(applicationContext)
        Result.success()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ShareError) {
        ClaudeShare.recordError(applicationContext, e.message)
        if (e.retry && runAttemptCount < 6) Result.retry() else Result.success()
    } catch (e: IOException) {
        if (runAttemptCount < 6) {
            Result.retry()
        } else {
            ClaudeShare.recordError(applicationContext, "Couldn't reach GitHub. It will try again next time you open the app.")
            Result.success()
        }
    } catch (e: Exception) {
        ClaudeShare.recordError(applicationContext, "Sharing stopped: ${e.message ?: e.javaClass.simpleName}")
        Result.success()
    }
}

/** The few GitHub calls sharing needs: check the token, put a file, delete a file. */
private class ShareGitHub(private val token: String, private val repo: String) {
    private fun call(method: String, path: String, body: String? = null): Pair<Int, String> {
        val conn = URL("https://api.github.com/repos/$repo" + if (path.isEmpty()) "" else "/$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20000
        conn.readTimeout = 120000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.setRequestProperty("User-Agent", "Photos-Android")
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return code to (stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
        } finally {
            conn.disconnect()
        }
    }

    private fun fail(what: String, code: Int, body: String): Nothing {
        val msg = try { JSONObject(body).optString("message") } catch (e: Exception) { "" }
        throw when (code) {
            401 -> ShareError("GitHub refused the token (expired or mistyped). Enter it again in the album menu. (401 $msg)")
            404 -> ShareError("The token can't see the Claude-apps repo. On GitHub, edit the token: Repository access must include Claude-apps. (404 $msg)")
            403 -> if (msg.contains("rate limit", true)) {
                ShareError("GitHub asked to slow down. It will continue by itself in a while.", retry = true)
            } else {
                ShareError("The token can see Claude-apps but can't change it. On GitHub, edit the token: Contents must be Read and write. (403 $msg)")
            }
            in 500..599 -> ShareError("GitHub had a problem ($code). It will try again.", retry = true)
            else -> ShareError("$what failed ($code) $msg", retry = true)
        }
    }

    fun check() {
        val (code, body) = call("GET", "")
        if (code != 200) fail("Checking the repo", code, body)
        val perms = JSONObject(body).optJSONObject("permissions")
        if (perms != null && !perms.optBoolean("push")) {
            throw ShareError("The token can read Claude-apps but not change it. On GitHub, give it Contents: Read and write.")
        }
    }

    private fun currentSha(path: String): String? {
        val (code, body) = call("GET", "contents/$path")
        if (code == 404) return null
        if (code != 200) fail("Reading $path", code, body)
        return JSONObject(body).optString("sha").ifBlank { null }
    }

    /** Creates or replaces a file and returns its new sha. */
    fun put(path: String, bytes: ByteArray, sha: String?, message: String): String {
        val content = Base64.encodeToString(bytes, Base64.NO_WRAP)
        fun body(s: String?) = JSONObject().put("message", message).put("content", content)
            .apply { if (s != null) put("sha", s) }.toString()
        var (code, resp) = call("PUT", "contents/$path", body(sha))
        if (code == 409 || code == 422) {
            // Already there, or changed since: replace whatever is there now.
            val r = call("PUT", "contents/$path", body(currentSha(path)))
            code = r.first
            resp = r.second
        }
        if (code !in 200..299) fail("Uploading a photo", code, resp)
        return JSONObject(resp).getJSONObject("content").getString("sha")
    }

    /** Deletes a file. Already gone counts as done. */
    fun delete(path: String, sha: String, message: String) {
        fun body(s: String) = JSONObject().put("message", message).put("sha", s).toString()
        var (code, resp) = call("DELETE", "contents/$path", body(sha))
        if (code == 409 || code == 422) {
            val now = currentSha(path) ?: return
            val r = call("DELETE", "contents/$path", body(now))
            code = r.first
            resp = r.second
        }
        if (code == 404) return
        if (code !in 200..299) fail("Removing a photo", code, resp)
    }
}
