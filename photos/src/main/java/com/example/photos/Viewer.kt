package com.example.photos

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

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
    onRestore: (Photo) -> Unit = {},
) {
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, photos.lastIndex)) { photos.size }
    var zoomed by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    // Right after the last photo is deleted, the pager still points one past the end for a moment.
    val current = photos[pager.currentPage.coerceAtMost(photos.lastIndex)]
    LaunchedEffect(pager.currentPage) { zoomed = false }

    // The empty tap handler stops taps from reaching the grid underneath.
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } }) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = !zoomed,
            key = { photos.getOrNull(it)?.key ?: it },
        ) { i ->
            val item = photos.getOrNull(i) ?: return@HorizontalPager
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
                inVault -> {
                    IconButton({ onRestore(current) }) { Icon(Icons.Outlined.Restore, "Restore to phone", tint = Color.White) }
                    IconButton({ onDelete(current) }) { Icon(Icons.Outlined.Delete, "Delete backup", tint = Color.White) }
                }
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

// ------------------------------------------------------------------ video

/**
 * Plays a video with Media3 (ExoPlayer). It plays while its page is on screen, pauses
 * when you swipe away or leave the app, and tap shows the controls.
 */
@Composable
private fun VideoPage(uri: Uri, active: Boolean) {
    val ctx = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }

    // Play only while this page is showing and the app is in front.
    val lifecycle = (ctx as? LifecycleOwner)?.lifecycle
    var inFront by remember { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> inFront = true
                Lifecycle.Event.ON_STOP -> inFront = false
                else -> {}
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(player, active, inFront) {
        player.playWhenReady = active && inFront
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { c ->
            PlayerView(c).apply {
                useController = true
                this.player = player
            }
        },
        update = { view -> if (view.player !== player) view.player = player },
        onRelease = { view -> view.player = null },
    )
}
