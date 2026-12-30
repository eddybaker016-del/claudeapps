package com.example.approw.allapps

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.approw.AppIcon
import com.example.approw.Apps

@Composable
internal fun EditBar(hidden: Int, onAdd: () -> Unit, onHidden: () -> Unit, onDone: () -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Edit categories", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onDone) { Text("Done") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onAdd) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Category")
            }
            OutlinedButton(onHidden) { Text("Hidden apps ($hidden)") }
        }
    }
}

@Composable
internal fun CategoryHeader(
    cat: Category,
    count: Int,
    editing: Boolean,
    first: Boolean,
    last: Boolean,
    onMove: (Int) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (editing) "${cat.name} ($count)" else cat.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (editing) {
            IconButton({ onMove(-1) }, enabled = !first) { Icon(Icons.Filled.ArrowUpward, "Move ${cat.name} up") }
            IconButton({ onMove(1) }, enabled = !last) { Icon(Icons.Filled.ArrowDownward, "Move ${cat.name} down") }
            IconButton(onRename) { Icon(Icons.Filled.Edit, "Rename ${cat.name}") }
            // Apps without a category need somewhere to go, so Other can't be deleted.
            if (cat.id != AllAppsCfg.OTHER) IconButton(onDelete) { Icon(Icons.Filled.Delete, "Delete ${cat.name}") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppCell(app: DrawerApp, picked: Boolean, editing: Boolean, onClick: () -> Unit, onHold: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(if (picked) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
            .combinedClickable(onLongClick = if (editing) null else onHold, onClick = onClick),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AppIcon(app.key, 52.dp)
            Spacer(Modifier.height(4.dp))
            Text(
                app.label,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (picked) {
            Icon(
                Icons.Filled.CheckCircle, "Picked",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp),
            )
        }
    }
}

@Composable
internal fun MenuLine(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(it, null, Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
        }
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun NameDialog(
    title: String,
    start: String,
    action: String,
    taken: (String) -> Boolean,
    onClose: () -> Unit,
    onName: (String) -> Unit,
) {
    var name by remember { mutableStateOf(start) }
    val dup = taken(name)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Name") },
                singleLine = true,
                isError = dup,
                supportingText = if (dup) { { Text("You already have a category with this name") } } else null,
            )
        },
        confirmButton = { TextButton({ onName(name) }, enabled = name.isNotBlank() && !dup) { Text(action) } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
internal fun HiddenApps(apps: List<DrawerApp>, onOpen: (String) -> Unit, onShow: (String) -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Hidden apps", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClose) { Icon(Icons.Filled.Close, "Close") }
        }
        if (apps.isEmpty()) {
            Text("No hidden apps. Touch and hold an app on the all apps screen, then tap Hide.", Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.weight(1f)) {
            items(apps, key = { it.key }) { app ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(app.key) }.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(app.key, 40.dp)
                    Spacer(Modifier.size(16.dp))
                    Text(app.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ onShow(app.key) }) { Text("Show again") }
                }
            }
        }
    }
}
