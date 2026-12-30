package com.example.approw

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.example.approw.allapps.AllAppsWidget
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The home screen widget: up to 5 rows of up to 6 apps. Tap an icon to open the app.
 * Each widget has its own setup (see ConfigActivity), so you can place several.
 */
class AppRowWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle?) {
        // The widget was resized: "Auto" icons grow or shrink to fit.
        update(context, manager, id)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { Store.delete(context, it) }
    }

    companion object {
        /** Total icon pixels per widget, so the picture stays under Android's widget size limit. */
        private const val PIXEL_BUDGET = 2_000_000

        fun ids(ctx: Context): IntArray = try {
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, AppRowWidget::class.java))
        } catch (e: Exception) {
            IntArray(0)
        }

        fun updateAll(ctx: Context) {
            val manager = AppWidgetManager.getInstance(ctx) ?: return
            ids(ctx).forEach { update(ctx, manager, it) }
        }

        fun update(ctx: Context, manager: AppWidgetManager, id: Int) {
            try {
                manager.updateAppWidget(id, views(ctx, id))
            } catch (e: Exception) {
                // No widget host, or the launcher refused the update.
            }
        }

        fun configIntent(ctx: Context, id: Int): PendingIntent = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, ConfigActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .setData(Uri.parse("approw://widget/$id"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun views(ctx: Context, id: Int): RemoteViews {
            val cfg = Store.load(ctx, id)
            val v = RemoteViews(ctx.packageName, R.layout.widget_row)

            // Background colour and see-through level.
            v.setInt(R.id.w_bg, "setColorFilter", cfg.color or (0xFF shl 24))
            v.setInt(R.id.w_bg, "setImageAlpha", (cfg.opacity * 255 / 100).coerceIn(0, 255))

            if (cfg.isEmpty) {
                v.setViewVisibility(R.id.w_rows, View.GONE)
                v.setViewVisibility(R.id.w_empty, View.VISIBLE)
                v.setOnClickPendingIntent(R.id.w_root, configIntent(ctx, id))
                return v
            }
            v.setViewVisibility(R.id.w_rows, View.VISIBLE)
            v.setViewVisibility(R.id.w_empty, View.GONE)

            val size = Sizing.widgetSize(ctx, id, cfg.rows.size)
            val density = ctx.resources.displayMetrics.density
            val iconCount = cfg.rows.sumOf { it.apps.size }.coerceAtLeast(1)
            val maxPx = sqrt(PIXEL_BUDGET.toDouble() / iconCount).toInt()

            for (r in 0 until MAX_ROWS) {
                val row = cfg.rows.getOrNull(r)
                v.setViewVisibility(Ids.rows[r], if (row != null) View.VISIBLE else View.GONE)
                if (r > 0) {
                    v.setViewVisibility(Ids.dividers[r], if (row != null && cfg.dividers) View.VISIBLE else View.GONE)
                }
                if (row == null) continue

                val dp = Sizing.iconDp(cfg, row, size)
                val px = min((dp * density).toInt(), maxPx).coerceAtLeast(8)
                for (s in 0 until MAX_APPS) {
                    val slot = Ids.slots[r][s]
                    val key = row.apps.getOrNull(s)
                    val icon = key?.let { Apps.icon(ctx, it) }
                    if (key == null || icon == null) {
                        // Grid: keep the empty column so icons line up. Spread: let the others share the space.
                        v.setViewVisibility(slot, if (cfg.grid || key != null) View.INVISIBLE else View.GONE)
                        continue
                    }
                    v.setViewVisibility(slot, View.VISIBLE)
                    val bmp = Apps.bitmap(icon, px)
                    // Tell Android how big to show it, even when the picture has fewer pixels.
                    bmp.density = (px * 160f / dp).toInt().coerceAtLeast(1)
                    v.setImageViewBitmap(Ids.icons[r][s], bmp)
                    if (Build.VERSION.SDK_INT >= 31) {
                        v.setViewLayoutWidth(Ids.icons[r][s], dp.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
                        v.setViewLayoutHeight(Ids.icons[r][s], dp.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
                    }
                    val label = Ids.labels[r][s]
                    if (cfg.labels) {
                        v.setViewVisibility(label, View.VISIBLE)
                        v.setTextViewText(label, Apps.label(ctx, key) ?: "")
                        v.setTextColor(label, labelColor(cfg))
                    } else {
                        v.setViewVisibility(label, View.GONE)
                    }
                    Apps.launchIntent(key)?.let { launch ->
                        v.setOnClickPendingIntent(
                            slot,
                            PendingIntent.getActivity(
                                ctx, id * 64 + r * MAX_APPS + s, launch,
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            ),
                        )
                    }
                }
            }
            return v
        }

        /** Dark text on a light, solid background; white text otherwise. */
        fun labelColor(cfg: WidgetCfg): Int {
            val c = cfg.color
            val lum = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255
            return if (lum > 0.6 && cfg.opacity > 50) 0xFF202020.toInt() else Color.WHITE
        }
    }
}

/** Redraws the widgets after App Row itself is updated. */
class PackageWatcher : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        AppRowWidget.updateAll(context)
        AllAppsWidget.updateAll(context)
    }
}
