package com.example.approw.allapps

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.approw.R

/** One button on the home screen, the size of an app icon, that opens the all apps screen. */
class AllAppsWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }

    companion object {
        fun updateAll(ctx: Context) {
            try {
                AppWidgetManager.getInstance(ctx)
                    .updateAppWidget(ComponentName(ctx, AllAppsWidget::class.java), views(ctx))
            } catch (e: Exception) {
                // No widget host, or the launcher refused the update.
            }
        }

        fun views(ctx: Context): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_all_apps).apply {
            setOnClickPendingIntent(
                R.id.aa_root,
                PendingIntent.getActivity(
                    ctx, 0,
                    Intent(ctx, AllAppsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
    }
}
