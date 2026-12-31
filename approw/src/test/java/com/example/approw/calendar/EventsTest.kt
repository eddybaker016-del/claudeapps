package com.example.approw.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

class EventsTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun event(date: String, repeat: Repeat = Repeat.NONE, end: String = date, title: String = "E", time: LocalTime? = null) =
        Event(title, d(date), d(end), time, null, Kind.OTHER, repeat, "")

    @Test fun `reads a full event and one with only the basics`() {
        val e = Events.parse(
            """{"events":[{"title":"Dentist","date":"2027-01-14","time":"14:00","until":"15:00","type":"appointment","note":"Bring card"},
               {"title":"Marie","date":"2027-01-09","type":"birthday","repeat":"yearly","time":null}]}""",
        )
        assertEquals(LocalTime.of(14, 0), e[0].time)
        assertEquals(Kind.APPOINTMENT, e[0].kind)
        assertEquals(d("2027-01-14"), e[0].end)
        assertEquals(Repeat.YEARLY, e[1].repeat)
        assertEquals(null, e[1].time)
    }

    @Test fun `one bad event does not hide the others, a broken file throws`() {
        val e = Events.parse("""{"events":[{"title":"Bad","date":"14 Jan"},{"title":"","date":"2027-01-01"},{"title":"Good","date":"2027-01-01"}]}""")
        assertEquals(listOf("Good"), e.map { it.title })
        assertThrows(Exception::class.java) { Events.parse("<html>") }
    }

    @Test fun `repeats land on the right days`() {
        fun starts(e: Event, a: String, b: String) = Events.between(listOf(e), d(a), d(b)).map { it.start.toString() }
        assertEquals(listOf("2027-02-28", "2027-03-31"), starts(event("2027-01-31", Repeat.MONTHLY), "2027-02-01", "2027-03-31"))
        assertEquals(listOf("2027-01-12"), starts(event("1990-01-12", Repeat.YEARLY), "2027-01-01", "2027-01-31"))
        assertEquals(listOf("2027-02-28"), starts(event("2024-02-29", Repeat.YEARLY), "2027-02-01", "2027-03-06"))
        assertEquals(listOf("2027-01-04", "2027-01-11"), starts(event("2026-12-28", Repeat.WEEKLY), "2027-01-01", "2027-01-17"))
        assertEquals(emptyList<String>(), starts(event("2027-05-01", Repeat.MONTHLY), "2027-01-01", "2027-01-31"))
    }

    @Test fun `an event of several days shows when only its end is in view`() {
        assertEquals(1, Events.between(listOf(event("2026-12-28", end = "2027-01-03")), d("2027-01-01"), d("2027-01-31")).size)
        assertEquals(1, Events.between(listOf(event("2025-12-28", Repeat.YEARLY, end = "2026-01-03")), d("2027-01-01"), d("2027-01-31")).size)
    }

    @Test fun `agenda has everything from today in order, repeats only a few times`() {
        val today = d("2027-01-10")
        val list = Events.agenda(
            listOf(
                event("2027-01-09", title = "Past"),
                event("2029-06-01", title = "Far"),
                event("2027-01-10", title = "Later", time = LocalTime.of(15, 0)),
                event("2027-01-10", title = "Sooner", time = LocalTime.of(9, 0)),
                event("2027-01-10", title = "All day"),
                event("2020-01-09", Repeat.YEARLY, title = "Birthday"),
                event("2027-01-01", Repeat.MONTHLY, title = "Rent"),
                event("2027-01-05", Repeat.WEEKLY, title = "Gym"),
            ),
            today,
        )
        assertEquals(listOf("All day", "Sooner", "Later"), list.take(3).map { it.event.title })
        assertEquals(listOf("2028-01-09"), list.filter { it.event.title == "Birthday" }.map { it.start.toString() })
        assertEquals(3, list.count { it.event.title == "Rent" })
        assertEquals(4, list.count { it.event.title == "Gym" })
        assertEquals("Far", list.last().event.title)
        assertTrue(list.none { it.event.title == "Past" })
    }

    @Test fun `a month page is whole weeks from Sunday`() {
        val p = Events.page(YearMonth.of(2027, 1))
        assertEquals(d("2026-12-27"), p.first())
        assertEquals(d("2027-02-06"), p.last())
        assertEquals(28, Events.page(YearMonth.of(2026, 2)).size) // starts on Sunday, ends on Saturday
    }

    @Test fun `countdown and lines that fit`() {
        val t = d("2027-01-10")
        assertEquals(listOf("Now", "Today", "Tomorrow", "2 days"), listOf(-1L, 0, 1, 2).map { Events.countdown(t.plusDays(it), t) })
        // The size of the calendar Eddy uses now still has room for a name, also in a month of 6 weeks.
        assertEquals(MonthWidget.Fit(true, 1), MonthWidget.fit(215, 6, false))
        assertEquals(MonthWidget.Fit(true, 0), MonthWidget.fit(120, 5, false))
        assertEquals(MonthWidget.Fit(false, 4), MonthWidget.fit(700, 5, false))
    }
}
