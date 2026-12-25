package com.example.safenotes

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Copying, with passwords kept out of the clipboard preview and wiped again after a minute. */
object Clip {
    private const val LABEL = "Safe Notes password"
    private const val WIPE_MS = 60_000L
    private val handler = Handler(Looper.getMainLooper())

    fun copy(ctx: Context, text: String, secret: Boolean) {
        val cm = ctx.applicationContext.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(if (secret) LABEL else "Safe Notes", text)
        handler.removeCallbacksAndMessages(null)
        if (secret) {
            // ClipDescription.EXTRA_IS_SENSITIVE, by its value because the constant needs Android 13.
            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            handler.postDelayed({
                runCatching {
                    // Android hides the clipboard from apps in the background: then we can't look, so wipe it.
                    val now: ClipDescription? = cm.primaryClipDescription
                    if (now == null || now.label == LABEL) {
                        if (android.os.Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
                        else cm.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                }
            }, WIPE_MS)
        }
        cm.setPrimaryClip(clip)
    }
}

/** One saved password in the list. The password is shown on purpose: the whole app is already behind the lock. */
@Composable
fun LoginCard(n: Note, onOpen: () -> Unit, onPin: () -> Unit, onCopy: (String, String) -> Unit) {
    val login = n.login ?: return
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2028)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 6.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    n.title.ifBlank { siteName(login.url).ifBlank { "Untitled" } },
                    fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onPin) { PinIcon(n.pinned) }
            }
            if (login.username.isNotEmpty()) CopyRow(login.username, false) { onCopy("Username", login.username) }
            if (login.password.isNotEmpty()) CopyRow(login.password, true) { onCopy("Password", login.password) }
        }
    }
}

@Composable
private fun PinIcon(pinned: Boolean) = Icon(
    if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
    if (pinned) "Unpin" else "Pin to the top",
    Modifier.size(20.dp),
    tint = if (pinned) MaterialTheme.colorScheme.primary else Color(0xFF6E7785),
)

@Composable
private fun CopyRow(text: String, secret: Boolean, onCopy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, maxLines = if (secret) 4 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            color = if (secret) Color(0xFFE3E8EF) else Color(0xFFB8C0CC),
            fontFamily = if (secret) FontFamily.Monospace else null, fontSize = 15.sp,
        )
        IconButton(onClick = onCopy) {
            Icon(Icons.Filled.ContentCopy, if (secret) "Copy password" else "Copy username", Modifier.size(20.dp))
        }
    }
}

