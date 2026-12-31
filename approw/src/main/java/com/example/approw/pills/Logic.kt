package com.example.approw.pills

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.LocalTime

const val MINUTE = 60_000L
const val RING_EVERY = 10 * MINUTE
const val SNOOZE = 30 * MINUTE
const val LOW_DAYS = 7

/** A refill (`add`) or a fresh count (`set`) Eddy told Claude. The phone uses each one once. */
data class Change(val id: String, val set: Int?, val add: Int?)

/** One medication as Claude wrote it. [pills] is how many to take each time. */
data class Med(
    val id: String,
    val name: String,
    val short: String,
    val color: Int,
    val pills: Int,
    val times: List<LocalTime>,
    val changes: List<Change> = emptyList(),
)

/**
 * What the phone knows about one medication. A dose is named by the wall clock time it was due
 * (not by an instant), so a time zone or daylight saving change never asks for the same dose twice.
 */
data class State(
    val left: Int? = null,
    /** The last dose that was taken or skipped. */
    val done: LocalDateTime,
    /** The last dose that came due. */
    val seen: LocalDateTime,
    /** When to ring next for the due dose, and until when it is snoozed (epoch ms). */
    val ring: Long = 0,
    val snoozed: Long = 0,
    val missed: LocalDateTime? = null,
    val takenAt: LocalDateTime? = null,
    /** For Undo: the dose handled before the last one, and how many pills the last one used. */
    val undoTo: LocalDateTime? = null,
    val undoPills: Int = 0,
    val used: Set<String> = emptySet(),
    val times: List<LocalTime> = emptyList(),
) {
    val due get() = seen > done
    fun quiet(now: Long) = snoozed > now
    val canUndo get() = undoTo != null && !due
}

object Logic {
    private val COLORS = mapOf(
        "red" to 0xFFE5392F, "blue" to 0xFF3D8BFF, "pink" to 0xFFFF7EB6, "yellow" to 0xFFFFD23F,
        "orange" to 0xFFFF9F43, "green" to 0xFF43B86A, "purple" to 0xFF9B6BFF, "white" to 0xFFFFFFFF,
    )

    /** Throws when it isn't a real list, so a broken file never replaces a good one. */
    fun parse(json: String): List<Med> {
        val list = JSONObject(json).getJSONArray("medications").objects().map { m ->
            val name = m.getString("name").trim()
            require(name.isNotEmpty())
            Med(
                id = m.getString("id"),
                name = name,
                short = m.optString("short").trim().ifEmpty { name },
                color = requireNotNull(COLORS[m.getString("color")]) { "Unknown color" }.toInt(),
                pills = m.getInt("pills").also { require(it > 0) },
                times = m.getJSONArray("times").strings().map(LocalTime::parse).distinct().sorted()
                    .also { require(it.isNotEmpty()) },
                changes = m.optJSONArray("changes")?.objects().orEmpty().map { c ->
                    val set = if (c.has("set")) c.getInt("set") else null
                    val add = if (c.has("add")) c.getInt("add") else null
                    require((set == null) != (add == null) && (set ?: 0) >= 0)
                    Change(c.getString("id"), set, add)
                },
            )
        }
        require(list.map { it.id }.toSet().size == list.size) { "Two medications with one id" }
        return list
    }

    /** The newest dose time that has come, never later than [now]. */
    fun last(times: List<LocalTime>, now: LocalDateTime): LocalDateTime =
        listOf(now.toLocalDate(), now.toLocalDate().minusDays(1))
            .flatMap { d -> times.map(d::atTime) }.filter { it <= now }.max()

    fun next(times: List<LocalTime>, now: LocalDateTime): LocalDateTime =
        listOf(now.toLocalDate(), now.toLocalDate().plusDays(1))
            .flatMap { d -> times.map(d::atTime) }.filter { it > now }.min()

    /** Applies what Claude changed: a new medication never rings for a dose from before it was added. */
    fun sync(med: Med, old: State?, now: LocalDateTime): State {
        val latest = last(med.times, now)
        var s = when {
            old == null -> State(done = latest, seen = latest, times = med.times)
            old.times == med.times -> old
            // Still waiting for a dose whose time did not change: keep asking for it.
            old.due && old.seen == latest -> old.copy(times = med.times)
            else -> {
                val from = maxOf(latest, old.done)
                old.copy(times = med.times, done = from, seen = from, snoozed = 0, missed = null, undoTo = null)
            }
        }
        for (c in med.changes) if (c.id !in s.used) {
            s = s.copy(left = c.set ?: ((s.left ?: 0) + (c.add ?: 0)), used = s.used + c.id)
        }
        return s
    }

