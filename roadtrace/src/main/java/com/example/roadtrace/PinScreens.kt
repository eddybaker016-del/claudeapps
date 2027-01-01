package com.example.roadtrace

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date

private fun dateTime(ctx: Context, ms: Long): String =
    DateFormat.getLongDateFormat(ctx).format(Date(ms)) + ", " + DateFormat.getTimeFormat(ctx).format(Date(ms))

/** One pin: its date and time, a name, a note, and its photos. */
@Composable
fun PinDialog(pinId: String, here: () -> GeoPoint, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf(Pins.get(ctx, pinId)) }
    val p = pin ?: run {
        onClose()
        return
    }
    // Kept when Android rebuilds the screen, for example when the phone is turned while its camera is open.
    var title by rememberSaveable { mutableStateOf(p.title) }
    var note by rememberSaveable { mutableStateOf(p.note) }
    var viewer by remember { mutableStateOf<Int?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }

    /** Changes that apply straight away (colour, icon, place, time). */
    fun update(change: (Pin) -> Pin) {
        val cur = Pins.get(ctx, pinId) ?: return
        val next = change(cur.copy(title = title.trim(), note = note.trim()))
        Pins.save(ctx, next)
        pin = next
    }

    fun saveText() {
        val cur = Pins.get(ctx, pinId) ?: return
        if (cur.title != title.trim() || cur.note != note.trim()) {
            Pins.save(ctx, cur.copy(title = title.trim(), note = note.trim()))
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingPhoto?.let(::File)
        pendingPhoto = null
        if (f != null) {
            if (ok) pin = Pins.attach(ctx, pinId, f) else f.delete()
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch { pin = withContext(Dispatchers.IO) { Pins.import(ctx, pinId, uris) } }
        }
    }

    AlertDialog(
        onDismissRequest = {
            saveText()
            onClose()
        },
        title = {
            Column {
                Text(title.ifBlank { "Pin" }, fontWeight = FontWeight.Bold)
                Text(
                    dateTime(ctx, p.time) + "  ✎",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { pickDateTime(ctx, p.time) { t -> update { it.copy(time = t) } } },
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (p.photos.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(p.photos.size) { i ->
                            AsyncImage(
                                model = Pins.photo(ctx, p.photos[i]),
                                contentDescription = "Photo ${i + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(120.dp).clip(RoundedCornerShape(12.dp)).clickable { viewer = i },
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({
                        val f = Pins.newPhotoFile(ctx, p)
                        pendingPhoto = f.path
                        try {
                            camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f))
                        } catch (e: Exception) {
                            pendingPhoto = null
                        }
                    }) {
                        Icon(Icons.Outlined.PhotoCamera, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Take photo")
                    }
                    TextButton({
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) {
                        Icon(Icons.Outlined.AddPhotoAlternate, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Add photos")
                    }
                }
                OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
                // Colour
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PIN_COLORS.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(Color(c))
                                .clickable { update { it.copy(color = i) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (p.color == i) Box(Modifier.size(10.dp).clip(CircleShape).background(Color.White))
                        }
                    }
                }
                // Icon
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(PIN_ICONS.size) { i ->
                        val icon = PIN_ICONS[i]
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (p.icon == icon) MaterialTheme.colorScheme.primary.copy(alpha = 0.3f) else Color.Transparent)
                                .clickable { update { it.copy(icon = icon) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (icon.isEmpty()) {
                                Box(Modifier.size(14.dp).clip(CircleShape).background(Color(PIN_COLORS[p.color.coerceIn(0, PIN_COLORS.size - 1)])))
                            } else {
                                Text(icon, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                // Any emoji from the keyboard.
                var custom by remember { mutableStateOf("") }
                OutlinedTextField(
                    custom,
                    { typed ->
                        val first = firstEmoji(typed)
                        custom = ""
                        if (first.isNotEmpty()) update { it.copy(icon = first) }
                    },
                    label = { Text("Or type any emoji") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (p.photos.isNotEmpty()) {
                    Text(
                        "Pins with photos show the first photo on the map.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Place: copy the coordinates, open them elsewhere, or move the pin.
                val coords = "%.6f, %.6f".format(java.util.Locale.US, p.lat, p.lon)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        coords,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).clickable { copyText(ctx, coords) },
                    )
                    IconButton({ copyText(ctx, coords) }) { Icon(Icons.Outlined.ContentCopy, "Copy coordinates") }
                    IconButton({ openInMaps(ctx, p) }) { Icon(Icons.Outlined.Map, "Open in another map app") }
                }
                TextButton({
                    val h = here()
                    update { it.copy(lat = h.latitude, lon = h.longitude) }
                }) {
                    Icon(Icons.Outlined.MyLocation, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Move pin to where I am")
                }
            }
        },
        confirmButton = {
            TextButton({
                saveText()
                onClose()
            }) { Text("Done") }
        },
        dismissButton = {
            TextButton({ confirmDelete = true }) { Text("Delete pin") }
        },
    )

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this pin?") },
            text = { Text("Its photos copied into RoadTrace are deleted too. Photos in your phone's gallery stay.") },
            confirmButton = {
                TextButton({
                    Pins.delete(ctx, p)
                    confirmDelete = false
                    onClose()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        )
    }

    viewer?.let { start ->
        PhotoViewer(p.photos.map { Pins.photo(ctx, it) }, start,
            onDelete = { file ->
                pin = Pins.removePhoto(ctx, p, file.name)
                viewer = null
            },
            onClose = { viewer = null })
    }
}

/** The first character the person typed, keeping multi-part emoji (flags, skin tones) whole. */
private fun firstEmoji(text: String): String {
    val t = text.trim()
    if (t.isEmpty()) return ""
    val it = java.text.BreakIterator.getCharacterInstance()
    it.setText(t)
    val end = it.next()
    return if (end > 0) t.substring(0, end) else t
}

private fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText("Coordinates", text))
    android.widget.Toast.makeText(ctx, "Copied $text", android.widget.Toast.LENGTH_SHORT).show()
}

private fun openInMaps(ctx: Context, p: Pin) {
    val label = android.net.Uri.encode(p.title.ifBlank { "Pin" })
    val uri = android.net.Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}($label)")
    try {
        ctx.startActivity(
            android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_VIEW, uri), "Open in")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (e: Exception) {
    }
}

/** Lets you change a pin's date, then its time. */
private fun pickDateTime(ctx: Context, current: Long, onPicked: (Long) -> Unit) {
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = current }
    android.app.DatePickerDialog(ctx, { _, y, m, d ->
        cal.set(y, m, d)
        android.app.TimePickerDialog(ctx, { _, h, min ->
            cal.set(java.util.Calendar.HOUR_OF_DAY, h)
            cal.set(java.util.Calendar.MINUTE, min)
            onPicked(cal.timeInMillis)
        }, cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE), DateFormat.is24HourFormat(ctx)).show()
    }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).show()
}

/** Full-screen photos; swipe between them. */
@Composable
fun PhotoViewer(files: List<File>, start: Int, onDelete: ((File) -> Unit)?, onClose: () -> Unit) {
    if (files.isEmpty()) {
        onClose()
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, files.size - 1)) { files.size }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                AsyncImage(
                    model = files[i],
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp)) {
                IconButton(onClose) { Icon(Icons.Outlined.Close, "Close", tint = Color.White) }
                Spacer(Modifier.weight(1f))
                Text(
                    "${pager.currentPage + 1} / ${files.size}",
                    color = Color.White,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                Spacer(Modifier.weight(1f))
                if (onDelete != null) {
                    IconButton({ onDelete(files[pager.currentPage]) }) {
                        Icon(Icons.Outlined.Delete, "Remove this photo from the pin", tint = Color.White)
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

/** Every pin, newest first, like a gallery of places. */
@Composable
fun PlacesDialog(onClose: () -> Unit, onEdit: (Pin) -> Unit, onOpen: (Pin) -> Unit) {
    val ctx = LocalContext.current
    val pins = remember { Pins.all(ctx) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Places and photos") },
        text = {
            if (pins.isEmpty()) {
                Text(
                    "No pins yet. Tap the pin button to mark where you are, long-press anywhere on the map, " +
                        "or use Add pins from photos in the menu.",
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(pins, key = { it.id }) { pin ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(pin) }.padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val first = pin.photos.firstOrNull()
                            if (first != null) {
                                AsyncImage(
                                    model = Pins.photo(ctx, first),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)),
                                )
                            } else {
                                Box(
                                    Modifier.size(64.dp).background(
                                        Color(PIN_COLORS[pin.color.coerceIn(0, PIN_COLORS.size - 1)]),
                                        RoundedCornerShape(10.dp),
                                    ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (pin.icon.isBlank()) Icon(Icons.Outlined.Place, null, tint = Color.White)
                                    else Text(pin.icon, style = MaterialTheme.typography.headlineSmall)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pin.title.ifBlank { "Pin" }, fontWeight = FontWeight.Bold)
                                Text(dateTime(ctx, pin.time), style = MaterialTheme.typography.bodySmall)
                                if (pin.photos.size > 1) {
                                    Text("${pin.photos.size} photos", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            IconButton({ onEdit(pin) }) { Icon(Icons.Outlined.Edit, "Edit this pin") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
    )
}


/**
 * The small card that pops up above a pin when you tap it: photos (swipe),
 * name and date, view only. The map stays visible around it. Tap a photo for
 * full screen; hold the pin (or this card) to edit.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PinPopup(pin: Pin, x: Float, y: Float, onPhoto: (Int) -> Unit, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val screenW = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val margin = with(density) { 8.dp.toPx() }
    val above = with(density) { 26.dp.toPx() } // clears the pin itself
    val left = (x - size.width / 2f).coerceIn(margin, maxOf(margin, screenW - size.width - margin))
    // Before the card is measured its width is 0; keep the range valid (min <= max) or coerceIn crashes.
    val edge = with(density) { 24.dp.toPx() }
    val arrowX = if (size.width > 2 * edge) (x - left).coerceIn(edge, size.width - edge) else size.width / 2f
    val card = Color(0xFF2B2B30)
    Column(
        Modifier
            .offset { IntOffset(left.roundToInt(), (y - size.height - above).roundToInt()) }
            .onSizeChanged { size = it }
            .width(240.dp)
            .alpha(if (size == IntSize.Zero) 0f else 1f),
    ) {
        Column(
            Modifier
                .shadow(10.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(card)
                .combinedClickable(onClick = {}, onLongClick = onEdit),
        ) {
            if (pin.photos.isNotEmpty()) {
                val pager = rememberPagerState { pin.photos.size }
                Box(Modifier.fillMaxWidth().height(160.dp)) {
                    HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                        AsyncImage(
                            model = Pins.photo(ctx, pin.photos[i]),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().combinedClickable(onClick = { onPhoto(i) }, onLongClick = onEdit),
                        )
                    }
                    if (pin.photos.size > 1) {
                        Row(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            repeat(pin.photos.size.coerceAtMost(8)) { i ->
                                Box(
                                    Modifier.size(6.dp).background(
                                        if (i == pager.currentPage) Color.White else Color.White.copy(alpha = 0.45f),
                                        CircleShape,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    (if (pin.icon.isNotBlank()) pin.icon + " " else "") + pin.title.ifBlank { "Pin" },
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(dateTime(ctx, pin.time), color = Color(0xFFBBBBBB), style = MaterialTheme.typography.bodySmall)
                if (pin.note.isNotBlank()) {
                    Text(
                        pin.note,
                        color = Color(0xFFDDDDDD),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    "Hold the pin to edit",
                    color = Color(0xFF8A8A8A),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        // Little arrow pointing down at the pin.
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val path = Path().apply {
                moveTo(arrowX - 10.dp.toPx(), 0f)
                lineTo(arrowX + 10.dp.toPx(), 0f)
                lineTo(arrowX, 10.dp.toPx())
                close()
            }
            drawPath(path, card)
        }
    }
}
