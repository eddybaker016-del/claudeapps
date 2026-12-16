package com.example.photos

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat as PdfDateFormat
import java.util.Date
import java.util.Locale

// ------------------------------------------------------------------ dialogs

@Composable
fun AlbumPickerDialog(
    albums: List<AlbumUi>,
    onPick: (Long) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to album") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items(albums, key = { it.id }) { a ->
                        ListItem(
                            headlineContent = { Text(a.name) },
                            supportingContent = { Text(if (a.photos.size == 1) "1 photo" else "${a.photos.size} photos") },
                            modifier = Modifier.clickable { onPick(a.id) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("New album") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton({ onCreate(name.trim()) }, enabled = name.isNotBlank()) { Text("Create and add") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Album name") },
                singleLine = true,
            )
        },
        confirmButton = { TextButton({ onConfirm(name.trim()) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SettingsDialog(
    update: UpdateState,
    onCheck: () -> Unit,
    onDownload: (UpdateInfo) -> Unit,
    onInstall: (File) -> Unit,
    onClaudeToken: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Photos ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Your photos stay on this phone. The internet is only used for app updates, and for albums " +
                        "you choose to share with Claude (album menu > Share with Claude), which go to your private " +
                        "Claude-apps repo on GitHub.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClaudeToken) { Text("GitHub token for Claude sharing") }
                when (update) {
                    UpdateState.Idle -> {}
                    UpdateState.Checking -> {
                        Text("Checking for updates")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    UpdateState.UpToDate -> Text("You have the latest version.")
                    is UpdateState.Available -> {
                        Text("Version ${update.info.versionName} is available.")
                        if (update.info.notes.isNotBlank()) {
                            Text(update.info.notes, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is UpdateState.Downloading -> {
                        Text("Downloading ${update.percent}%")
                        LinearProgressIndicator(progress = { update.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateState.Ready -> Text(
                        "Downloaded. Tap Install, then confirm. If Android asks first, allow installs from Photos, come back, and tap Install again.",
                    )
                    is UpdateState.Error -> Text(update.message, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when (update) {
                is UpdateState.Available -> TextButton({ onDownload(update.info) }) { Text("Download ${update.info.versionName}") }
                is UpdateState.Ready -> TextButton({ onInstall(update.file) }) { Text("Install") }
                UpdateState.Checking, is UpdateState.Downloading -> {}
                else -> TextButton(onCheck) { Text("Check for updates") }
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

@Composable
fun PdfNameDialog(count: Int, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val default = remember { "Photos " + PdfDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault()).format(Date()) }
    var name by remember { mutableStateOf(default) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Make a PDF from 1 photo" else "Make a PDF from $count photos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "One photo per page, in the order you selected them. It's saved to your Downloads folder.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("File name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton({ onConfirm(name) }, enabled = name.isNotBlank()) { Text("Make PDF") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PdfStatusDialog(
    state: PdfState,
    onOpen: (Uri) -> Unit,
    onShare: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (state !is PdfState.Making) onDismiss() },
        title = {
            Text(
                when (state) {
                    is PdfState.Done -> "PDF saved"
                    is PdfState.Error -> "PDF not made"
                    else -> "Making PDF"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (state) {
                    is PdfState.Making -> {
                        Text("Adding page ${state.done} of ${state.total}")
                        LinearProgressIndicator(
                            progress = { if (state.total == 0) 0f else state.done.toFloat() / state.total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is PdfState.Done -> Text("${state.name} is in your Downloads folder.")
                    is PdfState.Error -> Text(state.message, color = MaterialTheme.colorScheme.error)
                    PdfState.Idle -> {}
                }
            }
        },
        confirmButton = {
            if (state is PdfState.Done) {
                Row {
                    TextButton({ onShare(state.uri) }) { Text("Share") }
                    TextButton({ onOpen(state.uri) }) { Text("Open") }
                }
            }
        },
        dismissButton = {
            if (state !is PdfState.Making) TextButton(onDismiss) { Text("Close") }
        },
    )
}

/** Asks for the GitHub token that lets the app put shared albums in the private Claude-apps repo. */
@Composable
fun ClaudeTokenDialog(current: String, onSaved: (String) -> Unit, onDismiss: () -> Unit) {
    var token by remember { mutableStateOf(current) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        title = { Text("GitHub token for Claude") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Shared albums go to your private Claude-apps repo on GitHub, and nowhere else. " +
                        "On GitHub, make a fine-grained token (Settings > Developer settings > Fine-grained tokens) " +
                        "with Repository access: only Claude-apps, and Contents: Read and write. " +
                        "The token from RoadTrace works too.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it; error = null },
                    label = { Text("Token") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = token.isNotBlank() && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        val problem = ClaudeShare.checkToken(token)
                        checking = false
                        if (problem == null) onSaved(token.trim()) else error = problem
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton({ onDismiss() }, enabled = !checking) { Text("Cancel") } },
    )
}
