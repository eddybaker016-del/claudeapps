package com.example.cleaner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.storage.StorageManager
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Timelapse
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val Green = Color(0xFF005C4D)
private val Amber = Color(0xFFFFB03B)
private val Red = Color(0xFFB3263F)
private val Light = lightColorScheme(
    primary = Color(0xFF00705D), onPrimary = Color.White, background = Color.White, surface = Color.White,
    onBackground = Color(0xFF15211D), onSurface = Color(0xFF15211D), surfaceVariant = Color(0xFFEFF5F3),
    inverseSurface = Color(0xFF15211D), inversePrimary = Color(0xFF7FF0CF), onSurfaceVariant = Color(0xFF54645E), outlineVariant = Color(0xFFDBE4E1),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF4FD8B4), onPrimary = Color(0xFF04211A), background = Color(0xFF161B1A), surface = Color(0xFF161B1A),
    onBackground = Color(0xFFEAF2EF), onSurface = Color(0xFFEAF2EF), surfaceVariant = Color(0xFF222A28),
    onSurfaceVariant = Color(0xFFA3B5AE), outlineVariant = Color(0xFF33403C),
)

class MainActivity : ComponentActivity() {
    private val model: CleanerModel by viewModels()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge()
        PurgeJob.schedule(this)
        if (saved == null) model.checkUpdate()
        setContent {
            val dark = isSystemInDarkTheme()
            // White clock and battery on the green first page.
            LaunchedEffect(dark, model.page) {
                WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !dark && model.page != Page.Home
            }
            MaterialTheme(if (dark) Dark else Light) { CleanerApp(model) }
        }
    }

    override fun onResume() { super.onResume(); model.resume() }
}

// ---- Small parts ----

private val dim @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val card @Composable get() = MaterialTheme.colorScheme.surfaceVariant
private val accent @Composable get() = MaterialTheme.colorScheme.primary

@Composable private fun Small(t: String, m: Modifier = Modifier) = Text(t, m, color = dim, fontSize = 14.sp, lineHeight = 19.sp)

@Composable private fun BigButton(t: String, enabled: Boolean = true, color: Color = accent, onClick: () -> Unit) = Button(
    onClick, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled,
    colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = if (color == Red) Color.White else MaterialTheme.colorScheme.onPrimary),
) { Text(t, fontSize = 17.sp, fontWeight = FontWeight.Bold) }

@Composable private fun Pill(t: String, label: String, onClick: () -> Unit) = TextButton(
    onClick, Modifier.semantics { contentDescription = label },
    colors = ButtonDefaults.textButtonColors(containerColor = card, contentColor = accent),
) { Text(t, fontWeight = FontWeight.SemiBold) }

@Composable private fun Tick(on: Boolean, overPicture: Boolean = false) = Box(
    Modifier.size(26.dp).clip(CircleShape)
        .background(if (on) accent else if (overPicture) Color(0x55000000) else Color.Transparent)
        .border(2.dp, if (on) accent else if (overPicture) Color.White else dim, CircleShape),
    Alignment.Center,
) { if (on) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary) }

/** Title and a small line under it. */
@Composable private fun RowScope.Words(title: String, sub: String) = Column(Modifier.weight(1f)) {
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (sub.isNotBlank()) Small(sub)
}

@Composable private fun Tile(content: @Composable () -> Unit) =
    Box(Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(card), Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides accent) { content() }
    }

/** Loads in the background; empty until ready. */
@Composable private fun loaded(key: String, load: () -> ImageBitmap?) =
    produceState<ImageBitmap?>(null, key) { value = withContext(Dispatchers.IO) { load() } }.value

@Composable private fun Picture(m: CleanerModel, path: String, modifier: Modifier, side: Int = 320) {
    loaded(path) { m.phone.thumb(path, side)?.asImageBitmap() }?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

@Composable private fun AppIcon(m: CleanerModel, pkg: String) = Box(Modifier.size(46.dp)) {
    loaded(pkg) { m.phone.icon(pkg)?.toBitmap(138, 138)?.asImageBitmap() }?.let { Image(it, null, Modifier.fillMaxSize()) }
}

@Composable private fun FileTile(m: CleanerModel, path: String, folder: Boolean) = Tile {
    when {
        folder -> Icon(Icons.Outlined.Folder, null)
        Rules.isMedia(Entry(path, 0, 0)) -> Picture(m, path, Modifier.fillMaxSize(), 138)
        else -> Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null)
    }
}

// ---- Leaving the app ----

