package com.example.tournee

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** A tour online, known from its file name. [version] changes each time it is corrected; [first] / [last] are YYYY-MM-DD. */
data class CloudTour(val id: String, val first: String, val last: String, val path: String, val version: String) {
    val title get() = "Tournée $id"
    /** "lun. 21 déc.", or "mar. 15 déc. au ven. 18 déc." */
    val dates get() = if (first == last) dayLabel(first) else "${dayLabel(first)} au ${dayLabel(last)}"
}

private fun dayLabel(day: String): String = try {
    LocalDate.parse(day).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.CANADA_FRENCH))
} catch (e: DateTimeException) {
    day
}

/** An album shared from the gallery: [uploaded] of its [expected] photos are online. */
data class Album(val folder: String, val name: String, val uploaded: Int, val expected: Int) {
    val complete get() = uploaded >= expected
}

/** An expense report (PDF) made by Claude. */
data class Report(val name: String, val version: String)

/** Claude's answer to a "Faire ma tournée" or "Faire ma comptabilité" request. */
data class RequestStatus(val request: String, val state: String, val message: String)

/** The file to delete is no longer online. */
class Gone : Exception("Ce fichier n'est plus en ligne.")

/** The GitHub key is missing, wrong, or can't do this. */
class BadKey(message: String) : Exception(message)

/** What to do with the tours found online. */
sealed interface CloudStep {
    /** Open it now: nothing is in progress, or it is a correction of the open tour. */
    data class Open(val tour: CloudTour, val corrected: Boolean) : CloudStep
    /** A tour is in progress: only offer this one. */
    data class Offer(val tour: CloudTour) : CloudStep
}

/**
 * Eddy's tours in his private GitHub repo (Claude-apps, folder tournees/), with the same key as the gallery.
 * and the expense reports in tournees/comptabilite/. The app only reads them; the one thing it writes is a
 * "Faire ma tournée" or "Faire ma comptabilité" request, as a release: that starts Claude.
 */
object Cloud {
    const val API = "https://api.github.com/repos/eddybaker016-del/Claude-apps"
    const val TOUR_REQUEST = "tournee-demande-"
    const val REPORT_REQUEST = "compta-demande-"
    private const val CONTACTS = "contacts.json"
    private const val REPORTS = "tournees/comptabilite"
    private const val REPORTS_DATA = "$REPORTS/donnees"
    private const val PREFIX = "nuage:"
    private const val JSON = "application/vnd.github+json"
    private const val RAW = "application/vnd.github.raw+json"
    private val TOUR_FILE = Regex("""(\d{4}-\d\d-\d\d)_(\d{4}-\d\d-\d\d)_([0-9A-Za-z-]{1,40})\.json""")
    private val TOUR_NUMBER = Regex("[0-9A-Za-z-]{1,40}")
    private val FOLDER = Regex("[0-9A-Za-z_-]+")

    /** How a tour from GitHub is remembered on the phone, so a corrected version is recognised. */
    fun nameFor(version: String) = PREFIX + version
    private fun versionOf(name: String?) = name?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

    suspend fun list(key: String, api: String = API): List<CloudTour> =
        files(key, "tournees", api).mapNotNull { (name, sha) ->
            TOUR_FILE.matchEntire(name)?.destructured?.let { (first, last, id) -> CloudTour(id, first, last, "tournees/$name", sha) }
        }

    /** The tour file's text. */
    suspend fun fetch(key: String, tour: CloudTour, api: String = API): String = raw(key, tour.path, api)

    /** The text of contacts.json (the people at work), or null when there is none. */
    suspend fun contacts(key: String, api: String = API): String? =
        if (files(key, "tournees", api).any { it.first == CONTACTS }) raw(key, "tournees/$CONTACTS", api) else null

    /** Claude's answer to the request [tag], or null when there is none yet. */
    suspend fun status(key: String, tag: String, api: String = API): RequestStatus? {
        val folder = if (tag.startsWith(REPORT_REQUEST)) REPORTS else "tournees"
        if (files(key, folder, api).none { it.first == "status.json" }) return null
        val j = JSONObject(raw(key, "$folder/status.json", api))
        return RequestStatus(j.getString("request"), j.getString("state"), j.getString("message")).takeIf { it.request == tag }
    }

    /** The expense reports, newest tour and newest version first. */
    suspend fun reports(key: String, api: String = API): List<Report> = sortReports(
        files(key, REPORTS, api).filter { it.first.endsWith(".pdf") }.map { (name, sha) -> Report(name, sha) },
    )

    fun sortReports(all: List<Report>): List<Report> {
        val version = Regex("""-v(\d+)\.pdf$""")
        return all.sortedWith(
            compareByDescending<Report> { it.name.replace(version, "").removeSuffix(".pdf") }
                .thenByDescending { version.find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 1 },
        )
    }

