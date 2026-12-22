package com.example.tournee

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A tour online, known from its file name. [version] changes each time it is corrected; [first] / [last] are YYYY-MM-DD. */
data class CloudTour(val id: String, val first: String, val last: String, val path: String, val version: String) {
    val title get() = "Tournée $id"
    val dates get() = if (first == last) first else "$first au $last"
}

/** An album shared from the gallery: [uploaded] of its [expected] photos are online. */
data class Album(val folder: String, val name: String, val uploaded: Int, val expected: Int) {
    val complete get() = uploaded >= expected
}

/** Claude's answer to a "Faire ma tournée" request. */
data class RequestStatus(val request: String, val state: String, val message: String)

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
 * The app reads tours; the only thing it writes is a "Faire ma tournée" request, as a release: that starts Claude.
 */
object Cloud {
    const val API = "https://api.github.com/repos/eddybaker016-del/Claude-apps"
    const val REQUEST_PREFIX = "tournee-demande-"
    private const val PREFIX = "nuage:"
    private val TOUR_FILE = Regex("""(\d{4}-\d\d-\d\d)_(\d{4}-\d\d-\d\d)_([0-9A-Za-z-]{1,40})\.json""")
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

    /** Claude's last answer, or null when there is none yet. */
    suspend fun status(key: String, api: String = API): RequestStatus? {
        if (files(key, "tournees", api).none { it.first == "status.json" }) return null
        val j = JSONObject(raw(key, "tournees/status.json", api))
        return RequestStatus(j.getString("request"), j.getString("state"), j.getString("message"))
    }

    /** The albums shared from the gallery that hold photos. */
    suspend fun albums(key: String, api: String = API): List<Album> {
        val folders = JSONArray(call(key, "GET", "$api/contents/photos")).objects()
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
    suspend fun request(key: String, folder: String, stamp: String, api: String = API): String {
        val tag = REQUEST_PREFIX + stamp
        val body = JSONObject().put("tag_name", tag).put("name", "Faire ma tournée").put("body", "album: photos/$folder")
        call(key, "POST", "$api/releases", body = body.toString())
        return tag
    }

    private suspend fun files(key: String, folder: String, api: String): List<Pair<String, String>> =
        JSONArray(call(key, "GET", "$api/contents/$folder")).objects()
            .filter { it.getString("type") == "file" }.map { it.getString("name") to it.getString("sha") }

    private suspend fun raw(key: String, path: String, api: String) =
        call(key, "GET", "$api/contents/$path", accept = "application/vnd.github.raw+json")

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private suspend fun call(
        key: String, method: String, url: String, accept: String = "application/vnd.github+json", body: String? = null,
    ): String = withContext(Dispatchers.IO) {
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
            when (val status = conn.responseCode) {
                200, 201 -> conn.inputStream.bufferedReader().use { it.readText() }
                401 -> throw BadKey("Clé GitHub refusée (expirée ou mal collée) : vérifiez-la dans les réglages.")
                403 -> throw BadKey("GitHub a refusé (403) : la clé doit avoir « Contents : Read and write », ou réessayez plus tard.")
                404 -> throw BadKey("La clé GitHub ne voit pas le dépôt Claude-apps : prenez la même que la galerie.")
                else -> error("GitHub a répondu $status")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** A key has no spaces: drop the ones picked up when pasting. */
    fun cleanKey(key: String) = key.filter { it in '!'..'~' }

    /**
     * Decides what to do when the app opens. [name] is how the open tour was saved: a correction
     * replaces a tour that came from GitHub by itself, but one opened from a file is only offered.
     */
    fun next(online: List<CloudTour>, open: Tour?, name: String?, done: Set<Int>, today: String): CloudStep? {
        val same = online.firstOrNull { it.id == open?.id }
        val version = versionOf(name)
        if (same != null && version != null && version != same.version) return CloudStep.Open(same, corrected = true)

        val busy = open != null && open.stops.any { it.n !in done } && open.stops.maxOf { it.day } >= today
        val upcoming = online.filter { it.id != open?.id && it.last >= today }.minByOrNull { it.first }
        return when {
            upcoming != null -> if (busy) CloudStep.Offer(upcoming) else CloudStep.Open(upcoming, corrected = false)
            open == null -> online.maxByOrNull { it.last }?.let { CloudStep.Open(it, corrected = false) }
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
