package com.example.roadtrace

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A municipality OpenStreetMap knows about, before its border is downloaded. */
class CityStub(val id: Long, val name: String, val level: Int, val box: Box, val kind: String?)

/** A city or town found by name, and where it is ("Québec, Canada"), since many share a name. */
class FoundCity(val city: City, val where: String)

/**
 * The questions put to OpenStreetMap's free Overpass service, and how its answers are read.
 *
 * In Quebec and most of Ontario and the US, cities and towns are admin level 8. Some are one
 * step up instead (Ottawa and Toronto are level 6, New York's towns level 7), next to counties
 * with the same level, so those only count when a city or town of that name lies inside.
 */
object CityBorders {
    private fun n(v: Double) = "%.5f".format(Locale.US, v)
    private fun area(b: Box) = "(${n(b.south)},${n(b.west)},${n(b.north)},${n(b.east)})"
    private fun quoted(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    private fun names(s: CityStub) = listOf(s.name, CityLogic.plainName(s.name)).distinct()

    fun listQuery(tiles: List<String>): String =
        "[out:json][timeout:120];(" + tiles.joinToString("") {
            "rel[\"boundary\"=\"administrative\"][\"admin_level\"~\"^[678]$\"][\"name\"]${area(CityLogic.tileBox(it))};"
        } + ");out tags bb qt;"

    fun readList(elements: JSONArray): List<CityStub> = objects(elements).mapNotNull { o ->
        val tags = o.optJSONObject("tags") ?: return@mapNotNull null
        val b = o.optJSONObject("bounds") ?: return@mapNotNull null
        val level = tags.optString("admin_level").toIntOrNull() ?: return@mapNotNull null
        // Quebec's unorganized territories are wilderness, not towns.
        val all = tags.keys().asSequence().joinToString(" ") { tags.optString(it) }
        if (all.contains("non organisé", ignoreCase = true) || all.contains("non-organisé", ignoreCase = true)) return@mapNotNull null
        val kind = listOf(tags.optString("place"), tags.optString("border_type")).firstOrNull { it in KINDS }
        CityStub(
            o.getLong("id"), tags.optString("name"), level,
            Box(b.getDouble("minlat"), b.getDouble("minlon"), b.getDouble("maxlat"), b.getDouble("maxlon")), kind,
        )
    }

    /** For level 6 and 7: is there a city or town of that name inside, and no smaller municipality with the same name? */
    fun checkQuery(stubs: List<CityStub>): String =
        "[out:json][timeout:120];(" + stubs.joinToString("") { s ->
            names(s).joinToString("") { nm ->
                "node[\"place\"~\"^(city|town|village)$\"][\"name\"=${quoted(nm)}]${area(s.box)};"
            }
        } + ");out body qt;(" + stubs.joinToString("") { s ->
            names(s).joinToString("") { nm ->
                "rel[\"boundary\"=\"administrative\"][\"admin_level\"=\"8\"][\"name\"~${quoted("(^| )" + regexSafe(nm) + "$")}]${area(s.box)};"
            }
        } + ");out tags bb qt;"

    private fun regexSafe(s: String) = s.replace(Regex("[.()\\[\\]*+?^\${}|\\\\]"), ".")

    fun readCheck(elements: JSONArray, stubs: List<CityStub>): List<CityStub> {
        val nodes = places(elements)
        val smaller = readList(elements).filter { it.level == 8 }
        return stubs.filter { s ->
            val ns = names(s)
            nodes.any { it.name in ns && s.box.contains(it.lat, it.lon) } &&
                smaller.none { CityLogic.plainName(it.name) in ns && it.box.touches(s.box) }
        }
    }

    /** The borders themselves, and the spot where the map writes each name. */
    fun borderQuery(stubs: List<CityStub>): String =
        "[out:json][timeout:180];rel(id:${stubs.joinToString(",") { it.id.toString() }});out geom qt;(" +
            stubs.joinToString("") { s ->
                names(s).joinToString("") { nm -> "node[\"place\"][\"name\"=${quoted(nm)}]${area(s.box)};" }
            } + ");out body qt;"

    fun readBorders(elements: JSONArray, stubs: List<CityStub>): List<City> {
        val nodes = places(elements)
        val byId = stubs.associateBy { it.id }
        return objects(elements).mapNotNull { o ->
            if (o.optString("type") != "relation") return@mapNotNull null
            val s = byId[o.optLong("id")] ?: return@mapNotNull null
            val members = objects(o.optJSONArray("members") ?: JSONArray())
            val border = members.filter { it.optString("type") == "way" && it.optString("role") in listOf("outer", "inner", "") }
                .mapNotNull { w ->
                    val g = w.optJSONArray("geometry") ?: return@mapNotNull null
                    val out = DoubleArray(g.length() * 2)
                    for (i in 0 until g.length()) {
                        val p = g.optJSONObject(i) ?: return@mapNotNull null
                        out[2 * i] = p.getDouble("lat")
                        out[2 * i + 1] = p.getDouble("lon")
                    }
                    out
                }
            if (border.isEmpty() || !closed(border)) return@mapNotNull null
            val shape = City(s.id, "", "", 0.0, 0.0, s.box, border)
            val ns = names(s)
            val node = nodes.filter { it.name in ns && shape.contains(it.lat, it.lon) }.minByOrNull { KINDS.indexOf(it.kind).let { k -> if (k < 0) 99 else k } }
            val member = listOf("label", "admin_centre").firstNotNullOfOrNull { role ->
                members.firstOrNull { it.optString("type") == "node" && it.optString("role") == role && it.has("lat") }
            }
            val lat = node?.lat ?: member?.optDouble("lat") ?: ((s.box.south + s.box.north) / 2)
            val lon = node?.lon ?: member?.optDouble("lon") ?: ((s.box.west + s.box.east) / 2)
            City(s.id, node?.name ?: CityLogic.plainName(s.name), node?.kind?.takeIf { it in KINDS } ?: s.kind ?: "village", lat, lon, s.box, border)
        }
    }

    /** Reads Nominatim's answer (OpenStreetMap's search) to "where is the city or town called ...?". */
    fun readSearch(answer: JSONArray): List<FoundCity> = objects(answer).mapNotNull { o ->
        val b = o.optJSONArray("boundingbox") ?: return@mapNotNull null
        val shape = o.optJSONObject("geojson") ?: return@mapNotNull null
        val coords = shape.optJSONArray("coordinates") ?: return@mapNotNull null
        val name = CityLogic.plainName(o.optString("name")).ifEmpty { return@mapNotNull null }
        fun ring(r: JSONArray) = DoubleArray(r.length() * 2) { i -> r.getJSONArray(i / 2).getDouble(1 - i % 2) } // GeoJSON is lon, lat
        fun rings(polygon: JSONArray) = List(polygon.length()) { ring(polygon.getJSONArray(it)) }
        val border = when (shape.optString("type")) {
            "Polygon" -> rings(coords)
            "MultiPolygon" -> List(coords.length()) { rings(coords.getJSONArray(it)) }.flatten()
            else -> emptyList() // only a name on the map, no border
        }
        val address = o.optJSONObject("address") ?: JSONObject()
        val city = City(
            o.getLong("osm_id"), name, o.optString("addresstype").takeIf { it in KINDS } ?: "village",
            o.getString("lat").toDouble(), o.getString("lon").toDouble(),
            Box(b.getString(0).toDouble(), b.getString(2).toDouble(), b.getString(1).toDouble(), b.getString(3).toDouble()), border,
        )
        FoundCity(city, listOf("state", "country").map { address.optString(it) }.filter { it.isNotEmpty() }.joinToString(", "))
    }.distinctBy { it.city.id }

    /** A border with a missing piece would put half the province "inside": every loose end must meet another. */
    private fun closed(border: List<DoubleArray>): Boolean {
        val ends = HashMap<Pair<Double, Double>, Int>()
        for (b in border) {
            if (b.size < 4) return false
            ends.merge(b[0] to b[1], 1, Int::plus)
            ends.merge(b[b.size - 2] to b[b.size - 1], 1, Int::plus)
        }
        return ends.values.all { it % 2 == 0 }
    }

    private class Place(val name: String, val kind: String, val lat: Double, val lon: Double)

    private fun places(elements: JSONArray): List<Place> = objects(elements).mapNotNull { o ->
        if (o.optString("type") != "node") return@mapNotNull null
        val t = o.optJSONObject("tags") ?: return@mapNotNull null
        Place(t.optString("name"), t.optString("place"), o.getDouble("lat"), o.getDouble("lon"))
    }

    private fun objects(a: JSONArray): List<JSONObject> = List(a.length()) { a.getJSONObject(it) }
    val KINDS = listOf("city", "town", "village")
}
