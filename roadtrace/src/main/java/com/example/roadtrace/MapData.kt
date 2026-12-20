package com.example.roadtrace

import android.content.Context

/** A spot on the map. */
class GeoPoint(val latitude: Double, val longitude: Double)

/** Everything that gets drawn, worked out off the main thread. */
class MapData(
    val red: List<List<GeoPoint>>,
    val waiting: List<List<GeoPoint>>, // drives Claude hasn't matched yet (raw GPS)
    val unsure: List<UnsureGap>,
    val pins: List<PinMark> = emptyList(),
    val unlockedKm: Double = 0.0,
)

class PinMark(val pin: Pin, val thumb: android.graphics.Bitmap?)

class UnsureGap(val key: String, val seconds: Int, val options: List<List<GeoPoint>>)


/** Within one drive, a jump between road pieces up to this long is drawn through, not left as a gap. */
const val MAX_PIECE_JUMP_METERS = 25.0

fun loadMapData(ctx: Context): MapData {
    val thumbPx = (46 * ctx.resources.displayMetrics.density).toInt()
    val pins = Pins.all(ctx).map { PinMark(it, Pins.thumbnail(ctx, it, thumbPx) ?: Pins.badge(ctx, it, thumbPx)) }
    val red = ArrayList<List<GeoPoint>>()
    val waiting = ArrayList<List<GeoPoint>>()
    val unsure = ArrayList<UnsureGap>()
    val choices = Storage.choices(ctx)

    // A street turns red the first time it's driven and never changes after that:
    // drives are replayed oldest first, and a road segment already unlocked is skipped,
    // whichever way it's driven again. Arrows follow that first drive.
    val unlocked = LinkedHashMap<String, Long>()
    var meters = 0.0
    fun addPath(path: List<Piece>, date: Long) {
        var run = ArrayList<GeoPoint>()
        fun end() {
            if (run.size >= 2) red.add(run)
            run = ArrayList()
        }
        for (pc in path) {
            if (pc.key in unlocked) {
                end()
                continue
            }
            val pts = pc.geo.map { GeoPoint(it[0], it[1]) }
            if (pts.size < 2) continue
            val gap = if (run.isEmpty()) Double.MAX_VALUE
                else distanceMeters(run.last().latitude, run.last().longitude, pts[0].latitude, pts[0].longitude)
            // Pieces of one drive follow each other, but where the map has two road points a
            // metre or two apart instead of one shared point (a divided boulevard meeting a side
            // street, say), the next piece starts a little away from where the last one ended.
            // Keep the line going across that little jump instead of breaking it.
            if (gap > MAX_PIECE_JUMP_METERS) end()
            run.addAll(if (gap < 1.0) pts.drop(1) else pts)
            for (i in 1 until pts.size) {
                meters += distanceMeters(pts[i - 1].latitude, pts[i - 1].longitude, pts[i].latitude, pts[i].longitude)
            }
            // A bit of a segment (where a drive starts or ends) is drawn, but the
            // segment only counts as unlocked once it's been driven end to end.
            if (pc.cover >= 0.9) unlocked[pc.key] = date
        }
        end()
    }
    fun asPath(line: List<DoubleArray>, tag: String) = listOf(Piece(tag, 0.0, line))

    // Where the previous drive's red line stopped (its last road segment and point).
    var prevEnd: Piece? = null
    for (d in Storage.drives(ctx).sortedBy { it.id }) {
        val m = Storage.matched(ctx, d.id)
        if (m == null) {
            waiting.add(Storage.rawPoints(ctx, d.id).map { GeoPoint(it[0], it[1]) })
            prevEnd = null
            continue
        }
        val first = m.paths.firstOrNull { it.isNotEmpty() }?.first()
        val bridge = parkingBridge(prevEnd, first)
        if (bridge != null && bridge.key !in unlocked) addPath(listOf(bridge), d.start)
        prevEnd = m.paths.lastOrNull { it.isNotEmpty() }?.last()
        if (m.paths.isNotEmpty()) m.paths.forEach { addPath(it, d.start) }
        else m.lines.forEachIndexed { i, l -> addPath(asPath(l, "${d.id}/$i"), d.start) }
        m.gaps.forEachIndexed { i, gap ->
            val key = "${d.id}#$i"
            val pick = choices[key] ?: gap.fill
            when {
                pick == null -> unsure.add(UnsureGap(key, gap.seconds, gap.options.map { o -> o.map { GeoPoint(it[0], it[1]) } }))
                pick >= 0 && pick < gap.optionPaths.size -> addPath(gap.optionPaths[pick], d.start)
                pick >= 0 && pick < gap.options.size -> addPath(asPath(gap.options[pick], "$key/$pick"), d.start)
                else -> {} // Eddy chose to leave it blank
            }
        }
    }
    Storage.saveUnlocked(ctx, unlocked)
    return MapData(red, waiting, unsure, pins, meters / 1000)
}


/**
 * Closes the little hole where one drive ends and the next begins.
 *
 * When the car parks, the drive's line stops at the last spot the phone recorded on the
 * road, and the next drive's line starts where the phone noticed the car moving again,
 * usually a few metres further on (the app wakes up a moment after the car starts, and
 * the parking spot is never exactly on the road). The stretch in between was driven but
 * belongs to neither drive, so it showed as a gap in the red line.
 *
 * If the next drive starts on the same road segment where the last one stopped, and
 * close by, this returns the short piece joining the two; otherwise null.
 */
fun parkingBridge(prevEnd: Piece?, nextStart: Piece?, maxMeters: Double = 80.0): Piece? {
    if (prevEnd == null || nextStart == null || prevEnd.key != nextStart.key) return null
    val a = prevEnd.geo.lastOrNull() ?: return null
    val b = nextStart.geo.firstOrNull() ?: return null
    val d = distanceMeters(a[0], a[1], b[0], b[1])
    if (d < 1.0 || d > maxMeters) return null
    return Piece(prevEnd.key, 0.0, listOf(a, b))
}
