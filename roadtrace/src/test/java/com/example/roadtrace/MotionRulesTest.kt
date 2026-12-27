package com.example.roadtrace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionRulesTest {
    @Test
    fun neverStopsWatchingForMoreThanThreeMinutes() {
        assertEquals(0L, MotionRules.quietMs(0))
        assertEquals(60_000L, MotionRules.quietMs(1))
        // Days at home give hundreds of false starts; the next walk must still be noticed.
        assertEquals(180_000L, MotionRules.quietMs(500))
    }

    @Test
    fun indoorsWithoutGpsEndsSoonerAfterAFalseStart() {
        assertTrue(MotionRules.isFalseStart(90_000, 0f, gpsFound = false, falseStarts = 1))
        assertFalse(MotionRules.isFalseStart(90_000, 0f, gpsFound = false, falseStarts = 0))
    }

    @Test
    fun aSlowStartOutsideGetsFourMinutes() {
        assertFalse(MotionRules.isFalseStart(180_000, 100f, gpsFound = true, falseStarts = 5))
        assertTrue(MotionRules.isFalseStart(240_000, 100f, gpsFound = true, falseStarts = 5))
        assertFalse(MotionRules.isFalseStart(240_000, 150f, gpsFound = true, falseStarts = 5))
    }
}
