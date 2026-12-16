package com.example.photos

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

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
    // Group by a plain year/month number (cheap), and only format the heading once per month.
    // Large libraries have tens of thousands of photos, so this matters.
    val groups = remember(photos) {
        val cal = Calendar.getInstance()
        val fmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        photos.withIndex()
            .groupBy {
                cal.timeInMillis = it.value.date
                cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH)
            }
            .map { (month, entries) -> Triple(month, fmt.format(Date(entries.first().value.date)), entries) }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        modifier = modifier,
        contentPadding = PaddingValues(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        groups.forEach { (month, label, entries) ->
            item(key = "month-$month", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    label,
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
internal fun AlbumsGrid(albums: List<AlbumUi>, shared: Set<Long> = emptySet(), onOpen: (Long) -> Unit) {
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
                    (if (a.photos.size == 1) "1 photo" else "${a.photos.size} photos") +
                        if (a.id in shared) " · Shared with Claude" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickerScreen(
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
