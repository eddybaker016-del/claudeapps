package com.example.roadtrace

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One drive as the list shows it. */
data class DriveInfo(
    val id: String,
    val start: Long,
    val end: Long,
    val points: Int,
    val km: Double,
)

/** What Claude sent back for one drive: the red lines, and gaps where more than one route fits. */
class MatchedDrive(
    val id: String,
    val lines: List<List<DoubleArray>>,
    val paths: List<List<Piece>>, // the same lines, one piece per road segment
    val gaps: List<Gap>,
)

/** One road segment of a drive: which segment ("osmNodeA-osmNodeB"), how much of it was driven, its shape. */
class Piece(val key: String, val cover: Double, val geo: List<DoubleArray>)

class Gap(
    val t: Long,
    val seconds: Int,
    val options: List<List<DoubleArray>>,
    val optionPaths: List<List<Piece>>,
    /** Route Claude's daily check filled in (only when one route clearly fits); null if none. Eddy's own pick wins. */
    val fill: Int? = null,
)

fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(a), sqrt(1 - a))
}

/**
 * Everything is kept as plain files on the phone, in
 * Android/data/com.example.roadtrace/files (visible over USB):
 *  drives/<id>.jsonl      points of a drive that is still recording (one JSON object per line)
 *  drives/<id>.json.gz    a finished drive (the same JSON file that is uploaded)
 *  drives/<id>.info.json  its summary for the list
 *  matched/<id>.json      the red lines Claude worked out
 *  choices.json           the route Eddy picked for each unsure gap
 */
object Storage {
    fun root(ctx: Context): File = (ctx.getExternalFilesDir(null) ?: ctx.filesDir)
    fun drivesDir(ctx: Context) = File(root(ctx), "drives").apply { mkdirs() }
    fun matchedDir(ctx: Context) = File(root(ctx), "matched").apply { mkdirs() }

    fun newDriveId(): String = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

    fun liveFile(ctx: Context, id: String) = File(drivesDir(ctx), "$id.jsonl")
    fun driveFile(ctx: Context, id: String) = File(drivesDir(ctx), "$id.json.gz")
    private fun infoFile(ctx: Context, id: String) = File(drivesDir(ctx), "$id.info.json")
    fun matchedFile(ctx: Context, id: String) = File(matchedDir(ctx), "$id.json")

    /**
     * Turns a recording (.jsonl) into the finished drive file. Safe to call after a crash.
     * If it can't be written (phone full), the recording stays and is finished another time.
     */
    @Synchronized
    fun finish(ctx: Context, id: String, until: Long = Long.MAX_VALUE) {
        finish(liveFile(ctx, id), driveFile(ctx, id), infoFile(ctx, id), id, until)
    }

    internal fun finish(live: File, drive: File, info: File, id: String, until: Long = Long.MAX_VALUE) {
        if (!live.exists()) return
        val tmp = File(drive.path + ".tmp")
        try {
            val d = pack(live, tmp, id, until)
            if (d.points >= 2) {
                if (!tmp.renameTo(drive)) throw IOException("Couldn't save the drive")
                info.writeText(
                    JSONObject().put("id", id).put("start", d.start).put("end", d.end).put("points", d.points).put("km", d.km).toString(),
                )
            }
            live.delete() // only now that the drive is safe
        } catch (e: IOException) {
            // The recording is still there; the next start of the app or the recorder tries again.
        } finally {
            tmp.delete()
        }
    }

