package com.example.cleaner

import android.app.Application
import android.media.MediaScannerConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Page(val title: String, val groups: List<Group> = emptyList()) {
    Home("Cleaner"),
    Photos("Photos and videos", listOf(Group.Duplicates, Group.Similar, Group.Blurry, Group.Screenshots, Group.Videos)),
    Chats("Chat photos and videos", listOf(Group.ChatPhotos, Group.ChatVideos, Group.ChatOther)),
    Junk("Junk files", listOf(Group.Junk, Group.Empty)),
    Files("Files", listOf(Group.Installers, Group.Downloads, Group.Largest)),
    Leftovers("Leftover folders", listOf(Group.Leftovers)),
    Apps("Apps"),
    Cache("Cache"),
    Browsers("Browsers"),
    Trash("Trash"),
    Shrink("Make photos smaller"),
    Folders("Folder sizes"),
    Auto("Automatic cleaning"),
    Status("Phone status"),
}

data class Used(val total: Long, val free: Long, val photos: Long, val files: Long, val trash: Long)
/** What "Clean now" can do. */
enum class Quick { Junk, Installers, Copies, Cache }

data class Message(val text: String, val undo: List<Trashed> = emptyList())

class CleanerModel(app: Application) : AndroidViewModel(app) {
    val phone = Phone(app)
    private val trash = Trash(phone.root)
    val auto = Auto(app)

    var page by mutableStateOf(Page.Home); private set

    /** A message from the page before would cover the bottom of the new one. */
    fun open(p: Page) { page = p; message = null; folder = phone.root.path }

    /** The folder shown on the folder sizes page. */
    var folder by mutableStateOf(phone.root.path)

    var files by mutableStateOf(phone.canSeeFiles()); private set
    var usage by mutableStateOf(phone.canSeeUsage()); private set
    var scanning by mutableStateOf(false); private set
    /** "120 of 900" while photos are checked for blur, else null. */
    var blurStep by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    var items by mutableStateOf(listOf<Item>()); private set
    var ticked by mutableStateOf(setOf<String>()); private set
    /** Every file seen in the last scan. */
    var all by mutableStateOf(listOf<Entry>()); private set
    var shrinkable by mutableStateOf(listOf<Item>()); private set
    var browsers by mutableStateOf(listOf<Phone.Browser>()); private set
    var apps by mutableStateOf<Apps?>(null); private set
    var trashed by mutableStateOf(listOf<Trashed>()); private set
    var used by mutableStateOf<Used?>(null); private set
    var message by mutableStateOf<Message?>(null)
    private var scanJob: Job? = null
    private var appsJob: Job? = null
    private var scanned = false

    fun on(p: Page) = if (p == Page.Shrink) shrinkable else if (p.groups.isEmpty()) emptyList() else items.filter { it.group in p.groups }
    fun chosen(p: Page) = on(p).filter { it.path in ticked }

    /** Coming back from a settings page, Android's uninstall screen, or another app. */
    fun resume() {
        files = phone.canSeeFiles(); usage = phone.canSeeUsage()
        if (usage) loadApps()
        if (files && !scanned) scan() else if (files) viewModelScope.launch { refresh() }
    }

    private fun loadApps() {
        appsJob?.cancel()
        appsJob = viewModelScope.launch {
            browsers = withContext(Dispatchers.IO) { runCatching { phone.browsers() }.getOrDefault(emptyList()) }
            val a = withContext(Dispatchers.IO) { runCatching { phone.apps(System.currentTimeMillis()) }.getOrNull() }
            if (a != null) apps = a
        }
    }

    private suspend fun refresh() = withContext(Dispatchers.IO) {
        val t = trash.list(); val total = phone.total(); val free = phone.free()
        withContext(Dispatchers.Main) {
            trashed = t
            used = (used ?: Used(total, free, 0, 0, 0)).copy(total = total, free = free, trash = t.sumOf { it.size })
        }
    }

