package com.example.dashcam

import android.Manifest
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

/**
 * Home screen widget: pick Road (back camera) or Face (front camera), then Start. Recording
 * starts in the background, without opening the app (Android allows camera and microphone use
 * when the recording is started from a widget). Tap again to stop.
 */
class DashcamWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_PICK && !RecorderService.state.value.recording) {
            val mode = intent.getStringExtra(EXTRA_PICK)?.let { runCatching { CameraMode.valueOf(it) }.getOrNull() } ?: return
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, mode.name).apply()
            updateAll(context)
        }
    }

    companion object {
        private const val ACTION_PICK = "com.example.dashcam.WIDGET_PICK"
        private const val EXTRA_PICK = "pick"
        private const val PREFS = "widget"
        private const val KEY_MODE = "mode"

        /** The widget's own camera choice: Road or Face. */
        private fun mode(ctx: Context): CameraMode =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null)
                ?.let { runCatching { CameraMode.valueOf(it) }.getOrNull() }
                ?.takeIf { it != CameraMode.DUAL }
                ?: CameraMode.BACK

        /** Redraws every Dashcam widget (after recording starts or stops). */
        fun updateAll(ctx: Context) {
            try {
                val manager = AppWidgetManager.getInstance(ctx) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(ctx, DashcamWidget::class.java))
                if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(ctx))
            } catch (e: Exception) {
                // No widget host on this phone.
            }
        }

        private fun views(ctx: Context): RemoteViews {
            val recording = RecorderService.state.value.recording
            val mode = mode(ctx)
            val v = RemoteViews(ctx.packageName, R.layout.widget_dashcam)

            v.setTextViewText(R.id.w_status, if (recording) "● Recording" else "Ready")
            listOf(R.id.w_back to CameraMode.BACK, R.id.w_front to CameraMode.FRONT).forEach { (id, m) ->
                v.setInt(id, "setBackgroundResource", if (m == mode) R.drawable.widget_chip_on else R.drawable.widget_chip_off)
                v.setOnClickPendingIntent(
                    id,
                    PendingIntent.getBroadcast(
                        ctx, m.ordinal,
                        Intent(ctx, DashcamWidget::class.java).setAction(ACTION_PICK).putExtra(EXTRA_PICK, m.name),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }

            val canFilm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            val button = when {
                recording -> PendingIntent.getService(
                    ctx, 10,
                    Intent(ctx, RecorderService::class.java).setAction(RecorderService.ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                canFilm -> PendingIntent.getForegroundService(
                    ctx, 11,
                    Intent(ctx, RecorderService::class.java)
                        .setAction(RecorderService.ACTION_START)
                        .putExtra(RecorderService.EXTRA_MODE, mode.name),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                // Camera not allowed yet: open the app, which asks for it.
                else -> PendingIntent.getActivity(
                    ctx, 12,
                    Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            v.setTextViewText(R.id.w_button, if (recording) "■  Stop" else "●  Start")
            v.setInt(R.id.w_button, "setBackgroundResource", if (recording) R.drawable.widget_stop else R.drawable.widget_start)
            v.setOnClickPendingIntent(R.id.w_button, button)
            return v
        }
    }
}
