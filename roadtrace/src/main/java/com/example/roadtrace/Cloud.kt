package com.example.roadtrace

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPOutputStream

/** Where drives go: Eddy's private GitHub repo, reached with a token entered in Settings. */
object Settings {
    private const val PREFS = "settings"
    const val DEFAULT_REPO = "eddybaker016-del/Claude-apps"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun token(ctx: Context): String = prefs(ctx).getString("token", "") ?: ""
    fun repo(ctx: Context): String = prefs(ctx).getString("repo", DEFAULT_REPO) ?: DEFAULT_REPO
    fun save(ctx: Context, token: String, repo: String) {
        prefs(ctx).edit().putString("token", token.trim()).putString("repo", repo.trim().ifBlank { DEFAULT_REPO }).apply()
    }

    fun uploaded(ctx: Context): Set<String> = prefs(ctx).getStringSet("uploaded", emptySet()) ?: emptySet()
    fun markUploaded(ctx: Context, id: String) {
        prefs(ctx).edit().putStringSet("uploaded", uploaded(ctx) + id).apply()
    }

    fun matchedSha(ctx: Context, name: String): String? = prefs(ctx).getString("sha_$name", null)
    fun setMatchedSha(ctx: Context, name: String, sha: String) {
        prefs(ctx).edit().putString("sha_$name", sha).apply()
    }
}

class SyncError(message: String) : Exception(message)

/** Replaces a file in one go, so a phone that dies halfway never leaves an empty one. */
internal fun writeWhole(file: File, text: String) {
    val tmp = File(file.path + ".tmp")
    java.io.FileOutputStream(tmp).use {
        it.write(text.toByteArray())
        it.fd.sync()
    }
    tmp.renameTo(file)
}

/** Keeps a file that can't be read under another name, so the next save doesn't wipe what is still in it. */
internal fun setAside(file: File) {
    if (!file.exists()) return
    val first = File(file.path + ".damaged")
    file.renameTo(if (first.exists()) File("${first.path}-${System.currentTimeMillis()}") else first)
}

/**
 * What Sync is doing right now (shown on the map, also for background syncs)
 * and a short history of recent syncs (shown in Sync, in the menu).
 */
object SyncLog {
    class Entry(val time: Long, val text: String, val error: Boolean)

    private val _now = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** The current step while a sync runs, null when idle. */
    val now: kotlinx.coroutines.flow.StateFlow<String?> = _now

    private fun file(ctx: Context) = File(ctx.filesDir, "sync-log.json")

    fun step(text: String?) { _now.value = text }

    @Synchronized
    fun add(ctx: Context, text: String, error: Boolean = false) {
        val arr = try { JSONArray(file(ctx).readText()) } catch (e: Exception) { JSONArray() }
        arr.put(JSONObject().put("t", System.currentTimeMillis()).put("m", text).put("e", error))
        val keep = JSONArray()
        for (i in maxOf(0, arr.length() - 60) until arr.length()) keep.put(arr.get(i))
        writeWhole(file(ctx), keep.toString())
    }

    /** Newest first. */
    fun entries(ctx: Context): List<Entry> = try {
        val arr = JSONArray(file(ctx).readText())
        List(arr.length()) { arr.getJSONObject(it) }.map { Entry(it.optLong("t"), it.optString("m"), it.optBoolean("e")) }.reversed()
    } catch (e: Exception) {
        emptyList()
    }
}

/** The files in GitHub's answer about one folder: name to sha. */
internal fun treeFiles(json: String): Map<String, String> {
    val arr = JSONObject(json).getJSONArray("tree")
    return (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.getString("type") == "blob" }
        .associate { it.getString("path") to it.getString("sha") }
}

/** The few GitHub calls the app needs: put a file, list a folder, read a file. */
class GitHub(private val token: String, private val repo: String) {
    private fun call(method: String, path: String, body: String? = null, raw: Boolean = false): Pair<Int, ByteArray> {
        val conn = URL("https://api.github.com/repos/$repo" + if (path.isEmpty()) "" else "/$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20000
        conn.readTimeout = 120000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", if (raw) "application/vnd.github.raw" else "application/vnd.github+json")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.setRequestProperty("User-Agent", "RoadTrace-Android")
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return code to (stream?.use { it.readBytes() } ?: ByteArray(0))
        } finally {
            conn.disconnect()
        }
    }

