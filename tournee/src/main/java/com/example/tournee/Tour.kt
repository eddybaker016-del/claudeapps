package com.example.tournee

import org.json.JSONArray
import org.json.JSONObject

/**
 * One tournée, as Claude writes it to the private repo's `tournees/` folder
 * (one file per tour, named `<first day>_<tour n°>.json`). No client names, ever.
 *
 * {"format":1, "id":"36141", "title":"Tournée 36141", "dates":"15 – 18 déc. 2026",
 *  "days":[{"key":"2026-12-15","label":"mar. 15 déc."}, ...],
 *  "stops":[{"n":1, "day":"2026-12-15", "block":"13-17", "client":"133397",
 *            "street":"829 RUE GAUTHIER", "city":"LATERRIERE", "postal":"G7N 1G7", "lat":48.3, "lon":-71.1,
 *            "s":"7", "e":"2", "note":null, "check":null, "approx":true}, ...]}
 */
data class Tour(
    val id: String,
    val title: String,
    val dates: String,
    val days: List<Day>,
    val stops: List<Stop>,
)

data class Day(val key: String, val label: String)

data class Phone(val number: String, val label: String?)

data class Stop(
    val n: Int,
    val day: String,
    /** Time block as "8-13", "13-17" or "17-21". */
    val block: String,
    val client: String,
    val street: String?,
    val city: String?,
    /** Postal code from the receipt, e.g. "G8P 1A2". */
    val postal: String?,
    /** Phone numbers from the receipt, as printed, each with its label (maison, cellulaire...). */
    val phones: List<Phone>,
    val lat: Double?,
    val lon: Double?,
    val s: String?,
    val e: String?,
    val note: String?,
    /** Something to check before delivering (shown in amber). */
    val check: String?,
    /** The pin is only roughly placed (address not found exactly on the map). */
    val approx: Boolean,
) {
    val hasPlace get() = lat != null && lon != null
    val address get() = listOfNotNull(street, city).joinToString(", ")
    /** Full address for the navigation apps (the documents never print the province). */
    val fullAddress get() = if (street == null) "" else "$address, QC" + (postal?.let { " $it" } ?: "")
}

/** "8-13" -> "8 h – 13 h". */
fun blockLabel(block: String): String {
    val p = block.split("-")
    return if (p.size == 2) "${p[0]} h – ${p[1]} h" else block
}

private val BLOCK_ORDER = listOf("8-13", "13-17", "17-21")
fun blockRank(block: String): Int = BLOCK_ORDER.indexOf(block).let { if (it < 0) 99 else it }

private fun JSONObject.str(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name).trim().ifBlank { null }

private fun JSONObject.num(name: String): Double? =
    if (!has(name) || isNull(name)) null else optDouble(name).takeIf { !it.isNaN() }

object TourParser {
    fun parse(text: String): Tour {
        val j = JSONObject(text)
        val format = j.optInt("format", 0)
        require(format == 1) { "Ce fichier de tournée est d'un format inconnu ($format). Mettez l'app à jour." }
        val raw = j.getJSONArray("stops").objects().map { s ->
            Stop(
                n = s.getInt("n"),
                day = s.getString("day"),
                block = s.str("block") ?: "",
                client = s.str("client") ?: "?",
                street = s.str("street"),
                city = s.str("city"),
                postal = s.str("postal"),
                phones = s.optJSONArray("phones")?.objects()?.mapNotNull { p ->
                    p.str("number")?.let { Phone(it, p.str("label")) }
                }.orEmpty(),
                lat = s.num("lat"),
                lon = s.num("lon"),
                s = s.str("s"),
                e = s.str("e"),
                note = s.str("note"),
                check = s.str("check"),
                approx = s.optBoolean("approx", false),
            )
        }
        val days = j.optJSONArray("days")?.objects()?.map { Day(it.getString("key"), it.str("label") ?: it.getString("key")) }
            ?: raw.map { it.day }.distinct().map { Day(it, it) }
        // The card, the arrows and Livré find a stop by its n°, so each n° must be unique in the tour.
        // A file that restarts the n° (per day or per time block) is renumbered in day, block, file order.
        val unique = raw.map { it.n }.toSet().size == raw.size
        val stops = if (unique) raw.sortedBy { it.n } else {
            val dayRank = days.mapIndexed { i, d -> d.key to i }.toMap()
            raw.withIndex()
                .sortedWith(compareBy({ dayRank[it.value.day] ?: Int.MAX_VALUE }, { it.value.day }, { blockRank(it.value.block) }, { it.value.n }, { it.index }))
                .mapIndexed { i, s -> s.value.copy(n = i + 1) }
        }
        val id = j.str("id") ?: "?"
        return Tour(id, j.str("title") ?: "Tournée $id", j.str("dates") ?: "", days, stops)
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
}
