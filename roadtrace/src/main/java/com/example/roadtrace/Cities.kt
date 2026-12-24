package com.example.roadtrace

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A visited city as the map and its card need it. */
class VisitedCity(val city: City, val visits: List<Visit>)

/**
 * City borders kept on the phone, and the visits worked out from them. In files/cities:
 *  tiles.json      the squares of the map already looked up
 *  list.json       every municipality found there (name and outline box, no border)
 *  border-<id>.json   the border of each one Eddy drove through or tapped
 *  unfinished      there while some borders are still to be downloaded
 *  wanted.json     places tapped with no internet, looked up at the next sync
 *  stays/<id>.json what each drive contributed, so only new drives are worked out again
 * Deleting the folder only means it's all fetched again.
 */
object Cities {
    private const val TILES_PER_ASK = 10
    private const val BORDERS_PER_ASK = 8
    private const val STAYS_VERSION = 1

    private fun dir(ctx: Context) = File(Storage.root(ctx), "cities").apply { mkdirs() }
    private fun tilesFile(ctx: Context) = File(dir(ctx), "tiles.json")
    private fun listFile(ctx: Context) = File(dir(ctx), "list.json")
    private fun wantedFile(ctx: Context) = File(dir(ctx), "wanted.json")
    private fun unfinishedFile(ctx: Context) = File(dir(ctx), "unfinished")
    private fun borderFile(ctx: Context, id: Long) = File(dir(ctx), "border-$id.json")
    private fun staysFile(ctx: Context, drive: String) = File(File(dir(ctx), "stays").apply { mkdirs() }, "$drive.json")

    private val loaded = HashMap<Long, City>()
    private val visitsLock = Any() // apart from the download's lock, so names turn red while borders still come in

    /** False until the first look-up, so the app knows to start one after this feature arrives. */
    fun started(ctx: Context) = tilesFile(ctx).exists()

    private fun write(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(f)
    }

