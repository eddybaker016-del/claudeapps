package com.example.safenotes

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

enum class Screen { Setup, Locked, List, Edit, Login }

/** After unlocking, the password you were looking at opens again if you were gone for less than this. */
private const val RESUME_MS = 5 * 60_000L

/** How long a file picker, the share sheet or the installer may stay open before the notes lock anyway. */
private const val AWAY_MS = 2 * 60_000L

/** Lives as long as the app process, so turning the phone doesn't lock it. Closing the app does. */
object Session {
    var vault: Vault? = null
    var screen by mutableStateOf(Screen.Locked)
    val notes = mutableStateListOf<Note>()
    var lockCount by mutableStateOf(0)

    // The note open in the editor.
    var editId by mutableStateOf<String?>(null)
    var editTitle by mutableStateOf("")
    var editBody by mutableStateOf("")
    var editPinned by mutableStateOf(false)
    var editCreated = 0L
    var dirty = false

    // The extra fields when the open entry is a saved password.
    var editUrl by mutableStateOf("")
    var editUser by mutableStateOf("")
    var editPassword by mutableStateOf("")
    var editPrevious by mutableStateOf("")
    /** False while a saved password is only being looked at. */
    var editing by mutableStateOf(false)

    /** Which tab the list shows. */
    var passwordsTab by mutableStateOf(false)

    // The saved password that was open when the app locked (only its random id), and when that was.
    private var resumeId: String? = null
    private var resumeAt = 0L

    /** Opens [n] on its own screen; null starts a new note, or a new password if [login] is true. */
    fun open(n: Note?, login: Boolean = n?.login != null) {
        editId = n?.id ?: vault!!.newId()
        editTitle = n?.title.orEmpty()
        editBody = n?.body.orEmpty()
        editPinned = n?.pinned ?: false
        editCreated = n?.created ?: System.currentTimeMillis()
        editUrl = n?.login?.url.orEmpty()
        editUser = n?.login?.username.orEmpty()
        editPassword = n?.login?.password.orEmpty()
        editPrevious = n?.login?.previous.orEmpty()
        editing = n == null
        dirty = false
        screen = if (login) Screen.Login else Screen.Edit
    }

    fun closeEditor() {
        dirty = false
        editId = null
        editTitle = ""
        editBody = ""
        editUrl = ""
        editUser = ""
        editPassword = ""
        editPrevious = ""
        editing = false
    }

    fun togglePin(n: Note) {
        val i = notes.indexOfFirst { it.id == n.id }
        if (i < 0) return
        val changed = n.copy(pinned = !n.pinned)
        vault!!.save(changed)
        notes[i] = changed
    }

    fun reload() {
        notes.clear()
        notes.addAll(vault!!.loadAll())
    }

    /** True while a file picker or the installer is open, so leaving for it doesn't lock. */
    var away = false
    /** When the app was left for one of those, in ms since the phone started. 0 while the app is open. */
    private var leftAt = 0L
    private var visible = false

    /** Leaving the app (home button, screen off, another app) locks it straight away. */
    fun left() {
        visible = false
        if (away) leftAt = SystemClock.elapsedRealtime() else lock()
    }

    fun back() {
        visible = true
        if (away && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > AWAY_MS) lock()
        away = false
        leftAt = 0
    }

    /** An encrypted note or backup file that was opened from Files/Drive, waiting to be unlocked. */
    var pendingFile by mutableStateOf<ByteArray?>(null)

    fun saveEditing() {
        val v = vault ?: return
        val id = editId ?: return
        if (!dirty || !v.unlocked) return
        val old = notes.firstOrNull { it.id == id }
        // A new note without text is not kept. One that had text and was emptied is saved empty.
        val login = if (screen == Screen.Login) editedLogin(old?.login) else null
        val empty = editTitle.isBlank() && editBody.isBlank() &&
            (login == null || login.url.isBlank() && login.username.isBlank() && login.password.isEmpty())
        if (old == null && empty) return
        val title = if (login != null) editTitle.ifBlank { siteName(login.url) } else editTitle
        val now = System.currentTimeMillis()
        val n = Note(id, title, editBody, editCreated, now, editPinned, login).let { it.copy(updated = changedAt(old, it, now)) }
        v.save(n)
        if (old == null) notes.add(n) else notes[notes.indexOf(old)] = n
        dirty = false
    }

