package com.example.approw.allapps

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.approw.AppIcon
import com.example.approw.Apps
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun launchApp(ctx: Context, key: String): Boolean = try {
    ctx.startActivity(Apps.launchIntent(key)!!)
    true
} catch (e: Exception) {
    Toast.makeText(ctx, "Couldn't open this app", Toast.LENGTH_SHORT).show()
    false
}

/** A question on top of the screen. */
private sealed interface Ask {
    data class AppMenu(val app: DrawerApp) : Ask
    data class MoveTo(val keys: Set<String>) : Ask
    data class NewCategory(val keys: Set<String>) : Ask
    data class Rename(val category: Category) : Ask
    data class Delete(val category: Category, val apps: Int) : Ask
}

@Composable
fun AllAppsScreen(refresh: Int, opened: Int, onOpened: () -> Unit) {
    val ctx = LocalContext.current
    var cfg by remember { mutableStateOf(AllAppsStore.load(ctx)) }
    var apps by remember { mutableStateOf<List<DrawerApp>?>(null) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var showHidden by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    val grid = rememberLazyGridState()

    fun change(new: AllAppsCfg) {
        if (new == cfg) return
        cfg = new
        AllAppsStore.save(ctx, new)
    }

    fun stopEditing() {
        editing = false
        picked = emptySet()
    }

    fun open(key: String) {
        if (launchApp(ctx, key)) onOpened()
    }

    LaunchedEffect(refresh) {
        val list = withContext(Dispatchers.IO) { AllAppsStore.apps(ctx) }
        change(cfg.adopt(list))
        val keys = list.mapTo(HashSet()) { it.key }
        picked = picked.filterTo(HashSet()) { it in keys }
        apps = list
    }

    LaunchedEffect(opened) {
        query = ""
        showHidden = false
        ask = null
        stopEditing()
        grid.scrollToItem(0)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        val list = apps
        if (showHidden) {
            BackHandler { showHidden = false }
            HiddenApps(
                apps = list.orEmpty().filter { it.key in cfg.hidden },
                onOpen = ::open,
                onShow = { change(cfg.show(it)) },
                onClose = { showHidden = false },
            )
            return@Surface
        }
        BackHandler(editing || query.isNotEmpty()) { if (editing) stopEditing() else query = "" }

        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (editing) {
                EditBar(
                    hidden = list.orEmpty().count { it.key in cfg.hidden },
                    onAdd = { ask = Ask.NewCategory(emptySet()) },
                    onHidden = { showHidden = true },
                    onDone = ::stopEditing,
                )
            } else {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search apps") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = if (query.isEmpty()) null else {
                            { IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Clear search") } }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton({ query = ""; editing = true }) { Text("Edit") }
                }
            }

            val searching = !editing && query.isNotBlank()
            LazyVerticalGrid(
                columns = GridCells.Adaptive(80.dp),
                state = grid,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                if (list == null) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("Loading apps", Modifier.padding(16.dp)) }
                    return@LazyVerticalGrid
                }
                if (searching) {
                    val found = cfg.search(list, query)
                    if (found.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Text("No app found", Modifier.padding(16.dp)) }
                    }
                    items(found, key = { it.key }) { app ->
                        AppCell(app, picked = false, editing = false, onClick = { open(app.key) }, onHold = { ask = Ask.AppMenu(app) })
                    }
                    return@LazyVerticalGrid
                }
                cfg.sections(list).filter { editing || it.second.isNotEmpty() }.forEach { (cat, inCat) ->
                    item(key = "category:${cat.id}", span = { GridItemSpan(maxLineSpan) }) {
                        CategoryHeader(
                            cat,
                            count = inCat.size,
                            editing = editing,
                            first = cfg.categories.first().id == cat.id,
                            last = cfg.categories.last().id == cat.id,
                            onMove = { change(cfg.move(cat.id, it)) },
                            onRename = { ask = Ask.Rename(cat) },
                            onDelete = { ask = Ask.Delete(cat, inCat.size) },
                        )
                    }
                    items(inCat, key = { it.key }) { app ->
                        AppCell(
                            app,
                            picked = app.key in picked,
                            editing = editing,
                            onClick = {
                                if (!editing) open(app.key)
                                else picked = if (app.key in picked) picked - app.key else picked + app.key
                            },
                            onHold = { if (!editing) ask = Ask.AppMenu(app) },
                        )
                    }
                }
            }

            if (editing) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (picked.isEmpty()) "Tap apps to pick them" else "${picked.size} picked",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton({ change(cfg.hide(picked)); picked = emptySet() }, enabled = picked.isNotEmpty()) { Text("Hide") }
                    Button({ ask = Ask.MoveTo(picked) }, enabled = picked.isNotEmpty()) { Text("Move to") }
                }
            }
        }
    }

    val close = { ask = null }
    when (val a = ask) {
        null -> {}
        is Ask.AppMenu -> AlertDialog(
            onDismissRequest = close,
            icon = { AppIcon(a.app.key, 48.dp) },
            title = { Text(a.app.label, textAlign = TextAlign.Center) },
            text = {
                Column {
                    MenuLine("Move to another category") { ask = Ask.MoveTo(setOf(a.app.key)) }
                    MenuLine("Hide") { change(cfg.hide(setOf(a.app.key))); close() }
                    Text(
                        "Hidden apps stay on the phone. Find them under Edit, Hidden apps.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(close) { Text("Close") } },
        )
        is Ask.MoveTo -> AlertDialog(
            onDismissRequest = close,
            title = { Text(if (a.keys.size == 1) "Move to" else "Move ${a.keys.size} apps to") },
            text = {
                LazyColumn {
                    items(cfg.categories, key = { it.id }) { cat ->
                        MenuLine(cat.name) {
                            change(cfg.place(a.keys, cat.id))
                            picked = emptySet()
                            close()
                        }
                    }
                    item { MenuLine("New category", Icons.Filled.Add) { ask = Ask.NewCategory(a.keys) } }
                }
            },
            confirmButton = { TextButton(close) { Text("Cancel") } },
        )
        is Ask.NewCategory -> NameDialog("New category", "", "Add", taken = { cfg.nameTaken(it) }, onClose = close) { name ->
            val id = UUID.randomUUID().toString()
            val added = cfg.add(id, name)
            change(if (a.keys.isEmpty()) added else added.place(a.keys, id))
            if (a.keys.isNotEmpty()) picked = emptySet()
            close()
        }
        is Ask.Rename -> NameDialog(
            "Rename category", a.category.name, "Save", taken = { cfg.nameTaken(it, a.category.id) }, onClose = close,
        ) { name ->
            change(cfg.rename(a.category.id, name))
            close()
        }
        is Ask.Delete -> {
            val other = cfg.categories.first { it.id == AllAppsCfg.OTHER }.name
            AlertDialog(
                onDismissRequest = close,
                title = { Text("Delete ${a.category.name}?") },
                text = {
                    Text(
                        when (a.apps) {
                            0 -> "It has no apps in it."
                            1 -> "Its app moves to $other. Nothing is uninstalled."
                            else -> "Its ${a.apps} apps move to $other. Nothing is uninstalled."
                        },
                    )
                },
                confirmButton = { TextButton({ change(cfg.delete(a.category.id)); close() }) { Text("Delete") } },
                dismissButton = { TextButton(close) { Text("Cancel") } },
            )
        }
    }
}
