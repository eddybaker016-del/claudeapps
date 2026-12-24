package com.example.photos

import android.app.Activity
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

enum class Tab(val label: String, val icon: ImageVector) {
    Photos("Photos", Icons.Outlined.PhotoLibrary),
    Albums("Albums", Icons.Outlined.PhotoAlbum),
    Backup("Backed up", Icons.Outlined.CloudDone),
}

sealed interface Src {
    data object Library : Src
    data object Vault : Src
    data class Album(val id: Long) : Src
}

data class ViewerReq(val src: Src, val start: Int)

// ------------------------------------------------------------------ root

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosApp(vm: AppViewModel) {
    val ctx = LocalContext.current
    val library by vm.library.collectAsState()
    val vault by vm.vault.collectAsState()
    val albums by vm.albums.collectAsState()
    val progress by vm.backupProgress.collectAsState()
    val update by vm.update.collectAsState()
    var showSettings by remember { mutableStateOf(false) }

    var tab by remember { mutableStateOf(Tab.Photos) }
    var openAlbumId by remember { mutableStateOf<Long?>(null) }
    var picking by remember { mutableStateOf(false) }
    var pickSel by remember { mutableStateOf(setOf<String>()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var viewer by remember { mutableStateOf<ViewerReq?>(null) }
    var albumTarget by remember { mutableStateOf<List<Photo>?>(null) }
    var newAlbum by remember { mutableStateOf(false) }
    var renameAlbum by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<List<Photo>?>(null) }
    var confirmAlbumDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var pdfTarget by remember { mutableStateOf<List<Photo>?>(null) }
    val pdf by vm.pdf.collectAsState()
    val restoring by vm.restoreProgress.collectAsState()
    val message by vm.message.collectAsState()
    var confirmRestore by remember { mutableStateOf<List<Photo>?>(null) }
    val claude by vm.claude.collectAsState()
    var confirmShare by remember { mutableStateOf(false) }
    var confirmUnshare by remember { mutableStateOf(false) }
    // Album to share once a token is saved; -1 = just change the token.
    var tokenFor by remember { mutableStateOf<Long?>(null) }

    // ---- restoring backups to the phone's gallery. Android 9 and older need storage permission.
    var restoreAfterPermission by remember { mutableStateOf<List<Photo>?>(null) }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val items = restoreAfterPermission
        restoreAfterPermission = null
        if (ok && items != null) vm.restore(items)
        else if (!ok) Toast.makeText(ctx, "Photos needs storage access to put pictures back.", Toast.LENGTH_LONG).show()
    }
    fun restoreToPhone(items: List<Photo>) {
        selected = emptySet()
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            restoreAfterPermission = items
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            vm.restore(items)
        }
    }
    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(ctx, it, Toast.LENGTH_LONG).show()
            vm.message.value = null
        }
    }

    // ---- deleting from the phone (camera roll). Backed up copies are not touched.
    val scope = rememberCoroutineScope()
    var confirmPhoneDelete by remember { mutableStateOf<List<Photo>?>(null) }
    var legacyLeft by remember { mutableStateOf<List<Uri>>(emptyList()) }
    lateinit var runLegacy: (List<Uri>) -> Unit
    var systemLeft by remember { mutableStateOf<List<Uri>>(emptyList()) } // Android 11+: groups still to ask for
    lateinit var runSystem: (List<Uri>) -> Unit
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && legacyLeft.isNotEmpty()) {
            runLegacy(legacyLeft) // Android 10: permission given for one file, carry on.
        } else if (res.resultCode == Activity.RESULT_OK && systemLeft.isNotEmpty()) {
            runSystem(systemLeft)
        } else {
            legacyLeft = emptyList()
            systemLeft = emptyList()
            vm.refresh(force = true)
        }
    }
    runLegacy = { uris ->
        scope.launch {
            val (ask, left) = PhoneDelete.deleteDirect(ctx, uris)
            legacyLeft = left
            if (ask != null) {
                deleteLauncher.launch(IntentSenderRequest.Builder(ask).build())
            } else {
                vm.refresh(force = true)
            }
        }
    }
    runSystem = { uris ->
        systemLeft = uris.drop(PhoneDelete.GROUP)
        val request = if (PhoneDelete.systemAsks) PhoneDelete.systemRequest(ctx, uris.take(PhoneDelete.GROUP)) else null
        if (request != null) {
            deleteLauncher.launch(IntentSenderRequest.Builder(request).build()) // Android asks to confirm.
        } else {
            systemLeft = emptyList()
            Toast.makeText(ctx, "Some of these are already gone from the phone. Choose again.", Toast.LENGTH_LONG).show()
            vm.refresh(force = true)
        }
    }
    fun deleteFromPhone(items: List<Photo>) {
        val uris = PhoneDelete.phoneUris(items)
        if (uris.isEmpty()) return
        // Never delete an original while its backup copy is still being made.
        if (vm.isBackupPending(items.map { it.key })) {
            Toast.makeText(ctx, "Wait for the backup to finish before deleting these.", Toast.LENGTH_LONG).show()
            return
        }
        selected = emptySet()
        if (PhoneDelete.systemAsks) {
            legacyLeft = emptyList()
            runSystem(uris)
        } else {
            confirmPhoneDelete = items // Older Android: ask in the app first.
        }
    }

    val album = albums.firstOrNull { it.id == openAlbumId }
    val context: List<Photo> = when {
        album != null -> album.photos
        tab == Tab.Photos -> library
        tab == Tab.Backup -> vault
        else -> emptyList()
    }
    val chosen = context.filter { it.key in selected }
    // For the PDF: pages follow the order you tapped the photos in.
    val chosenInTapOrder = run {
        val byKey = context.associateBy { it.key }
        selected.mapNotNull { byKey[it] }
    }
    val source: Src = when {
        album != null -> Src.Album(album.id)
        tab == Tab.Backup -> Src.Vault
        else -> Src.Library
    }

    // An album that was deleted: leave its screen.
    LaunchedEffect(album, openAlbumId) { if (openAlbumId != null && album == null) openAlbumId = null }
    LaunchedEffect(tab, openAlbumId) { selected = emptySet() }

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(enabled = openAlbumId != null && !picking && selected.isEmpty()) { openAlbumId = null }
    BackHandler(enabled = picking) {
        picking = false
        pickSel = emptySet()
    }

    fun toggle(p: Photo) {
        selected = if (p.key in selected) selected - p.key else selected + p.key
    }

    Box(Modifier.fillMaxSize()) {
        if (picking && album != null) {
            val inAlbum = album.photos.map { it.key }.toSet()
            PickerScreen(
                candidates = library.filter { it.key !in inAlbum },
                picked = pickSel,
                onToggle = { p -> pickSel = if (p.key in pickSel) pickSel - p.key else pickSel + p.key },
                onCancel = {
                    picking = false
                    pickSel = emptySet()
                },
                onDone = {
                    vm.addToAlbum(album.id, pickSel.toList())
                    picking = false
                    pickSel = emptySet()
                },
            )
        } else {
            Scaffold(
                topBar = {
                    when {
                        selected.isNotEmpty() -> TopAppBar(
                            title = { Text("${selected.size}") },
                            navigationIcon = {
                                IconButton({ selected = emptySet() }) { Icon(Icons.Outlined.Close, "Clear selection") }
                            },
                            actions = {
                                if (selected.size < context.size) {
                                    IconButton({ selected = context.map { it.key }.toSet() }) {
                                        Icon(Icons.Outlined.SelectAll, "Select all")
                                    }
                                }
                                if (chosen.any { !it.video }) {
                                    IconButton({ pdfTarget = chosenInTapOrder.filter { !it.video } }) {
                                        Icon(Icons.Outlined.PictureAsPdf, "Make PDF")
                                    }
                                }
                                IconButton({ albumTarget = chosen }) { Icon(Icons.Outlined.CreateNewFolder, "Add to album") }
                                if (chosen.any { !it.backedUp }) {
                                    IconButton({
                                        vm.backup(chosen)
                                        selected = emptySet()
                                    }) { Icon(Icons.Outlined.CloudUpload, "Back up") }
                                }
                                if (album != null) {
                                    IconButton({
                                        vm.removeFromAlbum(album.id, chosen.map { it.key })
                                        selected = emptySet()
                                    }) { Icon(Icons.Outlined.RemoveCircleOutline, "Remove from album") }
                                }
                                if (album == null && tab == Tab.Photos) {
                                    IconButton({ deleteFromPhone(chosen) }) { Icon(Icons.Outlined.Delete, "Delete from phone") }
                                }
                                if (album == null && tab == Tab.Backup) {
                                    IconButton({ restoreToPhone(chosen) }) { Icon(Icons.Outlined.Restore, "Restore to phone") }
                                    IconButton({ confirmDelete = chosen }) { Icon(Icons.Outlined.Delete, "Delete backup") }
                                }
                            },
                        )
                        album != null -> TopAppBar(
                            title = { Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            navigationIcon = {
                                IconButton({ openAlbumId = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                            },
                            actions = {
                                IconButton({ picking = true }) { Icon(Icons.Outlined.AddPhotoAlternate, "Add photos") }
                                Box {
                                    IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("Rename") }, onClick = {
                                            menu = false
                                            renameAlbum = true
                                        })
                                        if (album.id in claude.shared) {
                                            DropdownMenuItem(text = { Text("Stop sharing with Claude") }, onClick = {
                                                menu = false
                                                confirmUnshare = true
                                            })
                                        } else {
                                            DropdownMenuItem(text = { Text("Share with Claude") }, onClick = {
                                                menu = false
                                                if (vm.hasClaudeToken()) confirmShare = true else tokenFor = album.id
                                            })
                                        }
                                        DropdownMenuItem(text = { Text("Delete album") }, onClick = {
                                            menu = false
                                            confirmAlbumDelete = true
                                        })
                                    }
                                }
                            },
                        )
                        else -> TopAppBar(
                            title = { Text(tab.label) },
                            actions = {
                                if (tab == Tab.Backup) {
                                    val onPhone = library.map { it.key }.toSet()
                                    val missing = vault.filter { it.key !in onPhone }
                                    if (missing.isNotEmpty()) {
                                        IconButton({ confirmRestore = missing }) {
                                            Icon(Icons.Outlined.Restore, "Restore all to phone")
                                        }
                                    }
                                }
                                IconButton({ showSettings = true }) {
                                    BadgedBox(badge = {
                                        if (update is UpdateState.Available || update is UpdateState.Ready) Badge()
                                    }) { Icon(Icons.Outlined.SystemUpdate, "App updates") }
                                }
                            },
                        )
                    }
                },
                bottomBar = {
                    if (album == null) {
                        NavigationBar {
                            Tab.entries.forEach { t ->
                                NavigationBarItem(
                                    selected = tab == t,
                                    onClick = { tab = t },
                                    icon = { Icon(t.icon, null) },
                                    label = { Text(t.label) },
                                )
                            }
                        }
                    }
                },
                floatingActionButton = {
                    if (album == null && tab == Tab.Albums && selected.isEmpty()) {
                        ExtendedFloatingActionButton(
                            onClick = { newAlbum = true },
                            icon = { Icon(Icons.Outlined.CreateNewFolder, null) },
                            text = { Text("New album") },
                        )
                    }
                },
            ) { pad ->
                Column(Modifier.padding(pad).fillMaxSize()) {
                    progress?.let { (i, n) ->
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text("Backing up $i of $n", style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { i.toFloat() / n }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    restoring?.let { (i, n) ->
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text("Restoring $i of $n to your phone", style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { i.toFloat() / n }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (album != null && (album.id in claude.shared || claude.error != null)) {
                        ClaudeBanner(claude, album)
                    }
                    when {
                        album != null ->
                            if (album.photos.isEmpty()) {
                                Empty("This album is empty", "Tap the add photos button at the top to fill it.")
                            } else {
                                PhotoGrid(
                                    photos = album.photos,
                                    selected = selected,
                                    onOpen = { viewer = ViewerReq(source, it) },
                                    onToggle = ::toggle,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        tab == Tab.Photos ->
                            if (library.isEmpty()) {
                                Empty("No photos or videos found", "Pictures and videos on your phone will show up here.")
                            } else {
                                PhotoGrid(
                                    photos = library,
                                    selected = selected,
                                    onOpen = { viewer = ViewerReq(source, it) },
                                    onToggle = ::toggle,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        tab == Tab.Albums ->
                            if (albums.isEmpty()) {
                                Empty("No albums yet", "Tap New album to group photos your own way.")
                            } else {
                                AlbumsGrid(albums, shared = claude.shared, onOpen = { openAlbumId = it })
                            }
                        else ->
                            if (vault.isEmpty()) {
                                Empty("Nothing backed up yet", "Press and hold photos on the Photos tab, then tap the upload button.")
                            } else {
                                PhotoGrid(
                                    photos = vault,
                                    selected = selected,
                                    onOpen = { viewer = ViewerReq(source, it) },
                                    onToggle = ::toggle,
                                    modifier = Modifier.fillMaxSize(),
                                    showBadge = false,
                                )
                            }
                    }
                }
            }
        }

        viewer?.let { req ->
            val list = when (val s = req.src) {
                Src.Library -> library
                Src.Vault -> vault
                is Src.Album -> albums.firstOrNull { it.id == s.id }?.photos ?: emptyList()
            }
            Viewer(
                photos = list,
                start = req.start,
                inVault = req.src == Src.Vault,
                onClose = { viewer = null },
                onFav = vm::toggleFavorite,
                onAlbum = { albumTarget = listOf(it) },
                onBackup = { vm.backup(listOf(it)) },
                onDelete = { confirmDelete = listOf(it) },
                onRestore = { restoreToPhone(listOf(it)) },
                onDeleteFromPhone = { deleteFromPhone(listOf(it)) },
            )
        }
    }

    // ------------------------------------------------------------------ dialogs

    albumTarget?.let { targets ->
        AlbumPickerDialog(
            albums = albums,
            onPick = { id ->
                vm.addToAlbum(id, targets.map { it.key })
                albumTarget = null
                selected = emptySet()
            },
            onCreate = { name ->
                vm.createAlbum(name, targets.map { it.key })
                albumTarget = null
                selected = emptySet()
            },
            onDismiss = { albumTarget = null },
        )
    }

    if (newAlbum) {
        NameDialog("New album", "", "Create", onConfirm = {
            vm.createAlbum(it, emptyList())
            newAlbum = false
        }, onDismiss = { newAlbum = false })
    }

    if (renameAlbum && album != null) {
        NameDialog("Rename album", album.name, "Save", onConfirm = {
            vm.renameAlbum(album.id, it)
            renameAlbum = false
        }, onDismiss = { renameAlbum = false })
    }

    if (confirmAlbumDelete && album != null) {
        AlertDialog(
            onDismissRequest = { confirmAlbumDelete = false },
            title = { Text("Delete \"${album.name}\"?") },
            text = { Text("The photos stay on your phone. Only the album is removed.") },
            confirmButton = {
                TextButton({
                    vm.deleteAlbum(album.id)
                    confirmAlbumDelete = false
                }) { Text("Delete album") }
            },
            dismissButton = { TextButton({ confirmAlbumDelete = false }) { Text("Cancel") } },
        )
    }

    confirmDelete?.let { victims ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${victims.size} from backup?") },
            text = { Text("This removes the copy from the app's gallery. If the original was already deleted from your phone, it will be gone for good.") },
            confirmButton = {
                TextButton({
                    vm.deleteBackups(victims)
                    confirmDelete = null
                    selected = emptySet()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("Cancel") } },
        )
    }

    confirmRestore?.let { items ->
        val n = items.size
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text(if (n == 1) "Restore 1 item to your phone?" else "Restore $n items to your phone?") },
            text = {
                Text(
                    "These are no longer in your phone's gallery. They'll be copied back into a Restored folder " +
                        "(Pictures/Restored, Movies/Restored). The backup copies stay in the app.",
                )
            },
            confirmButton = {
                TextButton({
                    confirmRestore = null
                    restoreToPhone(items)
                }) { Text("Restore") }
            },
            dismissButton = { TextButton({ confirmRestore = null }) { Text("Cancel") } },
        )
    }

    confirmPhoneDelete?.let { victims ->
        val n = victims.size
        AlertDialog(
            onDismissRequest = { confirmPhoneDelete = null },
            title = { Text(if (n == 1) "Delete from your phone?" else "Delete $n items from your phone?") },
            text = { Text("They'll be removed from your phone's gallery for good. Anything you backed up stays in the app.") },
            confirmButton = {
                TextButton({
                    confirmPhoneDelete = null
                    runLegacy(PhoneDelete.phoneUris(victims))
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmPhoneDelete = null }) { Text("Cancel") } },
        )
    }

    pdfTarget?.let { photos ->
        PdfNameDialog(
            count = photos.size,
            onConfirm = { name ->
                vm.makePdf(photos, name)
                pdfTarget = null
                selected = emptySet()
            },
            onDismiss = { pdfTarget = null },
        )
    }

    if (pdf != PdfState.Idle) {
        PdfStatusDialog(
            state = pdf,
            onOpen = { uri ->
                if (!PdfMaker.open(ctx, uri)) {
                    Toast.makeText(ctx, "No app to open PDFs. Try Share instead.", Toast.LENGTH_LONG).show()
                }
            },
            onShare = {
                if (!PdfMaker.share(ctx, it)) {
                    Toast.makeText(ctx, "No app to share with.", Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { vm.closePdf() },
        )
    }

    if (showSettings) {
        SettingsDialog(
            update = update,
            onCheck = { vm.checkUpdate() },
            onDownload = vm::downloadUpdate,
            onInstall = {
                if (!Updater.install(ctx, it)) {
                    Toast.makeText(ctx, "Couldn't open the installer.", Toast.LENGTH_LONG).show()
                }
            },
            onClaudeToken = {
                showSettings = false
                tokenFor = -1L
            },
            onDismiss = { showSettings = false },
        )
    }

    tokenFor?.let { target ->
        ClaudeTokenDialog(
            current = remember { ClaudeShare.token(ctx) },
            onSaved = {
                vm.saveClaudeToken(it)
                tokenFor = null
                if (target >= 0 && album?.id == target) confirmShare = true
                else if (claude.shared.isNotEmpty()) ClaudeShare.syncSoon(ctx)
            },
            onDismiss = { tokenFor = null },
        )
    }

    if (confirmShare && album != null) {
        val pictures = album.photos.count { !it.video }
        val videos = album.photos.size - pictures
        AlertDialog(
            onDismissRequest = { confirmShare = false },
            title = { Text("Share \"${album.name}\" with Claude?") },
            text = {
                Text(
                    "Only this album's pictures ($pictures) are copied to your private Claude-apps repo on GitHub, " +
                        "so Claude can see them. Nothing else on your phone is shared. They're resized and their " +
                        "location data is removed." +
                        (if (videos > 0) " Videos aren't sent." else "") +
                        " Photos you add to the album later are shared too, and photos you take out are removed.",
                )
            },
            confirmButton = {
                TextButton({
                    vm.shareWithClaude(album.id)
                    confirmShare = false
                }) { Text("Share") }
            },
            dismissButton = { TextButton({ confirmShare = false }) { Text("Cancel") } },
        )
    }

    if (confirmUnshare && album != null) {
        AlertDialog(
            onDismissRequest = { confirmUnshare = false },
            title = { Text("Stop sharing \"${album.name}\"?") },
            text = {
                Text(
                    "Its pictures are deleted from the Claude-apps repo, so Claude can't see them anymore. " +
                        "Your photos and the album stay on your phone. (GitHub keeps old versions in the repo's " +
                        "history, which is private to you.)",
                )
            },
            confirmButton = {
                TextButton({
                    vm.stopSharingWithClaude(album.id)
                    confirmUnshare = false
                }) { Text("Stop sharing") }
            },
            dismissButton = { TextButton({ confirmUnshare = false }) { Text("Cancel") } },
        )
    }
}

/** Shows on a shared album: how far the upload got, or what went wrong. */
@Composable
private fun ClaudeBanner(claude: ClaudeShare.Status, album: AlbumUi) {
    val shared = album.id in claude.shared
    val p = claude.progress[album.id]
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (shared) {
            val mb = claude.bytes / 1_000_000
            val line = when {
                p != null && p.done < p.total && claude.working -> "Sharing with Claude: ${p.done} of ${p.total} pictures uploaded"
                p != null && p.done < p.total -> "Shared with Claude: ${p.done} of ${p.total} pictures uploaded, the rest when online"
                p != null -> "Shared with Claude: ${p.done} pictures"
                else -> "Shared with Claude"
            }
            Text("$line ($mb MB of 1 GB used)", style = MaterialTheme.typography.bodySmall)
            if (p != null && p.done < p.total && p.total > 0) {
                LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
            }
        }
        claude.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}