    private fun editedLogin(old: Login?): Login {
        val changed = old != null && old.password.isNotEmpty() && old.password != editPassword
        return Login(editUrl.trim(), editUser.trim(), editPassword, if (changed) old!!.password else old?.previous.orEmpty())
    }

    fun lock() {
        val v = vault ?: return
        if (!v.unlocked) return
        runCatching { saveEditing() }
        resumeId = editId.takeIf { screen == Screen.Login }
        resumeAt = SystemClock.elapsedRealtime()
        v.lock()
        notes.clear()
        shareDir?.deleteRecursively()
        closeEditor()
        screen = Screen.Locked
        lockCount++
    }

    var shareDir: java.io.File? = null

    /** Shows the notes. False if the app was left while the password was being checked: then it stays locked. */
    fun opened(): Boolean {
        if (!visible && !away) {
            vault!!.lock()
            screen = Screen.Locked
            lockCount++
            return false
        }
        reload()
        // Coming back from pasting a username: the same entry again, ready to copy the password.
        val again = notes.firstOrNull { it.id == resumeId && it.login != null }
            ?.takeIf { SystemClock.elapsedRealtime() - resumeAt < RESUME_MS && pendingFile == null }
        resumeId = null
        if (again != null) open(again) else screen = Screen.List
        return true
    }
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots, no screen recording, and a blank preview in the recent apps list.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val v = Session.vault ?: Vault(applicationContext).also { Session.vault = it }
        if (!v.exists) Session.screen = Screen.Setup
        else if (!v.unlocked) Session.screen = Screen.Locked
        Session.shareDir = java.io.File(cacheDir, "share")
        if (savedInstanceState == null) takeFile(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF7FB4FF), background = Color(0xFF111418), surface = Color(0xFF111418))) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    App(this@MainActivity)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeFile(intent)
    }

    /** A .snote / .snb file tapped in Files or Drive, or shared to the app. Read now, opened after unlock. */
    private fun takeFile(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri != null) Session.pendingFile = readSmall(this, uri)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) Session.left()
    }

    override fun onStart() {
        super.onStart()
        Session.back()
    }
}

/** Reads a picked file, refusing anything over 20 MB. */
fun readSmall(ctx: Context, uri: Uri): ByteArray? = runCatching {
    ctx.contentResolver.openInputStream(uri)!!.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            require(out.size() <= 20 * 1024 * 1024) { "File too big" }
        }
        out.toByteArray()
    }
}.getOrNull()

/** Hands an encrypted file to the share sheet (Google Drive, email, another app...). */
fun shareEncrypted(ctx: Context, bytes: ByteArray, name: String) {
    val dir = Session.shareDir ?: java.io.File(ctx.cacheDir, "share")
    dir.deleteRecursively()
    dir.mkdirs()
    val f = java.io.File(dir, name)
    f.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Send encrypted file to…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    Session.away = true // only once it's open: if that fails, leaving the app must lock as usual
}

/** A safe file name from a note title. */
fun fileName(title: String, ext: String): String {
    val base = title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(40).ifBlank { "note" }
    return "$base.$ext"
}

