package com.example.approw.calendar

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.example.approw.R
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Gives the agenda widget its rows. */
class AgendaService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = AgendaRows(applicationContext)
}

internal class AgendaRows(private val ctx: Context) : RemoteViewsService.RemoteViewsFactory {
    private var today = LocalDate.now()
    private var rows = emptyList<Happening>()

    override fun onDataSetChanged() {
        today = LocalDate.now()
        rows = Events.agenda(CalendarStore.events(ctx), today)
    }

    override fun getCount() = rows.size

    override fun getViewAt(i: Int): RemoteViews? {
        val h = rows.getOrNull(i) ?: return null // the list changed meanwhile
        val month = YearMonth.from(h.start)
        return RemoteViews(ctx.packageName, R.layout.cal_agenda_row).apply {
            val newMonth = i == 0 || YearMonth.from(rows[i - 1].start) != month
            setViewVisibility(R.id.cal_month, if (newMonth) View.VISIBLE else View.GONE)
            setTextViewText(R.id.cal_month, month.format(CalendarWidgets.MONTH))
            setInt(R.id.cal_date, "setBackgroundResource", CalendarWidgets.chip(h.event.kind))
            setTextViewText(R.id.cal_weekday, CalendarWidgets.weekday(h.start))
            setTextViewText(R.id.cal_number, h.start.dayOfMonth.toString())
            setTextViewText(R.id.cal_name, h.event.title)
            setTextViewText(R.id.cal_when, details(h))
            setTextViewText(R.id.cal_left, Events.countdown(h.start, today))
        }
    }

    private fun details(h: Happening): String {
        val e = h.event
        val clock = DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(ctx)) "H:mm" else "h:mm a", Locale.ENGLISH)
        fun LocalTime.show() = format(clock)
        val time = when {
            e.time == null -> "All day"
            e.until == null -> e.time.show()
            else -> "${e.time.show()} to ${e.until.show()}"
        }
        val last = if (h.end > h.start) "until ${h.end.format(DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH))}" else ""
        return listOf(time, last, e.note).filter { it.isNotEmpty() }.joinToString(", ")
    }

    override fun onCreate() = Unit
    override fun onDestroy() = Unit
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 1
    override fun getItemId(i: Int) = i.toLong()
    override fun hasStableIds() = false
}
