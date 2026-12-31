package com.example.approw.pills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class LogicTest {
    private val json = """{"medications":[
        {"id":"d","name":"Vitamin D","color":"yellow","pills":1,"times":["09:00"],"changes":[{"id":"a","set":10}]},
        {"id":"m","name":"Magnesium 200 mg","short":"Magnesium","color":"blue","pills":2,"times":["09:00","21:00"],"changes":[{"id":"a","set":5}]}]}"""
    private val meds = Logic.parse(json)
    private val d = meds[0]
    private val m = meds[1]
    private fun at(s: String) = LocalDateTime.parse(s)
    private fun ms(t: LocalDateTime) = t.toInstant(ZoneOffset.UTC).toEpochMilli()

    /** A phone whose alarm goes off every minute. */
    private inner class Phone(var now: LocalDateTime) {
        var s = meds.associate { it.id to Logic.sync(it, null, now) }
        val rings = mutableListOf<String>()
        fun to(t: String) {
            while (now < at(t)) {
                now = now.plusMinutes(1)
                val r = Logic.tick(meds, s, now, ms(now))
                s = Logic.read(Logic.write(r.states)) // also survives being saved
                assertEquals(r.states, s)
                if (r.ring) rings += now.toLocalTime().toString()
            }
        }
        fun take(med: Med) { s = s + (med.id to Logic.take(med, s.getValue(med.id), s.getValue(med.id).seen, now)) }
        fun snoozeAll() { s = s.mapValues { (_, v) -> Logic.snooze(v, v.seen, ms(now)) } }
    }

    @Test fun ringsEveryTenMinutesUntilTaken() {
        val p = Phone(at("2027-01-05T08:00"))
        p.to("2027-01-05T09:25")
        assertEquals(listOf("09:00", "09:10", "09:20"), p.rings)
        p.take(d); p.take(m)
        p.to("2027-01-05T20:59")
        assertEquals(3, p.rings.size)
        assertEquals(9, p.s["d"]!!.left)
        assertEquals(3, p.s["m"]!!.left)
    }

    @Test fun snoozeIsQuietFor30MinutesThenRingsEvery10() {
        val p = Phone(at("2027-01-05T08:59"))
        p.to("2027-01-05T09:03")
        p.snoozeAll()
        p.to("2027-01-05T09:50")
        assertEquals(listOf("09:00", "09:33", "09:43"), p.rings)
    }

    @Test fun newMedicationDoesNotRingForAnEarlierDose() {
        val p = Phone(at("2027-01-05T09:30"))
        p.to("2027-01-05T20:59")
        assertTrue(p.rings.isEmpty())
    }

    @Test fun secondTapAndOldButtonCountNothing() {
        val now = at("2027-01-05T09:01")
        val due = State(left = 5, done = at("2027-01-04T21:00"), seen = at("2027-01-05T09:00"))
        val once = Logic.take(m, due, due.seen, now)
        assertEquals(3, once.left)
        assertEquals(once, Logic.take(m, once, due.seen, now))
        assertEquals(due, Logic.take(m, due, at("2027-01-04T21:00"), now))
    }

    @Test fun undoGivesBackExactlyWhatWasUsed() {
        val due = State(left = 1, done = at("2027-01-04T21:00"), seen = at("2027-01-05T09:00"))
        val taken = Logic.take(m, due, due.seen, at("2027-01-05T09:01"))
        assertEquals(0, taken.left)
        val back = Logic.undo(taken, 0)
        assertEquals(1, back.left)
        assertTrue(back.due)
        val skipped = Logic.take(m, due, due.seen, at("2027-01-05T09:01"), skip = true)
        assertEquals(1, skipped.left)
        assertFalse(skipped.due)
        assertEquals(1, Logic.undo(skipped, 0).left)
    }

    @Test fun anUnansweredDoseIsMissedWhenTheNextOneComes() {
        val p = Phone(at("2027-01-05T08:59"))
        p.to("2027-01-05T21:00")
        assertEquals(at("2027-01-05T09:00"), p.s["m"]!!.missed)
        p.take(m) // one dose, never two at once
        assertEquals(3, p.s["m"]!!.left)
        assertFalse(p.s["m"]!!.due)
    }

    @Test fun flyingWestDoesNotAskAgainTheSameDay() {
        val taken = State(done = at("2027-01-05T09:00"), seen = at("2027-01-05T09:00"), times = d.times)
        // 9:30 becomes 6:30, then it's 9:00 a second time
        for (t in listOf("2027-01-05T06:30", "2027-01-05T09:00")) {
            val r = Logic.tick(listOf(d), mapOf("d" to taken), at(t), 0)
            assertFalse(r.ring)
            assertFalse(r.states["d"]!!.due)
        }
    }

    @Test fun clockMovedBackStillRings() {
        val due = State(done = at("2027-01-04T09:00"), seen = at("2027-01-05T09:00"), ring = ms(at("2027-01-05T12:00")), times = d.times)
        assertTrue(Logic.tick(listOf(d), mapOf("d" to due), at("2027-01-05T09:30"), ms(at("2027-01-05T09:30"))).ring)
    }

    @Test fun claudesChangesCountOnce() {
        val now = at("2027-01-05T10:00")
        val s = Logic.sync(d, null, now)
        assertEquals(10, s.left)
        val refill = d.copy(changes = d.changes + Change("b", null, 30))
        val more = Logic.sync(refill, s.copy(left = 8), now)
        assertEquals(38, more.left)
        assertEquals(38, Logic.sync(refill, more, now).left)
        assertNull(Logic.sync(d.copy(changes = emptyList()), null, now).left)
    }

    @Test fun newTimeDoesNotRingForThePast() {
        val now = at("2027-01-05T10:00")
        val s = Logic.sync(d, null, now)
        val moved = d.copy(times = listOf(java.time.LocalTime.of(9, 30)))
        assertFalse(Logic.tick(listOf(moved), mapOf("d" to Logic.sync(moved, s, now)), now, 0).ring)
        val later = d.copy(times = listOf(java.time.LocalTime.of(11, 0)))
        val t = Logic.sync(later, s, now)
        assertFalse(t.due)
        assertTrue(Logic.tick(listOf(later), mapOf("d" to t), at("2027-01-05T11:00"), 0).ring)
    }

    @Test fun daysLeftCountsPillsPerDayAndBrokenFilesAreRefused() {
        assertEquals(1, Logic.daysLeft(m, State(left = 5, done = at("2027-01-05T09:00"), seen = at("2027-01-05T09:00"))))
        for (bad in listOf("{}", json.replace("\"pills\":2", "\"pills\":0"), json.replace("blue", "nope"), json.replace("\"m\"", "\"d\""), json.replace("21:00", "9pm"))) {
            assertThrows(Exception::class.java) { Logic.parse(bad) }
        }
    }
}
