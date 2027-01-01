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
    /** The drive being recorded right now; null while parked or paused. */
    val live: StateFlow<LiveDrive?> = _live

    /** The current drive's line, [lat, lon], for the map. */
    val line = ArrayList<DoubleArray>()

    internal fun set(v: LiveDrive?) {
        _live.value = v
    }

    private val _switched = MutableStateFlow(0)
    /** Counts up when recording is paused or resumed, also from the notification or by the clock, so an open screen shows it. */
    val switched: StateFlow<Int> = _switched

    /** Recording runs all the time unless Eddy pauses it from the menu. */
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("always_on", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        val e = prefs(ctx).edit().putBoolean("always_on", on).putLong("resume_at", 0L)
        // After a pause the car may have gone anywhere: don't draw a line from the old parking spot.
        if (on) e.remove("park_lat").remove("park_lon")
        e.apply()
        _switched.value++
        Watchdog.schedule(ctx)
        if (on) {
            androidx.work.WorkManager.getInstance(ctx).cancelUniqueWork("resume")
            start(ctx)
        } else {
            stop(ctx)
        }
    }

    /** When a timed pause ends (ms), or 0 for none. */
    fun resumeAt(ctx: Context) = prefs(ctx).getLong("resume_at", 0L)

    /** Pause for some hours, then recording starts again by itself. */
    fun pauseFor(ctx: Context, hours: Int) {
        markPaused(ctx, hours)
        stop(ctx)
    }

    internal fun markPaused(ctx: Context, hours: Int) {
        prefs(ctx).edit().putBoolean("always_on", false)
            .putLong("resume_at", System.currentTimeMillis() + hours * 3_600_000L).apply()
        _switched.value++
        val req = androidx.work.OneTimeWorkRequestBuilder<ResumeWorker>()
            .setInitialDelay(hours.toLong(), java.util.concurrent.TimeUnit.HOURS)
            .build()
        androidx.work.WorkManager.getInstance(ctx)
            .enqueueUniqueWork("resume", androidx.work.ExistingWorkPolicy.REPLACE, req)
        Watchdog.schedule(ctx)
    }

    /** Catches a timed pause that ended while the phone was asleep or off. */
    fun resumeIfDue(ctx: Context) {
        val at = resumeAt(ctx)
        if (!enabled(ctx) && at > 0 && System.currentTimeMillis() >= at) setEnabled(ctx, true)
    }

    /** Fine location granted, and on Android 10+ also "Allow all the time". */
    fun canRunAlways(ctx: Context): Boolean {
        val fine = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val bg = Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        return fine && bg
    }

    /** The phone's own Location switch: when it's off, no app gets a position. */
    fun locationOn(ctx: Context): Boolean {
        val lm = ctx.getSystemService(LocationManager::class.java)
        return if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled else lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
    }

    /** One notification each time trips can't be recorded, so days don't go missing silently. */
    fun warnIfBlind(ctx: Context, appOpen: Boolean = false) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val on = locationOn(ctx)
        if (!enabled(ctx) || (on && canRunAlways(ctx))) {
            if (prefs(ctx).getBoolean("warned", false)) {
                prefs(ctx).edit().remove("warned").apply()
                nm.cancel(PROBLEM_ID)
            }
            return
        }
        if (appOpen || prefs(ctx).getBoolean("warned", false)) return // the open app shows "Finish setup" instead
        prefs(ctx).edit().putBoolean("warned", true).apply()
        val why = if (on) "RoadTrace isn't allowed to use your location all the time." else "Location is off on this phone."
        RecorderLog.add(ctx, why)
        nm.createNotificationChannel(NotificationChannel("problem", "Trips not recorded", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            PROBLEM_ID,
            Notification.Builder(ctx, "problem")
                .setContentTitle("Your trips aren't being recorded")
                .setContentText("$why Tap to fix it.")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private const val PROBLEM_ID = 8

    fun start(ctx: Context) {
        if (!enabled(ctx)) return
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val i = Intent(ctx, RecordService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        } catch (e: Exception) {
            // Android refused a background start (no "Allow all the time"); the app starts it next time it opens.
        }
    }

    /** Every 15 minutes: starts the recorder again if Android killed it, instead of waiting for the app to be opened. */
    fun keepAlive(ctx: Context) {
        resumeIfDue(ctx)
        warnIfBlind(ctx)
        if (RecordService.running || !enabled(ctx) || !canRunAlways(ctx)) return
        // Said once per stop: when Android keeps refusing the start, the log shouldn't fill up with it.
        if (!prefs(ctx).getBoolean("restarting", false)) {
            prefs(ctx).edit().putBoolean("restarting", true).apply()
            RecorderLog.add(ctx, "The recorder had stopped; starting it again")
        }
        start(ctx)
    }

    fun stop(ctx: Context) {
        try {
            ctx.startService(Intent(ctx, RecordService::class.java).setAction(RecordService.ACTION_STOP))
        } catch (e: Exception) {
        }
    }

    // Where the last drive ended, so the next one can start from there with no gap.
    internal fun prefs(ctx: Context) = ctx.getSharedPreferences("recorder", Context.MODE_PRIVATE)
}

/** Starts recording again after the phone restarts or the app updates. */
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Recorder.resumeIfDue(ctx)
        Watchdog.schedule(ctx) // a restart of the phone clears alarms
        if (Recorder.enabled(ctx) && Recorder.canRunAlways(ctx)) Recorder.start(ctx)
    }
}

