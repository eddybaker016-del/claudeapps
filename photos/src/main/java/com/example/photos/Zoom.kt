package com.example.photos

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * A photo you can pinch to zoom (up to 5x), drag around while zoomed, and double-tap
 * to zoom in or back out. While it is zoomed, [onZoomed] reports true so the viewer
 * stops swiping to the next photo.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ZoomableImage(
    uri: Uri,
    description: String,
    active: Boolean,
    onZoomed: (Boolean) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    // Leaving this photo resets its zoom.
    LaunchedEffect(active) {
        if (!active) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()

        fun clamp(o: Offset, s: Float): Offset {
            val maxX = (w * (s - 1f)) / 2f
            val maxY = (h * (s - 1f)) / 2f
            return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
        }

        fun set(s: Float, o: Offset) {
            scale = s.coerceIn(1f, MAX_ZOOM)
            offset = if (scale <= 1f) Offset.Zero else clamp(o, scale)
            onZoomed(scale > 1.01f)
        }

        val state = rememberTransformableState { zoomChange, panChange, _ ->
            set(scale * zoomChange, offset + panChange)
        }

        AsyncImage(
            model = uri,
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(w, h) { // measured again when the phone is turned
                    detectTapGestures(
                        onDoubleTap = { tap ->
                            if (scale > 1.01f) {
                                set(1f, Offset.Zero)
                            } else {
                                // Zoom toward the spot that was tapped.
                                val center = Offset(w / 2f, h / 2f)
                                set(DOUBLE_TAP_ZOOM, (center - tap) * (DOUBLE_TAP_ZOOM - 1f))
                            }
                        },
                    )
                }
                // One-finger drags only move the photo while zoomed; otherwise they swipe photos.
                .transformable(state = state, canPan = { scale > 1.01f })
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
    }
}