    private fun pack(live: File, to: File, id: String, until: Long): DriveInfo {
        var count = 0
        var km = 0.0
        var start = 0L
        var end = 0L
        var lastLat = Double.NaN
        var lastLon = Double.NaN
        GZIPOutputStream(to.outputStream().buffered()).bufferedWriter().use { out ->
            out.write("{\"id\":\"$id\",\"app\":\"RoadTrace ${BuildConfig.VERSION_NAME}\",\"points\":[")
            live.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val l = line.trim()
                    if (!l.startsWith("{") || !l.endsWith("}")) continue // half-written last line after a crash
                    val o = try { JSONObject(l) } catch (e: Exception) { continue }
                    val t = o.optLong("t")
                    if (t > until) break // the walk after parking
                    if (count > 0) out.write(",")
                    out.write(l)
                    val lat = o.optDouble("lat")
                    val lon = o.optDouble("lon")
                    if (count == 0) start = t
                    end = t
                    if (!lastLat.isNaN()) km += distanceMeters(lastLat, lastLon, lat, lon) / 1000
                    lastLat = lat
                    lastLon = lon
                    count++
                }
            }
            out.write("],\"start\":$start,\"end\":$end}")
        }
        return DriveInfo(id, start, end, count, km)
    }

    /** Finishes any recording that was cut off (phone restarted, app killed). */
    fun recoverUnfinished(ctx: Context, except: String?, skipRecent: Boolean = false) {
        drivesDir(ctx).listFiles { f -> f.name.endsWith(".jsonl") }?.forEach { f ->
            val id = f.name.removeSuffix(".jsonl")
            // A file written in the last few minutes may be the drive recording right now.
            if (skipRecent && System.currentTimeMillis() - f.lastModified() < 5 * 60_000L) return@forEach
            if (id != except) finish(ctx, id)
        }
    }

    fun drives(ctx: Context): List<DriveInfo> =
        drivesDir(ctx).listFiles { f -> f.name.endsWith(".info.json") }.orEmpty().mapNotNull { f ->
            try {
                val o = JSONObject(f.readText())
                DriveInfo(o.getString("id"), o.getLong("start"), o.getLong("end"), o.getInt("points"), o.getDouble("km"))
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.id }

    /** The raw GPS line of a drive, as [lat, lon] pairs. */
    fun rawPoints(ctx: Context, id: String): List<DoubleArray> {
        val f = driveFile(ctx, id)
        if (!f.exists()) return emptyList()
        return try {
            val text = GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() }
            val arr = JSONObject(text).getJSONArray("points")
            List(arr.length()) { i ->
                val p = arr.getJSONObject(i)
                doubleArrayOf(p.getDouble("lat"), p.getDouble("lon"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** The same readings with their times. */
    fun fixes(ctx: Context, id: String): List<Fix> = try {
        val text = GZIPInputStream(driveFile(ctx, id).inputStream()).bufferedReader().use { it.readText() }
        val arr = JSONObject(text).getJSONArray("points")
        List(arr.length()) { i -> arr.getJSONObject(i).let { Fix(it.getLong("t"), it.getDouble("lat"), it.getDouble("lon")) } }
    } catch (e: Exception) {
        emptyList()
    }

    fun delete(ctx: Context, id: String) {
        driveFile(ctx, id).delete()
        infoFile(ctx, id).delete()
        matchedFile(ctx, id).delete()
        liveFile(ctx, id).delete()
    }

    private fun parseLine(arr: JSONArray): List<DoubleArray> =
        List(arr.length()) { i -> arr.getJSONArray(i).let { doubleArrayOf(it.getDouble(0), it.getDouble(1)) } }

    private fun parsePath(arr: JSONArray): List<Piece> = List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        Piece(o.getString("s"), o.optDouble("c", 1.0), parseLine(o.getJSONArray("g")))
    }

    private fun parsePaths(arr: JSONArray?): List<List<Piece>> =
        if (arr == null) emptyList() else List(arr.length()) { parsePath(arr.getJSONArray(it)) }

    fun matched(ctx: Context, id: String): MatchedDrive? {
        val f = matchedFile(ctx, id)
        if (!f.exists()) return null
        return try {
            val o = JSONObject(f.readText())
            val lines = o.optJSONArray("lines") ?: JSONArray()
            val gaps = o.optJSONArray("gaps") ?: JSONArray()
            MatchedDrive(
                id,
                List(lines.length()) { parseLine(lines.getJSONArray(it)) },
                parsePaths(o.optJSONArray("paths")),
                List(gaps.length()) { i ->
                    val g = gaps.getJSONObject(i)
                    val opts = g.getJSONArray("options")
                    Gap(
                        g.optLong("t"), g.optInt("seconds"),
                        List(opts.length()) { parseLine(opts.getJSONArray(it)) },
                        parsePaths(g.optJSONArray("optionPaths")),
                        if (g.has("fill")) g.optInt("fill") else null,
                    )
                },
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Every unlocked road segment and when it was first driven (kept for reference). */
    fun saveUnlocked(ctx: Context, unlocked: Map<String, Long>) {
        try {
            val o = JSONObject()
            unlocked.forEach { (k, v) -> o.put(k, v) }
            writeWhole(File(root(ctx), "unlocked.json"), o.toString())
        } catch (e: Exception) {
        }
    }

    // ---- Eddy's picks for unsure gaps: key "<driveId>#<gapIndex>" -> option index, or -1 for "leave blank".

    private fun choicesFile(ctx: Context) = File(root(ctx), "choices.json")

    fun choices(ctx: Context): Map<String, Int> = readChoices(choicesFile(ctx))

    fun setChoice(ctx: Context, key: String, option: Int) = saveChoice(choicesFile(ctx), key, option)
}

internal fun readChoices(file: File): Map<String, Int> = try {
    val o = JSONObject(file.readText())
    o.keys().asSequence().associateWith { o.getInt(it) }
} catch (e: Exception) {
    emptyMap()
}

internal fun saveChoice(file: File, key: String, option: Int) = synchronized(Storage) {
    val o = try {
        JSONObject(file.readText())
    } catch (e: Exception) {
        setAside(file)
        JSONObject()
    }
    o.put(key, option)
    writeWhole(file, o.toString())
}