/**
 * Keeps recording on unless Eddy paused it: an alarm every 15 minutes that also rings while the phone
 * sleeps and without internet, and starts the recorder again if it was killed. During a timed pause it
 * rings when the pause ends; when paused until turned back on, there's no alarm.
 */
class Watchdog : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        try {
            Recorder.keepAlive(ctx)
        } finally {
            schedule(ctx)
        }
    }

    companion object {
        internal const val EVERY_MS = 15 * 60_000L

        /** When to look next, or null when recording is off until Eddy turns it back on. */
        internal fun nextCheck(enabled: Boolean, resumeAt: Long, now: Long): Long? = when {
            enabled -> now + EVERY_MS
            resumeAt > 0 -> maxOf(resumeAt, now + 1000L)
            else -> null
        }

        fun schedule(ctx: Context) {
            val alarms = ctx.getSystemService(android.app.AlarmManager::class.java)
            val ring = PendingIntent.getBroadcast(
                ctx, 3, Intent(ctx, Watchdog::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val at = nextCheck(Recorder.enabled(ctx), Recorder.resumeAt(ctx), System.currentTimeMillis())
            if (at == null) alarms.cancel(ring)
            else alarms.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, ring)
        }
    }
}

/** Ends a timed pause (1, 3, 5 or 8 hours). */
class ResumeWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.Worker(ctx, params) {
    override fun doWork(): Result {
        Recorder.resumeIfDue(applicationContext)
        return Result.success()
    }
}

