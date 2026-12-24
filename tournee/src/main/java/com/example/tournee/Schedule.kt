package com.example.tournee

import java.util.Calendar
import java.util.Locale

/** Time spent at each client (unloading), per Eddy: 16 minutes. */
const val SERVICE_MIN = 16

/** One drive between two stops: from stop n° to stop n°. */
typealias Leg = Pair<Int, Int>

/** Stops delivered on the tour's own day, oldest first: the order they were really done in. */
private fun deliveredInOrder(stops: List<Stop>, done: Map<Int, Long>): List<Pair<Stop, Int>> =
    stops.mapNotNull { s -> done[s.n]?.let { at -> minutesOfDay(at, s.day)?.let { Triple(s, it, at) } } }
        .sortedBy { it.third }.map { it.first to it.second }

/** Where the truck is counted from: the last delivered stop that is on the map, or null before the first delivery. */
fun lastPlace(stops: List<Stop>, done: Map<Int, Long>): Stop? = deliveredInOrder(stops, done).lastOrNull { it.first.hasPlace }?.first

/**
 * The stops the live route still goes through: the last delivered one, then everything left, in order.
 * Its legs are the drives [arrivals] needs, even when the stops weren't delivered in order.
 */
fun liveStops(stops: List<Stop>, done: Map<Int, Long>): List<Stop> =
    listOfNotNull(lastPlace(stops, done)) + stops.filter { it.n !in done && it.hasPlace }

/** The drives of a route through these stops, with their driving time in seconds. */
fun legTimes(stops: List<Stop>, seconds: List<Int>): Map<Leg, Int> =
    stops.zipWithNext { a, b -> a.n to b.n }.zip(seconds).toMap()

/**
 * Estimated arrival at each stop of a day, in minutes after midnight.
 *
 * A delivered stop: its Livré time less the 16 min spent there. The next one: when the last delivery was
 * finished plus the drive. The ones after: 16 min at each client plus the drive. Never before a stop's own
 * block opens and, today, never earlier than the real time ([now]; null on another day).
 * A stop whose drive isn't known yet (no route) is left out, and so are the ones after it.
 */
fun arrivals(stops: List<Stop>, done: Map<Int, Long>, legs: Map<Leg, Int>, now: Int?): Map<Int, Int> {
    val out = LinkedHashMap<Int, Int>()
    val delivered = deliveredInOrder(stops, done)
    delivered.forEach { (s, at) -> out[s.n] = at - SERVICE_MIN }
    var free: Int? = delivered.lastOrNull()?.second // when the truck leaves the last client
    var from = lastPlace(stops, done)
    for (s in stops) {
        if (s.n in done) continue
        // A stop with no map position has no drive of its own: the drive is counted from the last placed one.
        val drive = from?.takeIf { s.hasPlace }?.let { legs[it.n to s.n] ?: return out } ?: 0
        val arrive = maxOf(blockStart(s.block), (free ?: 0) + (drive + 30) / 60, now ?: 0)
        out[s.n] = arrive
        free = arrive + SERVICE_MIN
        if (s.hasPlace) from = s
    }
    return out
}

/** Block summaries for a day: block -> (first arrival, end of the last delivery) in minutes after midnight. */
fun blockTimes(stops: List<Stop>, arr: Map<Int, Int>): Map<String, Pair<Int, Int>> =
    stops.groupBy { it.block }.mapNotNull { (b, ss) ->
        val times = ss.map { arr[it.n] ?: return@mapNotNull null }
        b to (times.min() to times.max() + SERVICE_MIN)
    }.toMap()

/** Minutes left between an arrival and the end of the stop's block; negative when late. Null without a block. */
fun margin(block: String, arrival: Int): Int? = block.substringAfter("-", "").toIntOrNull()?.let { it * 60 - arrival }

fun blockStart(block: String): Int = (block.substringBefore("-").toIntOrNull() ?: 8) * 60

/** Minutes after midnight of a timestamp, or null if it isn't on that day (YYYY-MM-DD). */
fun minutesOfDay(ms: Long, day: String): Int? {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val d = "%04d-%02d-%02d".format(Locale.US, c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    return if (d == day) c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) else null
}

/** 582 -> "9 h 42". */
fun clock(min: Int): String = "%d h %02d".format((min / 60) % 24, min % 60)

/** 274 -> "4 h 34", 12 -> "12 min". */
fun duration(min: Int): String = if (min >= 60) "%d h %02d".format(min / 60, min % 60) else "$min min"

/** The route TomTom gave for the stops still to do, with the traffic at that moment (minutes after midnight). */
data class LiveRoute(val stops: List<Stop>, val route: TruckRoute, val at: Int)

/** The day's road for the map: the part already driven, the road to the next client and the rest. Null without a route. */
fun routeLines(stops: List<Stop>, done: Map<Int, Long>, day: TruckRoute?, live: LiveRoute?): RouteLines? {
    if (day == null && live == null) return null
    val planned = stops.filter { it.hasPlace }.zipWithNext().zip(day?.legs.orEmpty())
    val start = lastPlace(stops, done)
    val ahead = (live?.let { it.stops.zipWithNext().zip(it.route.legs) } ?: planned)
        .filter { (leg, _) -> leg.second.n !in done && (leg.first.n !in done || leg.first.n == start?.n) }
    val (next, rest) = ahead.partition { (leg, _) -> leg.first.n == start?.n }
    val past = planned.filter { (leg, _) -> leg.first.n in done && leg.second.n in done }
    return RouteLines(past.map { it.second }, next.map { it.second }, rest.map { it.second })
}
