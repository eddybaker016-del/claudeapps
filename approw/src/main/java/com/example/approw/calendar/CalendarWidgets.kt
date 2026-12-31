package com.example.approw.calendar

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.example.approw.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** What the month and the agenda share: both only show events, nothing can be typed or set. */
abstract class CalendarWidget : AppWidgetProvider() {
    abstract fun views(ctx: Context, manager: AppWidgetManager, id: Int): RemoteViews

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        CalendarJob.keepGoing(context)
        ids.forEach { draw(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        draw(context, manager, id)

    override fun onDisabled(context: Context) {
        if (!CalendarWidgets.any(context)) CalendarJob.stop(context)
    }

    fun draw(ctx: Context, manager: AppWidgetManager, id: Int) {
        try {
            manager.updateAppWidget(id, views(ctx, manager, id))
        } catch (e: Exception) {
            // The launcher refused the update; the next one tries again.
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        when (intent.action) {
            CalendarWidgets.MOVE -> {
                val today = LocalDate.now()
                val by = intent.getIntExtra("by", 0)
                val month = if (by == 0) YearMonth.from(today) else CalendarStore.month(context, id, today).plusMonths(by.toLong())
                CalendarStore.setMonth(context, id, today, month)
                if (by == 0) CalendarJob.now(context) // tapping the title also looks for new events
                draw(context, AppWidgetManager.getInstance(context), id)
            }
            else -> super.onReceive(context, intent)
        }
    }

    protected fun move(ctx: Context, id: Int, by: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0,
        Intent(ctx, javaClass).setAction(CalendarWidgets.MOVE).setData(Uri.parse("calendar:$id/$by"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra("by", by),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** A full month with the events written in their days. */
class MonthWidget : CalendarWidget() {

    override fun onDeleted(context: Context, ids: IntArray) = CalendarStore.forget(context, ids)

    override fun views(ctx: Context, manager: AppWidgetManager, id: Int): RemoteViews {
        val today = LocalDate.now()
        val month = CalendarStore.month(ctx, id, today)
        val days = Events.page(month)
        val events = Events.between(CalendarStore.events(ctx), days.first(), days.last())
        val problem = CalendarStore.problem(ctx)
        val fit = fit(manager.getAppWidgetOptions(id), days.size / 7, problem != null)

        return RemoteViews(ctx.packageName, R.layout.cal_month).apply {
            setTextViewText(R.id.cal_title, month.format(CalendarWidgets.MONTH))
            setOnClickPendingIntent(R.id.cal_title, move(ctx, id, 0))
            setOnClickPendingIntent(R.id.cal_prev, move(ctx, id, -1))
            setOnClickPendingIntent(R.id.cal_next, move(ctx, id, 1))
            setTextViewText(R.id.cal_problem, problem)
            setViewVisibility(R.id.cal_problem, if (problem == null) View.GONE else View.VISIBLE)
            removeAllViews(R.id.cal_weeks)
            days.chunked(7).forEach { week ->
                val row = RemoteViews(ctx.packageName, R.layout.cal_week)
                week.forEach { day ->
                    row.addView(R.id.cal_week, day(ctx, day, month, today, events.filter { day in it.start..it.end }, fit))
                }
                addView(R.id.cal_weeks, row)
            }
        }
    }

    private fun day(ctx: Context, day: LocalDate, month: YearMonth, today: LocalDate, events: List<Happening>, fit: Fit) =
        RemoteViews(ctx.packageName, if (fit.small) R.layout.cal_day_small else R.layout.cal_day).apply {
            val inMonth = YearMonth.from(day) == month
            val weekend = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
            if (inMonth) {
                val back = when {
                    events.isNotEmpty() -> CalendarWidgets.square(events[0].event.kind)
                    day == today -> R.color.cal_today
                    weekend -> R.color.cal_weekend
                    else -> R.color.cal_day
                }
                setInt(R.id.cal_cell, "setBackgroundColor", ctx.getColor(back))
                // Today stays green behind its number when the square has an event's colour.
                if (day == today && events.isNotEmpty()) setInt(R.id.cal_number, "setBackgroundColor", ctx.getColor(R.color.cal_today))
            }
            val shown = minOf(events.size, fit.lines)
            // The ones that don't fit are counted next to the day number.
            val more = if (events.size > shown && shown > 0) " +${events.size - shown}" else ""
            setTextViewText(R.id.cal_number, "${day.dayOfMonth}$more")
            setTextColor(R.id.cal_number, ctx.getColor(if (inMonth) R.color.cal_text else R.color.cal_faint))
            if (shown == 0 && events.isNotEmpty() && !inMonth) {
                // Too low for names: the day number takes the event's colour.
                setInt(R.id.cal_number, "setBackgroundResource", CalendarWidgets.chip(events[0].event.kind))
                setTextColor(R.id.cal_number, ctx.getColor(R.color.cal_on_color))
            }
            for (i in 0 until shown) {
                setTextViewText(LINES[i], events[i].event.title)
                // The first event already colours the whole square, so its name goes straight on it.
                if (i == 0 && inMonth) setTextColor(LINES[i], ctx.getColor(R.color.cal_text))
                else setInt(LINES[i], "setBackgroundResource", CalendarWidgets.chip(events[i].event.kind))
                setViewVisibility(LINES[i], View.VISIBLE)
            }
        }

    private fun fit(size: Bundle, weeks: Int, problem: Boolean): Fit {
        val height = size.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 215
        return fit(height, weeks, problem)
    }

    /** How a day looks: small print or not, and how many events can be named under its number. */
    internal data class Fit(val small: Boolean, val lines: Int)

    companion object {
        private val LINES = intArrayOf(R.id.cal_e0, R.id.cal_e1, R.id.cal_e2, R.id.cal_e3)

        /** Heights from cal_month.xml (58 around the weeks), cal_day.xml (21 + 16 a line) and cal_day_small.xml (14 + 12 a line). */
        internal fun fit(heightDp: Int, weeks: Int, problem: Boolean): Fit {
            val week = (heightDp - 58 - if (problem) 16 else 0) / weeks
            return if (week >= 53) Fit(false, ((week - 21) / 16).coerceAtMost(4))
            else Fit(true, ((week - 14) / 12).coerceIn(0, 3))
        }
    }
}

/** Every event from today on, in a list that scrolls. */
class AgendaWidget : CalendarWidget() {
    override fun views(ctx: Context, manager: AppWidgetManager, id: Int): RemoteViews =
        RemoteViews(ctx.packageName, R.layout.cal_agenda).apply {
            setTextViewText(R.id.cal_empty, CalendarStore.problem(ctx) ?: "No events yet. Tell Claude one.")
            setOnClickPendingIntent(R.id.cal_title, move(ctx, id, 0))
            setRemoteAdapter(R.id.cal_list, Intent(ctx, AgendaService::class.java))
            setEmptyView(R.id.cal_list, R.id.cal_empty)
        }.also { manager.notifyAppWidgetViewDataChanged(id, R.id.cal_list) }
}

object CalendarWidgets {
    const val MOVE = "com.example.approw.calendar.MOVE"
    val MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

    private val all = listOf(MonthWidget(), AgendaWidget())

    private fun ids(ctx: Context, w: CalendarWidget) =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, w.javaClass))

    fun any(ctx: Context) = all.any { ids(ctx, it).isNotEmpty() }

    fun updateAll(ctx: Context) = all.forEach { w ->
        ids(ctx, w).forEach { w.draw(ctx, AppWidgetManager.getInstance(ctx), it) }
    }

    fun chip(kind: Kind) = when (kind) {
        Kind.APPOINTMENT -> R.drawable.cal_chip_appointment
        Kind.BIRTHDAY -> R.drawable.cal_chip_birthday
        Kind.BILL -> R.drawable.cal_chip_bill
        Kind.OTHER -> R.drawable.cal_chip_other
    }

    fun square(kind: Kind) = when (kind) {
        Kind.APPOINTMENT -> R.color.cal_day_appointment
        Kind.BIRTHDAY -> R.color.cal_day_birthday
        Kind.BILL -> R.color.cal_day_bill
        Kind.OTHER -> R.color.cal_day_other
    }

    fun weekday(d: LocalDate): String = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
}
