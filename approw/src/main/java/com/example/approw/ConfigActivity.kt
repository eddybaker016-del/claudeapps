package com.example.approw

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Sets up one widget: its rows, apps, icon sizes and look. Every change is saved straight away. */
class ConfigActivity : ComponentActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        // Keep the widget on the home screen even if you leave this screen without picking apps.
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        enableEdgeToEdge()
        setContent { AppTheme { ConfigScreen(widgetId, onDone = { finish() }) } }
    }

    override fun onStop() {
        super.onStop()
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            AppRowWidget.update(this, AppWidgetManager.getInstance(this), widgetId)
        }
    }
}

private val COLORS = listOf(
    0xFF1C2A44.toInt(), // navy
    0xFF000000.toInt(),
    0xFF2B2B2B.toInt(),
    0xFF0D47A1.toInt(),
    0xFF4A148C.toInt(),
    0xFF1B5E20.toInt(),
    0xFFB71C1C.toInt(),
    0xFFFFFFFF.toInt(),
)

private val PRESETS = listOf("Small" to 40, "Medium" to 56, "Large" to 72, "Huge" to 96)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigScreen(id: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var cfg by remember { mutableStateOf(Store.load(ctx, id)) }
    var pickerRow by remember { mutableStateOf<Int?>(null) }
    var selected by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var showUpdates by remember { mutableStateOf(false) }
    val size = remember(cfg.rows.size) { Sizing.widgetSize(ctx, id, cfg.rows.size) }

    fun change(new: WidgetCfg) {
        cfg = new
        Store.save(ctx, id, new)
    }

    // Redraw the real widget shortly after each change.
    LaunchedEffect(cfg) {
        delay(300)
        withContext(Dispatchers.Default) {
            AppRowWidget.update(ctx, AppWidgetManager.getInstance(ctx), id)
        }
    }

    fun setRow(i: Int, row: RowCfg) = change(cfg.copy(rows = cfg.rows.toMutableList().also { it[i] = row }))

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Edit widget") },
                actions = {
                    IconButton({ showUpdates = true }) { Icon(Icons.Outlined.SystemUpdate, "App updates") }
                    TextButton(onDone) { Text("Done") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            WidgetPreview(cfg, size)
            Text(
                if (size.known) {
                    "Your widget is ${size.widthDp} × ${size.heightDp} dp. Drag its edges on the home screen to make it bigger and the icons can grow."
                } else {
                    "Drag the widget's edges on the home screen to make it bigger and the icons can grow."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            cfg.rows.forEachIndexed { i, row ->
                RowEditor(
                    index = i,
                    row = row,
                    cfg = cfg,
                    size = size,
                    selected = selected?.takeIf { it.first == i }?.second,
                    onSelect = { s -> selected = if (selected == i to s) null else i to s },
                    onChange = { setRow(i, it) },
                    onAdd = { pickerRow = i },
                    onMoveRow = { d ->
                        val j = i + d
                        if (j in cfg.rows.indices) {
                            val list = cfg.rows.toMutableList()
                            java.util.Collections.swap(list, i, j)
                            selected = null
                            change(cfg.copy(rows = list))
                        }
                    },
                    onDeleteRow = if (cfg.rows.size > 1) {
                        {
                            selected = null
                            change(cfg.copy(rows = cfg.rows.toMutableList().also { it.removeAt(i) }))
                        }
                    } else {
                        null
                    },
                    onDeselect = { selected = null },
                )
            }

            if (cfg.rows.size < MAX_ROWS) {
                OutlinedButton(
                    { change(cfg.copy(rows = cfg.rows + RowCfg())) },
                    Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.size(8.dp))
                    Text("Add a row (${cfg.rows.size} of $MAX_ROWS)")
                }
            }

            LookEditor(cfg, ::change)
            Spacer(Modifier.size(24.dp))
        }
    }

    pickerRow?.let { r ->
        AppPicker(
            row = cfg.rows[r],
            rowNumber = r + 1,
            onChange = { setRow(r, it) },
            onClose = { pickerRow = null },
        )
    }
    if (showUpdates) UpdateDialog { showUpdates = false }
    }
}