@Composable
fun App(activity: FragmentActivity) {
    when (Session.screen) {
        Screen.Setup -> SetupScreen(activity)
        Screen.Locked -> LockScreen(activity)
        Screen.List -> ListScreen(activity)
        Screen.Edit -> EditScreen()
        Screen.Login -> LoginScreen()
    }
}

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
fun Centered(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

/** Offers fingerprint unlock right after the vault opens with the password. */
fun offerFingerprint(activity: FragmentActivity, onResult: (String) -> Unit) {
    val v = Session.vault ?: return
    if (!Biometrics.available(activity)) {
        onResult("No fingerprint set up on this phone. Add one in the phone's settings, then turn it on in the ⋮ menu.")
        return
    }
    Biometrics.enroll(activity, v.currentKey(), onDone = { blob ->
        v.setBioBlob(blob)
        onResult("Fingerprint unlock is on.")
    }, onFail = { msg -> onResult(msg ?: "Fingerprint unlock is off. Turn it on any time in the ⋮ menu.") })
}

@Composable
fun SetupScreen(activity: FragmentActivity) {
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) restoreBytes = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull()
    }
    Centered {
        Icon(Icons.Filled.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("Safe Notes", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Pick a password. Every note and saved password is encrypted with it (AES-256, Argon2id). You'll mostly unlock with your fingerprint; the password is the backup way in.\n\nIf you forget the password and your fingerprint stops working, nobody can open them, not even me.",
            color = Color(0xFFB8C0CC), fontSize = 14.sp,
        )
        Spacer(Modifier.height(20.dp))
        PasswordField(p1, { p1 = it; error = null }, "Password (at least 8 characters)")
        Spacer(Modifier.height(8.dp))
        PasswordField(p2, { p2 = it; error = null }, "Same password again")
        error?.let { Text(it, color = Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(16.dp))
        Button(
            enabled = !busy,
            onClick = {
                when {
                    p1.length < 8 -> error = "Use at least 8 characters."
                    p1 != p2 -> error = "The two passwords don't match."
                    else -> {
                        busy = true
                        scope.launch {
                            val pw = p1.toCharArray()
                            withContext(Dispatchers.Default) { Session.vault!!.create(pw) }
                            pw.fill(' ')
                            p1 = ""; p2 = ""
                            if (Session.opened()) offerFingerprint(activity) { }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Create my safe") }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { Session.away = true; pick.launch(arrayOf("*/*")) }) { Text("Restore from a backup file") }
    }
    restoreBytes?.let { bytes ->
        BackupPasswordDialog(
            title = "Restore backup",
            onDismiss = { restoreBytes = null },
            run = { pw -> Session.vault!!.importBackup(bytes, pw) },
            onDone = { restoreBytes = null; if (Session.opened()) offerFingerprint(activity) { } },
        )
    }
}

@Composable
fun BackupPasswordDialog(
    title: String,
    onDismiss: () -> Unit,
    run: (CharArray) -> Int,
    onDone: (Int) -> Unit,
    prompt: String = "Enter your Safe Notes password (the one you had when this file was saved).",
) {
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column {
                Text(prompt)
                Spacer(Modifier.height(8.dp))
                PasswordField(pw, { pw = it; error = null }, "Password")
                error?.let { Text(it, color = Color(0xFFFF8A80)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val chars = pw.toCharArray()
                    val r = withContext(Dispatchers.Default) { runCatching { run(chars) } }
                    chars.fill(' ')
                    busy = false
                    r.onSuccess { onDone(it) }.onFailure {
                        error = if (it is WrongPasswordException) "Wrong password." else (it.message ?: "Couldn't read the backup.")
                    }
                }
            }) { Text(if (busy) "Opening…" else "Open") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun LockScreen(activity: FragmentActivity) {
    val v = Session.vault!!
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var fails by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val hasBio = v.bioBlob != null

    fun fingerprint() {
        val blob = v.bioBlob ?: return
        Biometrics.unlock(activity, blob, onKey = { key ->
            v.unlockWithKey(key)
            Session.opened()
        }, onFail = { m -> if (m != null) msg = m }, onInvalid = {
            v.setBioBlob(null)
            msg = "Your fingerprints changed, so fingerprint unlock was switched off for safety. Unlock with the password once to turn it back on."
        })
    }

    // Ask for the finger as soon as the lock screen shows.
    // Waits until the app is actually on screen; once per lock, so cancelling doesn't loop.
    LaunchedEffect(Session.lockCount) { if (hasBio) activity.lifecycle.withResumed { fingerprint() } }

    Centered {
        Icon(Icons.Filled.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("Safe Notes is locked", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(24.dp))
        if (v.bioBlob != null) {
            Button(onClick = { fingerprint() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Fingerprint, null)
                Spacer(Modifier.width(8.dp))
                Text("Unlock with fingerprint")
            }
            Spacer(Modifier.height(20.dp))
            Text("or", color = Color(0xFF8A94A3))
            Spacer(Modifier.height(8.dp))
        }
        PasswordField(pw, { pw = it; msg = null }, "Password")
        msg?.let { Text(it, color = Color(0xFFFF8A80), modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(enabled = !busy && pw.isNotEmpty(), modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true
            scope.launch {
                val chars = pw.toCharArray()
                val r = withContext(Dispatchers.Default) { runCatching { v.unlock(chars) } }
                chars.fill(' ')
                r.onSuccess {
                    pw = ""
                    if (Session.opened() && v.bioBlob == null && Biometrics.available(activity)) offerFingerprint(activity) { }
                }.onFailure {
                    fails++
                    // Each wrong guess waits longer, on top of Argon2's own cost.
                    delay(minOf(30_000L, 1000L shl minOf(fails, 5)))
                    msg = if (it is WrongPasswordException) "Wrong password." else (it.message ?: "Couldn't unlock.")
                }
                busy = false
            }
        }) { if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Unlock with password") }
    }
}

private val dateFmt: DateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListScreen(activity: FragmentActivity) {
    val v = Session.vault!!
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var changePw by remember { mutableStateOf(false) }
    var importBytes by remember { mutableStateOf<ByteArray?>(null) }
    var noteFile by remember { mutableStateOf<ByteArray?>(null) }
    var bioOn by remember { mutableStateOf(v.bioBlob != null) }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    fun say(s: String) { scope.launch { snack.showSnackbar(s) } }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(v.exportBackup()) } }
            }
            say(if (r.isSuccess) "Notes and passwords saved in one file, encrypted with your app password." else "Couldn't save the file.")
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Session.pendingFile = readSmall(ctx, uri) ?: run { say("Couldn't read that file."); null }
    }

    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
    fun readPasswords(uri: Uri?, bytes: ByteArray?) {
        val mine = Session.notes.toList()
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val b = bytes ?: readSmall(ctx, uri!!) ?: error("Couldn't read that file.")
                    planImport(mine, PasswordCsv.parse(b), System.currentTimeMillis(), v::newId)
                }
            }.onSuccess { pendingImport = PendingImport(it, uri) }.onFailure { say(it.message ?: "Couldn't read that file.") }
        }
    }
    val importPasswords = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { Session.passwordsTab = true; readPasswords(uri, null) }
    }
    fun pickPasswords() { Session.away = true; importPasswords.launch(arrayOf("*/*")) }

    // A file picked above, or tapped in Files/Drive: a single note or a whole backup.
    LaunchedEffect(Session.pendingFile) {
        val f = Session.pendingFile ?: return@LaunchedEffect
        Session.pendingFile = null
        if (PasswordCsv.looksLike(f)) { Session.passwordsTab = true; readPasswords(null, f) }
        else if (v.isNoteFile(f)) noteFile = f else importBytes = f
    }

    LaunchedEffect(Unit) {
        runCatching { Updater.check() }.onSuccess { if (it.versionCode > BuildConfig.VERSION_CODE) update = it }
    }

    val passwords = Session.passwordsTab
    val byPin = compareByDescending<Note> { it.pinned }
    val shown = Session.notes
        .filter { (it.login != null) == passwords }
        .filter {
            query.isBlank() || it.title.contains(query, true) || it.body.contains(query, true) ||
                it.login != null && (it.login.url.contains(query, true) || it.login.username.contains(query, true))
        }
        // Notes: newest first. Passwords: by name, like in Firefox. Pinned ones on top in both.
        .sortedWith(if (passwords) byPin.thenBy { it.title.lowercase() } else byPin.thenByDescending { it.updated })

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        TextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            placeholder = { Text(if (passwords) "Search passwords" else "Search notes") },
                            colors = TextFieldDefaults.colors(unfocusedContainerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
                        )
                    } else Text("Safe Notes")
                },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Filled.Search, "Search") }
                    IconButton(onClick = { Session.lock() }) { Icon(Icons.Filled.Lock, "Lock now") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Fingerprint unlock") },
                            trailingIcon = { Switch(checked = bioOn, onCheckedChange = null) },
                            onClick = {
                                menu = false
                                if (bioOn) {
                                    v.setBioBlob(null); Biometrics.remove(); bioOn = false
                                    say("Fingerprint unlock is off.")
                                } else offerFingerprint(activity) { m -> bioOn = v.bioBlob != null; say(m) }
                            },
                        )
                        DropdownMenuItem(text = { Text("Import passwords from Firefox") }, onClick = { menu = false; pickPasswords() })
                        DropdownMenuItem(text = { Text("Change app password") }, onClick = { menu = false; changePw = true })
                        DropdownMenuItem(text = { Text("Save everything to encrypted file") }, onClick = {
                            menu = false; Session.away = true; export.launch("safe-notes.snb")
                        })
                        DropdownMenuItem(text = { Text("Send everything encrypted (Drive, email…)") }, onClick = {
                            menu = false
                            scope.launch {
                                val b = withContext(Dispatchers.IO) { v.exportBackup() }
                                runCatching { shareEncrypted(ctx, b, "safe-notes.snb") }.onFailure { say("Couldn't share.") }
                            }
                        })
                        DropdownMenuItem(text = { Text("Restore from encrypted file") }, onClick = {
                            menu = false; Session.away = true; import.launch(arrayOf("*/*"))
                        })
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { Session.open(null, login = passwords) }) {
                Icon(Icons.Filled.Add, if (passwords) "Add password" else "New note")
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
        TabRow(selectedTabIndex = if (passwords) 1 else 0, containerColor = Color.Transparent) {
            Tab(selected = !passwords, onClick = { Session.passwordsTab = false }, text = { Text("Notes") })
            Tab(selected = passwords, onClick = { Session.passwordsTab = true }, text = { Text("Passwords") })
        }
        // Room at the bottom so the + button never covers the last copy button.
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 88.dp)) {
            update?.let { u ->
                item {
                    Card(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Update ${u.versionName} is ready", Modifier.weight(1f))
                            TextButton(onClick = {
                                update = null
                                say("Downloading update…")
                                scope.launch {
                                    val r = runCatching { Updater.download(ctx, u) {} }
                                    r.onSuccess { f -> Session.away = true; if (!Updater.install(ctx, f)) { Session.away = false; say("Couldn't open the installer.") } }
                                        .onFailure { say("Update failed: ${it.message}") }
                                }
                            }) { Text("Install") }
                        }
                    }
                }
            }
            if (shown.isEmpty()) item {
                Text(
                    when {
                        query.isNotBlank() -> "Nothing matches."
                        passwords -> "No passwords yet. Tap + to add one, or import them from Firefox."
                        else -> "No notes yet. Tap + to write one."
                    },
                    color = Color(0xFF8A94A3), modifier = Modifier.padding(24.dp),
                )
                if (passwords && query.isBlank()) OutlinedButton(onClick = { pickPasswords() }, modifier = Modifier.padding(horizontal = 24.dp)) {
                    Text("Import from Firefox")
                }
            }
            items(shown, key = { it.id }) { n ->
                if (n.login != null) {
                    LoginCard(
                        n,
                        onOpen = { Session.open(n) },
                        onPin = { runCatching { Session.togglePin(n) }.onFailure { say("Couldn't save. The phone may be full.") } },
                        onCopy = { what, text -> Clip.copy(ctx, text, secret = what == "Password"); say("$what copied.") },
                    )
                    return@items
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2028)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { Session.open(n) },
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                n.title.ifBlank { n.body.lineSequence().firstOrNull().orEmpty().ifBlank { "Untitled" } },
                                fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            if (n.pinned) Icon(Icons.Filled.PushPin, "Pinned", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                        if (n.body.isNotBlank()) {
                            Text(n.body, color = Color(0xFFB8C0CC), maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        }
                        Text(dateFmt.format(Date(n.updated)), color = Color(0xFF6E7785), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
        }
    }

    pendingImport?.let { p -> ImportPasswordsDialog(p) { msg -> pendingImport = null; msg?.let(::say) } }
    noteFile?.let { bytes ->
        var opened by remember { mutableStateOf<Note?>(null) }
        BackupPasswordDialog(
            title = "Open encrypted note",
            prompt = "Enter the password this note file was saved with.",
            onDismiss = { noteFile = null },
            run = { pw -> opened = v.importNoteFile(bytes, pw); 1 },
            onDone = {
                noteFile = null
                opened?.let { n -> Session.notes.add(n); say("Note \"${n.title.ifBlank { "Untitled" }}\" added.") }
            },
        )
    }
    if (changePw) ChangePasswordDialog(onClose = { changePw = false; it?.let(::say) })
    importBytes?.let { bytes ->
        BackupPasswordDialog(
            title = "Restore backup",
            onDismiss = { importBytes = null },
            run = { pw -> v.importBackup(bytes, pw) },
            onDone = { n ->
                importBytes = null
                Session.reload()
                say(if (n == 0) "Nothing new in that backup." else "$n restored.")
            },
        )
    }
}

@Composable
fun ChangePasswordDialog(onClose: (String?) -> Unit) {
    val v = Session.vault!!
    var old by remember { mutableStateOf("") }
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onClose(null) },
        title = { Text("Change app password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PasswordField(old, { old = it; error = null }, "Current password")
                PasswordField(p1, { p1 = it; error = null }, "New password (8+ characters)")
                PasswordField(p2, { p2 = it; error = null }, "New password again")
                error?.let { Text(it, color = Color(0xFFFF8A80)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (p1.length < 8) error = "Use at least 8 characters."
                else if (p1 != p2) error = "The new passwords don't match."
                else scope.launch {
                    busy = true
                    val o = old.toCharArray()
                    val n = p1.toCharArray()
                    val ok = withContext(Dispatchers.Default) {
                        runCatching { if (v.checkPassword(o)) { v.changePassword(n); true } else false }
                    }
                    o.fill(' '); n.fill(' ')
                    busy = false
                    ok.onSuccess {
                        if (it) onClose("Password changed. Old backups still open with the old password.")
                        else error = "The current password is wrong."
                    }.onFailure { error = "The password was not changed: ${it.message ?: "unknown error"}" }
                }
            }) { Text(if (busy) "Saving…" else "Change") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onClose(null) }) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen() {
    val v = Session.vault!!
    var confirmDelete by remember { mutableStateOf(false) }

    var saveError by remember { mutableStateOf<String?>(null) }

    fun leave() {
        Session.closeEditor()
        Session.screen = Screen.List
    }
    fun close() {
        runCatching { Session.saveEditing() }.onSuccess { leave() }.onFailure { saveError = it.message ?: "Unknown error" }
    }
    BackHandler { close() }

    // Saves a moment after you stop typing.
    LaunchedEffect(Session.editTitle, Session.editBody, Session.editPinned) {
        if (Session.dirty) {
            delay(800)
            runCatching { Session.saveEditing() }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = { close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { Session.editPinned = !Session.editPinned; Session.dirty = true }) {
                        Icon(if (Session.editPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, "Pin")
                    }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
            )
        },
    ) { pad ->
        val clear = TextFieldDefaults.colors(
            unfocusedContainerColor = Color.Transparent, focusedContainerColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent, focusedIndicatorColor = Color.Transparent,
        )
        Column(Modifier.padding(pad).fillMaxSize().imePadding()) {
            TextField(
                value = Session.editTitle,
                onValueChange = { Session.editTitle = it; Session.dirty = true },
                placeholder = { Text("Title", fontSize = 22.sp) },
                textStyle = MaterialTheme.typography.titleLarge,
                singleLine = true, colors = clear, modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = Session.editBody,
                onValueChange = { Session.editBody = it; Session.dirty = true },
                placeholder = { Text("Write your note…") },
                colors = clear,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }

    saveError?.let { why ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            title = { Text("This note couldn't be saved") },
            text = { Text("The phone may be full. Free some space, then try again.\n\n$why") },
            confirmButton = { TextButton(onClick = { saveError = null; close() }) { Text("Try again") } },
            dismissButton = { TextButton(onClick = { saveError = null; leave() }) { Text("Leave without saving") } },
        )
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this note?") },
        text = { Text("It's erased from the phone and can't be brought back.") },
        confirmButton = {
            TextButton(onClick = {
                val id = Session.editId
                if (id != null) {
                    v.delete(id)
                    Session.notes.removeAll { it.id == id }
                }
                Session.closeEditor()
                confirmDelete = false
                Session.screen = Screen.List
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}