    private fun fail(what: String, code: Int, body: ByteArray): Nothing {
        val msg = try { JSONObject(String(body)).optString("message") } catch (e: Exception) { "" }
        throw SyncError(
            when (code) {
                401 -> "GitHub refused the token (expired or mistyped). Check Settings. (401 $msg)"
                404 -> "The token can't see $repo. Edit the token on GitHub: Repository access must include " +
                    "Claude-apps. (404 $msg)"
                403 -> "The token can see $repo but isn't allowed to do this. Edit the token on GitHub: " +
                    "Contents must be Read and write. (403 $msg)"
                else -> "$what failed ($code) $msg"
            },
        )
    }

    /** Checks the token works and can write to the repo. */
    fun check() {
        val (code, body) = call("GET", "")
        if (code != 200) fail("Checking the repo", code, body)
        val perms = JSONObject(String(body)).optJSONObject("permissions")
        if (perms != null && !perms.optBoolean("push")) {
            throw SyncError("The token can read $repo but not write to it. Give it Contents: Read and write.")
        }
    }

    fun put(path: String, bytes: ByteArray, message: String) {
        val content = Base64.encodeToString(bytes, Base64.NO_WRAP)
        fun body(sha: String?) = JSONObject().put("message", message).put("content", content)
            .apply { if (sha != null) put("sha", sha) }.toString()
        var (code, resp) = call("PUT", "contents/$path", body(null))
        if (code == 422 || code == 409) {
            // Already there (e.g. an earlier upload was cut off): replace it.
            val (c2, existing) = call("GET", "contents/$path")
            if (c2 == 200) {
                val sha = JSONObject(String(existing)).optString("sha")
                val r = call("PUT", "contents/$path", body(sha))
                code = r.first
                resp = r.second
            }
        }
        if (code !in 200..299) fail("Uploading $path", code, resp)
    }

    /** Publishes a release: in Eddy's repo that starts Claude's scheduled task. */
    fun release(tag: String, name: String, text: String) {
        val body = JSONObject().put("tag_name", tag).put("name", name).put("body", text).toString()
        val (code, resp) = call("POST", "releases", body)
        if (code != 201) fail("Sending the signal", code, resp)
    }

    /**
     * Files in a folder: name to sha. Empty when the folder doesn't exist yet.
     * Asks for the git tree, because GitHub's folder listing stops at 1000 files.
     */
    fun list(folder: String): Map<String, String> {
        val (code, body) = call("GET", "git/trees/HEAD:$folder")
        if (code == 404 || code == 409) return emptyMap() // 409: the repo is still empty
        if (code != 200) fail("Reading $folder", code, body)
        return treeFiles(String(body))
    }

    fun read(path: String): ByteArray {
        val (code, body) = call("GET", "contents/$path", raw = true)
        if (code != 200) fail("Downloading $path", code, body)
        return body
    }
}

/**
 * Fetches the OpenStreetMap roads along a drive from the free Overpass service
 * (no account or key), so Claude has the street network to match against.
 */