    private fun array(f: File): JSONArray = try { JSONArray(f.readText()) } catch (e: Exception) { JSONArray() }
    private fun tiles(ctx: Context): MutableSet<String> = array(tilesFile(ctx)).let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) } }
    private fun wanted(ctx: Context): List<GeoPoint> =
        array(wantedFile(ctx)).let { a -> List(a.length()) { a.getJSONArray(it).let { p -> GeoPoint(p.getDouble(0), p.getDouble(1)) } } }

    /** The municipalities found so far; `ok` says if a level 6 or 7 one was checked to be a real town. */
    private class Listed(val stub: CityStub, var ok: Boolean?)

    private fun list(ctx: Context): LinkedHashMap<Long, Listed> {
        val out = LinkedHashMap<Long, Listed>()
        val a = array(listFile(ctx))
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val b = o.getJSONArray("b")
            val s = CityStub(
                o.getLong("id"), o.getString("n"), o.getInt("l"),
                Box(b.getDouble(0), b.getDouble(1), b.getDouble(2), b.getDouble(3)),
                if (o.has("k")) o.getString("k") else null,
            )
            out[s.id] = Listed(s, if (o.has("ok")) o.getBoolean("ok") else null)
        }
        return out
    }

    private fun saveList(ctx: Context, all: Collection<Listed>) {
        val a = JSONArray()
        for (l in all) {
            val s = l.stub
            val o = JSONObject().put("id", s.id).put("n", s.name).put("l", s.level)
                .put("b", JSONArray(listOf(s.box.south, s.box.west, s.box.north, s.box.east)))
            s.kind?.let { o.put("k", it) }
            l.ok?.let { o.put("ok", it) }
            a.put(o)
        }
        write(listFile(ctx), a.toString())
    }

    private fun saveBorder(ctx: Context, c: City) {
        val o = JSONObject().put("id", c.id).put("name", c.name).put("kind", c.kind).put("lat", c.lat).put("lon", c.lon)
            .put("box", JSONArray(listOf(c.box.south, c.box.west, c.box.north, c.box.east)))
            .put("border", JSONArray(c.border.map { b -> JSONArray(b.toList()) }))
        write(borderFile(ctx, c.id), o.toString())
        synchronized(loaded) { loaded[c.id] = c }
    }

    private fun readBorder(f: File): City? = try {
        val o = JSONObject(f.readText())
        val b = o.getJSONArray("box")
        val lines = o.getJSONArray("border")
        City(
            o.getLong("id"), o.getString("name"), o.getString("kind"), o.getDouble("lat"), o.getDouble("lon"),
            Box(b.getDouble(0), b.getDouble(1), b.getDouble(2), b.getDouble(3)),
            List(lines.length()) { i -> lines.getJSONArray(i).let { l -> DoubleArray(l.length()) { l.getDouble(it) } } },
        )
    } catch (e: Exception) {
        null
    }

    /** Every border on the phone. */
    private fun all(ctx: Context): List<City> = synchronized(loaded) {
        dir(ctx).listFiles { f -> f.name.startsWith("border-") && f.name.endsWith(".json") }.orEmpty().forEach { f ->
            val id = f.name.removePrefix("border-").removeSuffix(".json").toLongOrNull() ?: return@forEach
            if (id !in loaded) readBorder(f)?.let { loaded[id] = it }
        }
        loaded.values.toList()
    }

    // ---- Downloading borders

    private fun ask(q: String): JSONArray = JSONObject(Roads.post(q)).optJSONArray("elements") ?: JSONArray()

    /** Asks for a batch, in halves when the free servers find it too big. */
    private fun <T> inBatches(items: List<T>, size: Int, step: (Int) -> Unit, get: (List<T>) -> Unit) {
        var done = 0
        fun go(part: List<T>, splits: Int = 0) {
            try {
                get(part)
            } catch (e: Roads.Busy) {
                if (part.size < 2 || splits >= 2) throw e
                go(part.subList(0, part.size / 2), splits + 1)
                go(part.subList(part.size / 2, part.size), splits + 1)
            }
        }
        for (part in items.chunked(size)) {
            step(done * 100 / items.size)
            go(part)
            done += part.size
            Thread.sleep(1000) // free service: one question at a time, no rush
        }
    }

    /**
     * Fetches the borders of every municipality these spots are in, skipping what's already here.
     * Progress is saved after each answer, so an interrupted run picks up where it stopped.
     */
    @Synchronized
    private fun fetch(ctx: Context, spots: List<GeoPoint>, status: (String) -> Unit) {
        val known = tiles(ctx)
        val found = list(ctx)
        val missing = spots.map { CityLogic.tile(it.latitude, it.longitude) }.distinct().filter { it !in known }
        inBatches(missing, TILES_PER_ASK, { status("Looking up cities ($it%)") }) { part ->
            for (s in CityBorders.readList(ask(CityBorders.listQuery(part)))) if (s.id !in found) found[s.id] = Listed(s, null)
            saveList(ctx, found.values)
            known.addAll(part)
            write(tilesFile(ctx), JSONArray(known.toList()).toString())
        }
        val near = found.values.filter { l ->
            l.ok != false && !borderFile(ctx, l.stub.id).exists() && spots.any { l.stub.box.contains(it.latitude, it.longitude) }
        }
        inBatches(near.filter { it.stub.level != 8 && it.ok == null }, BORDERS_PER_ASK, { status("Checking cities ($it%)") }) { part ->
            val good = CityBorders.readCheck(ask(CityBorders.checkQuery(part.map { it.stub })), part.map { it.stub }).map { it.id }.toSet()
            part.forEach { it.ok = it.stub.id in good }
            saveList(ctx, found.values)
        }
        inBatches(near.filter { it.stub.level == 8 || it.ok == true }, BORDERS_PER_ASK, { status("Getting city borders ($it%)") }) { part ->
            val got = CityBorders.readBorders(ask(CityBorders.borderQuery(part.map { it.stub })), part.map { it.stub })
            got.forEach { saveBorder(ctx, it) }
            // A border that's broken on OpenStreetMap itself is left out instead of asked for forever.
            val ids = got.map { it.id }.toSet()
            part.filter { it.stub.id !in ids }.forEach { it.ok = false }
            saveList(ctx, found.values)
        }
    }

    /** Part of Sync: borders for new drives and for places tapped while offline. Returns true if something new came in. */
    fun update(ctx: Context, status: (String) -> Unit): Boolean {
        val before = all(ctx).size
        val asked = wanted(ctx)
        val choices = Storage.choices(ctx)
        val spots = ArrayList<GeoPoint>(asked)
        for (d in Storage.drives(ctx)) {
            val m = Storage.matched(ctx, d.id) ?: continue
            // A spot every 100 m is plenty to tell which outline boxes a drive enters.
            for (line in redLines(m, choices)) Roads.outline(CityLogic.dense(line), 100.0).forEach { spots.add(GeoPoint(it[0], it[1])) }
        }
        if (spots.isEmpty()) return false
        val unfinished = unfinishedFile(ctx)
        unfinished.writeText("")
        fetch(ctx, spots, status) // when this fails, the mark stays until a later sync gets through
        unfinished.delete()
        if (asked.isNotEmpty()) wantedFile(ctx).delete()
        return all(ctx).size != before
    }

    /** True while borders are still missing, so "not visited" can't be said for sure yet. */
    fun unfinished(ctx: Context) = !started(ctx) || unfinishedFile(ctx).exists()

    class NoInternet : Exception()

    private fun online(ctx: Context): Boolean =
        (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).activeNetwork != null

    /**
     * The city a tapped name belongs to: the one with that name, or else the smallest one around
     * that spot (a hamlet that's officially part of a bigger town). Null if the map has no border there.
     */
    fun find(ctx: Context, name: String, lat: Double, lon: Double): City? {
        fun here() = all(ctx).filter { it.contains(lat, lon) }
        here().firstOrNull { it.name == name }?.let { return it }
        try {
            if (!online(ctx)) throw IOException("offline")
            fetch(ctx, listOf(GeoPoint(lat, lon))) {}
        } catch (e: Exception) {
            if (e !is IOException && e !is Roads.Busy) throw e
            val w = array(wantedFile(ctx)).put(JSONArray(listOf(lat, lon)))
            write(wantedFile(ctx), w.toString())
            SyncWorker.soon(ctx) // waits for internet by itself
            throw NoInternet()
        }
        return here().let { l -> l.firstOrNull { it.name == name } ?: l.minByOrNull { it.box.area } }
    }

    /**
     * Cities and towns anywhere with this name, visited or not, from OpenStreetMap's own search.
     * Only asked when Eddy presses search: that free service doesn't allow asking on every letter.
     * Places within a few hundred km of [near] come first.
     */
    fun lookUp(name: String, near: GeoPoint): List<FoundCity> {
        // Rounded to whole degrees: enough to prefer nearby places without saying where the phone is.
        val la = Math.round(near.latitude)
        val lo = Math.round(near.longitude)
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&featureType=city&addressdetails=1&limit=8" +
            "&polygon_geojson=1&polygon_threshold=0.0005&viewbox=${lo - 5},${la + 3},${lo + 5},${la - 3}" +
            "&q=" + java.net.URLEncoder.encode(name, "UTF-8")
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.setRequestProperty("User-Agent", "RoadTrace-Android")
            if (conn.responseCode != 200) throw IOException("error ${conn.responseCode}")
            return CityBorders.readSearch(JSONArray(conn.inputStream.bufferedReader().use { it.readText() }))
        } finally {
            conn.disconnect()
        }
    }

    // ---- Working out the visits

    private fun flat(path: List<Piece>): List<DoubleArray> = path.flatMap { it.geo }

    private fun paths(m: MatchedDrive): List<List<DoubleArray>> = if (m.paths.isNotEmpty()) m.paths.map { flat(it) } else m.lines

    /** The route picked for an unsure gap, or null while it's blank. */
    private fun picked(m: MatchedDrive, i: Int, choices: Map<String, Int>): List<DoubleArray>? {
        val gap = m.gaps[i]
        val pick = choices["${m.id}#$i"] ?: gap.fill ?: return null
        return gap.optionPaths.getOrNull(pick)?.let { flat(it) } ?: gap.options.getOrNull(pick)
    }

    private fun redLines(m: MatchedDrive, choices: Map<String, Int>): List<List<DoubleArray>> =
        paths(m) + m.gaps.indices.mapNotNull { picked(m, it, choices) }

    private fun spotJson(s: Spot) = JSONArray().put(s.t).put(s.lat).put(s.lon)
    private fun spot(a: JSONArray) = Spot(a.getLong(0), a.getDouble(1), a.getDouble(2))

    /** One drive's stays, from its saved file when nothing that matters changed since. */
    private fun driveStays(ctx: Context, id: String, m: MatchedDrive, choices: Map<String, Int>, cities: List<City>): DriveStays? {
        val lines = redLines(m, choices).filter { it.size >= 2 }
        if (lines.isEmpty()) return null
        val pts = lines.flatten()
        val box = Box(pts.minOf { it[0] }, pts.minOf { it[1] }, pts.maxOf { it[0] }, pts.maxOf { it[1] })
        val around = cities.filter { it.box.touches(box) }.sortedBy { it.id }
        val file = Storage.matchedFile(ctx, id)
        val sign = "$STAYS_VERSION/${file.length()}/${file.lastModified()}/" +
            m.gaps.indices.joinToString(",") { "${choices["$id#$it"]}" } + "/" + around.joinToString(",") { it.id.toString() }
        try {
            val o = JSONObject(staysFile(ctx, id).readText())
            if (o.getString("sign") == sign) {
                if (!o.has("first")) return null
                val a = o.getJSONArray("stays")
                return DriveStays(spot(o.getJSONArray("first")), spot(o.getJSONArray("last")), List(a.length()) { i ->
                    val s = a.getJSONArray(i)
                    Stay(s.getLong(0), s.getLong(1), s.getLong(2), s.getBoolean(3), s.getBoolean(4))
                })
            }
        } catch (e: Exception) {
            // Not worked out yet.
        }
        val tracks = CityLogic.time(paths(m), Storage.fixes(ctx, id)) + m.gaps.mapIndexedNotNull { i, g ->
            picked(m, i, choices)?.let { CityLogic.timeGap(it, g.t, g.t + g.seconds * 1000L) }
        }
        val r = CityLogic.stays(tracks, around)
        val o = JSONObject().put("sign", sign)
        if (r != null) {
            o.put("first", spotJson(r.first)).put("last", spotJson(r.last))
            o.put("stays", JSONArray().apply {
                r.stays.forEach { put(JSONArray().put(it.city).put(it.from).put(it.to).put(it.fromStart).put(it.toEnd)) }
            })
        }
        write(staysFile(ctx, id), o.toString())
        return r
    }

    /** Every city driven through, with its visits. Off the main thread. */
    fun visited(ctx: Context): List<VisitedCity> = synchronized(visitsLock) {
        val cities = all(ctx)
        if (cities.isEmpty()) return@synchronized emptyList()
        val choices = Storage.choices(ctx)
        val drives = ArrayList<DriveStays?>()
        for (d in Storage.drives(ctx).sortedBy { it.id }) {
            val m = Storage.matched(ctx, d.id)
            if (m == null) drives.add(null) // not matched yet, so where it went is still unknown
            else driveStays(ctx, d.id, m, choices, cities)?.let { drives.add(it) }
        }
        val byId = cities.associateBy { it.id }
        CityLogic.visits(drives).mapNotNull { (id, v) -> byId[id]?.let { VisitedCity(it, v) } }
    }
}