    /** Downloads a report into [folder], in its own subfolder per version, and returns the file. */
    suspend fun download(key: String, r: Report, folder: File, api: String = API): File {
        val file = File(File(folder, r.version), r.name)
        if (file.exists()) return file
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        call(key, "GET", "$api/contents/$REPORTS/${encoded(r.name)}", accept = RAW) { input -> part.outputStream().use { input.copyTo(it) } }
        check(part.renameTo(file)) { "Le rapport n'a pas pu être enregistré." }
        return file
    }

    /** Deletes a tour online. The copy open on the phone is not touched. */
    suspend fun delete(key: String, tour: CloudTour, api: String = API) =
        delete(key, tour.path, tour.version, "${tour.title} supprimée depuis l'app", api)

    /**
     * Deletes a report online, and its copy in [folder]. Its data goes first: Claude skips the receipts found
     * there, so they must be free again for a new report. If the PDF then fails, it is still listed to retry.
     */
    suspend fun delete(key: String, r: Report, folder: File, api: String = API) {
        val message = "Rapport ${r.name.removeSuffix(".pdf")} supprimé depuis l'app"
        val data = r.name.removeSuffix(".pdf") + ".json"
        // GitHub has no empty folders: donnees/ is gone once the last report's data is deleted.
        val hasData = JSONArray(text(key, "$api/contents/$REPORTS")).objects().any { it.getString("name") == REPORTS_DATA.substringAfterLast('/') }
        if (hasData) files(key, REPORTS_DATA, api).firstOrNull { it.first == data }
            ?.let { (name, sha) -> delete(key, "$REPORTS_DATA/${encoded(name)}", sha, message, api) }
        delete(key, "$REPORTS/${encoded(r.name)}", r.version, message, api)
        File(folder, r.version).deleteRecursively()
    }

    /** [version] makes GitHub refuse if the file changed since it was listed. Already gone is fine. */
    private suspend fun delete(key: String, path: String, version: String, message: String, api: String) {
        val body = JSONObject().put("message", message).put("sha", version).toString()
        try {
            call(key, "DELETE", "$api/contents/$path", body = body) { }
        } catch (e: Gone) {
            // Deleted meanwhile, from another phone or by Claude.
        }
    }

    private fun encoded(name: String) = URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** The albums shared from the gallery that hold photos. */
    suspend fun albums(key: String, api: String = API): List<Album> {
        // GitHub has no empty folders: photos/ is gone while no album is shared.
        if (JSONArray(text(key, "$api/contents")).objects().none { it.getString("name") == "photos" }) return emptyList()
        val folders = JSONArray(text(key, "$api/contents/photos")).objects()
            .filter { it.getString("type") == "dir" }.map { it.getString("name") }.filter { FOLDER.matches(it) }
        return folders.mapNotNull { folder ->
            val names = files(key, "photos/$folder", api).map { it.first }
            val photos = names.count { it != "album.json" }
            // The gallery writes album.json last: without it, or with a higher count, photos are still on their way.
            val info = if ("album.json" in names) JSONObject(raw(key, "photos/$folder/album.json", api)) else null
            Album(folder, info?.optString("album")?.ifBlank { null } ?: folder, photos, info?.optInt("count") ?: (photos + 1))
                .takeIf { it.uploaded > 0 }
        }
    }

    /** Asks Claude to make a tour from an album; returns the request's tag. [stamp] is the time, yyyyMMdd-HHmmss. */
    suspend fun requestTour(key: String, folder: String, stamp: String, api: String = API): String =
        request(key, TOUR_REQUEST + stamp, "Faire ma tournée", "album: photos/$folder", api)

    /** Asks Claude for one expense report covering a week's tours, from the receipt and pump albums; returns the request's tag. */
    suspend fun requestReport(key: String, tourIds: List<String>, folders: List<String>, stamp: String, api: String = API): String =
        request(
            key, REPORT_REQUEST + stamp, "Faire ma comptabilité",
            "tours: ${tourIds.joinToString(", ")}\nalbums: " + folders.joinToString(", ") { "photos/$it" }, api,
        )

    private suspend fun request(key: String, tag: String, name: String, text: String, api: String): String {
        call(key, "POST", "$api/releases", body = JSONObject().put("tag_name", tag).put("name", name).put("body", text).toString()) { }
        return tag
    }

    private suspend fun files(key: String, folder: String, api: String): List<Pair<String, String>> =
        JSONArray(text(key, "$api/contents/$folder")).objects()
            .filter { it.getString("type") == "file" }.map { it.getString("name") to it.getString("sha") }

    private suspend fun raw(key: String, path: String, api: String) =
        text(key, "$api/contents/$path", RAW)

