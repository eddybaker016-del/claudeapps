package com.example.approw.pills

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.approw.R
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The pills on this phone. Every change goes through here, then redraws the widget, notification and app. */
object Pills {
    private const val CHANNEL = "pills"
    private const val NOTE = 1

    data class Item(val med: Med, val state: State)

    /** Goes up at every change, so an open screen redraws. */
    val version = MutableStateFlow(0)

    private fun file(ctx: Context) = File(ctx.filesDir, "pills.json")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pills", Context.MODE_PRIVATE)

    private fun meds(ctx: Context): List<Med> = try {
        Logic.parse(file(ctx).readText())
    } catch (e: Exception) {
        emptyList()
    }

    private fun states(ctx: Context): Map<String, State> = try {
        Logic.read(prefs(ctx).getString("states", null) ?: "{}")
    } catch (e: Exception) {
        emptyMap()
    }

    @Synchronized
    fun items(ctx: Context): List<Item> {
        val s = states(ctx)
        return meds(ctx).mapNotNull { m -> s[m.id]?.let { Item(m, it) } }
    }

    fun problem(ctx: Context): String? = prefs(ctx).getString("problem", null)

    /** Applies [change], lets time catch up, saves, and shows the result everywhere. */
    @Synchronized
    fun update(ctx: Context, change: (Med, State) -> State = { _, s -> s }) {
        val ms = System.currentTimeMillis()
        val now = LocalDateTime.now()
        val meds = meds(ctx)
        val old = states(ctx)
        val changed = meds.associate { it.id to change(it, Logic.sync(it, old[it.id], now)) }
        val (states, ring) = Logic.tick(meds, changed, now, ms)
        // States of removed medications stay, in case Eddy takes that one again: its count changes were used already.
        prefs(ctx).edit().putString("states", Logic.write(old + states)).commit()
        val items = meds.map { Item(it, states.getValue(it.id)) }
        notify(ctx, items.filter { it.state.due && !it.state.quiet(ms) }, ring)
        schedule(ctx, items, now, ms)
        PillsWidget.draw(ctx, items, ms)
        version.value++
    }

    /** Saves a new list from Claude. Throws when the file is broken; the old list then stays. */
    @Synchronized
    fun save(ctx: Context, json: String) {
        Logic.parse(json)
        val tmp = File(ctx.filesDir, "pills.tmp")
        tmp.writeText(json)
        check(tmp.renameTo(file(ctx)))
    }

    fun setProblem(ctx: Context, problem: String?) = prefs(ctx).edit().putString("problem", problem).apply()

    // ------------------------------------------------ Alarm

    private fun schedule(ctx: Context, items: List<Item>, now: LocalDateTime, ms: Long) {
        val alarms = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, PillReceiver::class.java).setAction(PillReceiver.TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (items.isEmpty()) return alarms.cancel(pi)
        val doses = items.map { Logic.next(it.med.times, now) } + now.toLocalDate().plusDays(1).atStartOfDay() // new day on the widget
        val at = (doses.map { it.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() } +
            items.filter { it.state.due }.map { it.state.ring }).min().coerceAtLeast(ms + 1000)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    // ------------------------------------------------ Notification

    private fun notify(ctx: Context, due: List<Item>, ring: Boolean) {
        val nm = NotificationManagerCompat.from(ctx)
        if (due.isEmpty()) return nm.cancel(NOTE)
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Pill reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
            },
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val names = Logic.list(due.map { it.med.name + if (it.med.pills > 1) " (${Logic.pills(it.med.pills)})" else "" })
        val again = "Rings again at ${clock(ctx, due.minOf { it.state.ring })}"
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, PillsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val base = {
            NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_pill_notification)
                .setColor(0xFF1D5FD1.toInt())
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
        }
        val note = base()
            .setContentTitle("Time for $names")
            .setContentText(again)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            // A locked phone that hides private notifications doesn't show the names.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle("Time for your pills").build())
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(!ring)
            .addAction(0, when (due.size) { 1 -> "Taken"; 2 -> "Took both"; else -> "Took all" }, press(ctx, PillReceiver.TAKE, due))
            .addAction(0, "Snooze 30 min", press(ctx, PillReceiver.SNOOZE, due))
            .build()
        @Suppress("MissingPermission")
        nm.notify(NOTE, note)
    }

    /** A button for exactly these doses. The address makes each button its own. */
    fun press(ctx: Context, action: String, items: List<Item>): PendingIntent {
        val doses = items.map { "${it.med.id}|${it.state.seen}" }
        return PendingIntent.getBroadcast(
            ctx, 0,
            Intent(ctx, PillReceiver::class.java).setAction(action)
                .setData(Uri.fromParts("pills", doses.joinToString(","), null))
                .putExtra(PillReceiver.DOSES, doses.toTypedArray()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    // ------------------------------------------------ Times, in the phone's 12 or 24 hour style

    fun clock(ctx: Context, t: LocalTime, short: Boolean = false): String =
        t.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(ctx)) "H:mm" else if (short) "h:mm" else "h:mm a", Locale.US))

    fun clock(ctx: Context, ms: Long, short: Boolean = false): String =
        clock(ctx, Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime(), short)
}

class PillReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val doses = intent.getStringArrayExtra(DOSES).orEmpty()
            .associate { it.substringBeforeLast('|') to LocalDateTime.parse(it.substringAfterLast('|')) }
        val now = LocalDateTime.now()
        val ms = System.currentTimeMillis()
        Pills.update(ctx) { med, s ->
            val dose = doses[med.id]
            when {
                dose == null -> s
                intent.action == TAKE -> Logic.take(med, s, dose, now)
                intent.action == SNOOZE -> Logic.snooze(s, dose, ms)
                else -> s
            }
        }
    }

    companion object {
        const val TICK = "com.example.approw.pills.TICK"
        const val TAKE = "com.example.approw.pills.TAKE"
        const val SNOOZE = "com.example.approw.pills.SNOOZE"
        const val DOSES = "doses"
    }
}

class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Pills.update(ctx)
        FetchJob.keepGoing(ctx)
    }
}