    fun scan() {
        scanJob?.cancel()
        scanned = true; scanning = true; blurStep = null
        scanJob = viewModelScope.launch {
            val me = coroutineContext[Job]
            try {
                val (all, found) = withContext(Dispatchers.IO) {
                    trash.purge(System.currentTimeMillis())
                    val all = ArrayList<Entry>()
                    Rules.walk(phone.root) { ensureActive(); all += it }
                    val names = phone.appNames()
                    val left = Rules.leftovers(phone.root, names, phone.removedSince(names))
                    val now = System.currentTimeMillis()
                    val junk = Rules.junk(phone.root, all, left, now)
                    val taken = junk.map { it.path }.toSet()
                    all to (left + junk + Rules.emptyFolders(phone.root, now) +
                        Rules.sort(phone.root, all.filter { it.path !in taken }, left, now, phone::apkState) { ensureActive(); Rules.hash(it) })
                }
                this@CleanerModel.all = all
                shrinkable = Shrink.candidates(phone.root, all)
                items = found
                ticked = found.filter { it.suggested }.map { it.path }.toSet()
                val media = all.filter(Rules::isMedia).sumOf { it.size }
                used = Used(phone.total(), phone.free(), media, all.sumOf { it.size } - media, used?.trash ?: 0)
                refresh()
                scanning = false
                checkPhotos(all, found)
            } finally {
                // A scan that was replaced ends after the new one began, and must not mark that one as finished.
                if (scanJob === me) { scanning = false; blurStep = null }
            }
        }
    }

    /** Measures every photo once, then offers look-alikes and blurry ones. */
    private suspend fun checkPhotos(all: List<Entry>, found: List<Item>) {
        val todo = Rules.blurCandidates(phone.root, all, found.flatMap { listOfNotNull(it.path, it.keeper) }.toSet())
        val seen = ArrayList<Pair<Entry, Rules.Look>>()
        for ((n, part) in todo.chunked(24).withIndex()) {
            blurStep = "${seen.size} of ${todo.size}"
            seen += coroutineScope {
                part.chunked(8).map { p -> async(Dispatchers.Default) { p.map { ensureActive(); it to phone.look(it) } } }.awaitAll().flatten()
            }
            if (n % 20 == 19) withContext(Dispatchers.IO) { phone.saveLooks(todo) }
        }
        val alike = withContext(Dispatchers.Default) { Rules.similar(seen) }
        val taken = alike.flatMap { listOf(it.path, it.keeper) }.toSet()
        // What you moved meanwhile must not come back on the list.
        val here = withContext(Dispatchers.IO) { (alike + seen.filter { (e, l) -> Blur.isBlurry(l.sharp) && e.path !in taken }.map { (e, _) -> Item(Group.Blurry, e.path, e.size, e.modified) }).filter { java.io.File(it.path).exists() } }
        items = items + here
        withContext(Dispatchers.IO) { phone.saveLooks(todo) }
    }

    fun tick(i: Item) { ticked = if (i.path in ticked) ticked - i.path else ticked + i.path }
    fun tickAll(list: List<Item>) {
        val paths = list.map { it.path }.toSet()
        ticked = if (ticked.containsAll(paths)) ticked - paths else ticked + paths
    }

