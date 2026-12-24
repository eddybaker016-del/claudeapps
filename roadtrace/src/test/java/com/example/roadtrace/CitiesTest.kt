package com.example.roadtrace

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up places in the middle of the ocean: 0.001 degrees of latitude is about 111 m. */
class CitiesTest {
    private fun square(id: Long, s: Double, n: Double, name: String = "Town") = City(
        id, name, "town", (s + n) / 2, 0.0, Box(s, -0.05, n, 0.05),
        // Two pieces, in no particular order, like OpenStreetMap gives them.
        listOf(doubleArrayOf(s, -0.05, s, 0.05, n, 0.05), doubleArrayOf(s, -0.05, n, -0.05, n, 0.05)),
    )

    /** Straight north at 10 m/s, one reading a second. */
    private fun north(from: Double, to: Double, t0: Long): List<Fix> {
        val secs = (Math.abs(to - from) * 111_195 / 10).toInt()
        return (0..secs).map { Fix(t0 + it * 1000L, from + (to - from) * it / secs, 0.00005) }
    }

    private fun line(a: Double, b: Double) = listOf(doubleArrayOf(a, 0.0), doubleArrayOf(b, 0.0))
    private fun drive(a: Double, b: Double, t0: Long, vararg c: City) =
        CityLogic.stays(CityLogic.time(listOf(line(a, b)), north(a, b, t0)), c.toList())!!

    @Test fun insideAndOutside() {
        val c = square(1, 0.01, 0.02)
        assertTrue(c.contains(0.015, 0.0))
        assertFalse(c.contains(0.025, 0.0))
        assertFalse(c.contains(0.015, 0.06))
    }

    @Test fun drivingThroughGivesInAndOutTimes() {
        val s = drive(0.0, 0.03, 1_000_000, square(1, 0.01, 0.02)).stays.single()
        assertEquals(1_000_000 + 111_000.0, s.from.toDouble(), 5000.0)
        assertEquals(1_000_000 + 222_000.0, s.to.toDouble(), 5000.0)
        assertFalse(s.fromStart || s.toEnd)
    }

    @Test fun jumpyGpsOutsideTheLineAddsNothing() {
        val raw = north(0.0, 0.005, 0) + Fix(60_000, 0.015, 0.0) + north(0.005, 0.009, 61_000)
        val r = CityLogic.stays(CityLogic.time(listOf(line(0.0, 0.009)), raw), listOf(square(1, 0.01, 0.02)))!!
        assertTrue(r.stays.isEmpty())
    }

