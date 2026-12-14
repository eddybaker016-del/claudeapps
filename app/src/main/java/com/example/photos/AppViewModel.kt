package com.example.photos

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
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

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = AppDb.get(app).dao()

    private val device = MutableStateFlow<List<Photo>>(emptyList())
    private val favorites = dao.favorites().map { it.toSet() }
    private val backups = dao.backups()

    val backupProgress = MutableStateFlow<Pair<Int, Int>?>(null)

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

    fun refresh() {
        viewModelScope.launch {
            device.value = withContext(Dispatchers.IO) { MediaRepo.load(getApplication()) }
        }
    }

    // ------------------------------------------------------------ albums

    fun createAlbum(name: String, keys: List<String>) {
        viewModelScope.launch {
            val id = dao.addAlbum(AlbumEntity(name = name.trim()))
            if (keys.isNotEmpty()) dao.addItems(keys.map { AlbumItemEntity(id, it) })
        }
    }

    fun addToAlbum(id: Long, keys: List<String>) {
        viewModelScope.launch { dao.addItems(keys.map { AlbumItemEntity(id, it) }) }
    }

    fun removeFromAlbum(id: Long, keys: List<String>) {
        viewModelScope.launch { keys.chunked(500).forEach { dao.removeItems(id, it) } }
    }

    fun renameAlbum(id: Long, name: String) {
        viewModelScope.launch { dao.renameAlbum(id, name.trim()) }
    }

    fun deleteAlbum(id: Long) {
        viewModelScope.launch {
            dao.clearAlbum(id)
            dao.deleteAlbum(id)
        }
    }

    // ------------------------------------------------------------ favorites

    fun toggleFavorite(p: Photo) {
        viewModelScope.launch {
            if (p.favorite) dao.removeFavorite(p.key) else dao.addFavorite(FavoriteEntity(p.key))
        }
    }

    // ------------------------------------------------------------ backup

    fun backup(photos: List<Photo>) {
        val todo = photos.filter { !it.backedUp }.distinctBy { it.key }
        if (todo.isEmpty() || backupProgress.value != null) return
        viewModelScope.launch {
            todo.forEachIndexed { i, p ->
                backupProgress.value = (i + 1) to todo.size
                Vault.copy(getApplication(), p)?.let { dao.addBackup(it) }
            }
            backupProgress.value = null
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
}
