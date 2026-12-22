package com.example.tournee

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudTest {
    private fun stop(n: Int, client: String, day: String = "2026-12-22", street: String? = "$client RUE A") =
        Stop(n, day, "8-13", client, street, "ALMA", null, emptyList(), null, null, null, null, null, null, false)

    private fun tour(id: String, vararg stops: Stop) =
        Tour(id, "Tournée $id", "", stops.map { it.day }.distinct().map { Day(it, it) }, stops.toList())

    private fun online(id: String, day: String, version: String = "1") = CloudTour(id, day, day, "tournees/${day}_${day}_$id.json", version)

    private val today = "2026-12-22"
    private val open = tour("A", stop(1, "100"), stop(2, "200"))

    @Test
    fun aCorrectionOfTheOpenTourIsTakenAtOnce() {
        val fixed = online("A", today, "2")
        assertEquals(CloudStep.Open(fixed, true), Cloud.next(listOf(fixed), open, Cloud.nameFor("1"), setOf(1), today))
        assertNull(Cloud.next(listOf(fixed), open, Cloud.nameFor("2"), setOf(1), today))
    }

    @Test
    fun aNewTourIsOnlyOfferedWhileOneIsInProgress() {
        val b = online("B", "2026-12-23")
        assertEquals(CloudStep.Offer(b), Cloud.next(listOf(b), open, Cloud.nameFor("1"), setOf(1), today))
        assertEquals(CloudStep.Open(b, false), Cloud.next(listOf(b), open, Cloud.nameFor("1"), setOf(1, 2), today))
        assertEquals(CloudStep.Open(b, false), Cloud.next(listOf(b), open, Cloud.nameFor("1"), setOf(1), "2026-12-23"))
    }

    @Test
    fun aTourOpenedFromAFileIsNotReplacedByItself() {
        val a = online("A", today, "5")
        assertEquals(CloudStep.Offer(a), Cloud.next(listOf(a), open, "fichier:A", emptySet(), today))
    }

    @Test
    fun oldToursNeverOpenByThemselves() {
        val old = online("Z", "2026-12-01")
        assertNull(Cloud.next(listOf(old), open, Cloud.nameFor("1"), setOf(1, 2), today))
        assertNull(Cloud.next(listOf(old), null, null, emptySet(), today))
        assertNull(Cloud.next(emptyList(), null, null, emptySet(), today))
    }

    @Test
    fun theNextTourToDriveComesFirst() {
        val b = online("B", "2026-12-24")
        val c = online("C", "2026-12-23")
        assertEquals(CloudStep.Open(c, false), Cloud.next(listOf(b, c), null, null, emptySet(), today))
    }

    @Test
    fun livreFollowsTheClientWhenNumbersShift() {
        val fixed = tour("A", stop(1, "050"), stop(2, "100"), stop(3, "200"))
        assertEquals(mapOf(2 to 11L, 3 to 22L), moveDone(stopKeys(open), fixed, mapOf(1 to 11L, 2 to 22L)))
    }

    @Test
    fun livreSurvivesACorrectedClientNumberAndDropsARemovedStop() {
        val fixed = tour("A", stop(1, "101", street = "100 RUE A"))
        assertEquals(mapOf(1 to 11L), moveDone(stopKeys(open), fixed, mapOf(1 to 11L, 2 to 22L)))
    }

    @Test
    fun aClientVisitedTwiceKeepsTheRightDay() {
        val old = tour("A", stop(1, "100", "2026-12-22"), stop(2, "100", "2026-12-23"))
        val fixed = tour("A", stop(1, "050"), stop(2, "100", "2026-12-22"), stop(3, "100", "2026-12-23"))
        assertEquals(mapOf(3 to 22L), moveDone(stopKeys(old), fixed, mapOf(2 to 22L)))
    }

    @Test
    fun theNewestVersionOfTheNewestTourIsFirst() {
        val names = listOf("E(36141)(14-Dec-26).pdf", "E(36141)(14-Dec-26)-v10.pdf", "E(36141)(14-Dec-26)-v2.pdf", "E(36160)(21-Dec-26).pdf")
        assertEquals(listOf(names[3], names[1], names[2], names[0]), Cloud.sortReports(names.map { Report(it, "x") }).map { it.name })
    }

    @Test
    fun spacesPickedUpWhenPastingTheKeyAreDropped() {
        assertEquals("github_pat_Ab1", Cloud.cleanKey(" github_pat_Ab1\n"))
    }
}
