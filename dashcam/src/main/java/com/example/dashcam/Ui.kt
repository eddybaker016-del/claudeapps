@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package com.example.dashcam

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import android.view.SurfaceHolder
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun DashcamApp() {
    var tab by remember { mutableIntStateOf(0) }
    var showUpdates by remember { mutableStateOf(false) }
    val rec by RecorderService.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Dashcam") },
                actions = {
                    IconButton({ showUpdates = true }) { Icon(Icons.Outlined.SystemUpdate, "App updates") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Outlined.Videocam, null) },
                    label = { Text("Record") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Outlined.VideoLibrary, null) },
                    label = { Text("Videos") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (tab == 0) RecordScreen(rec) else VideosScreen(rec)
        }
    }

    if (showUpdates) UpdateDialog { showUpdates = false }
}

// ---------------------------------------------------------------- Record

@Composable
private fun RecordScreen(rec: RecState) {
    val ctx = LocalContext.current
    var settings by remember { mutableStateOf(Prefs.load(ctx)) }
    fun change(s: RecordSettings) {
        settings = s
        Prefs.save(ctx, s)
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(ctx, Manifest.permission.CAMERA)) {
            RecorderService.start(ctx)
        } else {
            Toast.makeText(ctx, "Dashcam needs the camera to record", Toast.LENGTH_LONG).show()
        }
    }

    fun startRecording() {
        val needed = buildList {
            add(Manifest.permission.CAMERA)
            if (settings.sound) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot { granted(ctx, it) }
        if (needed.isEmpty()) RecorderService.start(ctx) else permissions.launch(needed.toTypedArray())
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PreviewArea(rec)

        Row(verticalAlignment = Alignment.CenterVertically) {
            RecordButton(rec.recording, onStart = ::startRecording, onStop = { RecorderService.stop(ctx) })
            Spacer(Modifier.width(16.dp))
            Column {
                if (rec.recording) {
                    Timer(rec.startedAt)
                    Text("Keeps filming with the screen off or the app closed. Stop here or from the notification.",
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Ready", style = MaterialTheme.typography.titleLarge)
                    Text("Footage is saved privately inside the app.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        rec.message?.let { msg ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(msg, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton({ RecorderService.clearMessage() }) { Text("OK") }
                }
            }
        }

        val locked = rec.recording
        if (locked) Text("Settings apply to the next recording.", style = MaterialTheme.typography.bodySmall)

        Section("Camera") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                CameraMode.entries.forEachIndexed { i, m ->
                    SegmentedButton(
                        selected = settings.mode == m,
                        onClick = { change(settings.copy(mode = m)) },
                        shape = SegmentedButtonDefaults.itemShape(i, CameraMode.entries.size),
                        enabled = !locked,
                    ) { Text(m.label) }
                }
            }
            if (settings.mode == CameraMode.DUAL) {
                Text(
                    "Films the road and your face at the same time, as two separate videos, up to 720p each. Not every phone can run both cameras at once; if yours can't, it records with the back camera.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Section("Quality") {
            val cams = if (settings.mode == CameraMode.DUAL) 2 else 1
            Quality.entries.forEach { q ->
                val hevc = remember(q) { Codecs.hevcSupported(q.width, q.height) }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(selected = settings.quality == q, enabled = !locked) { change(settings.copy(quality = q)) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = settings.quality == q, onClick = null, enabled = !locked)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(q.label, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${q.summary} · about ${q.mbPerMinute(hevc) * cams} MB per minute",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        Section("Loop recording") {
            SwitchRow(
                "Replace the oldest clips when full",
                "Clips you lock are never replaced.",
                settings.loop,
                enabled = !locked,
            ) { change(settings.copy(loop = it)) }
            Text("Clip length", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Prefs.SEGMENT_CHOICES.forEach { m ->
                    FilterChip(
                        selected = settings.segmentMinutes == m,
                        onClick = { change(settings.copy(segmentMinutes = m)) },
                        label = { Text("$m min") },
                        enabled = !locked,
                    )
                }
            }
            if (settings.loop) {
                Text("Space for videos", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Prefs.LIMIT_CHOICES.forEach { gb ->
                        FilterChip(
                            selected = settings.limitGb == gb,
                            onClick = { change(settings.copy(limitGb = gb)) },
                            label = { Text("$gb GB") },
                            enabled = !locked,
                        )
                    }
                }
            }
        }

        Section("Sound") {
            SwitchRow("Record sound", "Uses the microphone.", settings.sound, enabled = !locked) {
                change(settings.copy(sound = it))
            }
        }

        StorageInfo(rec.clipsVersion)
        BatteryTip()
    }
}

private fun granted(ctx: Context, p: String) =
    ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun RecordButton(recording: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    Box(
        Modifier.size(80.dp).clip(CircleShape)
            .background(if (recording) Color(0xFF3A3F45) else Color(0xFFE53935))
            .clickable { if (recording) onStop() else onStart() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (recording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
            if (recording) "Stop recording" else "Start recording",
            tint = Color.White,
            modifier = Modifier.size(40.dp),
        )
    }
}

@Composable
private fun Timer(startedAt: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    val sec = ((now - startedAt) / 1000).coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(Color(0xFFE53935)))
        Spacer(Modifier.width(8.dp))
        Text(
            String.format(Locale.US, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60),
            style = MaterialTheme.typography.titleLarge,
        )
    }
}

/** The live picture while recording: the back camera big, the front camera in the corner. */
@Composable
private fun PreviewArea(rec: RecState) {
    val main = rec.previews[Facing.BACK]?.let { Facing.BACK to it } ?: rec.previews[Facing.FRONT]?.let { Facing.FRONT to it }
    val corner = if (main?.first == Facing.BACK) rec.previews[Facing.FRONT] else null
    Box(
        Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(16.dp)).background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        if (main == null) {
            Text(
                if (rec.recording) "Starting camera" else "The live picture shows here while recording",
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.padding(24.dp),
            )
        } else {
            key(main.first, main.second) {
                CameraSurface(main.first, main.second, Modifier.fillMaxSize(), onTop = false)
            }
            if (corner != null) {
                key(Facing.FRONT, corner) {
                    CameraSurface(
                        Facing.FRONT, corner,
                        Modifier.align(Alignment.BottomEnd).padding(12.dp).width(110.dp)
                            .aspectRatio(corner.height.toFloat() / corner.width)
                            .clip(RoundedCornerShape(12.dp)),
                        onTop = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraSurface(facing: Facing, size: Size, modifier: Modifier, onTop: Boolean) {
    // The phone is held upright, so the landscape camera picture shows rotated (taller than wide).
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxWidth().aspectRatio(size.height.toFloat() / size.width),
            factory = { c ->
                SurfaceView(c).apply {
                    if (onTop) setZOrderMediaOverlay(true)
                    holder.setFixedSize(size.width, size.height)
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) {}
                        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) {
                            if (w == size.width && height == size.height) RecorderService.setPreview(facing, h.surface)
                        }
                        override fun surfaceDestroyed(h: SurfaceHolder) {
                            RecorderService.setPreview(facing, null)
                        }
                    })
                }
            },
        )
    }
}

@Composable
private fun StorageInfo(version: Int) {
    val ctx = LocalContext.current
    val info by produceState(0L to 0L, version) {
        while (true) {
            value = withContext(Dispatchers.IO) { Clips.totalBytes(ctx) to Clips.freeBytes(ctx) }
            delay(10_000)
        }
    }
    Text(
        "Videos use ${Clips.formatSize(info.first)} · ${Clips.formatSize(info.second)} free on the phone",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun BatteryTip() {
    val ctx = LocalContext.current
    val pm = ctx.getSystemService(PowerManager::class.java)
    var ignoring by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName)) }
    if (ignoring) return
    Section("Record without interruptions") {
        Text(
            "Some phones pause apps in the background to save battery. Allow Dashcam to run in the background so long recordings aren't cut off.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton({
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")),
                )
            } catch (e: ActivityNotFoundException) {
                runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
            ignoring = true
        }) { Text("Allow background recording") }
    }
}

