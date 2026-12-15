package com.example.roadtrace

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.FileWriter

/** What the screen shows while a drive is recording. */
data class LiveDrive(
    val id: String,
    val startedAt: Long,
    val points: Int,
    val km: Double,
    val lastFixAt: Long,
    val accuracy: Float,
    val revision: Int,
)

object Recorder {
    private val _live = MutableStateFlow<LiveDrive?>(null)
    val live: StateFlow<LiveDrive?> = _live

    /** The current drive's line, [lat, lon], for the map. */
    val line = ArrayList<DoubleArray>()

    internal fun set(v: LiveDrive?) {
        _live.value = v
    }

    fun start(ctx: Context) {
        val i = Intent(ctx, RecordService::class.java)
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
    }

    fun stop(ctx: Context) {
        ctx.startService(Intent(ctx, RecordService::class.java).setAction(RecordService.ACTION_STOP))
    }
}

/**
 * Records one GPS fix per second while a drive is on. Each fix is written to the
 * drive's file straight away, so nothing is lost if the phone dies mid-drive,
 * and drives of many hours are fine.
 */
class RecordService : Service(), LocationListener {
    private var writer: BufferedWriter? = null
    private var id: String? = null
    private var startedAt = 0L
    private var points = 0
    private var km = 0.0
    private var last: Location? = null
    private var wake: PowerManager.WakeLock? = null
    private var sinceFlush = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (id == null) begin()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        val newId = Storage.newDriveId()
        id = newId
        startedAt = System.currentTimeMillis()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording a drive", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("RoadTrace is recording")
            .setContentText("Your drive is being saved every second.")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
        } catch (e: Exception) {
            id = null
            stopSelf()
            return
        }
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RoadTrace:drive").apply { acquire(12 * 60 * 60 * 1000L) }
        writer = BufferedWriter(FileWriter(Storage.liveFile(this, newId), true))
        synchronized(Recorder.line) { Recorder.line.clear() }
        publish()
        try {
            val lm = getSystemService(LocationManager::class.java)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) {
            stopSelf()
        }
    }

    override fun onLocationChanged(loc: Location) {
        val w = writer ?: return
        val o = JSONObject()
            .put("t", loc.time)
            .put("lat", loc.latitude)
            .put("lon", loc.longitude)
        if (loc.hasAccuracy()) o.put("acc", round1(loc.accuracy))
        if (loc.hasSpeed()) o.put("spd", round1(loc.speed))
        if (loc.hasBearing()) o.put("brg", round1(loc.bearing))
        if (loc.hasAltitude()) o.put("alt", round1(loc.altitude.toFloat()))
        try {
            w.write(o.toString())
            w.write("\n")
            if (++sinceFlush >= 5) { // at most 5 seconds of driving can be lost
                w.flush()
                sinceFlush = 0
            }
        } catch (e: Exception) {
            return
        }
        last?.let { km += it.distanceTo(loc) / 1000.0 }
        last = loc
        points++
        synchronized(Recorder.line) { Recorder.line.add(doubleArrayOf(loc.latitude, loc.longitude)) }
        publish(loc.accuracy)
    }

    private fun publish(accuracy: Float = 0f) {
        val i = id ?: return
        Recorder.set(LiveDrive(i, startedAt, points, km, last?.time ?: 0L, accuracy, points))
    }

    override fun onDestroy() {
        try {
            getSystemService(LocationManager::class.java).removeUpdates(this)
        } catch (e: Exception) {
        }
        try {
            writer?.close()
        } catch (e: Exception) {
        }
        writer = null
        wake?.let { if (it.isHeld) it.release() }
        val finished = id
        id = null
        Recorder.set(null)
        if (finished != null) {
            val app = applicationContext
            Thread {
                Storage.finish(app, finished)
                Events.changed()
                SyncWorker.soon(app) // uploads now, or whenever the phone is back online
            }.start()
        }
        super.onDestroy()
    }

    // Older Android versions call these; nothing to do.
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun round1(v: Float) = Math.round(v * 10) / 10.0

    companion object {
        const val ACTION_STOP = "com.example.roadtrace.STOP"
        private const val CHANNEL = "drive"
        private const val NOTIFICATION_ID = 7
    }
}

/** Tells the screen to reload drives after something changed in the background. */
object Events {
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision
    fun changed() {
        _revision.value = _revision.value + 1
    }
}