    data class Tick(val states: Map<String, State>, val ring: Boolean)

    /** Moves time forward: new doses come due, and due ones ring every 10 minutes unless snoozed. */
    fun tick(meds: List<Med>, states: Map<String, State>, now: LocalDateTime, ms: Long): Tick {
        var out = meds.associate { m ->
            var s = states.getValue(m.id)
            val latest = last(m.times, now)
            if (latest > s.seen && latest > s.done) {
                s = s.copy(seen = latest, missed = if (s.due) s.seen else null, ring = ms, snoozed = 0, undoTo = null)
            }
            // The phone's clock may have been moved back: never wait longer than one snooze.
            if (s.ring > ms + SNOOZE) s = s.copy(ring = ms)
            if (s.snoozed > ms + SNOOZE) s = s.copy(snoozed = 0)
            m.id to s
        }
        val ring = out.values.any { it.due && !it.quiet(ms) && it.ring <= ms }
        // Everything that is due rings together from here on.
        if (ring) out = out.mapValues { (_, s) -> if (s.due && !s.quiet(ms)) s.copy(ring = ms + RING_EVERY) else s }
        return Tick(out, ring)
    }

    /** [dose] is the dose the button was drawn for: a second tap or an old button changes nothing. */
    fun take(med: Med, s: State, dose: LocalDateTime, now: LocalDateTime, skip: Boolean = false): State {
        if (!s.due || s.seen != dose) return s
        val used = if (skip) 0 else minOf(med.pills, s.left ?: 0)
        return s.copy(
            left = s.left?.minus(used), done = dose, snoozed = 0, missed = null,
            takenAt = if (skip) null else now, undoTo = s.done, undoPills = used,
        )
    }

    fun undo(s: State, ms: Long): State = if (!s.canUndo) s else s.copy(
        left = s.left?.plus(s.undoPills), done = requireNotNull(s.undoTo), undoTo = null, takenAt = null,
        ring = ms + RING_EVERY,
    )

    fun snooze(s: State, dose: LocalDateTime, ms: Long): State =
        if (!s.due || s.seen != dose) s else s.copy(snoozed = ms + SNOOZE, ring = ms + SNOOZE)

    fun daysLeft(med: Med, s: State): Int? = s.left?.div(med.pills * med.times.size)

    fun list(items: List<String>): String =
        if (items.size < 2) items.joinToString() else items.dropLast(1).joinToString() + " and " + items.last()

    fun pills(n: Int) = if (n == 1) "1 pill" else "$n pills"

    // ------------------------------------------------ Saved on the phone

    fun write(states: Map<String, State>): String = JSONObject().apply {
        states.forEach { (id, s) ->
            put(id, JSONObject().apply {
                putOpt("left", s.left)
                put("done", s.done.toString())
                put("seen", s.seen.toString())
                put("ring", s.ring)
                put("snoozed", s.snoozed)
                putOpt("missed", s.missed?.toString())
                putOpt("takenAt", s.takenAt?.toString())
                putOpt("undoTo", s.undoTo?.toString())
                put("undoPills", s.undoPills)
                put("used", JSONArray(s.used.toList()))
                put("times", JSONArray(s.times.map { it.toString() }))
            })
        }
    }.toString()

    fun read(json: String): Map<String, State> {
        val all = JSONObject(json)
        return all.keys().asSequence().associateWith { id ->
            val o = all.getJSONObject(id)
            fun time(k: String) = if (o.has(k)) LocalDateTime.parse(o.getString(k)) else null
            State(
                left = if (o.has("left")) o.getInt("left") else null,
                done = requireNotNull(time("done")),
                seen = requireNotNull(time("seen")),
                ring = o.getLong("ring"),
                snoozed = o.getLong("snoozed"),
                missed = time("missed"),
                takenAt = time("takenAt"),
                undoTo = time("undoTo"),
                undoPills = o.getInt("undoPills"),
                used = o.getJSONArray("used").strings().toSet(),
                times = o.getJSONArray("times").strings().map(LocalTime::parse),
            )
        }
    }

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
    private fun JSONArray.strings() = (0 until length()).map(::getString)
}
