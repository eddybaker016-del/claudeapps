package com.example.approw.calendar

import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** What an event is about; only decides its colour. */
enum class Kind { APPOINTMENT, BIRTHDAY, BILL, OTHER }

enum class Repeat { NONE, WEEKLY, MONTHLY, YEARLY }

/** One event as Claude wrote it. [end] is the last day, the same as [date] for a one-day event. */
data class Event(
    val title: String,
    val date: LocalDate,
    val end: LocalDate,
    val time: LocalTime?,
    val until: LocalTime?,
    val kind: Kind,
    val repeat: Repeat,
    val note: String,
)

/** One time an event happens: a repeating event has many. */
data class Happening(val event: Event, val start: LocalDate, val end: LocalDate)

object Events {
    /**
     * Reads the events file. An event that is written wrong is skipped so the others still show.
     * Throws when the file as a whole isn't readable, so the last good copy is kept.
     */
    fun parse(json: String): List<Event> {
        val arr = JSONObject(json).getJSONArray("events")
        return (0 until arr.length()).mapNotNull { i ->
            try {
                val o = arr.getJSONObject(i)
                val date = LocalDate.parse(o.getString("date"))
                Event(
                    title = o.getString("title").trim().ifEmpty { return@mapNotNull null },
                    date = date,
                    end = o.text("end")?.let(LocalDate::parse)?.takeIf { it > date } ?: date,
                    time = o.text("time")?.let(LocalTime::parse),
                    until = o.text("until")?.let(LocalTime::parse),
                    kind = pick(o.text("type"), Kind.OTHER),
                    repeat = pick(o.text("repeat"), Repeat.NONE),
                    note = o.text("note") ?: "",
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun JSONObject.text(key: String): String? =
        if (isNull(key)) null else optString(key).trim().ifEmpty { null }

    private inline fun <reified T : Enum<T>> pick(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: default

    /** Start of the [n]th time the event happens. The 31st becomes the last day of a shorter month. */
    private fun start(e: Event, n: Long): LocalDate = when (e.repeat) {
        Repeat.NONE -> e.date
        Repeat.WEEKLY -> e.date.plusWeeks(n)
        Repeat.MONTHLY -> e.date.plusMonths(n)
        Repeat.YEARLY -> e.date.plusYears(n)
    }

    private val order = compareBy<Happening>({ it.start }, { it.event.time ?: LocalTime.MIN }, { it.event.title.lowercase() })

    /** Every time an event touches the days [from]..[to], in order. */
    fun between(events: List<Event>, from: LocalDate, to: LocalDate): List<Happening> = events.flatMap { e ->
        val length = ChronoUnit.DAYS.between(e.date, e.end)
        val reach = from.minusDays(length) // a start this early still touches [from]
        val first = when (e.repeat) {
            Repeat.NONE -> 0
            Repeat.WEEKLY -> ChronoUnit.WEEKS.between(e.date, reach)
            Repeat.MONTHLY -> ChronoUnit.MONTHS.between(e.date, reach)
            Repeat.YEARLY -> ChronoUnit.YEARS.between(e.date, reach)
        }.coerceAtLeast(0)
        generateSequence(first) { if (e.repeat == Repeat.NONE) null else it + 1 }
            .map { start(e, it) }
            .takeWhile { it <= to }
            .map { Happening(e, it, it.plusDays(length)) }
            .filter { it.end >= from }
            .toList()
    }.sortedWith(order)

    /**
     * The agenda: every event from today on. A repeating one shows its next times only
     * (4 weeks, 3 months or 1 year), so it doesn't bury the others.
     */
    fun agenda(events: List<Event>, today: LocalDate): List<Happening> = events.flatMap { e ->
        val (span, times) = when (e.repeat) {
            Repeat.NONE -> return@flatMap listOf(Happening(e, e.date, e.end)).filter { it.end >= today }
            Repeat.WEEKLY -> 5L to 4
            Repeat.MONTHLY -> 18L to 3
            Repeat.YEARLY -> 106L to 1
        }
        between(listOf(e), today, maxOf(today, e.date).plusWeeks(span)).take(times)
    }.sortedWith(order)

    /** The days a month page shows: whole weeks, Sunday first. */
    fun page(month: YearMonth): List<LocalDate> {
        val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        val last = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
        return (0..ChronoUnit.DAYS.between(first, last)).map(first::plusDays)
    }

    fun countdown(start: LocalDate, today: LocalDate): String = when (val n = ChronoUnit.DAYS.between(today, start)) {
        in Long.MIN_VALUE..-1L -> "Now"
        0L -> "Today"
        1L -> "Tomorrow"
        else -> "$n days"
    }
}
