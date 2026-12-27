package com.example.roadtrace

/**
 * Watches the GPS readings while the phone stands still and tells when it has really left.
 * Indoors GPS wanders and sometimes jumps, so one far reading isn't enough: it takes
 * [NEEDED] good ones in a row, all more than [LEAVE_M] from the resting spot.
 */
class StillWatch<T> {
    private class Reading<T>(val t: Long, val away: Double?, val item: T)

    private var rest: DoubleArray? = null
    private var far = 0
    private val recent = ArrayDeque<Reading<T>>()

    fun restAt(lat: Double, lon: Double) {
        rest = doubleArrayOf(lat, lon)
    }

    /** Null while still here; once it has left, the readings of the trip so far, from leaving the spot. */
    fun add(t: Long, lat: Double, lon: Double, good: Boolean, item: T): List<T>? {
        if (rest == null && good) restAt(lat, lon)
        val away = rest?.let { distanceMeters(it[0], it[1], lat, lon) }
        recent.addLast(Reading(t, away, item))
        while (t - recent.first().t > KEEP_MS) recent.removeFirst()
        if (!good || away == null) return null
        far = if (away >= LEAVE_M) far + 1 else 0
        if (far < NEEDED) return null
        val left = recent.indexOfLast { it.away != null && it.away <= NEAR_M }
        return recent.drop(maxOf(left, 0)).map { it.item }
    }

    companion object {
        const val LEAVE_M = 150.0
        const val NEAR_M = 30.0
        const val NEEDED = 10
        const val KEEP_MS = 10 * 60_000L
    }
}
