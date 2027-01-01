package com.example.cleaner

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android gives no app the right to clear another app's private cache. This does what a person would: opens each app's
 * page in Settings and presses "Clear cache". It acts only between [clean] and the end of that run, only on the Settings
 * app, and only ever presses the storage row and the clear cache button.
 */
class CacheService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onServiceConnected() { live = this }
    override fun onUnbind(i: Intent?): Boolean { stop(); live = null; return super.onUnbind(i) }
    override fun onDestroy() { scope.cancel(); live = null; super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun stop() { job?.cancel() }

    private fun run(apps: List<CacheInfo>) {
        if (job?.isActive == true) return
        job = scope.launch {
            val (view, text) = banner()
            var done = 0; var missed = 0; var inARow = 0
            try {
                for ((n, a) in apps.withIndex()) {
                    text.text = "Clearing cache, ${n + 1} of ${apps.size}"
                    if (clear(a)) { done++; inARow = 0 } else { missed++; inARow++ }
                    if (inARow == 3) break // this phone's pages are different, or you left: don't fight it
                }
            } finally {
                runCatching { getSystemService(WindowManager::class.java).removeView(view) }
                result = Result(done, apps.size - done)
                startActivity(Intent(this@CacheService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private suspend fun clear(a: CacheInfo): Boolean {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS),
        )
        var tries = 0
        val row = wait(7000) { root ->
            // The page must be the one of this app, not the page of the app before.
            if (all(root).none { it.text?.toString() == a.label }) return@wait null
            all(root).firstOrNull { named(it, storageNames) && pressable(it) != null }
                ?: null.also { if (tries++ % 4 == 3) all(root).firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
        } ?: return false
        if (pressable(row)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) return false
        // The button stays gray until Android has measured the cache, and for good when there is none.
        val press = wait(6000) { root -> all(root).filter { named(it, cacheNames) && it.isEnabled }.firstNotNullOfOrNull { n -> pressable(n)?.takeIf { it.isEnabled } } }
        if (press?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) return emptied(a) == true
        // Only what Android measures afterwards counts as cleared.
        repeat(15) { delay(300); when (emptied(a)) { true -> return true; null -> { delay(1000); return true }; else -> Unit } }
        return false
    }

    /** True when the cache of [a] is gone or at least halved, null when Android won't say. */
    private suspend fun emptied(a: CacheInfo): Boolean? = withContext(Dispatchers.IO) { Phone(this@CacheService).cacheOf(a.pkg) }?.let { it < CACHE_MIN || it < a.size / 2 }

    private suspend fun <T> wait(ms: Long, look: (AccessibilityNodeInfo) -> T?): T? {
        repeat((ms / 200).toInt()) {
            delay(200)
            rootInActiveWindow?.takeIf { it.packageName == SETTINGS }?.let { r -> look(r)?.let { return it } }
        }
        return null
    }

    private fun all(n: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(n)
        for (i in 0 until n.childCount) n.getChild(i)?.let { yieldAll(all(it)) }
    }

    private fun named(n: AccessibilityNodeInfo, names: Set<String>) =
        n.text?.toString()?.trim()?.lowercase() in names || n.contentDescription?.toString()?.trim()?.lowercase() in names

    /** The thing to press: the text itself, or the row it stands in. */
    private fun pressable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var x: AccessibilityNodeInfo? = n
        repeat(4) { if (x?.isClickable == true) return x; x = x?.parent }
        return null
    }

    /** The words this phone's Settings uses, in the phone's language, plus the usual ones. */
    private fun words(ids: List<String>, usual: Set<String>): Set<String> = usual + runCatching {
        val r = packageManager.getResourcesForApplication(SETTINGS)
        ids.mapNotNull { id -> @SuppressLint("DiscouragedApi") val i = r.getIdentifier(id, "string", SETTINGS); if (i == 0) null else r.getString(i).trim().lowercase() }
    }.getOrDefault(emptyList())

    private val storageNames by lazy { words(listOf("storage_settings_for_app", "storage_label", "storage_settings"), setOf("storage", "storage & cache", "storage and cache", "stockage", "stockage et cache", "espace de stockage et cache")) }
    private val cacheNames by lazy { words(listOf("clear_cache_btn_text"), setOf("clear cache", "vider le cache", "effacer le cache", "effacer la mémoire cache", "vider la mémoire cache")) }

    private fun banner(): Pair<LinearLayout, TextView> {
        val d = resources.displayMetrics.density
        val text = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF005C4D.toInt())
            setPadding((20 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
            addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(context).apply { this.text = "Stop"; setOnClickListener { stop() } })
        }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP }
        runCatching { getSystemService(WindowManager::class.java).addView(row, p) }
        return row to text
    }

    data class Result(val done: Int, val missed: Int)

    companion object {
        private const val SETTINGS = "com.android.settings"
        private var live: CacheService? by mutableStateOf(null)
        /** How the last run ended, until the app has shown it. */
        var result by mutableStateOf<Result?>(null)
        /** Turned on in Android's settings. */
        val ready get() = live != null
        fun clean(apps: List<CacheInfo>) { result = null; if (apps.isNotEmpty()) live?.run(apps) }
    }
}
