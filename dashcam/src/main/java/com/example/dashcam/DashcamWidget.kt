package com.example.dashcam

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews

/**
 * Home screen widget: the left button opens the clips, the arrows switch between Road (back
 * camera) and Face (front camera), the round button starts and stops. Recording starts in the
 * background, without opening the app (Android allows camera and microphone use when the
 * recording is started from a widget).
 */
class DashcamWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) updateAll(context)
        if (intent.action == ACTION_FLIP && !RecorderService.state.value.recording) {
            val next = if (mode(context) == CameraMode.BACK) CameraMode.FRONT else CameraMode.BACK
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, next.name).apply()
            updateAll(context)
        }
    }

    companion object {
        private const val ACTION_FLIP = "com.example.dashcam.WIDGET_FLIP"
        private const val ACTION_REFRESH = "com.example.dashcam.WIDGET_REFRESH"
        private const val PREFS = "widget"
        private const val KEY_MODE = "mode"

        /** The widget's own camera choice: Road or Face. */
        fun mode(ctx: Context): CameraMode =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null)
                ?.let { runCatching { CameraMode.valueOf(it) }.getOrNull() }
                ?.takeIf { it != CameraMode.DUAL }
                ?: CameraMode.BACK

        /** Redraws every Dashcam widget (after recording starts or stops). */
        fun updateAll(ctx: Context, saved: Boolean = false) {
            try {
                val manager = AppWidgetManager.getInstance(ctx) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(ctx, DashcamWidget::class.java))
                if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(ctx, saved))
            } catch (e: Exception) {
                // No widget host on this phone.
            }
        }

        /** Says "Clip saved" for a few seconds after filming stops, then goes back to ready. */
        fun showSaved(ctx: Context) {
            val app = ctx.applicationContext
            updateAll(app, saved = true)
            Handler(Looper.getMainLooper()).postDelayed({ updateAll(app) }, 4_000L)
        }

        private fun views(ctx: Context, saved: Boolean = false): RemoteViews {
            val state = RecorderService.state.value
            val recording = state.recording
            val mode = mode(ctx)
            val v = RemoteViews(ctx.packageName, R.layout.widget_dashcam)

            v.setOnClickPendingIntent(
                R.id.w_clips,
                PendingIntent.getActivity(
                    ctx, 13,
                    Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_CLIPS),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            v.setOnClickPendingIntent(
                R.id.w_flip,
                PendingIntent.getBroadcast(
                    ctx, 14,
                    Intent(ctx, DashcamWidget::class.java).setAction(ACTION_FLIP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )

            // While filming, a running timer takes the place of the camera's name.
            v.setViewVisibility(R.id.w_flip, if (recording) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.w_camera, if (recording) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.w_timer, if (recording) View.VISIBLE else View.GONE)
            val filmedFor = if (recording) System.currentTimeMillis() - state.startedAt else 0L
            v.setChronometer(R.id.w_timer, SystemClock.elapsedRealtime() - filmedFor, null, recording)
            v.setTextViewText(R.id.w_camera, if (mode == CameraMode.FRONT) "Face" else "Road")
            v.setTextViewText(
                R.id.w_status,
                when {
                    recording -> when (state.mode) {
                        CameraMode.BACK -> "Filming the road"
                        CameraMode.FRONT -> "Filming your face"
                        CameraMode.DUAL -> "Filming both"
                    }
                    saved -> "Clip saved"
                    else -> "Ready to film"
                },
            )

            val button = if (recording) {
                PendingIntent.getService(
                    ctx, 10,
                    Intent(ctx, RecorderService::class.java).setAction(RecorderService.ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            } else {
                PendingIntent.getActivity(
                    ctx, 15,
                    Intent(ctx, FilmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            // The words start filming too, so a tap beside the button works. While filming they do
            // nothing (a stray touch must not stop it); only the clips button opens the app.
            val refresh = PendingIntent.getBroadcast(
                ctx, 16,
                Intent(ctx, DashcamWidget::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            v.setOnClickPendingIntent(R.id.w_words, if (recording) refresh else button)
            v.setOnClickPendingIntent(R.id.w_root, refresh)
            v.setImageViewResource(R.id.w_button, if (recording) R.drawable.widget_stop else R.drawable.widget_record)
            v.setContentDescription(R.id.w_button, if (recording) "Stop filming" else "Start filming")
            v.setOnClickPendingIntent(R.id.w_button, button)
            return v
        }
    }
}