private fun Context.go(vararg intents: Intent): Boolean = intents.any { runCatching { startActivity(it) }.isSuccess }
private fun Context.pkg(action: String, pkg: String = packageName) = Intent(action, Uri.parse("package:$pkg"))

private fun Context.view(path: String) {
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(Entry(path, 0, 0).ext) ?: "*/*"
    runCatching {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", File(path))
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}

// ---- Screens ----

@Composable fun CleanerApp(m: CleanerModel) {
    val snack = remember { SnackbarHostState() }
    var confirmEmpty by rememberSaveable { mutableStateOf(false) }
    BackHandler(m.page != Page.Home) { m.page = Page.Home }
    LaunchedEffect(m.message) {
        val msg = m.message ?: return@LaunchedEffect
        val r = snack.showSnackbar(msg.text, if (msg.undo.isNotEmpty()) "Undo" else null, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) m.restore(msg.undo)
        if (m.message == msg) m.message = null
    }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (m.page != Page.Home) TopLine(m)
            Box(Modifier.weight(1f)) {
                // Each page starts at its own top.
                LazyColumn(Modifier.fillMaxSize(), state = remember(m.page) { androidx.compose.foundation.lazy.LazyListState() }) {
                    when (m.page) {
                        Page.Home -> home(m)
                        Page.Apps -> apps(m)
                        Page.Cache -> cache(m)
                        Page.Trash -> trash(m)
                        else -> groups(m, m.page)
                    }
                }
                SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).then(if (hasFoot(m)) Modifier else Modifier.navigationBarsPadding()))
            }
            Foot(m) { confirmEmpty = true }
        }
    }
    if (confirmEmpty) AlertDialog(
        onDismissRequest = { confirmEmpty = false },
        title = { Text("Delete ${m.trashed.size} for good?") },
        text = { Text("You can't get them back after this.") },
        confirmButton = { Button({ confirmEmpty = false; m.empty() }, colors = ButtonDefaults.buttonColors(Red, Color.White)) { Text("Delete") } },
        dismissButton = { TextButton({ confirmEmpty = false }) { Text("Cancel") } },
    )
}

