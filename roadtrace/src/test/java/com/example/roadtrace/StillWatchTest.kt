package com.example.roadtrace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StillWatchTest {
    private val watch = StillWatch<Int>()
    private var second = 0

    /** One reading a second, [m] metres north of the start. */
    private fun at(m: Double, good: Boolean = true): List<Int>? {
        second++
        return watch.add(second * 1000L, 10.0 + m / 111_195.0, 20.0, good, second)
    }

    @Test
    fun hoursAtHomeAreNoTrip() {
        repeat(20_000) { assertNull(at((it % 90).toDouble())) }
    }

    @Test
    fun jumpsIndoorsAreNoTrip() {
        at(0.0)
        repeat(50) {
            repeat(9) { assertNull(at(400.0)) }
            assertNull(at(5.0))
        }
        repeat(100) { assertNull(at(400.0, good = false)) }
    }

    @Test
    fun aWalkStartsWhereItLeft() {
        repeat(3600) { assertNull(at(0.0)) }
        var trip: List<Int>? = null
        var m = 0.0
        while (trip == null && m < 500) {
            m += 1.2
            trip = at(m)
        }
        assertNotNull(trip)
        assertEquals(3625, trip!!.first()) // 30 m from home, not the hour spent there
        assertEquals(second, trip.last())
    }

    @Test
    fun leavingAfterALongTimeWithoutGpsIsNoticed() {
        watch.restAt(10.0, 20.0)
        second = 30_000
        repeat(9) { assertNull(at(3000.0 + it * 15)) }
        assertEquals(10, at(3200.0)!!.size)
    }
}
