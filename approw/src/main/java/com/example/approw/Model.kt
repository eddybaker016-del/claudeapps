package com.example.approw

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min
import kotlin.math.roundToInt

const val MAX_ROWS = 5
const val MAX_APPS = 6
const val MIN_ICON_DP = 24
const val MAX_ICON_DP = 160

/** One row of the widget: up to 6 apps, and how big their icons are (0 = as big as fits). */
data class RowCfg(
    val apps: List<String> = emptyList(), // "package/activity"
    val sizeDp: Int = 0,
)

/** Everything one widget on the home screen remembers. */
data class WidgetCfg(
    val rows: List<RowCfg> = listOf(RowCfg()),
    val labels: Boolean = false,
    val dividers: Boolean = true,
    /** true: icons line up in 6 columns. false: the row's icons spread out over the whole width. */
    val grid: Boolean = false,
    val color: Int = DEFAULT_COLOR,
    val opacity: Int = 95, // percent
) {
    val isEmpty get() = rows.all { it.apps.isEmpty() }

    fun toJson(): String = JSONObject()
        .put("rows", JSONArray().apply {
            rows.forEach { r -> put(JSONObject().put("apps", JSONArray(r.apps)).put("size", r.sizeDp)) }
        })
        .put("labels", labels)
        .put("dividers", dividers)
        .put("grid", grid)
        .put("color", color)
        .put("opacity", opacity)
        .toString()

    companion object {
        const val DEFAULT_COLOR = 0xFF1C2A44.toInt()

        fun fromJson(s: String): WidgetCfg = try {
            val j = JSONObject(s)
            val rowsJ = j.optJSONArray("rows") ?: JSONArray()
            val rows = (0 until min(rowsJ.length(), MAX_ROWS)).map { i ->
                val r = rowsJ.getJSONObject(i)
                val a = r.optJSONArray("apps") ?: JSONArray()
                RowCfg(
                    apps = (0 until min(a.length(), MAX_APPS)).map { a.getString(it) },
                    sizeDp = r.optInt("size", 0),
                )
            }.ifEmpty { listOf(RowCfg()) }
            WidgetCfg(
                rows = rows,
                labels = j.optBoolean("labels", false),
                dividers = j.optBoolean("dividers", true),
                grid = j.optBoolean("grid", false),
                color = j.optInt("color", DEFAULT_COLOR),
                opacity = j.optInt("opacity", 95).coerceIn(0, 100),
            )
        } catch (e: Exception) {
            WidgetCfg()
        }
    }
}

/** Saves each widget's setup on the phone, by widget id. */
object Store {
    private const val PREFS = "widgets"

    fun load(ctx: Context, id: Int): WidgetCfg =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("w$id", null)
            ?.let { WidgetCfg.fromJson(it) } ?: WidgetCfg()

    fun save(ctx: Context, id: Int, cfg: WidgetCfg) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("w$id", cfg.toJson()).apply()
    }

    fun delete(ctx: Context, id: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("w$id").apply()
    }
}

/** An app from the phone's app screen. */
data class AppEntry(val key: String, val label: String, val component: ComponentName)

object Apps {
    fun component(key: String): ComponentName? = ComponentName.unflattenFromString(key)

    /** Every app that has an icon on the app screen, sorted by name. */
    fun all(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map {
                val cn = ComponentName(it.activityInfo.packageName, it.activityInfo.name)
                AppEntry(cn.flattenToString(), it.loadLabel(pm).toString(), cn)
            }
            .distinctBy { it.key }
            .sortedBy { it.label.lowercase() }
    }

    fun label(ctx: Context, key: String): String? {
        val cn = component(key) ?: return null
        return try {
            ctx.packageManager.getActivityInfo(cn, 0).loadLabel(ctx.packageManager).toString()
        } catch (e: Exception) {
            null
        }
    }

    fun icon(ctx: Context, key: String): Drawable? {
        val cn = component(key) ?: return null
        return try {
            ctx.packageManager.getActivityIcon(cn)
        } catch (e: Exception) {
            null
        }
    }

    fun launchIntent(key: String): Intent? {
        val cn = component(key) ?: return null
        return Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(cn)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    fun bitmap(d: Drawable, px: Int): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, px, px)
        d.draw(Canvas(b))
        return b
    }
}

/** The widget's size on the home screen, in dp. */
data class WidgetSize(val widthDp: Int, val heightDp: Int, val known: Boolean)

object Sizing {
    private const val PAD = 12 // widget padding, both sides together
    private const val LABEL = 18 // label line height and gap

    fun widgetSize(ctx: Context, id: Int, rows: Int): WidgetSize {
        val o = try {
            AppWidgetManager.getInstance(ctx).getAppWidgetOptions(id)
        } catch (e: Exception) {
            null
        }
        // In portrait, the width is the smaller one Android reports and the height the bigger one.
        val w = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        val h = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        return if (w > 0 && h > 0) WidgetSize(w, h, true) else WidgetSize(320, 80 * rows.coerceAtLeast(1), false)
    }

    /** The biggest icon that fits in one slot of this row. */
    fun fitDp(cfg: WidgetCfg, row: RowCfg, size: WidgetSize): Int {
        val visibleRows = cfg.rows.size.coerceAtLeast(1)
        val cols = if (cfg.grid) MAX_APPS else row.apps.size.coerceAtLeast(1)
        val slotW = (size.widthDp - PAD) / cols - 6
        val rowH = (size.heightDp - PAD) / visibleRows - (if (cfg.labels) LABEL else 0) - 6
        return min(slotW, rowH).coerceIn(MIN_ICON_DP / 2, MAX_ICON_DP)
    }

    /** The icon size actually shown: the chosen size, made smaller only if it doesn't fit. */
    fun iconDp(cfg: WidgetCfg, row: RowCfg, size: WidgetSize): Int {
        val fit = fitDp(cfg, row, size)
        return if (row.sizeDp <= 0) fit else min(row.sizeDp, fit)
    }

    fun dpToPx(ctx: Context, dp: Int): Int = (dp * ctx.resources.displayMetrics.density).roundToInt()
}