    private suspend fun text(key: String, url: String, accept: String = JSON): String =
        call(key, "GET", url, accept) { it.bufferedReader().readText() }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private suspend fun <T> call(
        key: String, method: String, url: String, accept: String = JSON, body: String? = null, read: (InputStream) -> T,
    ): T = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.instanceFollowRedirects = false // never carry the key to another address
            conn.useCaches = false
            conn.connectTimeout = 10000
            conn.readTimeout = 20000
            conn.setRequestProperty("Authorization", "Bearer " + cleanKey(key))
            conn.setRequestProperty("Accept", accept)
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "Tournee-Android")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = conn.responseCode
            if (method == "DELETE" && status == 404) throw Gone()
            when (status) {
                200, 201 -> conn.inputStream.use(read)
                401 -> throw BadKey("Clé GitHub refusée (expirée ou mal collée) : vérifiez-la dans les réglages.")
                403 -> throw BadKey("GitHub a refusé (403) : la clé doit avoir « Contents : Read and write », ou réessayez plus tard.")
                404 -> throw BadKey("La clé GitHub ne voit pas le dépôt Claude-apps : prenez la même que la galerie.")
                409 -> error("Le fichier vient de changer en ligne. Rouvrez la liste et réessayez.")
                else -> error("GitHub a répondu $status")
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * The tours an expense report most likely covers: every tour of one week, in day order. It is the open tour's week,
     * else the week of the latest tour that has started.
     */
    fun weekTours(online: List<CloudTour>, openId: String?, today: String): List<String> {
        val ref = online.firstOrNull { it.id == openId } ?: online.filter { it.first <= today }.maxByOrNull { it.first }
        val week = ref?.let { monday(it.first) } ?: return listOfNotNull(openId)
        return online.filter { monday(it.first) == week }.sortedWith(compareBy({ it.first }, { it.id })).map { it.id }
    }

    private fun monday(day: String): LocalDate? = try {
        LocalDate.parse(day).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    } catch (e: DateTimeException) {
        null
    }

    /** Tour numbers typed with commas, spaces or +; null if one has odd characters or there are none. */
    fun tourNumbers(typed: String): List<String>? =
        typed.split(',', ' ', '+', ';').filter { it.isNotEmpty() }.distinct()
            .takeIf { ids -> ids.isNotEmpty() && ids.all { TOUR_NUMBER.matches(it) } }

    /** A key has no spaces: drop the ones picked up when pasting. */
    fun cleanKey(key: String) = key.filter { it in '!'..'~' }

    /**
     * Decides what to do when the app opens. [name] is how the open tour was saved: a correction
     * replaces a tour that came from GitHub by itself, but one opened from a file is only offered.
     * [finished] are the tours delivered completely on this phone: with several tours in a week, or on the same
     * day, the app goes on to the next one and never back to a finished one.
     */
    fun next(online: List<CloudTour>, open: Tour?, name: String?, done: Set<Int>, today: String, finished: Set<String> = emptySet()): CloudStep? {
        val same = online.firstOrNull { it.id == open?.id }
        val version = versionOf(name)
        if (same != null && version != null && version != same.version) return CloudStep.Open(same, corrected = true)

        val busy = open != null && open.stops.any { it.n !in done } && open.stops.maxOf { it.day } >= today
        val upcoming = online.filter { it.id != open?.id && it.id !in finished && it.last >= today }
            .minWithOrNull(compareBy({ it.first }, { it.id }))
        return when {
            upcoming != null -> if (busy) CloudStep.Offer(upcoming) else CloudStep.Open(upcoming, corrected = false)
            same != null && version == null && busy -> CloudStep.Offer(same)
            else -> null
        }
    }
}

/** What identifies a stop when its tour is corrected (its n° can shift when a stop is added or removed). */
data class StopKey(val client: String, val street: String?, val day: String)

fun stopKeys(t: Tour): Map<Int, StopKey> = t.stops.associate { it.n to StopKey(it.client, it.street, it.day) }

/** Moves the Livré times of a tour to its corrected version: they follow the client, not the stop n°. */
fun moveDone(old: Map<Int, StopKey>, new: Tour, done: Map<Int, Long>): Map<Int, Long> {
    val free = new.stops.toMutableList()
    val out = mutableMapOf<Int, Long>()
    for ((n, at) in done.toSortedMap()) {
        val k = old[n] ?: continue
        val match = free
            .filter { (k.client != "?" && it.client == k.client) || (it.n == n && k.street != null && it.street == k.street) }
            .maxByOrNull {
                (if (it.client == k.client) 8 else 0) + (if (it.day == k.day) 4 else 0) +
                    (if (it.street == k.street) 2 else 0) + (if (it.n == n) 1 else 0)
            } ?: continue
        free.remove(match)
        out[match.n] = at
    }
    return out
}