/**
 * Always on, as Eddy asked: GPS reads the position once a second all the time, also while
 * standing still, until recording is paused or turned off in the app. While standing still
 * nothing is saved. Once the phone is 150 m from where it rested, a trip starts, from the
 * moment it left. After 10 minutes in one place (or without GPS, like an underground
 * garage) the trip ends and uploads, and GPS stays on for the next one.
 * Each fix of a trip is written to its file straight away, so nothing is lost if
 * the phone dies on the way, and trips of many hours are fine.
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
    private var started = false
    private var gpsFailed = false

    // The trip ends after PARK_MS within ANCHOR_M of one spot.
    private var anchor: Location? = null
    private var anchorAt = 0L
    private var lastGood: Location? = null

    // Standing still: waits for the phone to leave this spot.
    private var still = StillWatch<Location>()

    private val handler = android.os.Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            checkParked()
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || intent?.action == ACTION_PAUSE) {
            if (intent.action == ACTION_PAUSE) Recorder.markPaused(this, 1)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            if (!goForeground()) return START_NOT_STICKY
            started = true
            running = true
            Recorder.prefs(this).edit().remove("restarting").apply()
            Watchdog.schedule(this)
            RecorderLog.add(this, "Recorder started")
            val app = applicationContext
            Thread {
                Storage.recoverUnfinished(app, null)
                Events.changed()
                handler.post { if (started) startGps() }
            }.start()
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "RoadTrace running", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
        nm.deleteNotificationChannel("drive") // the old louder channel
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification(false), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification(false))
            }
            true
        } catch (e: Exception) {
            RecorderLog.add(this, "Android didn't let the recorder start (${e.javaClass.simpleName})")
            stopSelf()
            false
        }
    }

    private fun notification(driving: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, RecordService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle(if (driving) "RoadTrace: recording" else "RoadTrace: standing still")
            .setContentText(if (driving) "Saved every second." else "GPS is on. A trip starts by itself when you move.")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(null, "Pause 1 hour", pause).build())
            .build()
    }

    private fun showState(driving: Boolean) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(driving))
        } catch (e: Exception) {
        }
    }

    private fun parkSpot(): DoubleArray? {
        val p = Recorder.prefs(this)
        if (!p.contains("park_lat")) return null
        return doubleArrayOf(p.getFloat("park_lat", 0f).toDouble(), p.getFloat("park_lon", 0f).toDouble())
    }

    // ---- GPS, on all the time ----

    @SuppressLint("MissingPermission")
    private fun startGps() {
        // Without this the phone falls asleep and the readings come late or not at all.
        if (wake == null) wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RoadTrace:gps").apply { acquire() }
        try {
            getSystemService(LocationManager::class.java)
                .requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) {
            if (!gpsFailed) RecorderLog.add(this, "GPS didn't start (${e.javaClass.simpleName}); trying again every minute")
            gpsFailed = true
            handler.postDelayed({ if (started) startGps() }, 60_000L)
        }
    }

    override fun onLocationChanged(loc: Location) {
        if (!started) return
        if (id != null) {
            record(loc)
            return
        }
        val leaving = still.add(loc.time, loc.latitude, loc.longitude, isGood(loc), loc) ?: return
        startTrip(leaving)
    }

    private fun isGood(loc: Location) = !loc.hasAccuracy() || loc.accuracy <= 30f

    // ---- A trip ----

    /** Starts a trip with the readings since the phone left the place where it was standing still. */
    private fun startTrip(readings: List<Location>) {
        val newId = Storage.newDriveId()
        val w = try {
            BufferedWriter(FileWriter(Storage.liveFile(this, newId), true))
        } catch (e: Exception) {
            RecorderLog.add(this, "Couldn't save a trip (${e.javaClass.simpleName})")
            still = StillWatch() // phone full, for example: try again when it has moved further
            return
        }
        writer = w
        id = newId
        startedAt = readings.first().time
        points = 0
        km = 0.0
        last = null
        lastGood = null
        anchor = null
        synchronized(Recorder.line) { Recorder.line.clear() }
        // Start the line where the last trip ended, so the first metres aren't missing.
        val p = parkSpot()
        val first = readings.first()
        if (p != null) {
            val d = FloatArray(1)
            Location.distanceBetween(p[0], p[1], first.latitude, first.longitude, d)
            // Up to 30 km: the recorder may have been stopped for the first part of the way.
            if (d[0] in 15f..MAX_JOIN_M) {
                write(w, JSONObject().put("t", first.time - 1000).put("lat", p[0]).put("lon", p[1]).put("park", true))
                synchronized(Recorder.line) { Recorder.line.add(doubleArrayOf(p[0], p[1])) }
            }
        }
        readings.forEach { record(it) }
        showState(true)
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 30_000L)
    }

    private fun record(loc: Location) {
        val w = writer ?: return
        val o = JSONObject()
            .put("t", loc.time)
            .put("lat", loc.latitude)
            .put("lon", loc.longitude)
        if (loc.hasAccuracy()) o.put("acc", round1(loc.accuracy))
        if (loc.hasSpeed()) o.put("spd", round1(loc.speed))
        if (loc.hasBearing()) o.put("brg", round1(loc.bearing))
        if (loc.hasAltitude()) o.put("alt", round1(loc.altitude.toFloat()))
        if (!write(w, o)) return
        last?.let { km += it.distanceTo(loc) / 1000.0 }
        last = loc
        if (isGood(loc)) lastGood = loc
        points++
        val a = anchor
        if (a == null || a.distanceTo(loc) > ANCHOR_M) {
            anchor = loc
            anchorAt = System.currentTimeMillis()
        }
        synchronized(Recorder.line) { Recorder.line.add(doubleArrayOf(loc.latitude, loc.longitude)) }
        publish(loc.accuracy)
    }

    private fun write(w: BufferedWriter, o: JSONObject): Boolean = try {
        w.write(o.toString())
        w.write("\n")
        if (++sinceFlush >= 5) { // at most 5 seconds of driving can be lost
            w.flush()
            sinceFlush = 0
        }
        true
    } catch (e: Exception) {
        false
    }

    /** Ends the trip after 10 minutes in one spot, or with no GPS at all. */
    private fun checkParked() {
        if (id == null) return
        rememberSpot() // if the phone kills the app on the way, the next trip joins on from here
        if (System.currentTimeMillis() - anchorAt >= PARK_MS) endTrip()
    }

    private fun rememberSpot() {
        val at = lastGood ?: last ?: return
        Recorder.prefs(this).edit()
            .putFloat("park_lat", at.latitude.toFloat()).putFloat("park_lon", at.longitude.toFloat()).apply()
    }

    private fun endTrip() {
        val finished = id ?: return
        handler.removeCallbacks(tick)
        try {
            writer?.close()
        } catch (e: Exception) {
        }
        writer = null
        id = null
        // The finished drive is drawn from its file; left here, this line would cover its red line until the next trip.
        synchronized(Recorder.line) { Recorder.line.clear() }
        Recorder.set(null)
        RecorderLog.add(this, "Trip saved")
        rememberSpot()
        still = StillWatch()
        (lastGood ?: last)?.let { still.restAt(it.latitude, it.longitude) }
        val app = applicationContext
        Thread {
            Storage.finish(app, finished)
            Events.changed()
            SyncWorker.soon(app) // uploads now, or whenever the phone is back online
        }.start()
        if (started) showState(false)
    }

    private fun publish(accuracy: Float = 0f) {
        val i = id ?: return
        Recorder.set(LiveDrive(i, startedAt, points, km, last?.time ?: 0L, accuracy, points))
    }

    override fun onDestroy() {
        started = false
        running = false
        try {
            getSystemService(LocationManager::class.java).removeUpdates(this)
        } catch (e: Exception) {
        }
        endTrip()
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // Older Android versions call these; nothing to do.
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun round1(v: Float) = Math.round(v * 10) / 10.0

    companion object {
        /** True while the recorder runs in this process. */
        @Volatile var running = false
            private set

        const val ACTION_STOP = "com.example.roadtrace.STOP"
        const val ACTION_PAUSE = "com.example.roadtrace.PAUSE"
        private const val CHANNEL = "always"
        private const val NOTIFICATION_ID = 7
        private const val PARK_MS = 10 * 60_000L
        private const val ANCHOR_M = 100f
        private const val MAX_JOIN_M = 30_000f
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