@Composable
private fun RowEditor(
    index: Int,
    row: RowCfg,
    cfg: WidgetCfg,
    size: WidgetSize,
    selected: Int?,
    onSelect: (Int) -> Unit,
    onChange: (RowCfg) -> Unit,
    onAdd: () -> Unit,
    onMoveRow: (Int) -> Unit,
    onDeleteRow: (() -> Unit)?,
    onDeselect: () -> Unit,
) {
    val ctx = LocalContext.current
    val fit = Sizing.fitDp(cfg, row, size)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Row ${index + 1}", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.size(8.dp))
                Text(
                    "${row.apps.size} of $MAX_APPS apps",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (cfg.rows.size > 1) {
                    IconButton({ onMoveRow(-1) }, enabled = index > 0) { Icon(Icons.Filled.ArrowUpward, "Move row up") }
                    IconButton({ onMoveRow(1) }, enabled = index < cfg.rows.size - 1) {
                        Icon(Icons.Filled.ArrowDownward, "Move row down")
                    }
                }
                onDeleteRow?.let { IconButton(it) { Icon(Icons.Filled.Delete, "Delete row") } }
            }

            // The row's apps. Tap one to move or remove it.
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.apps.forEachIndexed { s, key ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                BorderStroke(2.dp, if (selected == s) MaterialTheme.colorScheme.primary else Color.Transparent),
                                RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelect(s) }
                            .padding(6.dp),
                    ) { AppIcon(key, 44.dp) }
                }
                if (row.apps.size < MAX_APPS) {
                    Box(
                        Modifier
                            .padding(6.dp)
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .clickable(onClick = onAdd),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Add, "Add apps", tint = MaterialTheme.colorScheme.onSecondaryContainer) }
                }
            }

            selected?.takeIf { it < row.apps.size }?.let { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        Apps.label(ctx, row.apps[s]) ?: "App",
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton({
                        if (s > 0) {
                            onChange(row.copy(apps = row.apps.toMutableList().also { java.util.Collections.swap(it, s, s - 1) }))
                            onSelect(s - 1)
                        }
                    }, enabled = s > 0) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Move left") }
                    IconButton({
                        if (s < row.apps.size - 1) {
                            onChange(row.copy(apps = row.apps.toMutableList().also { java.util.Collections.swap(it, s, s + 1) }))
                            onSelect(s + 1)
                        }
                    }, enabled = s < row.apps.size - 1) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Move right") }
                    TextButton({
                        onChange(row.copy(apps = row.apps.toMutableList().also { it.removeAt(s) }))
                        onDeselect()
                    }) { Text("Remove") }
                }
            }

            HorizontalDivider()

            // Icon size.
            val shown = Sizing.iconDp(cfg, row, size)
            Text(
                if (row.sizeDp <= 0) "Icon size: Auto, as big as fits ($shown dp)" else "Icon size: ${row.sizeDp} dp",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(row.sizeDp <= 0, { onChange(row.copy(sizeDp = 0)) }, { Text("Auto") })
                PRESETS.forEach { (name, dp) ->
                    FilterChip(row.sizeDp == dp, { onChange(row.copy(sizeDp = dp)) }, { Text(name) })
                }
            }
            Slider(
                value = (if (row.sizeDp <= 0) shown else row.sizeDp).toFloat().coerceIn(MIN_ICON_DP.toFloat(), MAX_ICON_DP.toFloat()),
                onValueChange = { onChange(row.copy(sizeDp = it.roundToInt())) },
                valueRange = MIN_ICON_DP.toFloat()..MAX_ICON_DP.toFloat(),
            )
            if (row.sizeDp > fit) {
                Text(
                    "Too big for the widget right now, so it shows at $fit dp. Make the widget taller or wider on the home screen, or put fewer apps in this row.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

@Composable
private fun LookEditor(cfg: WidgetCfg, change: (WidgetCfg) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Look", style = MaterialTheme.typography.titleMedium)
            SwitchLine("Show app names", cfg.labels) { change(cfg.copy(labels = it)) }
            SwitchLine("Lines between rows", cfg.dividers) { change(cfg.copy(dividers = it)) }
            SwitchLine("Line icons up in 6 columns", cfg.grid) { change(cfg.copy(grid = it)) }
            Text(
                if (cfg.grid) "Each icon keeps its column, like a grid. Big icons are limited to a sixth of the width."
                else "A row with fewer apps spreads them across the whole width, so they can be bigger.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Background", style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                COLORS.forEach { c ->
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(c))
                            .border(
                                BorderStroke(
                                    if (cfg.color == c) 3.dp else 1.dp,
                                    if (cfg.color == c) MaterialTheme.colorScheme.primary else Color.Gray,
                                ),
                                CircleShape,
                            )
                            .clickable { change(cfg.copy(color = c)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (cfg.color == c) Icon(Icons.Filled.Check, null, tint = if (c == COLORS.last()) Color.Black else Color.White)
                    }
                }
            }
            Text(
                if (cfg.opacity == 0) "See-through: fully clear" else "Background strength: ${cfg.opacity}%",
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = cfg.opacity.toFloat(),
                onValueChange = { change(cfg.copy(opacity = it.roundToInt())) },
                valueRange = 0f..100f,
            )
        }
    }
}

@Composable
private fun SwitchLine(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

@Composable
private fun AppPicker(row: RowCfg, rowNumber: Int, onChange: (RowCfg) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val apps by produceState<List<AppEntry>?>(null) {
        value = withContext(Dispatchers.IO) { Apps.all(ctx) }
    }
    var query by remember { mutableStateOf("") }

    // Drawn inside the editor's own window (not a separate dialog window), so the phone's
    // status and navigation bars are known and nothing ends up underneath them.
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        run {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Add apps to row $rowNumber", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${row.apps.size} of $MAX_APPS picked",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClose) { Icon(Icons.Filled.Close, "Close") }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search apps") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val list = apps
                if (list == null) {
                    Text("Loading apps", Modifier.padding(16.dp))
                } else {
                    val shown = list.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
                    LazyColumn(Modifier.weight(1f)) {
                        items(shown, key = { it.key }) { app ->
                            val inRow = app.key in row.apps
                            val full = row.apps.size >= MAX_APPS
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = inRow || !full) {
                                        onChange(row.copy(apps = if (inRow) row.apps - app.key else row.apps + app.key))
                                    }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(app.key, 40.dp)
                                Spacer(Modifier.size(16.dp))
                                Text(
                                    app.label,
                                    Modifier.weight(1f),
                                    color = if (!inRow && full) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                )
                                if (inRow) Icon(Icons.Filled.Check, "In this row", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                Button(onClose, Modifier.fillMaxWidth().padding(16.dp)) { Text("Done") }
            }
        }
    }
}