    /** One change at a time, so a double tap can't do anything twice. */
    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { block(); refresh() } finally { busy = false } }
    }

    fun move(p: Page) {
        val list = chosen(p)
        work {
            val now = System.currentTimeMillis()
            val moved = withContext(Dispatchers.IO) { list.filter { trash.put(it, now) } }
            forget(list)
            adjust(moved, -1)
            tellGalleries(moved.map { it.path })
            val paths = moved.map { it.path }.toSet()
            val undo = withContext(Dispatchers.IO) { trash.list().filter { it.from in paths && it.at == now } }
            val skipped = list.size - moved.size
            message = Message("${moved.size} moved to trash" + if (skipped > 0) ". $skipped left alone: changed since the scan" else "", undo)
        }
    }

    /** For "Clean now": what each part would clean. */
    fun quick(q: Quick): List<Item> = when (q) {
        Quick.Junk -> items.filter { it.group in THROWAWAY }
        Quick.Installers -> items.filter { it.group == Group.Installers && it.suggested }
        Quick.Copies -> items.filter { it.group == Group.Duplicates && it.suggested }
        Quick.Cache -> emptyList()
    }

    /** Junk and installers are deleted for good, exact copies go to the trash, then [next] clears the cache. */
    fun cleanNow(parts: Set<Quick>, next: () -> Unit) {
        val gone = (parts - Quick.Copies).flatMap(::quick); val copies = if (Quick.Copies in parts) quick(Quick.Copies) else emptyList()
        work {
            val now = System.currentTimeMillis()
            val (deleted, moved) = withContext(Dispatchers.IO) { gone.filter { trash.throwAway(it) } to copies.filter { trash.put(it, now) } }
            forget(gone + copies); adjust(deleted + moved, -1)
            tellGalleries((deleted + moved).map { it.path })
            val text = listOfNotNull(
                deleted.sumOf { it.size }.let { if (deleted.isNotEmpty()) "${size(it)} freed" else null },
                if (moved.isNotEmpty()) "${moved.size} ${if (moved.size == 1) "copy" else "copies"} moved to trash" else null,
            )
            if (text.isNotEmpty()) message = Message(text.joinToString(", "))
            next()
        }
    }

    /** Deletes junk for good. */
    fun throwAway(p: Page) {
        val list = chosen(p)
        work {
            val deleted = withContext(Dispatchers.IO) { list.filter { trash.throwAway(it) } }
            forget(list); adjust(deleted, -1)
            tellGalleries(deleted.map { it.path })
            message = Message("${deleted.size} deleted, ${size(deleted.sumOf { it.size })} freed")
        }
    }

    private fun forget(list: List<Item>) {
        val gone = list.toSet(); val paths = list.map { it.path }.toSet()
        items = items.filter { it !in gone }; ticked = ticked - paths
        all = all.filter { it.path !in paths }; shrinkable = shrinkable.filter { it.path !in paths }
    }

    var shrinkStep by mutableStateOf<String?>(null); private set
    fun shrink() {
        val list = chosen(Page.Shrink)
        work {
            var saved = 0L; var done = 0
            try {
                for ((n, i) in list.withIndex()) {
                    shrinkStep = "${n + 1} of ${list.size}"
                    val s = withContext(Dispatchers.IO) { Shrink.shrink(i, trash, System.currentTimeMillis()) }
                    if (s > 0) { saved += s; done++ }
                }
            } finally { shrinkStep = null }
            tellGalleries(list.map { it.path })
            message = Message(if (done == 0) "These photos can't get much smaller" else "$done made smaller, ${size(saved)} less. Originals are in the trash")
            scan()
        }
    }

    private fun adjust(list: List<Item>, sign: Int) {
        var media = 0L; var other = 0L
        list.forEach { if (Rules.isMedia(Entry(it.path, it.size, it.modified))) media += it.size else other += it.size }
        used = used?.let { it.copy(photos = it.photos + sign * media, files = it.files + sign * other) }
    }

    fun restore(list: List<Trashed>) = work {
        val back = withContext(Dispatchers.IO) { list.mapNotNull { trash.restore(it) } }
        tellGalleries(back)
        message = Message(if (back.size == list.size) "${back.size} restored" else "${back.size} restored, ${list.size - back.size} could not be")
        scan()
    }

    fun empty() {
        val list = trashed
        work {
            val before = phone.free()
            withContext(Dispatchers.IO) { trash.delete(list) }
            val freed = phone.free() - before
            message = Message(if (freed > 1_000_000) "${size(freed)} freed" else "Trash emptied")
        }
    }

    /** So the gallery and other apps notice right away. */
    private fun tellGalleries(paths: List<String>) {
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(getApplication(), paths.toTypedArray(), null, null)
    }

    // ---- App updates ----
    var update by mutableStateOf<UpdateInfo?>(null); private set
    fun checkUpdate() { viewModelScope.launch { runCatching { Updater.check() }.onSuccess { if (it.versionCode > BuildConfig.VERSION_CODE) update = it } } }
    fun installUpdate(u: UpdateInfo) {
        message = Message("Downloading update…")
        viewModelScope.launch {
            runCatching { Updater.download(getApplication(), u) {} }
                .onSuccess { if (!Updater.install(getApplication(), it)) message = Message("Couldn't open the installer") }
                .onFailure { message = Message("Update failed: ${it.message}") }
        }
    }
}
