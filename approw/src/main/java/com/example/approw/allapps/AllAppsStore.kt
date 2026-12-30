package com.example.approw.allapps

import android.content.Context
import android.content.pm.ApplicationInfo
import com.example.approw.Apps

/** Saves the categories and hidden apps on the phone, and reads the phone's app list. */
object AllAppsStore {
    private const val PREFS = "allapps"
    private const val KEY = "cfg"

    fun load(ctx: Context): AllAppsCfg =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?.let { AllAppsCfg.fromJson(it) } ?: AllAppsCfg()

    fun save(ctx: Context, cfg: AllAppsCfg) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, cfg.toJson()).apply()
    }

    /** Every app on the phone except the all apps screen itself, sorted by name. */
    fun apps(ctx: Context): List<DrawerApp> {
        val self = AllAppsActivity::class.java.name
        return Apps.all(ctx).filter { it.component.className != self }.map {
            val pkg = it.component.packageName
            val cat = try {
                ctx.packageManager.getApplicationInfo(pkg, 0).category
            } catch (e: Exception) {
                ApplicationInfo.CATEGORY_UNDEFINED
            }
            DrawerApp(it.key, it.label, Guess.of(pkg, cat))
        }
    }
}
