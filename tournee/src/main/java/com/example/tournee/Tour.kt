package com.example.tournee

import org.json.JSONArray
import org.json.JSONObject

/**
 * One tournée, as Claude writes it: put online for the app to fetch (see Cloud.kt),
 * or sent as a file (`tournee-<n°>.json`). No client names, ever.
 *
 * {"format":1, "id":"36141", "title":"Tournée 36141", "dates":"15 – 18 déc. 2026",
 *  "days":[{"key":"2026-12-15","label":"mar. 15 déc."}, ...],
 *  "stops":[{"n":1, "day":"2026-12-15", "block":"13-17", "client":"100001",
 *            "street":"123 RUE EXEMPLE", "city":"EXEMPLEVILLE", "postal":"A1A 1A1", "lat":45.5, "lon":-73.6,
 *            "nav":"123 Rue de l'Exemple", "s":"7", "e":"2", "note":null, "check":null, "approx":true}, ...]}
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
    /** The same street and house number as the map writes them, when the house was found there. Sent to the navigation apps. */
    val nav: String? = null,
) {
    val hasPlace get() = lat != null && lon != null
    val address get() = listOfNotNull(street, city).joinToString(", ")
    /** Full address for the navigation apps (the documents never print the province). The card shows the receipt's own text. */
    val fullAddress get() = if (street == null) "" else
        listOfNotNull(nav ?: searchableStreet(street), city).joinToString(", ") + ", QC" + (postal?.let { " $it" } ?: "")
}

private val ORDINAL = Regex("""\b(\d+)\s*(?:i?[eè]me|i[eè]re|[eè]re|er|re)(?=\s)""", RegexOption.IGNORE_CASE)

/**
 * The same street with its number written the way maps write it: "200 3 IEME RUE" -> "200 3e RUE".
 * Written the receipt's way, Google Maps took it for a search and led to a health centre nearby.
 * Only the spelling of the ordinal changes, never a house number or a name.
 */
fun searchableStreet(street: String): String = ORDINAL.replace(street) { m ->
    val n = m.groupValues[1]
    if (n == "1") "1re".takeIf { FEMININE.containsMatchIn(street) } ?: "1er" else "${n}e"
}

private val FEMININE = Regex("""\b(rue|avenue|av|ave)\b""", RegexOption.IGNORE_CASE)

private val URGENT = Regex("\\bcash\\b|comptant|\\bcc\\b|\\$|\\bappel", RegexOption.IGNORE_CASE)
private val APARTMENT = Regex("^app\\b", RegexOption.IGNORE_CASE)

private fun Stop.noteParts() = note.orEmpty().split(" · ").map { it.trim() }.filter { it.isNotEmpty() }

/** What must be seen before driving there: money to collect, a call to make first, a missing address. As written on the papers. */
fun Stop.urgent(): List<String> =
    noteParts().filter { URGENT.containsMatchIn(it) } + listOfNotNull("Adresse manquante".takeIf { street == null })

fun Stop.apartment(): String? = noteParts().firstOrNull { APARTMENT.containsMatchIn(it) }

/** The rest of the note: type, order number, which delivery... */
fun Stop.details(): List<String> = noteParts().filter { !URGENT.containsMatchIn(it) && !APARTMENT.containsMatchIn(it) }

fun Stop.checks(): List<String> = check.orEmpty().split("|").map { it.trim() }.filter { it.isNotEmpty() }

/** The phone numbers, each once: the receipts often print the same one twice. */
fun Stop.uniquePhones(): List<Phone> = phones.groupBy { p -> p.number.filter { it.isDigit() } }.values
    .map { same -> Phone(same[0].number, same.mapNotNull { it.label }.distinct().joinToString(", ").ifBlank { null }) }

/** "8-13" -> "8 h à 13 h". */
fun blockLabel(block: String): String {
    val p = block.split("-")
    return if (p.size == 2) "${p[0]} h à ${p[1]} h" else block.ifBlank { "Sans heure" }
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
                nav = s.str("nav"),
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