@Composable private fun TopLine(m: CleanerModel) = Row(
    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 20.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconButton({ m.page = Page.Home }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
    Text(m.page.title, Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
}

private fun hasFoot(m: CleanerModel) = m.page == Page.Trash && m.trashed.isNotEmpty() || !m.scanning && m.on(m.page).isNotEmpty()

@Composable private fun Foot(m: CleanerModel, onEmpty: () -> Unit) {
    if (!hasFoot(m)) return
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Box(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (m.page == Page.Trash) BigButton("Empty trash, free ${size(m.trashed.sumOf { it.size })}", !m.busy, onClick = onEmpty)
        else {
            val c = m.chosen(m.page)
            BigButton(
                when { m.busy -> "Moving…"; c.isEmpty() -> "Tick what you want to clean"; else -> "Move ${c.size} to trash, ${size(c.sumOf { it.size })}" },
                c.isNotEmpty() && !m.busy,
            ) { m.move(m.page) }
        }
    }
}

private fun LazyListScope.end() = item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
private fun LazyListScope.note(t: String) = item { Small(t, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
private fun LazyListScope.none(title: String, sub: String) = item {
    Column(Modifier.fillMaxWidth().padding(32.dp, 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold); Small(sub, Modifier.padding(top = 4.dp))
    }
}

private fun LazyListScope.home(m: CleanerModel) {
    item { Hero(m) }
    m.update?.let { u ->
        item {
            Row(Modifier.fillMaxWidth().background(card).padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Update ${u.versionName} is ready", Modifier.weight(1f)); TextButton({ m.installUpdate(u) }) { Text("Install") }
            }
        }
    }
    if (!m.files) item {
        val ctx = LocalContext.current
        Ask("Let Cleaner see your files", "Android opens a page with one switch. Turn it on, then come back. Nothing is deleted on its own, and nothing leaves your phone.", "Allow files") {
            ctx.go(ctx.pkg(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION), Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }
    if (!m.usage) item { AskUsage() }
    item { Text("What you could clean", Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
    fun found(p: Page) = when {
        !m.files -> ""
        m.scanning -> null
        else -> m.on(p).sumOf { it.size }.let { if (it > 0) size(it) else if (m.on(p).isEmpty()) "Clean" else "" }
    }
    item { Line(m, Page.Photos, Icons.Outlined.Image, m.blurStep?.let { "Looking for blurry photos, $it" } ?: "Duplicates, blurry, screenshots", found(Page.Photos)) }
    item { Line(m, Page.Files, Icons.Outlined.Folder, "Downloads, installers, big files", found(Page.Files)) }
    item { Line(m, Page.Leftovers, Icons.Outlined.FolderOff, "From apps you already removed", found(Page.Leftovers)) }
    val a = m.apps
    item { Line(m, Page.Apps, Icons.Outlined.Apps, "Not opened in 3 months or more", if (!m.usage) "" else a?.let { if (it.unused.isEmpty()) "Clean" else size(it.unused.sumOf { u -> u.size }) }) }
    item { Line(m, Page.Cache, Icons.Outlined.Timelapse, "Temporary files from your apps", if (!m.usage) "" else a?.let { size(it.cache.sumOf { c -> c.size } + maxOf(0, it.shared)) }) }
    item { Line(m, Page.Trash, Icons.Outlined.Delete, if (m.trashed.isEmpty()) "Empty" else "${m.trashed.size} you can restore", if (m.trashed.isEmpty()) "" else size(m.trashed.sumOf { it.size })) }
    end()
}

@Composable private fun Ask(title: String, text: String, button: String, onClick: () -> Unit) =
    Column(Modifier.padding(20.dp, 16.dp, 20.dp, 0.dp).clip(RoundedCornerShape(18.dp)).background(card).padding(18.dp), Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold); Small(text); BigButton(button, onClick = onClick)
    }

@Composable private fun AskUsage() {
    val ctx = LocalContext.current
    Ask(
        "Let Cleaner see app usage",
        "Needed for app sizes, cache and the apps you don't use. Turn it on for Cleaner in the list. If the switch is gray, open Cleaner in Settings > Apps, tap ⋮ and choose Allow restricted settings first.",
        "Allow app usage",
    ) { ctx.go(ctx.pkg(Settings.ACTION_USAGE_ACCESS_SETTINGS), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
}

@Composable private fun Hero(m: CleanerModel) = Column(Modifier.fillMaxWidth().background(Green).statusBarsPadding().padding(start = 20.dp, end = 8.dp, bottom = 22.dp)) {
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Cleaner", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (m.scanning) CircularProgressIndicator(Modifier.padding(end = 14.dp).size(20.dp), color = Color.White, strokeWidth = 2.dp)
            else if (m.files) IconButton({ m.scan() }) { Icon(Icons.Outlined.Refresh, "Scan again") }
        }
        val total = m.used?.total ?: remember { m.phone.total() }
        val free = m.used?.free ?: remember { m.phone.free() }
        Text(size(free), fontSize = 60.sp, lineHeight = 64.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.5).sp)
        Text("free of ${size(total)}", Modifier.padding(bottom = 18.dp), fontSize = 16.sp)
        val photos = m.used?.photos ?: 0; val files = m.used?.files ?: 0; val trash = m.used?.trash ?: 0; val apps = m.apps?.total ?: 0
        val rest = maxOf(0, total - free - photos - files - trash - apps)
        // Until both permissions are there, what is not known yet is called that, not "System".
        val complete = m.files && !m.scanning && m.apps != null
        val parts = listOf(
            Triple("Photos", Amber, photos), Triple("Apps", Color(0xFF2FC09C), apps), Triple("Files", Color(0xFF8FC7FF), files),
            Triple(if (complete) "System" else "Other", Color(0xFFD9EBE5), rest), Triple("Trash", Color(0xFFFF8F8F), trash),
        ).filter { it.third > 0 }
        Row(Modifier.fillMaxWidth().padding(end = 12.dp).height(50.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x26FFFFFF)), Arrangement.spacedBy(3.dp)) {
            parts.forEach { Box(Modifier.weight(maxOf(0.005f, it.third.toFloat() / total)).fillMaxHeight().background(it.second)) }
            if (free > 0) Spacer(Modifier.weight(maxOf(0.005f, free.toFloat() / total)))
        }
        parts.chunked(2).forEach { two ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = 12.dp), Arrangement.spacedBy(20.dp)) {
                two.forEach { p ->
                    Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(p.second))
                        Text(p.first, Modifier.weight(1f), fontSize = 14.sp); Text(size(p.third), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                if (two.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** [value] null: still looking. */
@Composable private fun Line(m: CleanerModel, p: Page, icon: ImageVector, sub: String, value: String?) = Column {
    Row(Modifier.fillMaxWidth().clickable { m.page = p }.padding(20.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Tile { Icon(icon, null) }
        Words(p.title, sub)
        if (value == null) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(value, fontWeight = FontWeight.Bold)
    }
    if (p != Page.Trash) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private val HEAD = mapOf(
    Group.Duplicates to ("Duplicates" to "Exact copies. One always stays."),
    Group.Blurry to ("Blurry photos" to "Hold a photo to see it big. Cleaner can be wrong."),
    Group.Screenshots to ("Old screenshots" to "Older than 3 months"),
    Group.Videos to ("Big videos" to "Over 100 MB, biggest first"),
    Group.Leftovers to ("Folders with no app" to "Tap one to see what is inside before you tick it. Cleaner goes by the folder's name and can be wrong."),
    Group.Installers to ("App installers" to "Your apps stay installed"),
    Group.Downloads to ("Old downloads" to "In Download for 3 months or more"),
    Group.Largest to ("Biggest files" to "Over 50 MB, anywhere on the phone"),
)

private fun LazyListScope.groups(m: CleanerModel, p: Page) {
    if (!m.files) { item { Small("Allow files on the first page, then Cleaner can look here.", Modifier.padding(20.dp)) }; return }
    if (m.scanning) { item { Box(Modifier.fillMaxWidth().padding(64.dp), Alignment.Center) { CircularProgressIndicator() } }; return }
    if (p == Page.Photos) m.blurStep?.let { note("Looking for blurry photos, $it") }
    if (m.on(p).isEmpty()) { none("All clean", "Nothing to clean here."); end(); return }
    for (g in p.groups) {
        val list = m.on(p).filter { it.group == g }
        if (list.isEmpty()) continue
        item(key = g) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(HEAD[g]!!.first, fontSize = 18.sp, fontWeight = FontWeight.Bold); Small(HEAD[g]!!.second) }
                TextButton({ m.tickAll(list) }) { Text(if (list.all { it.path in m.ticked }) "Untick all" else "Tick all", fontWeight = FontWeight.SemiBold) }
            }
        }
        when (g) {
            Group.Duplicates, Group.Blurry, Group.Screenshots -> {
                // For duplicates, the one that stays comes first, then its copies.
                val cells: List<Pair<String, Item?>> = if (g == Group.Duplicates) list.groupBy { it.keeper!! }.flatMap { (k, v) -> listOf(k to null) + v.map { it.path to it } } else list.map { it.path to it }
                items(cells.chunked(3), key = { g.name + it.first().first }) { row ->
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 2.dp), Arrangement.spacedBy(4.dp)) {
                        row.forEach { (path, i) -> Photo(m, path, i) }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Group.Leftovers -> items(list, key = { it.path }) { Leftover(m, it) }
            else -> items(list, key = { it.path }) { FileRow(m, it) }
        }
    }
    item { Spacer(Modifier.height(24.dp)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun RowScope.Photo(m: CleanerModel, path: String, i: Item?) {
    val ctx = LocalContext.current
    val on = i != null && path in m.ticked
    Box(
        Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(card)
            .then(if (on) Modifier.border(4.dp, accent, RoundedCornerShape(10.dp)) else Modifier)
            .combinedClickable(onLongClick = { ctx.view(path) }, onLongClickLabel = "See it big") { if (i != null) m.tick(i) else ctx.view(path) }
            .semantics { selected = on; contentDescription = if (i == null) "Keep ${File(path).name}" else File(path).name },
    ) {
        Picture(m, path, Modifier.fillMaxSize().padding(if (on) 4.dp else 0.dp).alpha(if (on) 0.6f else 1f))
        if (i == null) Text(
            "Keep", Modifier.padding(6.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(8.dp, 1.dp),
            color = Green, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        ) else {
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { Tick(on, true) }
            Text(
                listOf(size(i.size), i.note).filter { it.isNotBlank() }.joinToString(". "),
                Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(6.dp, 1.dp),
                color = Color.White, fontSize = 12.sp,
            )
        }
    }
}

@Composable private fun FileRow(m: CleanerModel, i: Item) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { m.tick(i) }.semantics { selected = i.path in m.ticked }.padding(20.dp, 8.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.clickable(onClickLabel = "Open") { ctx.view(i.path) }) { FileTile(m, i.path, false) }
        val where = i.path.removePrefix(m.phone.root.path + "/").substringBeforeLast('/', "phone storage")
        Words(i.name, i.note.ifBlank { "In $where" })
        Text(size(i.size), fontWeight = FontWeight.SemiBold)
        Tick(i.path in m.ticked)
    }
}

@Composable private fun Leftover(m: CleanerModel, i: Item) {
    var open by rememberSaveable(i.path) { mutableStateOf(false) }
    val d = i.inside ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable { open = !open }.padding(start = 20.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            FileTile(m, i.path, true); Words(i.name, i.note); Text(size(i.size), fontWeight = FontWeight.SemiBold)
        }
        Box(
            Modifier.clickable(role = Role.Checkbox) { m.tick(i) }.semantics { contentDescription = "Tick ${i.name}"; selected = i.path in m.ticked }.padding(10.dp, 11.dp, 20.dp, 11.dp),
        ) { Tick(i.path in m.ticked) }
    }
    if (open) Column(Modifier.padding(start = 80.dp, end = 20.dp, bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).padding(16.dp, 12.dp)) {
        fun n(c: Int, one: String, many: String) = if (c > 0) "$c ${if (c == 1) one else many}" else null
        val lines = listOfNotNull(
            n(d.photos, "photo", "photos"), n(d.videos, "video", "videos"), n(d.sounds, "sound or recording", "sounds or recordings"),
            n(d.documents, "document", "documents"), n(d.others, "other file", "other files"),
        )
        (lines.ifEmpty { listOf("Empty") }).forEach { Text(it, fontSize = 15.sp) }
        if (d.maybeYours) Text("Some of this may be yours. Check before you clean it.", Modifier.padding(top = 6.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun LazyListScope.apps(m: CleanerModel) {
    val list = m.apps?.unused
    if (!m.usage) { item { AskUsage() }; return }
    if (list == null) { item { Box(Modifier.fillMaxWidth().padding(64.dp), Alignment.Center) { CircularProgressIndicator() } }; return }
    if (list.isEmpty()) { none("All clean", "You use every app on this phone."); return }
    note("Android asks you before each app is removed. An app removed here does not go to the trash.")
    items(list, key = { it.pkg }) { a ->
        val ctx = LocalContext.current
        Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            AppIcon(m, a.pkg)
            val months = (System.currentTimeMillis() - a.lastUsed) / (30 * Rules.DAY)
            val last = if (a.lastUsed < 86_400_000L * 365) "No opening on record" else "Last opened $months months ago"
            Words(a.label, "${size(a.size)}. $last" + if (a.widget) ". It has a widget you may be using" else "")
            Pill("Uninstall", "Uninstall ${a.label}") { ctx.go(ctx.pkg(Intent.ACTION_DELETE, a.pkg)) }
        }
    }
    end()
}

private fun LazyListScope.cache(m: CleanerModel) {
    if (!m.usage) { item { AskUsage() }; return }
    val a = m.apps
    if (a == null) { item { Box(Modifier.fillMaxWidth().padding(64.dp), Alignment.Center) { CircularProgressIndicator() } }; return }
    if (a.shared != 0L && m.files) item {
        val clear = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == android.app.Activity.RESULT_OK) m.message = Message("Cache cleared")
        }
        Ask(
            "All apps at once" + if (a.shared > 0) ", ${size(a.shared)}" else "",
            "Android lets a cleaner clear this part in one tap, after you say yes.",
            if (a.shared > 0) "Clear ${size(a.shared)}" else "Clear",
        ) {
            runCatching { clear.launch(Intent(StorageManager.ACTION_CLEAR_APP_CACHE)) }.onFailure { m.message = Message("This phone doesn't offer it. Use the list below.") }
        }
    }
    if (a.cache.isNotEmpty()) {
        item {
            Column(Modifier.padding(20.dp, 18.dp, 20.dp, 6.dp)) {
                Text("One app at a time", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Small("Android keeps this part locked. Open takes you to the app's page: tap Storage there, then Clear cache. Don't tap Clear data, it erases the app's data.")
            }
        }
        items(a.cache, key = { it.pkg }) { c ->
            val ctx = LocalContext.current
            Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                AppIcon(m, c.pkg); Words(c.label, size(c.size))
                Pill("Open", "Open ${c.label}") { ctx.go(ctx.pkg(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, c.pkg)) }
            }
        }
        note("You stay signed in and keep your data. Apps fill their cache again as you use them. Caches under 20 MB are not listed.")
    } else if (a.shared == 0L) none("All clean", "Apps will slowly fill it again. That is normal.")
    end()
}

private fun LazyListScope.trash(m: CleanerModel) {
    if (m.trashed.isEmpty()) { none("Trash is empty", "Things you clean land here first."); return }
    note("Deleted for good after 30 days. Your phone gets the space back only then, or when you empty the trash.")
    items(m.trashed, key = { it.id }) { t ->
        Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            FileTile(m, t.payload.path, t.payload.isDirectory)
            val days = maxOf(0, 30 - (System.currentTimeMillis() - t.at) / Rules.DAY)
            Words(t.name, "${size(t.size)}. $days days left")
            Pill("Restore", "Restore ${t.name}") { m.restore(listOf(t)) }
        }
    }
    item { Spacer(Modifier.height(24.dp)) }
}