    @Test fun thereAndBackOnTheSameStreetIsTwoVisits() {
        val raw = north(0.0, 0.03, 0) + north(0.03, 0.0, 400_000)
        val back = listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(0.03, 0.0), doubleArrayOf(0.0, 0.0))
        val r = CityLogic.stays(CityLogic.time(listOf(back), raw), listOf(square(1, 0.01, 0.02)))!!
        assertEquals(2, r.stays.size)
        assertEquals(511_000.0, r.stays[1].from.toDouble(), 6000.0)
    }

    @Test fun touchingTheBorderForAMomentIsNotAVisit() {
        val r = CityLogic.stays(listOf(listOf(Spot(0, 0.009, 0.0), Spot(1000, 0.0101, 0.0), Spot(3000, 0.009, 0.0))), listOf(square(1, 0.01, 0.02)))!!
        assertTrue(r.stays.isEmpty())
    }

    @Test fun parkingOvernightIsOneVisit() {
        val c = square(1, 0.01, 0.02)
        val v = CityLogic.visits(listOf(drive(0.0, 0.015, 0, c), drive(0.015, 0.03, 50_000_000, c)))[1L]!!.single()
        assertEquals(111_000.0, v.from.toDouble(), 5000.0)
        assertTrue(v.to!! > 50_000_000)
    }

    @Test fun anUnmatchedDriveInBetweenKeepsVisitsApart() {
        val c = square(1, 0.01, 0.02)
        val v = CityLogic.visits(listOf(drive(0.0, 0.015, 0, c), null, drive(0.015, 0.03, 50_000_000, c)))[1L]!!
        assertEquals(2, v.size)
        assertTrue("newest first", v[0].from > v[1].from)
    }

    @Test fun stillThereAfterTheLastDrive() {
        val c = square(1, 0.01, 0.02)
        assertEquals(null, CityLogic.visits(listOf(drive(0.0, 0.015, 0, c)))[1L]!!.single().to)
    }

    @Test fun aRoutePickedForAGapIsSpreadOverTheGap() {
        val r = CityLogic.stays(listOf(CityLogic.timeGap(line(0.0, 0.03), 0, 300_000)), listOf(square(1, 0.01, 0.02)))!!
        assertEquals(100_000.0, r.stays.single().from.toDouble(), 5000.0)
    }

    @Test fun searchForgivesAccentsDashesAndShortForms() {
        val all = listOf("Saint-Jérôme", "Montréal", "Mont-Tremblant", "Sainte-Adèle", "Vaudreuil-Dorion")
        fun find(q: String) = CityLogic.search(q, all) { it }
        assertEquals(listOf("Saint-Jérôme"), find("st jerome"))
        assertEquals(listOf("Sainte-Adèle"), find("Ste-adele, Quebec"))
        assertEquals(listOf("Mont-Tremblant", "Montréal"), find("mont"))
        assertEquals(listOf("Vaudreuil-Dorion"), find("dorion"))
        assertEquals(emptyList<String>(), find("Toronto"))
        assertEquals(5, find("").size)
    }

    private fun way(vararg p: Double) = "{\"type\":\"way\",\"role\":\"outer\",\"geometry\":[" +
        p.toList().chunked(2).joinToString(",") { "{\"lat\":${it[0]},\"lon\":${it[1]}}" } + "]}"

    private fun answer(vararg ways: String) = JSONObject(
        "{\"elements\":[{\"type\":\"relation\",\"id\":7,\"members\":[${ways.joinToString(",")}]}," +
            "{\"type\":\"node\",\"id\":1,\"lat\":0.015,\"lon\":0.01,\"tags\":{\"name\":\"Laval\",\"place\":\"city\"}}]}",
    ).getJSONArray("elements")

    @Test fun readsABorderAndPutsTheNameWhereTheMapDoes() {
        val stub = CityStub(7, "Ville de Laval", 8, Box(0.01, -0.05, 0.02, 0.05), null)
        val c = CityBorders.readBorders(
            answer(way(0.01, -0.05, 0.01, 0.05, 0.02, 0.05), way(0.02, 0.05, 0.02, -0.05, 0.01, -0.05)), listOf(stub),
        ).single()
        assertEquals("Laval", c.name)
        assertEquals("city", c.kind)
        assertEquals(0.01, c.lon, 1e-9)
        assertTrue(c.contains(0.015, 0.0))
    }

    @Test fun readsPlacesFoundByName() {
        fun place(id: Int, name: String, shape: String) = "{\"osm_id\":$id,\"name\":\"$name\",\"addresstype\":\"town\",\"lat\":\"0.015\",\"lon\":\"0.01\"," +
            "\"boundingbox\":[\"0.01\",\"0.02\",\"-0.05\",\"0.05\"],\"address\":{\"state\":\"Ocean\",\"country\":\"Sea\"},\"geojson\":$shape}"
        val square = "{\"type\":\"Polygon\",\"coordinates\":[[[-0.05,0.01],[0.05,0.01],[0.05,0.02],[-0.05,0.02],[-0.05,0.01]]]}"
        val point = "{\"type\":\"Point\",\"coordinates\":[0.01,0.015]}"
        val r = CityBorders.readSearch(org.json.JSONArray("[${place(7, "Town of Paris", square)},${place(8, "Oka", point)}]"))
        assertEquals(listOf("Paris", "Oka"), r.map { it.city.name })
        assertEquals("Ocean, Sea", r[0].where)
        assertTrue(r[0].city.contains(0.015, 0.0))
        assertFalse(r[0].city.contains(0.025, 0.0))
        assertTrue("only a name, no border", r[1].city.border.isEmpty())
    }

    @Test fun aBorderWithAMissingPieceIsRefused() {
        val stub = CityStub(7, "Laval", 8, Box(0.01, -0.05, 0.02, 0.05), null)
        assertTrue(CityBorders.readBorders(answer(way(0.01, -0.05, 0.01, 0.05, 0.02, 0.05)), listOf(stub)).isEmpty())
    }

    @Test fun aCountyOnlyCountsWithItsTownInsideAndNoSmallerMunicipality() {
        val county = CityStub(1, "Laval", 6, Box(0.0, -0.1, 0.1, 0.1), null)
        val town = "{\"type\":\"node\",\"id\":1,\"lat\":0.015,\"lon\":0.01,\"tags\":{\"name\":\"Laval\",\"place\":\"city\"}}"
        val smaller = "{\"type\":\"relation\",\"id\":7,\"bounds\":{\"minlat\":0.01,\"minlon\":-0.05,\"maxlat\":0.02,\"maxlon\":0.05}," +
            "\"tags\":{\"name\":\"Laval\",\"admin_level\":\"8\"}}"
        fun check(vararg e: String) = CityBorders.readCheck(JSONObject("{\"elements\":[${e.joinToString(",")}]}").getJSONArray("elements"), listOf(county))
        assertEquals(1, check(town).size)
        assertEquals(0, check(town, smaller).size)
        assertEquals(0, check().size)
    }
}