object Roads {
    private val servers = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )
    private const val HIGHWAYS = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|" +
        "service|road|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link"

    /** Keeps a point every ~120 m; that's plenty to outline a 400 m wide corridor. */
    fun outline(points: List<DoubleArray>, step: Double = 120.0): List<DoubleArray> {
        if (points.isEmpty()) return points
        val out = arrayListOf(points.first())
        for (p in points) {
            val l = out.last()
            if (distanceMeters(l[0], l[1], p[0], p[1]) >= step) out.add(p)
        }
        if (out.last() !== points.last()) out.add(points.last())
        return out
    }

    /**
     * Boxes (south, west, north, east) around big jumps between two points, such as a drive
     * joined to a parking spot kilometres back: a winding road there can stray far outside
     * the 400 m corridor around the straight line, so the whole area is fetched instead.
     */
    fun jumpBoxes(points: List<DoubleArray>, minJump: Double = 800.0, maxJump: Double = 30_000.0): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        for (k in 1 until points.size) {
            val a = points[k - 1]
            val b = points[k]
            val d = distanceMeters(a[0], a[1], b[0], b[1])
            if (d < minJump || d > maxJump) continue
            val pad = maxOf(1000.0, 0.3 * d)
            val dLat = pad / 111_320.0
            val dLon = pad / (Math.cos(Math.toRadians((a[0] + b[0]) / 2)) * 111_320.0)
            out.add(doubleArrayOf(minOf(a[0], b[0]) - dLat, minOf(a[1], b[1]) - dLon, maxOf(a[0], b[0]) + dLat, maxOf(a[1], b[1]) + dLon))
        }
        return out
    }

    /** Splits the outline into overlapping pieces so each request stays small. */
    fun pieces(outline: List<DoubleArray>, size: Int = 80): List<List<DoubleArray>> {
        if (outline.size <= size) return listOf(outline)
        val out = ArrayList<List<DoubleArray>>()
        var i = 0
        while (i < outline.size - 1) {
            out.add(outline.subList(i, minOf(outline.size, i + size)))
            i += size - 1
        }
        return out
    }

    private fun query(piece: List<DoubleArray>): String {
        val coords = piece.joinToString(",") { "%.5f,%.5f".format(java.util.Locale.US, it[0], it[1]) }
        return query("around:400,$coords")
    }

    private fun boxQuery(b: DoubleArray): String =
        query("%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.US, b[0], b[1], b[2], b[3]))

    private fun query(filter: String): String =
        "[out:json][timeout:180];" +
            "way[\"highway\"~\"^($HIGHWAYS)$\"][\"area\"!=\"yes\"][\"service\"!~\"^(parking_aisle|drive-through)$\"]" +
            "($filter)->.w;.w out body qt;node(w.w);out skel qt;"

    /** The free servers were busy or timed out (504, 429, ...); trying again later usually works. */
    class Busy(val code: String) : Exception(code)

    /** Asks each server once, with a short pause between, and returns the first good answer. */
    fun post(q: String): String {
        var lastError = "no answer"
        for ((attempt, server) in servers.withIndex()) {
            try {
                val conn = URL(server).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 20000
                conn.readTimeout = 200000
                conn.doOutput = true
                conn.setRequestProperty("User-Agent", "RoadTrace-Android")
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
                val code = conn.responseCode
                if (code == 200) {
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    // Overpass sometimes answers 200 with a "runtime error" remark instead of data.
                    if (text.trimStart().startsWith("{") && !text.contains("\"remark\": \"runtime error")) return text
                    lastError = "timed out"
                } else {
                    lastError = "error $code"
                    conn.disconnect()
                }
            } catch (e: java.net.SocketTimeoutException) {
                lastError = "timed out"
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
            Thread.sleep(3000L * (attempt + 1)) // the free servers ask callers to back off when busy
        }
        throw Busy(lastError)
    }

    /**
     * Gets one piece of the corridor. When every server is too busy for it
     * (504 and friends usually mean "this area is too big right now"), it
     * splits the piece in half and asks for each half, down to small pieces.
     */
    private fun fetchPiece(piece: List<DoubleArray>, depth: Int = 0): List<JSONArray> = try {
        listOf(JSONObject(post(query(piece))).optJSONArray("elements") ?: JSONArray())
    } catch (e: Busy) {
        if (piece.size < 8 || depth >= 3) throw e
        val mid = piece.size / 2
        fetchPiece(piece.subList(0, mid + 1), depth + 1) + fetchPiece(piece.subList(mid, piece.size), depth + 1)
    }

    /** Downloads the roads (with their one-way tags) along the drive and writes them as one gzipped Overpass JSON file. */
    fun fetch(points: List<DoubleArray>, out: File, partsDir: File, progress: (Int, Int) -> Unit) {
        val pieces = pieces(outline(points))
        val boxes = jumpBoxes(points)
        val parts: List<Pair<String, () -> List<JSONArray>>> =
            pieces.mapIndexed { i, piece -> "$i" to { fetchPiece(piece) } } +
                boxes.mapIndexed { j, box -> "box$j" to { listOf(JSONObject(post(boxQuery(box))).optJSONArray("elements") ?: JSONArray()) } }
        // Each finished piece is kept, so a retry after an error picks up where it stopped.
        partsDir.mkdirs()
        val answers = parts.mapIndexed { i, (name, get) ->
            progress(i + 1, parts.size)
            val f = File(partsDir, "$name.json")
            if (!f.exists()) {
                val got = try {
                    get()
                } catch (e: Busy) {
                    throw SyncError(
                        "OpenStreetMap's free road servers are busy right now (${e.code}). " +
                            "Your drive is safe on the phone; RoadTrace will try again by itself in a few minutes."
                    )
                }
                val merged = JSONArray()
                got.forEach { a -> for (k in 0 until a.length()) merged.put(a.get(k)) }
                File(partsDir, "$name.tmp").also { it.writeText(merged.toString()); it.renameTo(f) }
            }
            f
        }
        val seenNodes = HashSet<Long>()
        val seenWays = HashSet<Long>()
        var first = true
        GZIPOutputStream(out.outputStream().buffered()).bufferedWriter().use { w ->
            w.write("{\"elements\":[")
            for (f in answers) {
                val els = JSONArray(f.readText())
                for (k in 0 until els.length()) {
                    val el = els.getJSONObject(k)
                    val idNum = el.optLong("id")
                    val fresh = when (el.optString("type")) {
                        "node" -> seenNodes.add(idNum)
                        "way" -> seenWays.add(idNum)
                        else -> false
                    }
                    if (!fresh) continue
                    if (!first) w.write(",")
                    w.write(el.toString())
                    first = false
                }
            }
            w.write("]}")
        }
    }
}

/** Upload new drives (with their roads), then download whatever Claude has matched. */
object Sync {
    @Synchronized // the Sync button and the background sync never run at the same time
    fun run(ctx: Context, background: Boolean = false, status: (String) -> Unit): String {
        val say = { s: String -> status(s); SyncLog.step(s) }
        say("Connecting to GitHub")
        return try {
            val result = runSteps(ctx, say)
            SyncLog.add(ctx, (if (background) "Background sync: " else "") + result)
            result
        } catch (e: Exception) {
            val plain = plainError(e)
            SyncLog.add(ctx, (if (background) "Background sync failed: " else "Sync failed: ") + plain, error = true)
            throw SyncError(plain)
        } finally {
            SyncLog.step(null)
        }
    }

    private fun runSteps(ctx: Context, status: (String) -> Unit): String {
        val token = Settings.token(ctx)
        if (token.isBlank()) throw SyncError("Add your GitHub token in Settings first.")
        val gh = GitHub(token, Settings.repo(ctx))
        gh.check()

        val uploaded = Settings.uploaded(ctx)
        val todo = Storage.drives(ctx).filter { it.id !in uploaded }.sortedBy { it.id }
        var sent = 0
        var problem: Exception? = null
        for ((n, d) in todo.withIndex()) {
            val label = "drive ${n + 1} of ${todo.size}"
            val points = Storage.rawPoints(ctx, d.id)
            if (points.size < 2) continue
            try {
                upload(ctx, gh, d, points, label, status)
                sent++
            } catch (e: Exception) {
                problem = e // still bring back the red lines that are ready, then report this
                break
            }
        }

        if (sent > 0) SyncWorker.later(ctx) // fetch the red lines once GitHub has matched them
        status("Checking for new red lines")
        val onPhone = Storage.drives(ctx).map { it.id }.toSet() // not the ones deleted from the phone
        var fresh = 0
        for ((name, sha) in gh.list("matched")) {
            if (!name.endsWith(".json")) continue
            val id = name.removeSuffix(".json")
            if (id !in onPhone) continue
            val local = Storage.matchedFile(ctx, id)
            if (local.exists() && Settings.matchedSha(ctx, name) == sha) continue
            status("Downloading red lines for $id")
            local.writeBytes(gh.read("matched/$name"))
            Settings.setMatchedSha(ctx, name, sha)
            fresh++
        }
        // The red line button was pressed: signal Claude for the drives that are up there, even if another one failed.
        var signal: String? = null
        if (RedLine.wanted(ctx)) {
            val waiting = waiting(ctx)
            if (problem == null || waiting.isNotEmpty()) {
                status("Sending the signal to Claude")
                signal = RedLine.ask(ctx, gh, waiting)
                SyncLog.add(ctx, signal)
            }
            if (problem == null) RedLine.want(ctx, false) // else ask again once the failed drive is uploaded
        }
        if (problem != null) {
            if (fresh > 0) Events.changed()
            throw problem
        }
        // City borders come last: a busy border server must never hold up the red lines.
        Events.changed()
        val cities = try {
            if (Cities.update(ctx, status)) " City borders updated." else ""
        } catch (e: Exception) {
            " City borders aren't all here yet; the next sync carries on."
        }
        if (signal != null) {
            val live = if (Recorder.live.value != null) " The drive you're on now can be added once it ends." else ""
            return (if (fresh > 0) "$fresh drive(s) now on the map. " else "") + signal + live
        }
        val waiting = waiting(ctx).size
        return buildString {
            append(if (sent == 0) "Nothing new to upload." else "Uploaded $sent drive(s).")
            if (fresh > 0) append(" $fresh drive(s) now on the map.")
            if (waiting > 0) append(" $waiting being matched, usually ready in 1 to 2 minutes.")
            append(cities)
        }
    }

    /** Drives on this phone that are uploaded but have no red line yet. */
    fun waiting(ctx: Context): Set<String> {
        val onPhone = Storage.drives(ctx).map { it.id }.toSet()
        return Settings.uploaded(ctx).filter { it in onPhone && !Storage.matchedFile(ctx, it).exists() }.toSet()
    }

    private fun upload(ctx: Context, gh: GitHub, d: DriveInfo, points: List<DoubleArray>, label: String, status: (String) -> Unit) {
        val roads = File(ctx.cacheDir, "roads-${d.id}.json.gz")
        val partsDir = File(ctx.filesDir, "roads-parts/${d.id}")
        Roads.fetch(points, roads, partsDir) { i, total -> status("Getting the roads for $label ($i of $total)") }
        status("Uploading $label")
        gh.put("roads/${d.id}.json.gz", roads.readBytes(), "Roads for drive ${d.id}")
        roads.delete()
        // The drive goes up last, so Claude never sees a drive without its roads.
        gh.put("drives/${d.id}.json.gz", Storage.driveFile(ctx, d.id).readBytes(), "Drive ${d.id}")
        Settings.markUploaded(ctx, d.id)
        partsDir.deleteRecursively()
        SyncLog.add(
            ctx,
            "Uploaded the drive of " +
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                    .format(java.util.Date(d.start)) + " with its streets",
        )
    }
}

/** Turns any sync failure into plain words, plus what happens next. */
fun plainError(e: Exception): String {
    val retry = " RoadTrace will try again by itself in a few minutes."
    return when (e) {
        is SyncError -> {
            val m = e.message ?: "Something went wrong."
            // Token and repo problems need you; everything else retries by itself.
            if (m.contains("token", ignoreCase = true) || m.contains("Settings")) m
            else if (m.contains("try again", ignoreCase = true)) m
            else m + retry
        }
        is java.net.UnknownHostException, is java.net.ConnectException ->
            "No internet connection. Your drives are safe on the phone." + retry
        is java.net.SocketTimeoutException, is java.io.InterruptedIOException ->
            "The connection was too slow and timed out." + retry
        is java.io.IOException -> "The connection dropped (${e.message ?: "network error"})." + retry
        else -> "Unexpected error: ${e.message ?: e.javaClass.simpleName}." + retry
    }
}

/** Gzips bytes, used for sharing a drive. */
fun gzip(bytes: ByteArray): ByteArray {
    val bos = ByteArrayOutputStream()
    GZIPOutputStream(bos).use { it.write(bytes) }
    return bos.toByteArray()
}
