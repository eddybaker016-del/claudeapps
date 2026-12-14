package com.example.photos

import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.SelectAll
import android.widget.Toast
import java.text.SimpleDateFormat as PdfDateFormat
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
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    // ---- deleting from the phone (camera roll). Backed up copies are not touched.
    val scope = rememberCoroutineScope()
    var confirmPhoneDelete by remember { mutableStateOf<List<Photo>?>(null) }
    var legacyLeft by remember { mutableStateOf<List<Uri>>(emptyList()) }
    lateinit var runLegacy: (List<Uri>) -> Unit
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && legacyLeft.isNotEmpty()) {
            runLegacy(legacyLeft) // Android 10: permission given for one file, carry on.
        } else {
            legacyLeft = emptyList()
            vm.refresh()
        }
    }
    runLegacy = { uris ->
        scope.launch {
            val (ask, left) = PhoneDelete.deleteDirect(ctx, uris)
            legacyLeft = left
            if (ask != null) {
                deleteLauncher.launch(IntentSenderRequest.Builder(ask).build())
            } else {
                vm.refresh()
            }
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
        val request = PhoneDelete.systemRequest(ctx, uris)
        if (request != null) {
            legacyLeft = emptyList()
            deleteLauncher.launch(IntentSenderRequest.Builder(request).build()) // Android asks to confirm.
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
                                AlbumsGrid(albums, onOpen = { openAlbumId = it })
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
            onDismiss = { showSettings = false },
        )
    }
}

// ------------------------------------------------------------------ grids

