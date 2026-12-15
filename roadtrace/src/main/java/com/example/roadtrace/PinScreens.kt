package com.example.roadtrace

import android.content.Context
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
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
fun PinDialog(pinId: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf(Pins.get(ctx, pinId)) }
    val p = pin ?: run {
        onClose()
        return
    }
    var title by remember { mutableStateOf(p.title) }
    var note by remember { mutableStateOf(p.note) }
    var viewer by remember { mutableStateOf<Int?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingPhoto by remember { mutableStateOf<File?>(null) }

    fun saveText() {
        val cur = Pins.get(ctx, pinId) ?: return
        if (cur.title != title.trim() || cur.note != note.trim()) {
            Pins.save(ctx, cur.copy(title = title.trim(), note = note.trim()))
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingPhoto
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
                Text(dateTime(ctx, p.time), style = MaterialTheme.typography.bodySmall)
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
                        pendingPhoto = f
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
                Text(
                    "%.5f, %.5f".format(java.util.Locale.US, p.lat, p.lon),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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

/** Full-screen photos; swipe between them. */
@Composable
private fun PhotoViewer(files: List<File>, start: Int, onDelete: (File) -> Unit, onClose: () -> Unit) {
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
                IconButton({ onDelete(files[pager.currentPage]) }) {
                    Icon(Icons.Outlined.Delete, "Remove this photo from the pin", tint = Color.White)
                }
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

/** Every pin, newest first, like a gallery of places. */
@Composable
fun PlacesDialog(onClose: () -> Unit, onOpen: (Pin) -> Unit) {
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
                                    Modifier.size(64.dp).background(Color(0xFF2A2F35), RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Outlined.Place, null, tint = Color(0xFF82B1FF)) }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pin.title.ifBlank { "Pin" }, fontWeight = FontWeight.Bold)
                                Text(dateTime(ctx, pin.time), style = MaterialTheme.typography.bodySmall)
                                if (pin.photos.size > 1) {
                                    Text("${pin.photos.size} photos", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
    )
}
