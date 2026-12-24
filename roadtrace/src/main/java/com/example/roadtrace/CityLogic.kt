package com.example.roadtrace

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// Which cities a drive went through and when. No Android code in here, so it can be tested on its own.
// The red line decides WHETHER a city was entered; the GPS points only say WHEN.

/** A city, town or village with its official border from OpenStreetMap. */
class City(
    val id: Long,
    val name: String,
    /** "city", "town" or "village": how big its name is on the map. */
    val kind: String,
    /** Where its name is written on the map. */
    val lat: Double,
    val lon: Double,
    val box: Box,
    /** The border, as pieces of [lat, lon, lat, lon, ...]; together they close. */
    val border: List<DoubleArray>,
) {
    /** Even-odd rule, so the pieces don't need joining and enclaves (holes) work too. */
    fun contains(la: Double, lo: Double): Boolean {
        if (!box.contains(la, lo)) return false
        var inside = false
        for (b in border) {
            var i = 2
            while (i + 1 < b.size) {
                val aLat = b[i - 2]
                val bLat = b[i]
                if ((aLat > la) != (bLat > la)) {
                    val x = b[i - 1] + (la - aLat) / (bLat - aLat) * (b[i + 1] - b[i - 1])
                    if (x > lo) inside = !inside
                }
                i += 2
            }
        }
        return inside
    }
}

class Box(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun contains(la: Double, lo: Double) = la in south..north && lo in west..east
    fun touches(o: Box) = south <= o.north && o.south <= north && west <= o.east && o.west <= east
    val area get() = (north - south) * (east - west)
}

/** One GPS reading. */
class Fix(val t: Long, val lat: Double, val lon: Double)

/** A spot on the red line and when the car was there. */
class Spot(val t: Long, val lat: Double, val lon: Double)

/** One time in a city during one drive. */
class Stay(
    val city: Long,
    val from: Long,
    val to: Long,
    /** The drive began / ended inside the city. */
    val fromStart: Boolean,
    val toEnd: Boolean,
)

/** What one drive contributes. */
class DriveStays(val first: Spot, val last: Spot, val stays: List<Stay>)

/** One visit as shown on the card. [to] is null while the latest drive ended there (still in town). */
class Visit(val from: Long, val to: Long?)

object CityLogic {
    private const val STEP = 25.0 // metres between the spots tested along the red line
    private const val NEAR = 60.0 // a GPS reading this close to the line can time it
    private const val REJOIN_MS = 60_000L // out and straight back in (a road along the border): one visit
    private const val BLIP_MS = 5_000L // shorter than this is the line brushing the border, not a visit
    private const val SAME_PARKING = 1000.0