@Composable
fun Empty(title: String, body: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun PhotoGrid(
    photos: List<Photo>,
    selected: Set<String>,
    onOpen: (Int) -> Unit,
    onToggle: (Photo) -> Unit,
    modifier: Modifier = Modifier,
    showBadge: Boolean = true,
) {
    val fmt = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
    val groups = remember(photos) { photos.withIndex().groupBy { fmt.format(Date(it.value.date)) } }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        modifier = modifier,
        contentPadding = PaddingValues(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        groups.forEach { (month, entries) ->
            item(key = "month-$month", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    month,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp),
                )
            }
            items(entries, key = { it.value.key }) { (index, photo) ->
                Thumb(
                    p = photo,
                    selected = photo.key in selected,
                    anySelected = selected.isNotEmpty(),
                    showBadge = showBadge,
                    onOpen = { onOpen(index) },
                    onToggle = { onToggle(photo) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumb(
    p: Photo,
    selected: Boolean,
    anySelected: Boolean,
    showBadge: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    val ctx = LocalContext.current
    Box(
        Modifier
            .aspectRatio(1f)
            .combinedClickable(onClick = { if (anySelected) onToggle() else onOpen() }, onLongClick = onToggle),
    ) {
        AsyncImage(
            model = ImageRequest.Builder(ctx).data(p.uri).size(300).build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .then(if (selected) Modifier.padding(10.dp).clip(RoundedCornerShape(8.dp)) else Modifier),
        )
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle, "Selected",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
            )
        }
        if (showBadge && p.backedUp && !selected) {
            ThumbBadge(Icons.Outlined.CloudDone, "Backed up", Modifier.align(Alignment.BottomStart))
        }
        if (p.favorite && !selected) {
            ThumbBadge(Icons.Filled.Favorite, "Favorite", Modifier.align(Alignment.BottomEnd))
        }
        if (p.video) {
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .background(Color(0x66000000), RoundedCornerShape(10.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PlayArrow, "Video", tint = Color.White, modifier = Modifier.size(14.dp))
                Text(formatDuration(p.duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Plays a video with Android's built-in player. Starts when the page is on screen; tap for controls. */
@Composable
private fun VideoPage(uri: Uri, active: Boolean) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val video = VideoView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                )
                val controller = MediaController(ctx)
                controller.setAnchorView(this)
                setMediaController(controller)
                setVideoURI(uri)
            }
            FrameLayout(ctx).apply { addView(video) }
        },
        update = { frame ->
            val v = frame.getChildAt(0) as VideoView
            if (active) {
                if (!v.isPlaying) v.start()
            } else if (v.isPlaying) {
                v.pause()
            }
        },
        onRelease = { frame -> (frame.getChildAt(0) as VideoView).stopPlayback() },
    )
}

@Composable
private fun ThumbBadge(icon: ImageVector, description: String, modifier: Modifier) {
    Icon(
        icon, description,
        tint = Color.White,
        modifier = modifier
            .padding(4.dp)
            .background(Color(0x66000000), CircleShape)
            .padding(3.dp)
            .size(14.dp),
    )
}

@Composable
private fun AlbumsGrid(albums: List<AlbumUi>, onOpen: (Long) -> Unit) {
    val ctx = LocalContext.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(albums, key = { it.id }) { a ->
            Column(Modifier.clickable { onOpen(a.id) }) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    val cover = a.photos.firstOrNull()
                    if (cover != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(ctx).data(cover.uri).size(400).build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(Icons.Outlined.PhotoAlbum, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    a.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    if (a.photos.size == 1) "1 photo" else "${a.photos.size} photos",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerScreen(
    candidates: List<Photo>,
    picked: Set<String>,
    onToggle: (Photo) -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (picked.isEmpty()) "Select photos" else "${picked.size} selected") },
                navigationIcon = { IconButton(onCancel) { Icon(Icons.Outlined.Close, "Cancel") } },
                actions = { TextButton(onDone, enabled = picked.isNotEmpty()) { Text("Add") } },
            )
        },
    ) { pad ->
        if (candidates.isEmpty()) {
            Box(Modifier.padding(pad)) { Empty("Nothing to add", "Every photo is already in this album.") }
        } else {
            PhotoGrid(
                photos = candidates,
                selected = picked,
                onOpen = { onToggle(candidates[it]) },
                onToggle = onToggle,
                modifier = Modifier.padding(pad).fillMaxSize(),
                showBadge = false,
            )
        }
    }
}

// ------------------------------------------------------------------ full screen viewer

@Composable
fun Viewer(
    photos: List<Photo>,
    start: Int,
    inVault: Boolean,
    onClose: () -> Unit,
    onFav: (Photo) -> Unit,
    onAlbum: (Photo) -> Unit,
    onBackup: (Photo) -> Unit,
    onDelete: (Photo) -> Unit,
    onDeleteFromPhone: (Photo) -> Unit,
) {
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, photos.lastIndex)) { photos.size }
    var zoomed by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    val current = photos.getOrNull(pager.currentPage) ?: return
    LaunchedEffect(pager.currentPage) { zoomed = false }

    // The empty tap handler stops taps from reaching the grid underneath.
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } }) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = !zoomed,
            key = { photos.getOrNull(it)?.key ?: it },
        ) { i ->
            val item = photos[i]
            val active = pager.currentPage == i
            if (item.video) {
                VideoPage(item.uri, active = active)
            } else {
                ZoomableImage(
                    uri = item.uri,
                    description = item.name,
                    active = active,
                    onZoomed = { if (active) zoomed = it },
                )
            }
        }
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color(0x66000000))
                .statusBarsPadding()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClose) { Icon(Icons.Outlined.Close, "Close", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            IconButton({ onFav(current) }) {
                Icon(
                    if (current.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    "Favorite", tint = Color.White,
                )
            }
            IconButton({ onAlbum(current) }) { Icon(Icons.Outlined.CreateNewFolder, "Add to album", tint = Color.White) }
            when {
                inVault -> IconButton({ onDelete(current) }) { Icon(Icons.Outlined.Delete, "Delete backup", tint = Color.White) }
                current.backedUp -> Icon(
                    Icons.Outlined.CloudDone, "Backed up",
                    tint = Color.White, modifier = Modifier.padding(12.dp),
                )
                else -> IconButton({ onBackup(current) }) { Icon(Icons.Outlined.CloudUpload, "Back up", tint = Color.White) }
            }
            if (!inVault && current.uri.scheme == "content") {
                IconButton({ onDeleteFromPhone(current) }) {
                    Icon(Icons.Outlined.Delete, "Delete from phone", tint = Color.White)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ dialogs

@Composable
fun AlbumPickerDialog(
    albums: List<AlbumUi>,
    onPick: (Long) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to album") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items(albums, key = { it.id }) { a ->
                        ListItem(
                            headlineContent = { Text(a.name) },
                            supportingContent = { Text(if (a.photos.size == 1) "1 photo" else "${a.photos.size} photos") },
                            modifier = Modifier.clickable { onPick(a.id) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("New album") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton({ onCreate(name.trim()) }, enabled = name.isNotBlank()) { Text("Create and add") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Album name") },
                singleLine = true,
            )
        },
        confirmButton = { TextButton({ onConfirm(name.trim()) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SettingsDialog(
    update: UpdateState,
    onCheck: () -> Unit,
    onDownload: (UpdateInfo) -> Unit,
    onInstall: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Photos ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Your photos never leave this phone. The internet is only used to check for and download app updates.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                when (update) {
                    UpdateState.Idle -> {}
                    UpdateState.Checking -> {
                        Text("Checking for updates")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    UpdateState.UpToDate -> Text("You have the latest version.")
                    is UpdateState.Available -> {
                        Text("Version ${update.info.versionName} is available.")
                        if (update.info.notes.isNotBlank()) {
                            Text(update.info.notes, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is UpdateState.Downloading -> {
                        Text("Downloading ${update.percent}%")
                        LinearProgressIndicator(progress = { update.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateState.Ready -> Text(
                        "Downloaded. Tap Install, then confirm. If Android asks first, allow installs from Photos, come back, and tap Install again.",
                    )
                    is UpdateState.Error -> Text(update.message, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when (update) {
                is UpdateState.Available -> TextButton({ onDownload(update.info) }) { Text("Download ${update.info.versionName}") }
                is UpdateState.Ready -> TextButton({ onInstall(update.file) }) { Text("Install") }
                UpdateState.Checking, is UpdateState.Downloading -> {}
                else -> TextButton(onCheck) { Text("Check for updates") }
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

@Composable
fun PdfNameDialog(count: Int, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val default = remember { "Photos " + PdfDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault()).format(Date()) }
    var name by remember { mutableStateOf(default) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Make a PDF from 1 photo" else "Make a PDF from $count photos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "One photo per page, in the order you selected them. It's saved to your Downloads folder.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("File name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton({ onConfirm(name) }, enabled = name.isNotBlank()) { Text("Make PDF") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PdfStatusDialog(
    state: PdfState,
    onOpen: (Uri) -> Unit,
    onShare: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (state !is PdfState.Making) onDismiss() },
        title = {
            Text(
                when (state) {
                    is PdfState.Done -> "PDF saved"
                    is PdfState.Error -> "PDF not made"
                    else -> "Making PDF"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (state) {
                    is PdfState.Making -> {
                        Text("Adding page ${state.done} of ${state.total}")
                        LinearProgressIndicator(
                            progress = { if (state.total == 0) 0f else state.done.toFloat() / state.total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is PdfState.Done -> Text("${state.name} is in your Downloads folder.")
                    is PdfState.Error -> Text(state.message, color = MaterialTheme.colorScheme.error)
                    PdfState.Idle -> {}
                }
            }
        },
        confirmButton = {
            if (state is PdfState.Done) {
                Row {
                    TextButton({ onShare(state.uri) }) { Text("Share") }
                    TextButton({ onOpen(state.uri) }) { Text("Open") }
                }
            }
        },
        dismissButton = {
            if (state !is PdfState.Making) TextButton(onDismiss) { Text("Close") }
        },
    )
}
