package com.example.tournee

import java.util.Calendar

/** Time spent at each client (unloading), per Eddy: 16 minutes. */
const val SERVICE_MIN = 16

/**
 * Estimated arrival at each stop of a day, in minutes after midnight.
 *
 * The first stop is reached when its time block opens. Each next stop: when the previous one is
 * finished (its "Livré" time if it's marked delivered today, else its arrival + 16 min), plus the
 * TomTom truck drive between them. A stop is never reached before its own block opens.
 * Needs the truck route (one leg between each pair of stops that have a map position).
 */
fun arrivals(stops: List<Stop>, done: Map<Int, Long>, legSeconds: List<Int>?): Map<Int, Int> {
    if (legSeconds == null || stops.isEmpty()) return emptyMap()
    val out = LinkedHashMap<Int, Int>()
    var prev: Stop? = null
    var placedIdx = -1 // index (among stops with a map position) of the last one passed
    for (s in stops) {
        val opens = blockStart(s.block)
        val p = prev
        val arrive = if (p == null) {
            opens
        } else {
            val finished = done[p.n]?.let { minutesOfDay(it, p.day) } ?: (out.getValue(p.n) + SERVICE_MIN)
            // Leg i of the route goes from placed stop i to placed stop i + 1. A stop with no map position
            // has no drive of its own: the drive is counted from the last placed stop to the next one.
            val drive = if (s.hasPlace && placedIdx >= 0) ((legSeconds.getOrNull(placedIdx) ?: 0) + 30) / 60 else 0
            maxOf(finished + drive, opens)
        }
        out[s.n] = arrive
        if (s.hasPlace) placedIdx++
        prev = s
    }
    return out
}

/** Block summaries for a day: block -> (start, end) in minutes after midnight, end = last arrival + 16 min. */
fun blockTimes(stops: List<Stop>, arr: Map<Int, Int>): Map<String, Pair<Int, Int>> =
    stops.groupBy { it.block }.mapNotNull { (b, ss) ->
        val first = arr[ss.first().n] ?: return@mapNotNull null
        val last = arr[ss.last().n] ?: return@mapNotNull null
        b to (first to last + SERVICE_MIN)
    }.toMap()

private fun blockStart(block: String): Int = (block.substringBefore("-").toIntOrNull() ?: 8) * 60

/** Minutes after midnight of a timestamp, or null if it isn't on that day (YYYY-MM-DD). */
private fun minutesOfDay(ms: Long, day: String): Int? {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val d = "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    return if (d == day) c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) else null
}

/** 582 -> "9:42". */
fun clock(min: Int): String = "%d:%02d".format((min / 60) % 24, min % 60)

/** 274 -> "4h34". */
fun duration(min: Int): String = if (min >= 60) "%dh%02d".format(min / 60, min % 60) else "$min min"
