package com.example.photos

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class AlbumUi(val id: Long, val name: String, val photos: List<Photo>)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data class Ready(val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

sealed interface PdfState {
    data object Idle : PdfState
    data class Making(val done: Int, val total: Int) : PdfState
    data class Done(val uri: Uri, val name: String) : PdfState
    data class Error(val message: String) : PdfState
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val pdf = MutableStateFlow<PdfState>(PdfState.Idle)

    fun makePdf(photos: List<Photo>, name: String) {
        if (pdf.value is PdfState.Making) return
        val images = photos.filter { !it.video }
        if (images.isEmpty()) return
        val fileName = PdfMaker.cleanName(name)
        pdf.value = PdfState.Making(0, images.size)
        viewModelScope.launch {
            pdf.value = try {
                val uri = PdfMaker.make(getApplication(), images, fileName) { d, t -> pdf.value = PdfState.Making(d, t) }
                PdfState.Done(uri, fileName)
            } catch (e: Throwable) {
                PdfState.Error("The PDF couldn't be made. Try fewer photos, or check that your phone has free space.")
            }
        }
    }

    fun closePdf() {
        if (pdf.value !is PdfState.Making) pdf.value = PdfState.Idle
    }

    private val db = AppDb.get(app)
    private val dao = db.dao()
    private val prefs = app.getSharedPreferences("photos", Context.MODE_PRIVATE)
    val update = MutableStateFlow<UpdateState>(UpdateState.Idle)

    private val device = MutableStateFlow<List<Photo>>(emptyList())
    private val favorites = dao.favorites().map { it.toSet() }
    private val backups = dao.backups()

    val backupProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    /** A one-off note for the screen to show, such as when a restore ends or a backup failed. */
    val message = MutableStateFlow<String?>(null)

    /** Every picture on the phone, flagged with favorite / backed up. */
    val library: StateFlow<List<Photo>> = combine(device, favorites, backups) { d, f, b ->
        val done = b.map { it.sourceUri }.toSet()
        d.map { it.copy(favorite = it.key in f, backedUp = it.key in done) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The app's own gallery: copies that survive even if the original is deleted from the phone. */
    val vault: StateFlow<List<Photo>> = combine(backups, favorites) { b, f ->
        b.sortedByDescending { it.dateTaken }.map {
            Photo(
                key = it.sourceUri,
                uri = Uri.fromFile(File(it.vaultPath)),
                date = it.dateTaken,
                name = it.name,
                w = it.width,
                h = it.height,
                backedUp = true,
                favorite = it.sourceUri in f,
                video = it.isVideo,
                duration = it.duration,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Custom albums. A photo shows from the phone if it is still there, otherwise from the backup. */
    val albums: StateFlow<List<AlbumUi>> = combine(dao.albums(), dao.albumItems(), library, vault) { a, items, lib, v ->
        val byKey = HashMap<String, Photo>()
        v.forEach { byKey[it.key] = it }
        lib.forEach { byKey[it.key] = it }
        a.map { al ->
            val photos = items.filter { it.albumId == al.id }
                .mapNotNull { byKey[it.uri] }
                .sortedByDescending { it.date }
            AlbumUi(al.id, al.name, photos)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ------------------------------------------------------------ share with Claude

    /** Which albums are shared with Claude, and how far their upload got. */
    val claude = ClaudeShare.status

    init {
        ClaudeShare.init(app)
    }

    fun shareWithClaude(id: Long) = ClaudeShare.share(getApplication(), id)
    fun stopSharingWithClaude(id: Long) = ClaudeShare.unshare(getApplication(), id)
    fun hasClaudeToken() = ClaudeShare.token(getApplication()).isNotBlank()
    fun saveClaudeToken(token: String) = ClaudeShare.setToken(getApplication(), token)

    /** After any album change: if something is shared, bring Claude's copy up to date. */
    private fun claudeChanged() {
        if (ClaudeShare.status.value.shared.isNotEmpty()) ClaudeShare.syncSoon(getApplication())
    }

    private var loadJob: Job? = null
    private var lastStamp: String? = null

    /**
     * Reads the phone's library again, but only if it changed since the last read.
     * [force] always reloads (after a permission change or a delete).
     */
    fun refresh(force: Boolean = false) {
        if (!force && loadJob?.isActive == true) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val stamp = withContext(Dispatchers.IO) { MediaRepo.stamp(app) }
            if (!force && stamp != null && stamp == lastStamp) return@launch
            device.value = withContext(Dispatchers.IO) { MediaRepo.load(app) }
            lastStamp = stamp
        }
    }

    // ------------------------------------------------------------ albums

    fun createAlbum(name: String, keys: List<String>) {
        viewModelScope.launch {
            val id = dao.addAlbum(AlbumEntity(name = name.trim()))
            if (keys.isNotEmpty()) dao.addItems(keys.map { AlbumItemEntity(id, it) })
        }
        backupKeys(keys)
    }

    fun addToAlbum(id: Long, keys: List<String>) {
        viewModelScope.launch {
            dao.addItems(keys.map { AlbumItemEntity(id, it) })
            claudeChanged()
        }
        backupKeys(keys)
    }

    /** Anything put in an album is backed up too, so the album survives deleting the original. */
    private fun backupKeys(keys: List<String>) {
        val wanted = keys.toSet()
        backup(library.value.filter { it.key in wanted })
    }

    fun removeFromAlbum(id: Long, keys: List<String>) {
        viewModelScope.launch {
            keys.chunked(500).forEach { dao.removeItems(id, it) }
            claudeChanged()
        }
    }

    fun renameAlbum(id: Long, name: String) {
        viewModelScope.launch {
            dao.renameAlbum(id, name.trim())
            claudeChanged()
        }
    }

    fun deleteAlbum(id: Long) {
        viewModelScope.launch {
            dao.clearAlbum(id)
            dao.deleteAlbum(id)
            claudeChanged()
        }
    }

    // ------------------------------------------------------------ favorites

    fun toggleFavorite(p: Photo) {
        viewModelScope.launch {
            if (p.favorite) dao.removeFavorite(p.key) else dao.addFavorite(FavoriteEntity(p.key))
        }
    }

    // ------------------------------------------------------------ backup

    // Waiting list for backups. New requests join the queue instead of being dropped
    // while another backup is still running. Only touched on the main thread.
    private val backupQueue = LinkedHashMap<String, Photo>()
    private var backupJob: Job? = null
    private var backingUpKey: String? = null

    /** True while any of these is waiting for, or in the middle of, its backup copy. */
    fun isBackupPending(keys: Collection<String>): Boolean =
        keys.any { it in backupQueue || it == backingUpKey }

    fun backup(photos: List<Photo>) {
        photos.filter { !it.backedUp && it.uri.scheme == "content" }
            .forEach { backupQueue.putIfAbsent(it.key, it) }
        if (backupQueue.isEmpty() || backupJob?.isActive == true) return
        backupJob = viewModelScope.launch {
            var done = 0
            var failed = 0
            while (backupQueue.isNotEmpty()) {
                val key = backupQueue.keys.first()
                val p = backupQueue.remove(key) ?: continue
                done++
                backupProgress.value = done to (done + backupQueue.size)
                backingUpKey = p.key
                if (dao.backupFor(p.key) == null) {
                    val copy = Vault.copy(getApplication(), p)
                    if (copy != null) dao.addBackup(copy) else failed++
                }
                backingUpKey = null
            }
            backupProgress.value = null
            if (failed > 0) {
                message.value = (if (failed == 1) "1 item couldn't be backed up." else "$failed items couldn't be backed up.") +
                    " Check that your phone has free space, then try again."
            }
        }
    }

    /** Removes the copy from the app's gallery. The original on the phone is never touched. */
    fun deleteBackups(photos: List<Photo>) {
        viewModelScope.launch {
            photos.forEach { p ->
                dao.backupFor(p.key)?.let {
                    Vault.delete(it.vaultPath)
                    dao.removeBackup(it.sourceUri)
                }
            }
        }
    }

    // ------------------------------------------------------------ restore

    val restoreProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    /**
     * Copies backed up items back into the phone's gallery. The backup copies stay.
     * Items whose original is still on the phone are skipped, so nothing is doubled.
     */
    fun restore(photos: List<Photo>) {
        if (restoreProgress.value != null) return
        val onPhone = library.value.map { it.key }.toSet()
        val todo = photos.filter { it.key !in onPhone }
        val skipped = photos.size - todo.size
        if (todo.isEmpty()) {
            message.value = if (photos.size == 1) "This one is already in your phone's gallery."
            else "All of these are already in your phone's gallery."
            return
        }
        viewModelScope.launch {
            val app = getApplication<Application>()
            var ok = 0
            todo.forEachIndexed { i, p ->
                restoreProgress.value = (i + 1) to todo.size
                val b = dao.backupFor(p.key) ?: return@forEachIndexed
                val newUri = Vault.restore(app, b) ?: return@forEachIndexed
                val new = newUri.toString()
                db.withTransaction {
                    dao.rekeyBackup(p.key, new)
                    dao.rekeyAlbumItems(p.key, new)
                    dao.rekeyFavorite(p.key, new)
                }
                ok++
            }
            restoreProgress.value = null
            refresh(force = true)
            claudeChanged()
            val failed = todo.size - ok
            message.value = buildString {
                append(if (ok == 1) "Restored 1 item" else "Restored $ok items")
                append(" to your phone's gallery (Restored folder). The backup is kept.")
                if (skipped > 0) append(" $skipped already on your phone.")
                if (failed > 0) append(" $failed couldn't be restored.")
            }
        }
    }

    // ------------------------------------------------------------ updates (the only network use)

    /** Checks quietly when the app opens, at most every 6 hours. */
    fun autoCheck() {
        val sixHours = 6L * 60 * 60 * 1000
        if (System.currentTimeMillis() - prefs.getLong("lastCheck", 0) > sixHours) checkUpdate(silent = true)
    }

    fun checkUpdate(silent: Boolean = false) {
        val s = update.value
        if (s is UpdateState.Checking || s is UpdateState.Downloading || s is UpdateState.Ready) return
        viewModelScope.launch {
            update.value = UpdateState.Checking
            update.value = try {
                val info = Updater.check()
                prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
                if (info.versionCode > BuildConfig.VERSION_CODE) UpdateState.Available(info) else UpdateState.UpToDate
            } catch (e: Exception) {
                if (silent) UpdateState.Idle
                else UpdateState.Error("Couldn't check for updates. Make sure you're online and try again.")
            }
        }
    }

    fun downloadUpdate(info: UpdateInfo) {
        if (update.value is UpdateState.Downloading) return
        viewModelScope.launch {
            update.value = UpdateState.Downloading(0)
            update.value = try {
                UpdateState.Ready(Updater.download(getApplication(), info) { update.value = UpdateState.Downloading(it) })
            } catch (e: SecurityException) {
                UpdateState.Error("The downloaded file didn't pass the safety check, so it wasn't installed.")
            } catch (e: Exception) {
                UpdateState.Error("The download didn't finish. Try again.")
            }
        }
    }
}
