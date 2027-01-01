package com.example.cleaner

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.util.Size
import android.view.inputmethod.InputMethodManager
import org.json.JSONObject
import java.io.File

data class AppInfo(val pkg: String, val label: String, val size: Long, val lastUsed: Long, val widget: Boolean)
data class CacheInfo(val pkg: String, val label: String, val size: Long)

/** Everything about apps in one look. [shared] is the cache Android can clear for all apps at once; -1 when it can't be measured. */
data class Apps(val total: Long, val unused: List<AppInfo>, val cache: List<CacheInfo>, val shared: Long)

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

        var total = 0L; var shared = 0L
        val unused = ArrayList<AppInfo>(); val cache = ArrayList<CacheInfo>()
        for (a in pm.getInstalledApplications(0)) {
            val s = runCatching { stats.queryStatsForPackage(a.storageUuid, a.packageName, Process.myUserHandle()) }.getOrNull() ?: continue
            val size = s.appBytes + s.dataBytes // the cache is part of dataBytes
            total += size
            val outer = if (Build.VERSION.SDK_INT >= 31) s.externalCacheBytes else 0L
            shared += outer
            val label by lazy { a.loadLabel(pm).toString() }
            if (a.packageName != ctx.packageName && s.cacheBytes - outer >= 20_000_000) cache += CacheInfo(a.packageName, label, s.cacheBytes - outer)

            if (a.flags and ApplicationInfo.FLAG_SYSTEM != 0 || a.packageName in needed) continue
            if (pm.getLaunchIntentForPackage(a.packageName) == null) continue
            val installed = runCatching { pm.getPackageInfo(a.packageName, 0).firstInstallTime }.getOrDefault(now)
            val last = used[a.packageName] ?: 0L
            if (now - installed > Rules.OLD && now - last > Rules.OLD) unused += AppInfo(a.packageName, label, size, last, a.packageName in widgets)
        }
        return Apps(total, unused.sortedByDescending { it.size }, cache.sortedByDescending { it.size }, if (Build.VERSION.SDK_INT >= 31) shared else -1)
    }

    fun icon(pkg: String): Drawable? = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()

    fun thumb(path: String, side: Int): Bitmap? = runCatching {
        val e = Entry(path, 0, 0)
        if (Rules.isVideo(e)) ThumbnailUtils.createVideoThumbnail(File(path), Size(side, side), null)
        else ThumbnailUtils.createImageThumbnail(File(path), Size(side, side), null)
    }.getOrNull()

    // ---- Blur, remembered per photo so each one is only looked at once ----

    private val blurFile = File(ctx.filesDir, "blur.json")
    private val blurSeen: JSONObject by lazy { runCatching { JSONObject(blurFile.readText()) }.getOrDefault(JSONObject()) }

    fun isBlurry(e: Entry): Boolean {
        val key = "${e.path}|${e.size}|${e.modified}"
        synchronized(blurSeen) { if (blurSeen.has(key)) return Blur.isBlurry(blurSeen.getDouble(key)) }
        val b = thumb(e.path, Blur.SIDE)?.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
        val score = if (b == null || b.width < 200 || b.height < 200) -1.0 else {
            val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            for (i in px.indices) { val p = px[i]; px[i] = ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10 }
            Blur.score(px, b.width, b.height)
        }
        synchronized(blurSeen) { blurSeen.put(key, score) }
        return Blur.isBlurry(score)
    }

    /** Keeps only photos that still exist. */
    fun saveBlur(current: List<Entry>) = synchronized(blurSeen) {
        val out = JSONObject()
        current.forEach { e -> val k = "${e.path}|${e.size}|${e.modified}"; if (blurSeen.has(k)) out.put(k, blurSeen.getDouble(k)) }
        runCatching { blurFile.writeText(out.toString()) }
        Unit
    }
}