    /** The line with a spot at least every [STEP] metres, so no crossing is skipped on a long straight road. */
    fun dense(line: List<DoubleArray>): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        for (p in line) {
            val l = out.lastOrNull()
            if (l != null) {
                val d = distanceMeters(l[0], l[1], p[0], p[1])
                if (d < 0.5) continue
                val n = ceil(d / STEP).toInt()
                for (i in 1 until n) {
                    val f = i.toDouble() / n
                    out.add(doubleArrayOf(l[0] + (p[0] - l[0]) * f, l[1] + (p[1] - l[1]) * f))
                }
            }
            out.add(p)
        }
        return out
    }

    /** Readings while standing still say nothing new about place: keep the first and last of each stop. */
    private fun moving(raw: List<Fix>): List<Fix> {
        val out = ArrayList<Fix>()
        var held: Fix? = null
        for (f in raw) {
            val l = out.lastOrNull()
            if (l != null && distanceMeters(l.lat, l.lon, f.lat, f.lon) < 8) {
                held = f
                continue
            }
            held?.let { if (it.t - l!!.t > 5000) out.add(it) }
            held = null
            out.add(f)
        }
        held?.let { out.add(it) }
        return out
    }

    /**
     * Puts a time on every spot of a drive's red lines. The lines come in driving order, so the
     * search only ever moves forward through the readings; that keeps the second pass down the
     * same street from getting the first pass's time. Stretches with no reading nearby (a tunnel)
     * are filled in evenly between the times on both sides.
     */
    fun time(lines: List<List<DoubleArray>>, readings: List<Fix>): List<List<Spot>> {
        val raw = moving(readings)
        if (raw.isEmpty()) return emptyList()
        val along = DoubleArray(raw.size) // metres travelled up to each reading
        for (i in 1 until raw.size) {
            along[i] = along[i - 1] + distanceMeters(raw[i - 1].lat, raw[i - 1].lon, raw[i].lat, raw[i].lon)
        }
        fun gap(i: Int, p: DoubleArray) = distanceMeters(raw[i].lat, raw[i].lon, p[0], p[1])

        /** The nearest reading from [from] on, looking at most [reach] metres of travel ahead; -1 if none is near. */
        fun nearest(p: DoubleArray, from: Int, reach: Double): Int {
            var best = -1
            var bestD = NEAR
            var i = from
            while (i < raw.size && (along[i] - along[from] <= reach || i <= from + 1)) {
                val d = gap(i, p)
                if (d < bestD) {
                    best = i
                    bestD = d
                }
                i++
            }
            return best
        }

        /**
         * Where a line starts in the readings. A street can be passed several times, so each
         * candidate is checked against the next few hundred metres of the line as well.
         */
        fun start(pts: List<DoubleArray>, at: Int, from: Int): Int {
            var i = from
            var best = -1
            var bestScore = 0
            while (i < raw.size) {
                if (gap(i, pts[at]) < NEAR) {
                    var j = i
                    while (j + 1 < raw.size && gap(j + 1, pts[at]) < gap(j, pts[at])) j++
                    var score = 1
                    var k = j
                    var v = at
                    val probes = min(8, (pts.size - 1 - at) / 4)
                    repeat(probes) {
                        v += 4
                        val n = nearest(pts[v], k, 4 * STEP * 1.5 + 150)
                        if (n >= 0) {
                            score++
                            k = n
                        }
                    }
                    if (score > bestScore) {
                        best = j
                        bestScore = score
                    }
                    if (score == probes + 1) return best
                    while (i < raw.size && gap(i, pts[at]) < NEAR) i++
                } else {
                    i++
                }
            }
            return best
        }

        val out = ArrayList<List<Spot>>()
        var from = 0
        for (line in lines) {
            val pts = dense(line)
            if (pts.size < 2) continue
            val dist = DoubleArray(pts.size)
            for (i in 1 until pts.size) {
                dist[i] = dist[i - 1] + distanceMeters(pts[i - 1][0], pts[i - 1][1], pts[i][0], pts[i][1])
            }
            val at = LongArray(pts.size) { -1 }
            var lastV = -1
            var lastR = from
            for (v in pts.indices) {
                val r = if (lastV < 0) {
                    // No start found yet: trying every 4th spot is plenty.
                    if (v % 4 == 0) start(pts, v, from) else -1
                } else {
                    nearest(pts[v], lastR, (dist[v] - dist[lastV]) * 1.5 + 100)
                }
                if (r < 0) continue
                at[v] = max(raw[r].t, if (lastV < 0) 0 else at[lastV])
                lastV = v
                lastR = r
            }
            if (lastV < 0) continue // nothing recorded near this line at all
            fillTimes(at, dist)
            from = lastR
            out.add(pts.indices.map { Spot(at[it], pts[it][0], pts[it][1]) })
        }
        return out
    }

    /** A route picked for a stretch with no GPS: evenly spread over the time the signal was gone. */
    fun timeGap(line: List<DoubleArray>, from: Long, to: Long): List<Spot> {
        val pts = dense(line)
        if (pts.size < 2) return emptyList()
        var total = 0.0
        val d = pts.indices.map { i ->
            if (i > 0) total += distanceMeters(pts[i - 1][0], pts[i - 1][1], pts[i][0], pts[i][1])
            total
        }
        return pts.indices.map { Spot(from + ((to - from) * (d[it] / max(total, 1.0))).toLong(), pts[it][0], pts[it][1]) }
    }

    private fun fillTimes(at: LongArray, dist: DoubleArray) {
        val known = at.indices.filter { at[it] >= 0 }
        val first = known.first()
        val last = known.last()
        // Before the first and after the last reading: assume a town speed of 50 km/h.
        for (i in 0 until first) at[i] = at[first] - ((dist[first] - dist[i]) / 13.9 * 1000).toLong()
        for (i in last + 1 until at.size) at[i] = at[last] + ((dist[i] - dist[last]) / 13.9 * 1000).toLong()
        for (k in 1 until known.size) {
            val a = known[k - 1]
            val b = known[k]
            val span = max(dist[b] - dist[a], 0.1)
            for (i in a + 1 until b) at[i] = at[a] + ((at[b] - at[a]) * ((dist[i] - dist[a]) / span)).toLong()
        }
    }

    /** Every time a drive was inside each city. */
    fun stays(tracks: List<List<Spot>>, cities: List<City>): DriveStays? {
        val spots = tracks.filter { it.isNotEmpty() }.sortedBy { it.first().t }.flatten()
        if (spots.isEmpty()) return null
        val out = ArrayList<Stay>()
        for (c in cities) {
            val found = ArrayList<Stay>()
            var i = 0
            while (i < spots.size) {
                if (!c.contains(spots[i].lat, spots[i].lon)) {
                    i++
                    continue
                }
                val a = i
                while (i + 1 < spots.size && c.contains(spots[i + 1].lat, spots[i + 1].lon)) i++
                val stay = Stay(c.id, spots[a].t, max(spots[i].t, spots[a].t), a == 0, i == spots.size - 1)
                val prev = found.lastOrNull()
                if (prev != null && stay.from - prev.to < REJOIN_MS) {
                    found[found.size - 1] = Stay(c.id, prev.from, max(stay.to, prev.to), prev.fromStart, stay.toEnd)
                } else {
                    found.add(stay)
                }
                i++
            }
            out.addAll(found.filter { it.to - it.from >= BLIP_MS || it.fromStart || it.toEnd })
        }
        return DriveStays(spots.first(), spots.last(), out)
    }

    /**
     * Joins the drives (oldest first) into visits per city, newest first. Parking in a city and
     * driving on from the same place later is one visit, not two. A null drive is one that isn't
     * matched yet: what happened there is unknown, so nothing is joined across it.
     */
    fun visits(drives: List<DriveStays?>): Map<Long, List<Visit>> {
        val out = HashMap<Long, ArrayList<Visit>>()
        var prev: DriveStays? = null
        for (d in drives) {
            if (d != null) {
                val p = prev
                val sameSpot = p != null && abs(p.last.lat - d.first.lat) < 0.05 &&
                    distanceMeters(p.last.lat, p.last.lon, d.first.lat, d.first.lon) < SAME_PARKING
                for (s in d.stays) {
                    val list = out.getOrPut(s.city) { ArrayList() }
                    val joined = sameSpot && s.fromStart && p!!.stays.any { it.city == s.city && it.toEnd }
                    if (joined && list.isNotEmpty()) list[list.size - 1] = Visit(list.last().from, s.to)
                    else list.add(Visit(s.from, s.to))
                }
            }
            prev = d
        }
        // The last drive ended inside: still there, as far as the app knows.
        prev?.stays?.filter { it.toEnd }?.forEach { s ->
            out[s.city]?.let { it[it.size - 1] = Visit(it.last().from, null) }
        }
        return out.mapValues { it.value.reversed() }
    }

    /** "Town of Champlain" and "Ville de Laval" are written "Champlain" and "Laval" on the map. */
    fun plainName(name: String): String =
        name.replace(Regex("^(City|Town|Village|Township|Municipality|Ville|Municipalité|Paroisse|Canton) (of|de|du|des) ", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(Ville|Municipalité|Paroisse|Canton) d['’]", RegexOption.IGNORE_CASE), "")
            .trim()

    /** How a name is compared when searching: "st jerome" finds "Saint-Jérôme". */
    fun searchKey(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { if (it == "st") "saint" else if (it == "ste") "sainte" else it }

    /** The names that fit what's typed so far: those starting with it first, then those with a word starting with it. */
    fun <T> search(typed: String, all: List<T>, name: (T) -> String): List<T> {
        val q = searchKey(typed.substringBefore(',')) // "Laval, Quebec" is just Laval
        val sorted = all.sortedBy { searchKey(name(it)) }
        if (q.isEmpty()) return sorted
        val fits = sorted.filter { (" " + searchKey(name(it))).contains(" $q") }
        return fits.sortedBy { if (searchKey(name(it)).startsWith(q)) 0 else 1 } // keeps the alphabet within each group
    }

    /** 0.25 degree squares, about 28 by 20 km: how the borders are looked up. */
    fun tile(lat: Double, lon: Double): String = "${Math.floor(lat * 4).toInt()},${Math.floor(lon * 4).toInt()}"
    fun tileBox(tile: String): Box {
        val (y, x) = tile.split(",").map { it.toInt() }
        return Box(y / 4.0, x / 4.0, (y + 1) / 4.0, (x + 1) / 4.0)
    }
}
