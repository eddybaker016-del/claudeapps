package com.example.news

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

enum class View { News, Saved, Feeds }

@OptIn(ExperimentalCoroutinesApi::class)
class NewsModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val writer = Dispatchers.IO.limitedParallelism(1)

    var settings by mutableStateOf(store.settings()); private set
    var view by mutableStateOf(View.News)
    /** Feed address per tab when the reader looks at one source only. */
    val only = mutableStateMapOf<Tab, String>()
    var now by mutableStateOf(System.currentTimeMillis()); private set
    var message by mutableStateOf<String?>(null)

    /** The tab on screen, which decides the colour of the clock and battery. */
    var showing by mutableStateOf(settings.tab)
    /** Pictures that couldn't be loaded; tried again after the next update. */
    val broken = mutableStateMapOf<String, Boolean>()

    private val loaded = mutableStateMapOf<String, Loaded>()
    private val failed = mutableStateMapOf<String, Boolean>()
    private val loading = mutableStateMapOf<String, Boolean>()
    private var ready by mutableStateOf(false)

    init {
        viewModelScope.launch {
            val old = withContext(Dispatchers.IO) { all().associate { it.url to store.loaded(it.url) } }
            old.forEach { (url, l) -> if (l != null) loaded.putIfAbsent(url, l) }
            ready = true
            refresh(settings.tab)
        }
    }

    private fun all() = BUILT_IN + settings.mine
    fun feeds(tab: Tab) = all().filter { it.tab == tab }
    fun isOn(f: Feed) = f.url !in settings.off
    fun failed(f: Feed) = failed[f.url] == true
    fun isLoading(tab: Tab) = !ready || feeds(tab).any { loading[it.url] == true }

    private fun active(tab: Tab) = feeds(tab).filter(::isOn)
    fun sources(tab: Tab) = active(tab).filter { loaded[it.url]?.stories?.isNotEmpty() == true }

    fun stories(tab: Tab): List<Story> {
        val one = only[tab]
        return merge(active(tab).filter { one == null || it.url == one }.mapNotNull { loaded[it.url]?.stories }, now)
    }

    fun status(tab: Tab): String {
        val on = active(tab)
        if (isLoading(tab)) return "Updating…"
        val at = on.mapNotNull { loaded[it.url]?.at }.maxOrNull()
        val bad = on.count(::failed)
        val time = at?.let {
            val d = Date(it)
            if (now - it < 20 * 3_600_000L) DateFormat.getTimeInstance(DateFormat.SHORT).format(d) else DateFormat.getDateInstance(DateFormat.MEDIUM).format(d)
        }
        return when {
            on.isEmpty() -> "All sources are off"
            bad == on.size && at == null -> "Couldn’t load. Check your internet, then pull down."
            bad == on.size -> "Couldn’t update. Stories from $time"
            bad > 0 -> "Updated $time. $bad ${if (bad == 1) "source" else "sources"} didn’t answer"
            else -> "Updated $time"
        }
    }

    fun tick() { now = System.currentTimeMillis() }

    /** Loads what is older than 15 minutes, or everything when asked. Only the open tab, to save data. */
    fun refresh(tab: Tab, force: Boolean = false) {
        tick()
        if (ready) active(tab).filter { force || now - (loaded[it.url]?.at ?: 0) > FRESH || failed(it) }.forEach(::load)
    }

    private fun load(f: Feed) {
        if (loading[f.url] == true) return
        loading[f.url] = true
        viewModelScope.launch {
            val got = withContext(Dispatchers.IO) { runCatching { fetch(f).stories } }
            got.onSuccess { stories ->
                val at = System.currentTimeMillis()
                // No date in the feed, or one that is still to come: the time the app first saw the story.
                val before = loaded[f.url]?.stories.orEmpty().associate { it.link to it.time }
                val l = Loaded(at, stories.take(60).map { it.copy(time = it.time?.takeIf { t -> t <= at } ?: before[it.link] ?: at) })
                loaded[f.url] = l
                failed.remove(f.url)
                stories.forEach { broken.remove(it.image) }
                withContext(writer) { store.keep(f.url, l) }
            }.onFailure { failed[f.url] = true }
            loading.remove(f.url)
            tick()
        }
    }

    private fun fetch(f: Feed): ParsedFeed = Parser.parse(Parser.decode(Http.get("https://" + f.url).first), f)

    private fun change(s: Settings) {
        settings = s
        viewModelScope.launch(writer) { store.keep(s) }
    }

    fun open(tab: Tab) {
        if (tab != settings.tab) change(settings.copy(tab = tab))
        refresh(tab)
    }

    fun markRead(s: Story) { if (s.link !in settings.read) change(settings.copy(read = (settings.read + s.link).takeLast(1500))) }

    fun isSaved(s: Story) = settings.saved.any { it.link == s.link }
    fun toggleSaved(s: Story) = change(
        settings.copy(saved = if (isSaved(s)) settings.saved.filter { it.link != s.link } else listOf(s) + settings.saved),
    )

    fun toggle(f: Feed) {
        val turnOn = !isOn(f)
        change(settings.copy(off = if (turnOn) settings.off - f.url else settings.off + f.url))
        if (only[f.tab] == f.url) only.remove(f.tab)
        if (turnOn) refresh(f.tab)
    }

    fun remove(f: Feed) {
        change(settings.copy(mine = settings.mine.filter { it != f }, off = settings.off - f.url))
        if (only[f.tab] == f.url) only.remove(f.tab)
        loaded.remove(f.url); failed.remove(f.url)
        viewModelScope.launch(writer) { store.forget(f.url) }
    }

    var adding by mutableStateOf(false); private set

    /** Takes a feed's address, or a site's own address when its page names its feed. */
    fun add(typed: String, tab: Tab, done: () -> Unit) {
        val url = typed.trim().replace(Regex("^(https?|feed)://", RegexOption.IGNORE_CASE), "")
        if (adding) return
        if (!Regex("[^\\s/]+\\.[^\\s/]{2,}(/\\S*)?").matches(url)) { message = "That is not a web address. Example: site.com/rss"; return }
        adding = true
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { find(url, tab) } }
            adding = false
            val feed = found.getOrNull()
            message = when {
                feed == null -> "No RSS feed found at this address"
                all().any { it.url == feed.url } -> "You already have this feed in ${all().first { it.url == feed.url }.tab.label}"
                else -> {
                    change(settings.copy(mine = settings.mine + feed))
                    load(feed)
                    done()
                    "${feed.name} added"
                }
            }
        }
    }

    private fun find(url: String, tab: Tab): Feed {
        fun feed(u: String, title: String) = Feed(u, title.take(40).ifBlank { u.substringBefore('/').removePrefix("www.") }, "Added by you", tab, true)
        val (bytes, address) = Http.get("https://$url")
        val text = Parser.decode(bytes)
        runCatching { Parser.parse(text, feed(url, "")) }.onSuccess { return feed(url, it.title) }
        val link = (Parser.feedIn(text, address) ?: error("No feed")).removePrefix("https://")
        return feed(link, fetch(feed(link, "")).title)
    }

    // ---- App updates ----
    var update by mutableStateOf<UpdateInfo?>(null); private set
    private var updating = false
    fun checkUpdate() { viewModelScope.launch { runCatching { Updater.check() }.onSuccess { if (it.versionCode > BuildConfig.VERSION_CODE) update = it } } }
    fun installUpdate(u: UpdateInfo) {
        if (updating) return
        updating = true
        message = "Downloading update…"
        viewModelScope.launch {
            runCatching { Updater.download(getApplication(), u) {} }
                .onSuccess { if (!Updater.install(getApplication(), it)) message = "Couldn’t open the installer" }
                .onFailure { message = "Update failed: ${it.message}" }
            updating = false
        }
    }

    private companion object { const val FRESH = 15 * 60_000L }
}