// ---------------------------------------------------------------- Videos

private val nameFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
private val showFormat = SimpleDateFormat("EEE d MMM yyyy, HH:mm:ss", Locale.getDefault())

private fun camLabel(clip: Clip): String =
    if (clip.name.substringAfterLast('_').removeSuffix(".mp4") == Facing.FRONT.tag) "Front" else "Back"

/** One recording: a single video, or the back and front videos filmed together with Both. */
private class Recording(val stamp: String, val clips: List<Clip>) {
    val paths: Set<String> = clips.map { it.file.path }.toSet()
    val key: String = clips.joinToString("|") { it.file.path }
    val size: Long get() = clips.sumOf { it.size }
    val anyLocked: Boolean get() = clips.any { it.locked }
    val allLocked: Boolean get() = clips.all { it.locked }
}

/** Puts the back and front videos that started at the same moment together, back first. */
private fun group(clips: List<Clip>): List<Recording> =
    clips.groupBy { it.name.substringBeforeLast('_') }
        .map { (stamp, list) -> Recording(stamp, list.sortedBy { camLabel(it) != "Back" }) }
        .sortedByDescending { it.stamp }

private fun title(rec: Recording): String {
    val date = runCatching { showFormat.format(nameFormat.parse(rec.stamp)!!) }.getOrDefault(rec.stamp)
    val cams = if (rec.clips.size > 1) "Back + Front" else "${camLabel(rec.clips.first())} camera"
    return "$date · $cams"
}

