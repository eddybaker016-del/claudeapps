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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Public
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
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
    val up = {
        // On the folder page, back goes one folder up first.
        if (m.page == Page.Folders && m.folder != m.phone.root.path) m.folder = m.folder.substringBeforeLast('/') else m.open(Page.Home)
    }
    BackHandler(m.page != Page.Home) { up() }
    val res = CacheService.result
    LaunchedEffect(res) {
        if (res == null) return@LaunchedEffect
        m.message = Message(if (res.done == 0) "The cache could not be cleared this way on this phone. Use Open instead" else "Cache of ${res.done} apps cleared" + if (res.missed > 0) ", ${res.missed} skipped" else "")
        CacheService.result = null
    }
    LaunchedEffect(m.message) {
        val msg = m.message ?: return@LaunchedEffect
        val r = snack.showSnackbar(msg.text, if (msg.undo.isNotEmpty()) "Undo" else null, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) m.restore(msg.undo)
        if (m.message == msg) m.message = null
    }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (m.page != Page.Home) TopLine(m, up)
            Box(Modifier.weight(1f)) {
                // Each page starts at its own top.
                LazyColumn(Modifier.fillMaxSize(), state = remember(m.page, m.folder) { androidx.compose.foundation.lazy.LazyListState() }) {
                    when (m.page) {
                        Page.Home -> home(m)
                        Page.Apps -> apps(m)
                        Page.Cache -> cache(m)
                        Page.Trash -> trash(m)
                        Page.Browsers -> browsers(m)
                        Page.Folders -> folders(m)
                        Page.Auto -> automatic(m)
                        Page.Status -> status(m)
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

@Composable private fun TopLine(m: CleanerModel, up: () -> Unit) = Row(
    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 20.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(up) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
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
            val bytes = c.sumOf { it.size }
            BigButton(
                when {
                    m.shrinkStep != null -> "Making smaller, ${m.shrinkStep}"
                    m.busy -> "Cleaning…"
                    c.isEmpty()  -> if (m.page == Page.Shrink) "Tick the photos to make smaller" else "Tick what you want to clean"
                    m.page == Page.Shrink -> "Make ${c.size} smaller, ${size(bytes)} now"
                    m.page == Page.Junk -> "Delete ${c.size}, ${size(bytes)}"
                    else -> "Move ${c.size} to trash, ${size(bytes)}"
                },
                c.isNotEmpty() && !m.busy,
            ) { when (m.page) { Page.Shrink -> m.shrink(); Page.Junk -> m.throwAway(m.page); else -> m.move(m.page) } }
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
    if (m.files && !m.scanning) item { CleanNow(m) }
    item { Text("What you could clean", Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
    fun found(p: Page) = when {
        !m.files -> ""
        m.scanning -> null
        else -> m.on(p).sumOf { it.size }.let { if (it > 0) size(it) else if (m.on(p).isEmpty()) "Clean" else "${m.on(p).size}" }
    }
    val a = m.apps
    item { Line(m, Page.Junk, Icons.Outlined.AutoDelete, "Temporary files, old previews, empty folders", found(Page.Junk)) }
    item { Line(m, Page.Cache, Icons.Outlined.Timelapse, "Temporary files inside your apps", if (!m.usage) "" else a?.let { size(it.cache.sumOf { c -> c.size } + maxOf(0, it.shared)) }) }
    item { Line(m, Page.Browsers, Icons.Outlined.Public, m.browsers.joinToString { it.label }.ifBlank { "History, cookies and cache" }, "") }
    item { Line(m, Page.Photos, Icons.Outlined.Image, m.blurStep?.let { "Looking at your photos, $it" } ?: "Copies, look-alikes, blurry, screenshots", found(Page.Photos)) }
    if (m.on(Page.Chats).isNotEmpty()) item { Line(m, Page.Chats, Icons.Outlined.Forum, "WhatsApp, Telegram and others", found(Page.Chats)) }
    item { Line(m, Page.Files, Icons.Outlined.Folder, "Downloads, installers, big files", found(Page.Files)) }
    item { Line(m, Page.Leftovers, Icons.Outlined.FolderOff, "From apps you already removed", found(Page.Leftovers)) }
    item { Line(m, Page.Apps, Icons.Outlined.Apps, a?.all?.count { it.unused }?.let { if (it > 0) "$it not opened in 3 months or more" else null } ?: "Size, last opened, internet used", if (!m.usage) "" else a?.let { size(it.all.sumOf { u -> u.size }) }) }
    item { Line(m, Page.Trash, Icons.Outlined.Delete, if (m.trashed.isEmpty()) "Empty" else "${m.trashed.size} you can restore", if (m.trashed.isEmpty()) "" else size(m.trashed.sumOf { it.size })) }
    item { Text("Tools", Modifier.padding(start = 20.dp, top = 24.dp, bottom = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
    item { Line(m, Page.Shrink, Icons.Outlined.PhotoSizeSelectLarge, "Same photo, less space", "") }
    item { Line(m, Page.Folders, Icons.Outlined.PieChart, "See what takes the space", "") }
    item { Line(m, Page.Auto, Icons.Outlined.Event, if (m.auto.weekly) "On, every week" else "Off", "") }
    item { Line(m, Page.Status, Icons.Outlined.PhoneAndroid, "Battery, memory, storage", "") }
    end()
}

private fun turnOn(ctx: Context) = ctx.go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

/** One press for everything that is surely safe. You see the list first. */
@Composable private fun CleanNow(m: CleanerModel) {
    var ask by rememberSaveable { mutableStateOf(false) }
    val cache = m.apps?.cache.orEmpty()
    val cacheSize = if (CacheService.ready) cache.sumOf { it.size } else 0L
    val parts = Quick.entries.filter { if (it == Quick.Cache) cacheSize > 0 else m.quick(it).isNotEmpty() }
    fun bytes(q: Quick) = if (q == Quick.Cache) cacheSize else m.quick(q).sumOf { it.size }
    Column(Modifier.padding(20.dp, 16.dp, 20.dp, 0.dp)) {
        BigButton(if (m.busy) "Cleaning…" else if (parts.isEmpty()) "Nothing left for Clean now" else "Clean now, ${size(parts.sumOf(::bytes))}", parts.isNotEmpty() && !m.busy) { ask = true }
    }
    if (ask) {
        var off by remember { mutableStateOf(setOf<Quick>()) }
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("Clean now") },
            text = {
                Column {
                    parts.forEach { q ->
                        val (t, sub) = when (q) {
                            Quick.Junk -> "Junk files" to "Deleted for good"
                            Quick.Installers -> "Installers of apps you have" to "Deleted for good"
                            Quick.Copies -> "Exact copies of photos" to "Moved to the trash, one always stays"
                            Quick.Cache -> "Cache of ${cache.size} apps" to "Android's settings open by themselves for a moment"
                        }
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { off = if (q in off) off - q else off + q }.semantics { selected = q !in off }.padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Words(t, sub); Text(size(bytes(q)), fontWeight = FontWeight.SemiBold); Tick(q !in off)
                        }
                    }
                }
            },
            confirmButton = { Button({ ask = false; val go = parts.toSet() - off; m.cleanNow(go) { if (Quick.Cache in go) CacheService.clean(cache) } }, enabled = off.size < parts.size) { Text("Clean") } },
            dismissButton = { TextButton({ ask = false }) { Text("Cancel") } },
        )
    }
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
    Row(Modifier.fillMaxWidth().clickable { m.open(p) }.padding(20.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Tile { Icon(icon, null) }
        Words(p.title, sub)
        if (value == null) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(value, fontWeight = FontWeight.Bold)
    }
    if (p != Page.Trash && p != Page.Status) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private val HEAD = mapOf(
    Group.Duplicates to ("Duplicates" to "Exact copies. One always stays."),
    Group.Similar to ("Look-alikes" to "Taken close together. The sharpest one stays. Look before you tick."),
    Group.ChatPhotos to ("Photos" to "Biggest first. In the chat, they no longer open after this."),
    Group.ChatVideos to ("Videos" to "Biggest first"),
    Group.ChatOther to ("Voice messages and files" to "Biggest first"),
    Group.Junk to ("Junk files" to "Nothing of yours. Deleted for good."),
    Group.Empty to ("Empty folders" to "No file anywhere inside"),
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
    if (p == Page.Photos) m.blurStep?.let { note("Looking for look-alikes and blurry photos, $it") }
    if (m.on(p).isEmpty()) { none("All clean", "Nothing to clean here."); end(); return }
    if (p == Page.Shrink) note("Photos over 3 MB from your camera. Each keeps its number of pixels, date and place, and loses a little fine detail. Live photos become still ones. The original goes to the trash, so the space comes back when you empty it.")
    for (g in if (p == Page.Shrink) listOf(Group.Largest) else p.groups) {
        val list = m.on(p).filter { it.group == g }
        if (list.isEmpty()) continue
        val head = if (p == Page.Shrink) "Big photos" to "Biggest first" else HEAD[g]!!
        item(key = g) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(head.first, fontSize = 18.sp, fontWeight = FontWeight.Bold); Small(head.second) }
                TextButton({ m.tickAll(list) }) { Text(if (list.all { it.path in m.ticked }) "Untick all" else "Tick all", fontWeight = FontWeight.SemiBold) }
            }
        }
        when (if (p == Page.Shrink) Group.Blurry else g) {
            Group.Duplicates, Group.Similar, Group.Blurry, Group.Screenshots, Group.ChatPhotos -> {
                // For duplicates, the one that stays comes first, then its copies.
                val cells: List<Pair<String, Item?>> = if (g == Group.Duplicates || g == Group.Similar) list.groupBy { it.keeper!! }.flatMap { (k, v) -> listOf(k to null) + v.map { it.path to it } } else list.map { it.path to it }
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
        Box(Modifier.clickable(onClickLabel = "Open") { ctx.view(i.path) }) { FileTile(m, i.path, i.group == Group.Empty) }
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

private enum class Order(val title: String) { Unused("Not used"), Size("Biggest"), Data("Most internet"), Name("A to Z") }

@Composable private fun AppsPage(m: CleanerModel, all: List<AppInfo>) {
    val ctx = LocalContext.current
    var order by rememberSaveable { mutableStateOf(if (all.any { it.unused }) Order.Unused else Order.Size) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Android asks about one app at a time, so the next question opens when one is answered.
    var queue by remember { mutableStateOf(listOf<String>()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { queue = queue.drop(1); if (queue.isEmpty()) picked = emptyList() }
    LaunchedEffect(queue) { queue.firstOrNull()?.let { p -> runCatching { ask.launch(ctx.pkg(Intent.ACTION_DELETE, p).putExtra(Intent.EXTRA_RETURN_RESULT, true)) }.onFailure { queue = emptyList() } } }
    val list = when (order) {
        Order.Unused -> all.filter { it.unused }
        Order.Size -> all
        Order.Data -> all.sortedByDescending { it.data }
        Order.Name -> all.sortedBy { it.label.lowercase() }
    }
    val chosen = picked.filter { p -> all.any { it.pkg == p } }
    Column {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            Order.entries.forEach { FilterChip(order == it, { order = it }, { Text(it.title) }) }
        }
        Small("Android asks you before each app is removed. A removed app does not go to the trash.", Modifier.padding(20.dp, 6.dp))
        if (chosen.isNotEmpty()) Box(Modifier.padding(20.dp, 6.dp)) { BigButton("Uninstall ${chosen.size}, ${size(all.filter { it.pkg in chosen }.sumOf { it.size })}") { queue = chosen } }
        if (list.isEmpty()) Small("You opened every app in the last 3 months.", Modifier.padding(20.dp, 24.dp))
        list.forEach { a ->
            androidx.compose.runtime.key(a.pkg) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { picked = if (a.pkg in picked) picked - a.pkg else picked + a.pkg }.semantics { selected = a.pkg in picked }.padding(20.dp, 8.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.clickable(onClickLabel = "Open its settings") { ctx.go(ctx.pkg(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, a.pkg)) }) { AppIcon(m, a.pkg) }
                    val days = (System.currentTimeMillis() - a.lastUsed) / Rules.DAY
                    val last = when {
                        a.lastUsed < 365 * Rules.DAY -> "No opening on record"
                        days < 1 -> "Used today"
                        days < 60 -> "Last used $days ${if (days == 1L) "day" else "days"} ago"
                        else -> "Last used ${days / 30} months ago"
                    }
                    val extra = when { order == Order.Data -> "${size(a.data)} of internet in 30 days"; a.unused && a.widget -> "$last. It has a widget you may be using"; else -> last }
                    Words(a.label, extra)
                    Text(size(a.size), fontWeight = FontWeight.SemiBold)
                    Tick(a.pkg in picked)
                }
            }
        }
    }
}

private fun LazyListScope.apps(m: CleanerModel) {
    if (!m.usage) { item { AskUsage() }; return }
    val a = m.apps
    if (a == null) { item { Box(Modifier.fillMaxWidth().padding(64.dp), Alignment.Center) { CircularProgressIndicator() } }; return }
    item { AppsPage(m, a.all) }
    end()
}

private fun LazyListScope.browsers(m: CleanerModel) {
    note("Android doesn't let any app erase another app's history. Cleaner takes you to the right page, and you confirm there.")
    if (m.browsers.isEmpty()) none("No browser found", "")
    items(m.browsers, key = { it.pkg }) { b ->
        val ctx = LocalContext.current
        val firefox = FIREFOX[b.pkg]
        val cache = m.apps?.cache?.firstOrNull { it.pkg == b.pkg }
        Column(Modifier.padding(20.dp, 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).padding(18.dp), Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(m, b.pkg); Words(b.label, if (!m.usage) "" else cache?.let { "Cache: ${size(it.size)}" } ?: "Cache: almost nothing")
            }
            if (firefox == null) Small("For history and cookies: open it, then its menu, then History or Settings, then Delete browsing data.")
            BigButton(if (firefox != null) "Delete history and cookies" else "Open ${b.label}") {
                val open = ctx.packageManager.getLaunchIntentForPackage(b.pkg)
                val page = firefox?.let { Intent(Intent.ACTION_VIEW, Uri.parse("$it://settings_delete_browsing_data")).setPackage(b.pkg) }
                ctx.go(*listOfNotNull(page, open).toTypedArray())
            }
            if (cache != null) TextButton({
                if (CacheService.ready) CacheService.clean(listOf(cache)) else ctx.go(ctx.pkg(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, b.pkg))
            }) { Text(if (CacheService.ready) "Clear its cache, ${size(cache.size)}" else "Open its page to clear the cache", fontWeight = FontWeight.SemiBold) }
        }
    }
    end()
}

/** Firefox can open its "Delete browsing data" page directly, by this address. */
private val FIREFOX = mapOf("org.mozilla.firefox" to "fenix", "org.mozilla.firefox_beta" to "fenix-beta", "org.mozilla.fenix" to "fenix-nightly")

private fun LazyListScope.folders(m: CleanerModel) {
    if (!m.files || m.scanning) { item { Small(if (m.files) "Still scanning…" else "Allow files on the first page first.", Modifier.padding(20.dp)) }; return }
    item {
        val ctx = LocalContext.current
        val list by produceState<List<Rules.Sized>?>(null, m.folder, m.all) { value = withContext(Dispatchers.Default) { Rules.inside(m.folder, m.all) } }
        Column {
            val rel = m.folder.removePrefix(m.phone.root.path).trim('/')
            Small(if (rel.isEmpty()) "Your files. What apps keep inside themselves is on the Apps page." else rel, Modifier.padding(20.dp, 6.dp))
            val top = list?.firstOrNull()?.size ?: 1
            list?.take(300)?.forEach { f ->
                Row(Modifier.fillMaxWidth().clickable { if (f.folder) m.folder = f.path else ctx.view(f.path) }.padding(20.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    FileTile(m, f.path, f.folder)
                    Column(Modifier.weight(1f)) {
                        Text(f.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box(Modifier.padding(top = 6.dp).fillMaxWidth(maxOf(0.01f, f.size.toFloat() / maxOf(1, top))).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Amber))
                    }
                    Text(size(f.size), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    end()
}

private fun LazyListScope.automatic(m: CleanerModel) {
    item {
        var weekly by remember { mutableStateOf(m.auto.weekly) }
        var warn by remember { mutableStateOf(m.auto.warn) }
        val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            warn = ok; m.auto.warn = ok
            if (!ok) m.message = Message("Allow notifications for Cleaner in Android's settings first")
        }
        Switch2("Clean junk every week", "Only junk files and empty folders. Never your photos, files or apps.", weekly) { weekly = it; m.auto.weekly = it }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Switch2("Tell me when the phone is almost full", "One message a week at most, when less than 10% is free.", warn) {
            if (it && android.os.Build.VERSION.SDK_INT >= 33) allow.launch(android.Manifest.permission.POST_NOTIFICATIONS) else { warn = it; m.auto.warn = it }
        }
        if (m.auto.lastRun > 0) Small("Last cleaned on ${java.text.DateFormat.getDateInstance().format(m.auto.lastRun)}, ${size(m.auto.lastFreed)} freed.", Modifier.padding(20.dp, 12.dp))
    }
    end()
}

@Composable private fun Switch2(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(20.dp, 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Words(title, sub); Switch(on, null)
    }

private fun LazyListScope.status(m: CleanerModel) {
    item {
        val list = remember { runCatching { m.phone.status() }.getOrDefault(emptyList()) }
        Column(Modifier.padding(horizontal = 20.dp)) {
            list.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), Arrangement.spacedBy(16.dp)) { Text(k, Modifier.weight(1f), color = dim); Text(v, Modifier.weight(1.3f), fontWeight = FontWeight.SemiBold) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    end()
}

private fun LazyListScope.cache(m: CleanerModel) {
    if (!m.usage) { item { AskUsage() }; return }
    val a = m.apps
    if (a == null) { item { Box(Modifier.fillMaxWidth().padding(64.dp), Alignment.Center) { CircularProgressIndicator() } }; return }
    if (a.cache.isNotEmpty()) item {
        val ctx = LocalContext.current
        val all = size(a.cache.sumOf { it.size })
        if (CacheService.ready) Ask(
            "Every app in one press, $all",
            "Android's settings open by themselves and go through ${a.cache.size} apps. Don't touch the screen; Stop is at the top.",
            "Clear all, $all",
        ) { CacheService.clean(a.cache) }
        else Ask(
            "Every app in one press, $all",
            "Android only allows this with the Accessibility switch. With it, Cleaner presses Clear cache on each app's page for you. It only works in Android's settings app, and only when you press the button. Turn it on for Cleaner under Installed apps. If it is gray, open Cleaner in Settings > Apps, tap ⋮ and choose Allow restricted settings first.",
            "Turn it on",
        ) { turnOn(ctx) }
    }
    if (a.shared != 0L && m.files) item {
        val clear = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == android.app.Activity.RESULT_OK) m.message = Message("Cache cleared")
        }
        Ask(
            "Shared part" + if (a.shared > 0) ", ${size(a.shared)}" else "",
            "Files that apps keep in the shared storage. Android asks you first.",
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
        note("You stay signed in and keep your data. Apps fill their cache again as you use them. Caches under 2 MB are not listed.")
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
