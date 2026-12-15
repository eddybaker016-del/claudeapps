package com.example.approw

import android.content.Context
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    MaterialTheme(
        colorScheme = if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(ctx) else darkColorScheme(),
        content = content,
    )
}

/** App icons for the screens in this app (the widget draws its own). */
object IconCache {
    private const val PX = 144
    private val cache = LruCache<String, ImageBitmap>(300)

    fun get(ctx: Context, key: String): ImageBitmap? {
        cache.get(key)?.let { return it }
        val d = Apps.icon(ctx, key) ?: return null
        val b = Apps.bitmap(d, PX).asImageBitmap()
        cache.put(key, b)
        return b
    }
}

@Composable
fun AppIcon(key: String, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, key) {
        value = withContext(Dispatchers.IO) { IconCache.get(ctx, key) }
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        bmp?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}

/**
 * Draws the widget the way the home screen will show it, at its real size
 * (made smaller only if it's wider than the screen).
 */
@Composable
fun WidgetPreview(cfg: WidgetCfg, size: WidgetSize, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val scale = min(1f, maxWidth.value / size.widthDp)
        val bg = Color(cfg.color).copy(alpha = cfg.opacity / 100f)
        Box(
            Modifier
                .width((size.widthDp * scale).dp)
                .height((size.heightDp * scale).dp)
                .clip(RoundedCornerShape((24 * scale).dp))
                .background(bg),
        ) {
            if (cfg.isEmpty) {
                Text("Tap to pick apps", color = Color.White, modifier = Modifier.align(Alignment.Center))
                return@Box
            }
            Column(Modifier.fillMaxSize().padding((6 * scale).dp)) {
                cfg.rows.forEachIndexed { r, row ->
                    if (r > 0 && cfg.dividers) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = (6 * scale).dp)
                                .height(1.dp)
                                .background(Color.White.copy(alpha = 0.2f)),
                        )
                    }
                    val dp = Sizing.iconDp(cfg, row, size) * scale
                    val cols = if (cfg.grid) MAX_APPS else row.apps.size.coerceAtLeast(1)
                    Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        for (s in 0 until cols) {
                            val key = row.apps.getOrNull(s)
                            Column(
                                Modifier.weight(1f).fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                if (key != null) {
                                    AppIcon(key, dp.dp)
                                    if (cfg.labels) {
                                        Spacer(Modifier.height((2 * scale).dp))
                                        Text(
                                            Apps.label(ctx, key) ?: "",
                                            color = Color(AppRowWidget.labelColor(cfg)),
                                            fontSize = (11 * scale).sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