@Composable
private fun VideosScreen(rec: RecState) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val clips by produceState(emptyList<Clip>(), rec.clipsVersion, refresh) {
        value = withContext(Dispatchers.IO) { Clips.list(ctx) }
    }
    val recordings = remember(clips) { group(clips) }
    // While recording, the newest clip of each camera is still being written.
    val busy = if (rec.recording) {
        rec.previews.keys.mapNotNull { f -> clips.filter { !it.locked && it.name.endsWith("_${f.tag}.mp4") }.maxByOrNull { it.name }?.file?.path }.toSet()
    } else emptySet()
    var playing by remember { mutableStateOf<Recording?>(null) }
    // Paths of the videos picked for deleting. Press and hold a recording to start picking.
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val selecting = selected.isNotEmpty()
    // Forget picks that no longer exist (deleted, or replaced by loop recording).
    LaunchedEffect(clips) {
        val paths = clips.map { it.file.path }.toSet()
        selected = selected.filter { it in paths }.toSet()
    }
    BackHandler(enabled = selecting) { selected = emptySet() }

    if (recordings.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("No videos yet. Press record to start filming.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
        }
        return
    }
    val pickable = recordings.filter { r -> r.paths.none { it in busy } }
    val allPicked = pickable.isNotEmpty() && pickable.all { r -> r.paths.all { it in selected } }
    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            val count = recordings.count { r -> r.paths.any { it in selected } }
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({ selected = emptySet() }) { Icon(Icons.Outlined.Close, "Cancel selection") }
                Text("$count selected", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton({
                    selected = if (allPicked) emptySet() else pickable.flatMap { it.paths }.toSet()
                }) { Text(if (allPicked) "Select none" else "Select all") }
                IconButton({ confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete selected") }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text(
                    if (selecting) "Tap recordings to add or remove them."
                    else "${clips.size} videos · ${Clips.formatSize(clips.sumOf { it.size })} · press and hold to select several",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(recordings, key = { it.key }) { r ->
                val inProgress = r.paths.any { it in busy }
                val isPicked = r.paths.all { it in selected }
                fun toggle() {
                    selected = if (isPicked) selected - r.paths else selected + r.paths
                }
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (isPicked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .combinedClickable(
                            enabled = !inProgress,
                            onClick = { if (selecting) toggle() else playing = r },
                            onLongClick = { toggle() },
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selecting) {
                        Checkbox(checked = isPicked, onCheckedChange = { toggle() }, enabled = !inProgress)
                        Spacer(Modifier.width(4.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // The back and front videos of one recording sit side by side.
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            r.clips.forEach { clip ->
                                Thumb(clip.file, clip.file.path in busy, if (r.clips.size > 1) camLabel(clip) else null)
                            }
                        }
                        Text(title(r), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (inProgress) "Recording now"
                            else Clips.formatSize(r.size) + durationText(r.clips.first().file),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (inProgress) Color(0xFFFF6B5E) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        )
                    }
                    if (r.anyLocked) Icon(Icons.Filled.Lock, "Locked", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    if (confirmDelete) {
        val picked = clips.filter { it.file.path in selected }
        val lockedCount = picked.count { it.locked }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (picked.size == 1) "Delete this video?" else "Delete ${picked.size} videos?") },
            text = {
                Text(
                    "They're deleted from the app for good (${Clips.formatSize(picked.sumOf { it.size })})." +
                        if (lockedCount > 0) " $lockedCount of them ${if (lockedCount == 1) "is" else "are"} locked." else "",
                )
            },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    scope.launch {
                        val failed = withContext(Dispatchers.IO) { picked.count { !it.file.delete() } }
                        selected = emptySet()
                        RecorderService.clipsChanged()
                        refresh++
                        if (failed > 0) Toast.makeText(ctx, "Couldn't delete $failed videos", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        )
    }

    playing?.let { r ->
        PlayerDialog(r, onClose = { playing = null }, onChanged = {
            playing = null
            refresh++
        })
    }
}

private object Thumbs {
    val cache = LruCache<String, Bitmap>(60)
    val durations = LruCache<String, Long>(500)

    fun load(file: File): Bitmap? {
        val key = file.path + file.length()
        cache.get(key)?.let { return it }
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { durations.put(file.path, it) }
            val frame = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val w = 240
            val h = (frame.height * w / frame.width.coerceAtLeast(1)).coerceAtLeast(1)
            Bitmap.createScaledBitmap(frame, w, h, true).also {
                if (it != frame) frame.recycle()
                cache.put(key, it)
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}

private fun durationText(file: File): String {
    val ms = Thumbs.durations.get(file.path) ?: return ""
    val s = ms / 1000
    return String.format(Locale.US, " · %d:%02d", s / 60, s % 60)
}

@Composable
private fun Thumb(file: File, inProgress: Boolean, label: String?) {
    val bmp by produceState<Bitmap?>(null, file.path, inProgress) {
        value = if (inProgress) null else withContext(Dispatchers.IO) { Thumbs.load(file) }
    }
    Box(
        Modifier.width(110.dp).height(72.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2E33)),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Outlined.Videocam, null, tint = Color.White.copy(alpha = 0.5f))
        }
        if (label != null) {
            Text(
                label,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}

/**
 * One video playing into a TextureView (so it can be cropped and stacked like any other view).
 * [fill] crops the video to cover the whole box; otherwise it fits inside it.
 */
@Composable
private fun VideoSurface(file: File, fill: Boolean, players: SnapshotStateList<MediaPlayer>, onEnded: () -> Unit, modifier: Modifier) {
    var aspect by remember(file.path) { mutableFloatStateOf(0f) }
    val player = remember(file.path) { MediaPlayer() }
    var loaded by remember(file.path) { mutableStateOf(false) }
    DisposableEffect(file.path) {
        onDispose {
            players.remove(player)
            runCatching { player.release() }
        }
    }
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val boxAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
        val size = when {
            aspect <= 0f -> Modifier.fillMaxSize()
            fill == (aspect > boxAspect) -> Modifier.requiredSize(maxHeight * aspect, maxHeight)
            else -> Modifier.requiredSize(maxWidth, maxWidth / aspect)
        }
        AndroidView(
            modifier = size,
            factory = { c ->
                TextureView(c).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            try {
                                player.setSurface(Surface(st))
                                if (!loaded) {
                                    loaded = true
                                    player.setDataSource(file.path)
                                    player.setOnPreparedListener { mp ->
                                        if (mp.videoWidth > 0 && mp.videoHeight > 0) aspect = mp.videoWidth.toFloat() / mp.videoHeight
                                        players += mp
                                        mp.start()
                                    }
                                    player.setOnCompletionListener { onEnded() }
                                    player.prepareAsync()
                                }
                            } catch (e: Exception) {
                                // Unreadable file: the box stays black.
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            runCatching { player.setSurface(null) }
                            return true
                        }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
        )
    }
}

private fun clock(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/**
 * Full-screen player. The video fills the screen and every button floats on top of it;
 * tap the video to show or hide them. A Both recording plays as your face in the corner of
 * the road video, or side by side, with one set of controls for both.
 */
@Composable
private fun PlayerDialog(rec: Recording, onClose: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    val dual = rec.clips.size > 1
    val players = remember { mutableStateListOf<MediaPlayer>() }
    var playing by remember { mutableStateOf(true) }
    var faceInCorner by remember { mutableStateOf(true) }
    var crop by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var touched by remember { mutableIntStateOf(0) }

    // Keep the time bar moving.
    LaunchedEffect(Unit) {
        while (true) {
            val p = players.firstOrNull()
            if (p != null) runCatching {
                position = p.currentPosition
                duration = players.maxOf { it.duration }
            }
            delay(250)
        }
    }
    // Hide the buttons a few seconds after the last touch while the video plays.
    LaunchedEffect(showControls, playing, touched) {
        if (showControls && playing) {
            delay(3500)
            showControls = false
        }
    }

    fun playAll() = players.forEach { runCatching { it.start() } }.also { playing = true }
    fun pauseAll() = players.forEach { runCatching { it.pause() } }.also { playing = false }
    fun seekAll(ms: Int) = players.forEach { runCatching { it.seekTo(ms) } }

    fun save() {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { rec.clips.all { Clips.exportToGallery(ctx, it) } }
            Toast.makeText(ctx, if (ok) "Saved to Movies/Dashcam" else "Couldn't save the video", Toast.LENGTH_SHORT).show()
        }
    }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) save() else Toast.makeText(ctx, "Storage access is needed to save to the phone", Toast.LENGTH_SHORT).show()
    }
    val shade = Color.Black.copy(alpha = 0.55f)

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // ---- The video(s), edge to edge. The same players are only moved between layouts.
            BoxWithConstraints(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            showControls = !showControls
                            touched++
                        },
                        // Double-tap: fill the screen by cropping the edges, or back to the whole picture.
                        onDoubleTap = { crop = !crop },
                    )
                },
            ) {
                val boxW = maxWidth
                val boxH = maxHeight
                rec.clips.forEachIndexed { i, clip ->
                    val front = camLabel(clip) == "Front"
                    val small = dual && faceInCorner && front
                    val place = when {
                        !dual -> Modifier.fillMaxSize()
                        small -> Modifier.align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = if (showControls) 150.dp else 48.dp)
                            .width(boxW * 0.32f).height(boxH * 0.26f)
                            .zIndex(1f)
                            .clip(RoundedCornerShape(12.dp))
                        faceInCorner -> Modifier.fillMaxSize()
                        else -> Modifier.align(if (i == 0) Alignment.CenterStart else Alignment.CenterEnd)
                            .width(boxW / 2).fillMaxHeight()
                    }
                    Box(place) {
                        VideoSurface(
                            clip.file,
                            // Never stretched. Normally the whole picture shows (a small gap where the shapes
                            // differ); double-tap crops it to fill. The small corner picture is always filled.
                            fill = small || crop,
                            players = players,
                            onEnded = { playing = false; showControls = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (dual && showControls) {
                            Text(
                                camLabel(clip),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.align(Alignment.TopStart).padding(top = if (small) 6.dp else 110.dp, start = 8.dp)
                                    .background(shade, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            // ---- Buttons floating over the video.
            if (showControls) {
                Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(shade).statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClose) { Icon(Icons.Outlined.Close, "Close", tint = Color.White) }
                        Spacer(Modifier.weight(1f))
                        IconButton({
                            val lock = !rec.allLocked
                            if (rec.clips.filter { it.locked != lock }.all { Clips.setLocked(ctx, it, lock) }) {
                                Toast.makeText(
                                    ctx,
                                    if (lock) "Locked: loop recording won't replace it" else "Unlocked: loop recording may replace it",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            onChanged()
                        }) {
                            Icon(if (rec.allLocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock, if (rec.allLocked) "Unlock" else "Lock", tint = Color.White)
                        }
                        IconButton({
                            val uris = ArrayList(rec.clips.map { FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", it.file) })
                            val send = (
                                if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
                                else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                                ).setType("video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            ctx.startActivity(Intent.createChooser(send, "Share video"))
                        }) { Icon(Icons.Outlined.Share, "Share", tint = Color.White) }
                        IconButton({
                            if (Build.VERSION.SDK_INT < 29 && !granted(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            } else {
                                save()
                            }
                        }) { Icon(Icons.Outlined.Download, "Save to phone gallery", tint = Color.White) }
                        IconButton({ confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete", tint = Color.White) }
                    }
                    Text(
                        title(rec) + if (crop) " · double-tap to see the whole picture" else " · double-tap to fill the screen",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    )
                }

                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(shade).navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(clock(dragging?.toInt() ?: position), color = Color.White, style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = (dragging ?: position.toFloat()).coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                            onValueChange = {
                                dragging = it
                                touched++
                            },
                            onValueChangeFinished = {
                                dragging?.let { seekAll(it.toInt()) }
                                dragging = null
                            },
                            valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        Text(clock(duration), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        IconButton({
                            seekAll(0)
                            playAll()
                            touched++
                        }) { Icon(Icons.Filled.Replay, "Restart", tint = Color.White) }
                        Spacer(Modifier.width(16.dp))
                        IconButton({
                            if (playing) pauseAll() else playAll()
                            touched++
                        }, Modifier.size(56.dp)) {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (playing) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                        if (dual) {
                            Spacer(Modifier.width(16.dp))
                            TextButton({
                                faceInCorner = !faceInCorner
                                touched++
                            }) { Text(if (faceInCorner) "Side by side" else "Face in corner", color = Color.White) }
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (dual) "Delete both videos?" else "Delete this video?") },
            text = { Text(if (dual) "The back and front videos are deleted from the app for good." else "It's deleted from the app for good.") },
            confirmButton = {
                TextButton({
                    rec.clips.forEach { it.file.delete() }
                    confirmDelete = false
                    RecorderService.clipsChanged()
                    onChanged()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- Updates

private sealed interface UpdateState {
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data class Ready(val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

@Composable
private fun UpdateDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Checking) }
    LaunchedEffect(Unit) {
        state = try {
            val info = Updater.check()
            if (info.versionCode > BuildConfig.VERSION_CODE) UpdateState.Available(info) else UpdateState.UpToDate
        } catch (e: Exception) {
            UpdateState.Error("Couldn't check for updates: ${e.message}")
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("App updates") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Version ${BuildConfig.VERSION_NAME}. Your videos never leave this phone. The internet is only used to check for and download app updates.",
                    style = MaterialTheme.typography.bodySmall,
                )
                when (val s = state) {
                    UpdateState.Checking -> {
                        Text("Checking for updates")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    UpdateState.UpToDate -> Text("You have the latest version.")
                    is UpdateState.Available -> {
                        Text("Version ${s.info.versionName} is available.")
                        if (s.info.notes.isNotBlank()) Text(s.info.notes, style = MaterialTheme.typography.bodySmall)
                    }
                    is UpdateState.Downloading -> {
                        Text("Downloading ${s.percent}%")
                        LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateState.Ready -> Text("Downloaded. Tap Install; Android asks you to confirm.")
                    is UpdateState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when (val s = state) {
                is UpdateState.Available -> TextButton({
                    scope.launch {
                        state = UpdateState.Downloading(0)
                        state = try {
                            UpdateState.Ready(Updater.download(ctx, s.info) { p -> state = UpdateState.Downloading(p) })
                        } catch (e: Exception) {
                            UpdateState.Error("Download failed: ${e.message}")
                        }
                    }
                }) { Text("Download ${s.info.versionName}") }
                is UpdateState.Ready -> TextButton({
                    if (!Updater.install(ctx, s.file)) state = UpdateState.Error("This phone has no installer to open")
                }) { Text("Install") }
                else -> {}
            }
        },
        dismissButton = { TextButton(onClose) { Text("Close") } },
    )
}
