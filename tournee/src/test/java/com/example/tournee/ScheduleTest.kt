package com.example.tournee

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class ScheduleTest {
    private val day = "2026-12-22"

    private fun stop(n: Int, block: String, placed: Boolean = true, note: String? = null, street: String? = "$n RUE A", phones: List<Phone> = emptyList()) =
        Stop(n, day, block, "10$n", street, "GRANBY", null, phones, if (placed) 45.0 else null, if (placed) -72.0 else null, null, null, note, null, false)

    /** A Livré time on the tour's day (or another day of that month). */
    private fun at(h: Int, m: Int, d: Int = 22): Long =
        Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, d, h, m) }.timeInMillis

    private val stops = listOf(stop(1, "8-13"), stop(2, "8-13"), stop(3, "13-17"))
    private val legs = legTimes(stops, listOf(30 * 60, 60 * 60))

    @Test
    fun aPlannedDayStartsWhenItsFirstBlockOpens() {
        // 8:00, then 16 min + 30 min; the third waits for its block.
        assertEquals(mapOf(1 to 480, 2 to 526, 3 to 780), arrivals(stops, emptyMap(), legs, null))
    }

    @Test
    fun todayNothingLeftIsEarlierThanTheRealTime() {
        assertEquals(mapOf(1 to 600, 2 to 646, 3 to 780), arrivals(stops, emptyMap(), legs, 600))
        // Livré at 9:00, so 9:30; at 10:00 and still not there, it's 10:00.
        val done = mapOf(1 to at(9, 0))
        assertEquals(570, arrivals(stops, done, legs, 545)[2])
        assertEquals(600, arrivals(stops, done, legs, 600)[2])
    }

    @Test
    fun aDeliveredStopShowsWhenItReallyHappened() {
        val arr = arrivals(stops, mapOf(1 to at(9, 0)), legs, 545)
        assertEquals(540 - SERVICE_MIN, arr[1])
        assertEquals(540 - SERVICE_MIN to 570 + SERVICE_MIN, blockTimes(stops, arr)["8-13"])
    }

    @Test
    fun stopsDoneOutOfOrderAreCountedFromTheLastOne() {
        val done = mapOf(2 to at(9, 0))
        assertEquals(listOf(2, 1, 3), liveStops(stops, done).map { it.n })
        // The drive from 2 back to 1 isn't in the planned route: no guess until the live one arrives.
        assertEquals(setOf(2), arrivals(stops, done, legs, 545).keys)
        val live = legs + legTimes(liveStops(stops, done), listOf(20 * 60, 90 * 60))
        assertEquals(560, arrivals(stops, done, live, 545)[1])
    }

    @Test
    fun aStopNotOnTheMapHasNoDriveOfItsOwn() {
        val s = listOf(stop(1, "8-13"), stop(2, "8-13", placed = false), stop(3, "8-13"))
        val l = legTimes(s.filter { it.hasPlace }, listOf(30 * 60))
        assertEquals(mapOf(1 to 480, 2 to 496, 3 to 542), arrivals(s, emptyMap(), l, null))
    }

    @Test
    fun aLivreFromAnotherDayDoesNotMoveTheTimes() {
        assertNull(lastPlace(stops, mapOf(1 to at(20, 0, d = 21))))
        assertEquals(480, arrivals(stops, mapOf(1 to at(20, 0, d = 21)), legs, null)[2])
    }

    @Test
    fun marginsCountToTheEndOfTheBlock() {
        assertEquals(128, margin("13-17", 892))
        assertEquals(-5, margin("17-21", 1265))
        assertNull(margin("", 500))
    }

    @Test
    fun theRoadIsSplitAtTheNextClient() {
        val legLines = listOf(listOf(doubleArrayOf(1.0, 1.0)), listOf(doubleArrayOf(2.0, 2.0)))
        val route = TruckRoute(legLines, 0, 0, listOf(1, 1))
        val none = routeLines(stops, emptyMap(), route, null)!!
        assertEquals(listOf(0, 0, 2), listOf(none.past.size, none.next.size, none.rest.size))
        val one = routeLines(stops, mapOf(1 to at(9, 0)), route, null)!!
        assertEquals(legLines[0], one.next.single())
        assertEquals(legLines[1], one.rest.single())
        val two = routeLines(stops, mapOf(1 to at(9, 0), 2 to at(10, 0)), route, null)!!
        assertEquals(listOf(1, 1, 0), listOf(two.past.size, two.next.size, two.rest.size))
        assertNull(routeLines(stops, emptyMap(), null, null))
    }

    @Test
    fun moneyAndCallsAreTakenOutOfTheNote() {
        val s = stop(1, "13-17", note = "CASH 1693.77 $ · 4e livraison · commande 162075 · app. 17")
        assertEquals(listOf("CASH 1693.77 $"), s.urgent())
        assertEquals("app. 17", s.apartment())
        assertEquals(listOf("4e livraison", "commande 162075"), s.details())
        assertEquals(listOf("APPEL 1h avant"), stop(1, "13-17", note = "APPEL 1h avant · Type R").urgent())
        assertEquals(listOf("cc 1760.12$"), stop(1, "17-21", note = "cc 1760.12$ · 2e livraison").urgent())
        assertEquals(listOf("Adresse manquante"), stop(1, "13-17", street = null).urgent())
    }

    @Test
    fun aNumberPrintedTwiceIsShownOnce() {
        val s = stop(1, "13-17", phones = listOf(Phone("450-555-0142", "maison"), Phone("450-555-0142", "autre"), Phone("450-555-0178", null)))
        assertEquals(listOf(Phone("450-555-0142", "maison, autre"), Phone("450-555-0178", null)), s.uniquePhones())
    }

    @Test
    fun onlyTheNumberItselfIsDialed() {
        assertEquals("4185550123", dialable("418-555-0123 poste 22"))
        assertEquals("4185550123", dialable("Cell. : (418) 555-0123 #4"))
        assertEquals("4185550123", dialable("418.555.0123 / 418.555.0199"))
        assertEquals("+14185550123", dialable("+1 418 555 0123"))
        assertEquals("", dialable("aucun"))
    }
}
