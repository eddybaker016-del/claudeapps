package com.example.roadtrace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ParkingBridgeTest {
    // Made-up spots, about 7.8 m apart per step along one street.
    private fun pt(step: Int) = doubleArrayOf(45.5, -73.6 + step * 0.0001)
    private fun piece(key: String, vararg steps: Int) = Piece(key, 0.4, steps.map { pt(it) })

    @Test
    fun joinsTheHoleBetweenTwoDrivesOnTheSameStreet() {
        val end = piece("1-2", 0, 1, 2)
        val start = piece("1-2", 4, 5, 6)
        val b = parkingBridge(end, start)
        assertNotNull(b)
        assertEquals("1-2", b!!.key)
        assertEquals(0.0, b.cover, 0.0) // never unlocks the street on its own
        assertEquals(pt(2)[1], b.geo.first()[1], 1e-12)
        assertEquals(pt(4)[1], b.geo.last()[1], 1e-12)
    }

    @Test
    fun leavesOtherStreetsFarJumpsAndTouchingEndsAlone() {
        assertNull(parkingBridge(piece("1-2", 0, 1), piece("2-3", 2, 3)))
        assertNull(parkingBridge(piece("1-2", 0, 1), piece("1-2", 20, 21))) // ~150 m
        assertNull(parkingBridge(piece("1-2", 0, 1), piece("1-2", 1, 2)))
        assertNull(parkingBridge(null, piece("1-2", 1, 2)))
    }
}
