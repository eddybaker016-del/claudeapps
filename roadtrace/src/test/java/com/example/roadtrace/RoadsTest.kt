package com.example.roadtrace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadsTest {
    private fun line(n: Int) = List(n) { i -> doubleArrayOf(45.5, -73.6 + i * 0.0001) } // ~7.8 m apart

    @Test
    fun outlineKeepsAPointAbout120mApartAndBothEnds() {
        val pts = line(1000) // ~7.8 km
        val out = Roads.outline(pts)
        assertTrue(out.size in 60..75)
        assertTrue(out.first() === pts.first())
        assertTrue(out.last() === pts.last())
    }

    @Test
    fun piecesOverlapSoTheCorridorHasNoHoles() {
        val outline = line(400)
        val parts = Roads.pieces(outline, 150)
        assertEquals(3, parts.size)
        for (i in 1 until parts.size) assertTrue(parts[i].first() === parts[i - 1].last())
        assertTrue(parts.last().last() === outline.last())
    }

    @Test
    fun distanceIsRight() {
        val d = distanceMeters(45.5, -73.6, 45.5, -73.6 + 0.0001)
        assertEquals(7.8, d, 0.1)
    }

    @Test
    fun aBigJumpGetsABoxAroundIt() {
        val pts = listOf(doubleArrayOf(45.55, -73.60), doubleArrayOf(45.50, -73.62), doubleArrayOf(45.4998, -73.6201))
        val boxes = Roads.jumpBoxes(pts)
        assertEquals(1, boxes.size)
        val b = boxes[0]
        assertTrue(b[0] < 45.50 && b[2] > 45.55 && b[1] < -73.62 && b[3] > -73.60)
        assertTrue(Roads.jumpBoxes(line(500)).isEmpty()) // ~8 m steps: no jumps
    }
}
