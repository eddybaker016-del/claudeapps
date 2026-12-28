package com.example.tournee

import org.junit.Assert.assertEquals
import org.junit.Test

class AddressTest {
    @Test
    fun ordinalsAreWrittenTheWayMapsWriteThem() {
        assertEquals("200 3e RUE", searchableStreet("200 3 IEME RUE"))
        assertEquals("200 3e RUE", searchableStreet("200 3IÈME RUE"))
        assertEquals("12 21e AVENUE", searchableStreet("12 21 EME AVENUE"))
        assertEquals("40 1re AVENUE", searchableStreet("40 1 ERE AVENUE"))
        assertEquals("40 1er RANG", searchableStreet("40 1 ER RANG"))
    }

    @Test
    fun everyOtherStreetIsSentAsPrinted() {
        listOf(
            "1363 15E RUE", "27 4E AVENUE", "1550 15E CHEMIN", "1-7 RUE PRINCIPALE EST", "1904 RUE MELANÇON O",
            "12 RUE ERNEST", "1112 RUE DU PARC", "3 CHEMIN DU-LAC-DULIEUX", "1076 ROUTE 155", "902 REMI MEUNIER",
        ).forEach { assertEquals(it, searchableStreet(it)) }
    }

    @Test
    fun navigationGetsTheFixedStreetAndTheCardKeepsTheReceipts() {
        val s = Stop(1, "2026-12-28", "13-17", "100", "200 3 IEME RUE", "EXEMPLEVILLE", "A1A 1A1", emptyList(), null, null, null, null, null, null, false)
        assertEquals("200 3e RUE, EXEMPLEVILLE, QC A1A 1A1", s.fullAddress)
        assertEquals("200 3 IEME RUE", s.street)
    }

    @Test
    fun theMapsSpellingIsSentWhenTheHouseWasFoundThere() {
        val s = Stop(1, "2026-12-28", "13-17", "100", "253 RUE MARGUERITE-BOURGE", "EXEMPLEVILLE", "A1A 1A1", emptyList(), null, null, null, null, null, null, false, "253 Rue Marguerite-Bourgeoys")
        assertEquals("253 Rue Marguerite-Bourgeoys, EXEMPLEVILLE, QC A1A 1A1", s.fullAddress)
        assertEquals("253 RUE MARGUERITE-BOURGE", s.street)
    }
}