/** A saved password: read-only with copy buttons first, so a stray tap can't change it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen() {
    val v = Session.vault!!
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    fun leave() {
        Session.closeEditor()
        Session.screen = Screen.List
    }
    fun save(then: () -> Unit) {
        runCatching { Session.saveEditing() }.onSuccess { then() }.onFailure { saveError = it.message ?: "Unknown error" }
    }
    fun copy(what: String, text: String) {
        Clip.copy(ctx, text, secret = what != "Username")
        scope.launch { snack.showSnackbar("$what copied.") }
    }
    BackHandler { save(::leave) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Text(if (Session.editing) "Edit password" else Session.editTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { save(::leave) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = {
                        Session.editPinned = !Session.editPinned
                        Session.dirty = true
                        if (!Session.editing) save { }
                    }) { PinIcon(Session.editPinned) }
                    if (!Session.editing) IconButton(onClick = { Session.editing = true }) { Icon(Icons.Filled.Edit, "Edit") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (Session.editing) LoginForm(onSave = { save(::leave) })
            else {
                Detail("Website", Session.editUrl)
                Detail("Username", Session.editUser) { copy("Username", Session.editUser) }
                Detail("Password", Session.editPassword, mono = true) { copy("Password", Session.editPassword) }
                Detail("Notes", Session.editBody)
                Detail("Previous password", Session.editPrevious, mono = true) { copy("Previous password", Session.editPrevious) }
            }
        }
    }

    saveError?.let { why ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            title = { Text("This password couldn't be saved") },
            text = { Text("The phone may be full. Free some space, then try again.\n\n$why") },
            confirmButton = { TextButton(onClick = { saveError = null; save(::leave) }) { Text("Try again") } },
            dismissButton = { TextButton(onClick = { saveError = null; leave() }) { Text("Leave without saving") } },
        )
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this password?") },
        text = { Text("It's erased from the phone and can't be brought back.") },
        confirmButton = {
            TextButton(onClick = {
                Session.editId?.let { id ->
                    v.delete(id)
                    Session.notes.removeAll { it.id == id }
                }
                confirmDelete = false
                leave()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Detail(label: String, value: String, mono: Boolean = false, onCopy: (() -> Unit)? = null) {
    if (value.isBlank()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Color(0xFF8A94A3), fontSize = 13.sp)
            SelectionContainer { Text(value, fontSize = 18.sp, fontFamily = if (mono) FontFamily.Monospace else null) }
        }
        if (onCopy != null) IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, "Copy ${label.lowercase()}") }
    }
}

@Composable
private fun LoginForm(onSave: () -> Unit) {
    @Composable
    fun Field(label: String, value: String, type: KeyboardType, mono: Boolean = false, onChange: (String) -> Unit) = OutlinedTextField(
        value = value,
        onValueChange = { onChange(it); Session.dirty = true },
        label = { Text(label) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = if (mono) FontFamily.Monospace else null),
        // The "password" keyboard type stops keyboards from learning the text; it still shows, as nothing masks it.
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = type),
        modifier = Modifier.fillMaxWidth(),
    )
    Field("Name (for example Netflix)", Session.editTitle, KeyboardType.Text) { Session.editTitle = it }
    Field("Website", Session.editUrl, KeyboardType.Uri) { Session.editUrl = it }
    Field("Username or email", Session.editUser, KeyboardType.Email) { Session.editUser = it }
    Field("Password", Session.editPassword, KeyboardType.Password, mono = true) { Session.editPassword = it }
    TextButton(onClick = { Session.editPassword = generatePassword(); Session.dirty = true }) { Text("Make a strong password") }
    OutlinedTextField(
        value = Session.editBody,
        onValueChange = { Session.editBody = it; Session.dirty = true },
        label = { Text("Notes") },
        minLines = 3,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) { Text("Save") }
}

/** A browser's password file, read and compared, waiting for a yes. [uri] is where it came from, if known. */
class PendingImport(val plan: ImportPlan, val uri: Uri?)

/** Says what will be imported, imports it, then offers to delete the readable file. */
@Composable
fun ImportPasswordsDialog(p: PendingImport, onClose: (String?) -> Unit) {
    val v = Session.vault!!
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(p.plan.toSave.isEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    val summary = listOfNotNull(
        p.plan.added.size.takeIf { it > 0 }?.let { "$it new" },
        p.plan.updated.size.takeIf { it > 0 }?.let { "$it changed since last time" },
        p.plan.same.takeIf { it > 0 }?.let { "$it already saved" },
    ).joinToString(", ").ifEmpty { "No passwords in this file" }

    if (!done) AlertDialog(
        onDismissRequest = { if (!busy) onClose(null) },
        title = { Text("Import passwords?") },
        text = { Text(error ?: "In this file: $summary.") },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { v.saveAll(p.plan.toSave) } }
                    if (v.unlocked) Session.reload()
                    busy = false
                    r.onSuccess { done = true }.onFailure { error = "Not everything could be saved. The phone may be full. Free some space, then import the file again." }
                }
            }) { Text(if (busy) "Importing…" else "Import") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onClose(null) }) { Text("Cancel") } },
    ) else {
        val result = if (p.plan.toSave.isEmpty()) "$summary." else "Done: $summary."
        AlertDialog(
            onDismissRequest = { onClose(null) },
            title = { Text("Delete the passwords file?") },
            text = {
                Text(
                    "$result\n\nThe file from the browser isn't encrypted: anyone who opens it can read every password. " +
                        if (p.uri != null) "Delete it from this phone now? Delete the copy on your computer too."
                        else "Delete it from this phone and from your computer.",
                )
            },
            confirmButton = {
                if (p.uri == null) TextButton(onClick = { onClose(null) }) { Text("OK") }
                else TextButton(onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, p.uri) }.getOrDefault(false)
                        }
                        onClose(if (ok) "File deleted." else "Couldn't delete it from here. Delete it in the Files app.")
                    }
                }) { Text("Delete file") }
            },
            dismissButton = { if (p.uri != null) TextButton(onClick = { onClose(null) }) { Text("Keep it") } },
        )
    }
}
