package com.example.cleaner

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.ThumbnailUtils
import android.net.ConnectivityManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import android.util.Size
import android.view.inputmethod.InputMethodManager
import org.json.JSONObject
import java.io.File

data class AppInfo(val pkg: String, val label: String, val size: Long, val lastUsed: Long, val widget: Boolean, val unused: Boolean, val data: Long)
data class CacheInfo(val pkg: String, val label: String, val size: Long)

/** Everything about apps in one look. [shared] is the cache Android can clear for all apps at once; -1 when it can't be measured. */
data class Apps(val total: Long, val all: List<AppInfo>, val cache: List<CacheInfo>, val shared: Long)

/** A cache smaller than this isn't worth listing. */
const val CACHE_MIN = 2_000_000L

/** Asks Android about the phone. Changes nothing. */
class Phone(private val ctx: Context) {
    val root: File = Environment.getExternalStorageDirectory()
    private val pm = ctx.packageManager
    private val memory = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)

    fun canSeeFiles() = Environment.isExternalStorageManager()

    fun canSeeUsage(): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    private val stats get() = ctx.getSystemService(StorageStatsManager::class.java)
    /** The private cache of one app right now, or null when it can't be measured. */
    fun cacheOf(pkg: String): Long? = runCatching {
        val s = stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
        s.cacheBytes - if (Build.VERSION.SDK_INT >= 31) s.externalCacheBytes else 0L
    }.getOrNull()
    fun total(): Long = runCatching { stats.getTotalBytes(StorageManager.UUID_DEFAULT) }.getOrDefault(root.totalSpace)
    fun free(): Long = runCatching { stats.getFreeBytes(StorageManager.UUID_DEFAULT) }.getOrDefault(root.freeSpace)

    /** Every app, with archived and switched off ones, so their folders are never called leftovers. */
    fun appNames(): List<AppName> = pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
        .map { AppName(it.packageName, it.loadLabel(pm).toString()) }

    /** Apps seen in an earlier scan that are gone now. Remembers the present ones for next time. */
    fun removedSince(now: List<AppName>): List<AppName> {
        val here = now.map { it.pkg }.toSet()
        val edit = memory.edit()
        now.forEach { edit.putString(it.pkg, it.label) }
        edit.apply()
        return memory.all.filterKeys { it !in here }.map { AppName(it.key, it.value.toString()) }
    }

    fun apkState(e: Entry): ApkState {
        if (e.ext != "apk") return ApkState.Unknown
        val apk = runCatching { pm.getPackageArchiveInfo(e.path, 0) }.getOrNull() ?: return ApkState.Unknown
        val mine = runCatching { pm.getPackageInfo(apk.packageName, 0) }.getOrNull() ?: return ApkState.NotInstalled
        return if (mine.longVersionCode >= apk.longVersionCode) ApkState.SameOrOlder else ApkState.Newer
    }

    /** Needs usage access. */
    fun apps(now: Long): Apps {
        val used = HashMap<String, Long>()
        ctx.getSystemService(UsageStatsManager::class.java)
            .queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, now - 730 * Rules.DAY, now).orEmpty().forEach { u ->
                // An app that works in the background (recording, music) counts as used.
                val t = maxOf(u.lastTimeUsed, u.lastTimeVisible, u.lastTimeForegroundServiceUsed)
                used[u.packageName] = maxOf(used[u.packageName] ?: 0L, t)
            }
        val widgets = AppWidgetManager.getInstance(ctx).installedProviders.map { it.provider.packageName }.toSet()
        val keyboards = ctx.getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }
        val home = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }
        val helpers = listOf("enabled_accessibility_services", "enabled_notification_listeners")
            .flatMap { Settings.Secure.getString(ctx.contentResolver, it).orEmpty().split(':') }.map { it.substringBefore('/') }
        val needed = (keyboards + home + helpers + ctx.packageName).toSet()

        // Internet used by each app in the last 30 days, Wi-Fi and mobile together.
        val data = HashMap<Int, Long>()
        for (type in listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) runCatching {
            @Suppress("DEPRECATION")
            val q = ctx.getSystemService(NetworkStatsManager::class.java).querySummary(type, null, now - 30 * Rules.DAY, now)
            val b = NetworkStats.Bucket()
            while (q.hasNextBucket()) { q.getNextBucket(b); data[b.uid] = (data[b.uid] ?: 0L) + b.rxBytes + b.txBytes }
            q.close()
        }

        var total = 0L; var shared = 0L
        val all = ArrayList<AppInfo>(); val cache = ArrayList<CacheInfo>()
        for (a in pm.getInstalledApplications(0)) {
            val s = runCatching { stats.queryStatsForPackage(a.storageUuid, a.packageName, Process.myUserHandle()) }.getOrNull() ?: continue
            val size = s.appBytes + s.dataBytes // the cache is part of dataBytes
            total += size
            val outer = if (Build.VERSION.SDK_INT >= 31) s.externalCacheBytes else 0L
            shared += outer
            val label by lazy { a.loadLabel(pm).toString() }
            if (a.packageName != ctx.packageName && s.cacheBytes - outer >= CACHE_MIN) cache += CacheInfo(a.packageName, label, s.cacheBytes - outer)

            if (a.flags and ApplicationInfo.FLAG_SYSTEM != 0 || a.packageName == ctx.packageName) continue
            val installed = runCatching { pm.getPackageInfo(a.packageName, 0).firstInstallTime }.getOrDefault(now)
            val last = used[a.packageName] ?: 0L
            val idle = now - installed > Rules.OLD && now - last > Rules.OLD && a.packageName !in needed && pm.getLaunchIntentForPackage(a.packageName) != null
            all += AppInfo(a.packageName, label, size, last, a.packageName in widgets, idle, data[a.uid] ?: 0L)
        }
        return Apps(total, all.sortedByDescending { it.size }, cache.sortedByDescending { it.size }, if (Build.VERSION.SDK_INT >= 31) shared else -1)
    }

    fun icon(pkg: String): Drawable? = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()

    fun thumb(path: String, side: Int): Bitmap? = runCatching {
        val e = Entry(path, 0, 0)
        if (Rules.isVideo(e)) ThumbnailUtils.createVideoThumbnail(File(path), Size(side, side), null)
        else ThumbnailUtils.createImageThumbnail(File(path), Size(side, side), null)
    }.getOrNull()

    // ---- Photos: blur and look, remembered per photo so each one is only measured once ----

    private val looksFile = File(ctx.filesDir, "looks.json")
    private val looks: JSONObject by lazy {
        File(ctx.filesDir, "blur.json").delete() // from 1.0.98
        runCatching { JSONObject(looksFile.readText()) }.getOrDefault(JSONObject())
    }

    private fun key(e: Entry) = "${e.path}|${e.size}|${e.modified}"

    fun look(e: Entry): Rules.Look {
        synchronized(looks) { looks.optString(key(e)).split(' ') }.let { if (it.size == 2) return Rules.Look(it[0].toDouble(), it[1].toLong()) }
        val b = thumb(e.path, Blur.SIDE)?.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
        val l = if (b == null || b.width < 200 || b.height < 200) Rules.Look(-1.0, 0) else {
            val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            for (i in px.indices) { val p = px[i]; px[i] = ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10 }
            Rules.Look(Blur.score(px, b.width, b.height), Blur.print(px, b.width, b.height))
        }
        synchronized(looks) { looks.put(key(e), "${l.sharp} ${l.print}") }
        return l
    }

    /** Keeps only photos that still exist. */
    fun saveLooks(current: List<Entry>) = synchronized(looks) {
        val out = JSONObject()
        current.forEach { e -> looks.optString(key(e)).let { if (it.isNotEmpty()) out.put(key(e), it) } }
        runCatching { looksFile.writeText(out.toString()) }
        Unit
    }

    // ---- Browsers ----

    data class Browser(val pkg: String, val label: String)

    fun browsers(): List<Browser> = pm.queryIntentActivities(
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_ALL,
    ).map { it.activityInfo }.filter { pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("http://example.org")).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(it.packageName), PackageManager.MATCH_ALL).isNotEmpty() }
        .distinctBy { it.packageName }.map { Browser(it.packageName, it.applicationInfo.loadLabel(pm).toString()) }

    // ---- Phone status ----

    fun status(): List<Pair<String, String>> {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val mem = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val level = b?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / maxOf(1, it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)) }
        val health = when (b?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"; BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Too hot"; BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Worn out"; BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Voltage too high"; else -> "Not reported"
        }
        val up = SystemClock.elapsedRealtime() / 3_600_000
        return listOfNotNull(
            level?.let { "Battery" to "$it%" + if (b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) ", charging" else "" },
            b?.let { "Battery temperature" to "%.1f °C".format(it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0) },
            "Battery health" to health,
            "Memory (RAM)" to "${size(mem.totalMem - mem.availMem)} used of ${size(mem.totalMem)}",
            "Storage" to "${size(free())} free of ${size(total())}",
            "On since the last restart" to if (up < 48) "$up hours" else "${up / 24} days",
            "Phone" to "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            "Android" to "${Build.VERSION.RELEASE}, security update ${Build.VERSION.SECURITY_PATCH}",
        )
    }
}
