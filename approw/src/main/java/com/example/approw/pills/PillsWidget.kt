package com.example.approw.pills

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.widget.RemoteViews
import com.example.approw.R
import java.time.LocalDate
import java.time.LocalDateTime

/** One row: every pill with its next time. When one is due, tap it to say it's taken, or tap Zz to snooze. */
class PillsWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
        Pills.update(ctx)
        FetchJob.keepGoing(ctx)
    }

    companion object {
        fun draw(ctx: Context, items: List<Pills.Item>, ms: Long) {
            val manager = AppWidgetManager.getInstance(ctx)
            val me = ComponentName(ctx, PillsWidget::class.java)
            if (manager.getAppWidgetIds(me).isNotEmpty()) manager.updateAppWidget(me, views(ctx, items, ms))
        }

        fun views(ctx: Context, items: List<Pills.Item>, ms: Long): RemoteViews {
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, PillsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val v = RemoteViews(ctx.packageName, R.layout.pills_row)
            v.setOnClickPendingIntent(R.id.widget, open)
            v.removeAllViews(R.id.cells)
            v.setViewVisibility(R.id.cells, if (items.isEmpty()) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.message, if (items.isEmpty()) View.VISIBLE else View.GONE)
            if (items.isEmpty()) v.setTextViewText(R.id.message, Pills.problem(ctx) ?: "Tell Claude your pills")
            items.forEach { item ->
                val (med, s) = item
                val ringing = s.due && !s.quiet(ms)
                val c = RemoteViews(ctx.packageName, R.layout.pills_cell)
                c.setTextViewText(R.id.name, med.short)
                c.setTextViewText(R.id.status, status(ctx, item, ms))
                c.setTextColor(R.id.name, if (ringing) 0xFF1B1B1B.toInt() else 0xFFF1F1F6.toInt())
                c.setTextColor(R.id.status, if (ringing) 0xFFA3270D.toInt() else 0xFFC3C3C8.toInt())
                c.setInt(R.id.cell, "setBackgroundResource", if (ringing) R.drawable.pill_cell_due else 0)
                c.setImageViewBitmap(R.id.icon, pill(med.color, 64))
                c.setOnClickPendingIntent(R.id.cell, if (ringing) Pills.press(ctx, PillReceiver.TAKE, listOf(item)) else open)
                if (ringing) c.setContentDescription(R.id.cell, "${med.name}, tap when taken")
                v.addView(R.id.cells, c)
            }
            val ringing = items.filter { it.state.due && !it.state.quiet(ms) }
            v.setViewVisibility(R.id.snooze, if (ringing.isEmpty()) View.GONE else View.VISIBLE)
            if (ringing.isNotEmpty()) v.setOnClickPendingIntent(R.id.snooze, Pills.press(ctx, PillReceiver.SNOOZE, ringing))
            return v
        }

        private fun status(ctx: Context, item: Pills.Item, ms: Long): String {
            val (med, s) = item
            val next = Logic.next(med.times, LocalDateTime.now())
            val taken = s.takenAt
            return when {
                s.due && s.quiet(ms) -> "Zz " + Pills.clock(ctx, s.snoozed, short = true)
                s.due -> if (med.pills > 1) "Take ${med.pills}" else "Take"
                taken != null && taken.toLocalDate() == LocalDate.now() && next.toLocalDate() > LocalDate.now() ->
                    "✓ " + Pills.clock(ctx, taken.toLocalTime(), short = true)
                else -> Pills.clock(ctx, next.toLocalTime())
            }
        }

        /** A capsule: one half in the pill's color, the other white. */
        fun pill(color: Int, px: Int): Bitmap {
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val f = px / 24f
            c.scale(f, f)
            c.rotate(45f, 12f, 12f)
            val body = RectF(7f, 1f, 17f, 23f)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = 0xFFFFFFFF.toInt()
            c.drawRoundRect(body, 5f, 5f, p)
            c.save()
            c.clipRect(7f, 0f, 17f, 12f)
            p.color = color
            c.drawPath(Path().apply { addRoundRect(body, 5f, 5f, Path.Direction.CW) }, p)
            c.restore()
            p.style = Paint.Style.STROKE
            p.strokeWidth = 0.7f
            p.color = 0xFF777777.toInt()
            c.drawRoundRect(body, 5f, 5f, p)
            return b
        }
    }
}
