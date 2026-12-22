package com.example.tournee

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A tour waiting online. [version] changes each time the tour is corrected; [first] / [last] are YYYY-MM-DD. */
data class CloudTour(
    val id: String,
    val title: String,
    val dates: String,
    val first: String,
    val last: String,
    val stops: Int,
    val version: String,
)

/** The private code is missing or wrong. */
class BadCode : Exception("Code des tournées refusé : vérifiez-le dans les réglages.")

/** What to do with the tours found online. */
sealed interface CloudStep {
    /** Open it now: nothing is in progress, or it is a correction of the open tour. */
    data class Open(val tour: CloudTour, val corrected: Boolean) : CloudStep
    /** A tour is in progress: only offer this one. */
    data class Offer(val tour: CloudTour) : CloudStep
}

/** Reads Eddy's private tour space (tournee/cloud). The app only ever reads; Claude puts the tours there. */
object Cloud {
    private const val PREFIX = "nuage:"

    /** How a tour from the cloud is remembered on the phone, so a corrected version is recognised. */
    fun nameFor(version: String) = PREFIX + version
    private fun versionOf(name: String?) = name?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

    suspend fun list(code: String, base: String = BuildConfig.CLOUD_URL): List<CloudTour> {
        val a = JSONObject(get("$base/tours", code).first).getJSONArray("tours")
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            CloudTour(
                it.getString("id"), it.getString("title"), it.getString("dates"),
                it.getString("first"), it.getString("last"), it.getInt("stops"), it.get("version").toString(),
            )
        }
    }

    /** The tour file's text and its version. */
    suspend fun fetch(code: String, id: String, base: String = BuildConfig.CLOUD_URL): Pair<String, String> {
        val (text, version) = get("$base/tours/$id", code)
        return text to (version ?: error("version manquante"))
    }

    private suspend fun get(url: String, code: String): Pair<String, String?> = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false // never carry the code to another address
            conn.useCaches = false
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("Authorization", "Bearer " + cleanCode(code))
            when (val status = conn.responseCode) {
                200 -> conn.inputStream.bufferedReader().use { it.readText() } to conn.getHeaderField("X-Tour-Version")
                401 -> throw BadCode()
                404 -> error("tournée introuvable")
                else -> error("réponse $status du serveur")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Only the code's letters and digits count, so a pasted space or dash doesn't matter. */
    fun cleanCode(code: String) = code.filter { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }.uppercase()

    /**
     * Decides what to do when the app opens. [name] is how the open tour was saved: a correction
     * replaces a tour that came from the cloud by itself, but one opened from a file is only offered.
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
