package com.example.roadtrace

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date

/** Bumped when the app comes back, so the setup checklist re-reads permissions. */
private val setupTick = kotlinx.coroutines.flow.MutableStateFlow(0)

private fun ignoresBattery(ctx: Context): Boolean =
    (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

private fun hasBackground(ctx: Context): Boolean = Build.VERSION.SDK_INT < 29 ||
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

class MainActivity : ComponentActivity() {
    private lateinit var holder: MapHolder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        holder = MapHolder(this)
        holder.onCreate(savedInstanceState)
        val app = applicationContext
        Thread {
            Storage.recoverUnfinished(app, Recorder.live.value?.id, skipRecent = true)
            Events.changed()
        }.start()
        SyncWorker.hourly(app)
        // First start with the city feature: get the borders for the drives already on the phone.
        if (!Cities.started(app) && Settings.token(app).isNotBlank()) SyncWorker.soon(app)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF5252))) {
                Screen(holder)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        holder.onStart()
    }

    override fun onResume() {
        super.onResume()
        holder.onResume()
        if (hasLocation(this)) holder.startLocation()
        Recorder.resumeIfDue(this)
        Recorder.warnIfBlind(this, appOpen = true)
        Watchdog.schedule(this)
        Recorder.start(this) // always on: (re)start it whenever the app is opened
        setupTick.value++
    }

    override fun onPause() {
        holder.onPause()
        super.onPause()
    }

    override fun onStop() {
        holder.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        holder.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        holder.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        holder.onDestroy()
        super.onDestroy()
    }
}

private fun hasLocation(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Composable
private fun Screen(holder: MapHolder) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val live by Recorder.live.collectAsState()
    val revision by Events.revision.collectAsState()
    var data by remember { mutableStateOf<MapData?>(null) }
    var syncing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var showDrives by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showPlaces by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showUpdates by remember { mutableStateOf(false) }
    var showSync by remember { mutableStateOf(false) }
    val bgStep by SyncLog.now.collectAsState()
    var gap by remember { mutableStateOf<UnsureGap?>(null) }
    // Kept when Android rebuilds the screen: turning the phone while its camera is open would lose the photo.
    var openPin by rememberSaveable { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }

    holder.onGapTapped = { gap = it }
    var viewPin by remember { mutableStateOf<String?>(null) }
    var cameraTick by remember { mutableStateOf(0) }
    var viewPhotos by remember { mutableStateOf<Pair<List<java.io.File>, Int>?>(null) }
    holder.onPinTapped = { viewPin = it }
    holder.onPinLongPressed = { viewPin = null; openPin = it }
    var visited by remember { mutableStateOf<List<VisitedCity>>(emptyList()) }
    var cityCard by remember { mutableStateOf<CityCard?>(null) }
    fun openCity(city: City) { cityCard = CityCard(city.name, city) }
    holder.onCityTapped = { id ->
        viewPin = null
        visited.firstOrNull { it.city.id == id }?.let { openCity(it.city) }
    }
    holder.onPlaceTapped = { name, at ->
        viewPin = null
        val asked = CityCard(name, null, "Looking up the border…")
        cityCard = asked
        scope.launch {
            val answer = try {
                val city = withContext(Dispatchers.IO) { Cities.find(ctx, name, at.latitude, at.longitude) }
                when {
                    city == null -> CityCard(name, null, "The map has no border for this place.")
                    city.name == name -> CityCard(name, city)
                    else -> CityCard(city.name, city, "$name is part of ${city.name}.")
                }
            } catch (e: Cities.NoInternet) {
                CityCard(name, null, "Can't get the border right now. It comes by itself when the connection is back.")
            } catch (e: Exception) {
                CityCard(name, null, "Couldn't read the border: ${e.message ?: "unknown error"}")
            }
            if (cityCard === asked) cityCard = answer // unless something else was tapped meanwhile
        }
    }
    holder.onEmptyTap = { viewPin = null; cityCard = null }
    LaunchedEffect(cityCard) {
        holder.showEdge(cityCard?.city)
        holder.showSearchPin(cityCard?.takeIf { it.searched }?.city)
    }
    holder.onCameraMove = { cameraTick++ }
    holder.onLongPress = { p -> viewPin = null; openPin = Pins.add(ctx, p.latitude, p.longitude).id }

    LaunchedEffect(revision, reload) {
        val d = withContext(Dispatchers.IO) { loadMapData(ctx) }
        data = d
        holder.show(d)
        visited = withContext(Dispatchers.IO) { Cities.visited(ctx) }
        holder.showCities(visited.map { it.city })
    }
    LaunchedEffect(live?.revision) {
        val copy = synchronized(Recorder.line) { ArrayList(Recorder.line) }
        holder.showLive(copy)
    }
    LaunchedEffect(live != null) { holder.follow(live != null) }
    // Messages fade away by themselves so the map stays clean.
    LaunchedEffect(status, syncing) {
        if (status != null && !syncing) {
            kotlinx.coroutines.delay(6000)
            status = null
        }
    }

    val tick by setupTick.collectAsState()
    val switched by Recorder.switched.collectAsState()
    val enabled = remember(tick, reload, switched) { Recorder.enabled(ctx) }
    val needsSetup = remember(tick) { !Recorder.locationOn(ctx) || !hasLocation(ctx) || !hasBackground(ctx) || !ignoresBattery(ctx) }
    var showSetup by remember { mutableStateOf(false) }
    var showPause by remember { mutableStateOf(false) }
    val resumeAt = remember(tick, reload, switched) { Recorder.resumeAt(ctx) }
    // First open after this update: show what always-on needs.
    LaunchedEffect(Unit) { if (needsSetup && Recorder.enabled(ctx)) showSetup = true }
    fun sync() {
        if (syncing) return
        syncing = true
        scope.launch {
            status = try {
                withContext(Dispatchers.IO) { Sync.run(ctx) { s -> scope.launch { status = s } } }.also {
                    // The red button was pressed after this sync had passed its signal step.
                    if (RedLine.wanted(ctx)) SyncWorker.soon(ctx)
                }
            } catch (e: Exception) {
                SyncWorker.soon(ctx) // keep trying in the background
                e.message ?: "Sync failed"
            }
            syncing = false
            reload++
        }
    }
    // Photos picked from the gallery each become a pin where (and when) they were taken.
    val pickPhotoPins = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val here = holder.here()
            val made = withContext(Dispatchers.IO) {
                val noPlace = ArrayList<android.net.Uri>()
                var count = 0
                var last: Pin? = null
                for (u in uris) {
                    val place = Pins.photoPlace(ctx, u)
                    if (place == null) {
                        noPlace.add(u)
                        continue
                    }
                    val pin = Pins.add(ctx, place.first, place.second, place.third ?: System.currentTimeMillis())
                    last = Pins.import(ctx, pin.id, listOf(u))
                    count++
                }
                if (noPlace.isNotEmpty()) {
                    // No location saved in these photos: put them together on one pin where you are.
                    val pin = Pins.add(ctx, here.latitude, here.longitude)
                    last = Pins.import(ctx, pin.id, noPlace)
                    count++
                }
                count to last
            }
            made.second?.let { holder.flyTo(it.lat, it.lon) }
            status = if (made.first == 1) "Photo pin added." else "${made.first} photo pins added."
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { holder.map }, modifier = Modifier.fillMaxSize())

        // Tap a pin: a small card pops up above it, and the map stays where it is.
        viewPin?.let { id ->
            val pin = remember(id, revision, reload, openPin) { Pins.get(ctx, id) }
            // Re-placed whenever the map moves, so the card stays on its pin.
            val at = remember(pin, cameraTick) { pin?.let { holder.screenOf(it.lat, it.lon) } }
            if (pin == null) LaunchedEffect(id) { viewPin = null }
            else if (at != null) PinPopup(
                pin, at.x, at.y,
                onPhoto = { i -> viewPhotos = pin.photos.map { Pins.photo(ctx, it) } to i },
                onEdit = { viewPin = null; openPin = id },
            )
        }

        // Top: unlocked distance on the left, one menu button on the right.
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val km = data?.unlockedKm ?: 0.0
            if (km > 0) {
                Surface(shape = RoundedCornerShape(16.dp), color = Glass) {
                    Text(
                        "${"%.1f".format(km)} km",
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Box {
                RoundButton(Icons.Outlined.MoreVert, "Menu") { menu = true }
                DropdownMenu(
                    menu, { menu = false },
                    shape = RoundedCornerShape(16.dp), containerColor = Color(0xFF1E2226),
                ) {
                    MenuItem(
                        if (enabled) "Pause recording" else "Resume recording",
                        if (enabled) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        note = if (enabled) "Always on" else pausedText(ctx, resumeAt),
                        tint = Color(0xFFFF5252),
                    ) {
                        menu = false
                        if (enabled) showPause = true else Recorder.setEnabled(ctx, true)
                        setupTick.value++
                    }
                    MenuItem("Always-on setup", Icons.Outlined.GpsFixed, note = if (needsSetup) "Something is missing" else null) {
                        menu = false; showSetup = true
                    }
                    MenuLine()
                    MenuItem("Search cities", Icons.Outlined.Search) { menu = false; showSearch = true }
                    MenuItem("Drives", Icons.AutoMirrored.Outlined.List) { menu = false; showDrives = true }
                    MenuItem("Places and photos", Icons.Outlined.PhotoLibrary) { menu = false; showPlaces = true }
                    MenuItem("Add pins from photos", Icons.Outlined.AddPhotoAlternate) {
                        menu = false
                        pickPhotoPins.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    MenuLine()
                    MenuItem("Sync", Icons.Outlined.CloudSync) { menu = false; showSync = true }
                    MenuItem("Settings", Icons.Outlined.Settings) { menu = false; showSettings = true }
                    MenuItem("Check for updates", Icons.Outlined.SystemUpdate) { menu = false; showUpdates = true }
                }
            }
        }

        // Bottom: a few small floating buttons, kept above the navigation bar.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val unsure = data?.unsure?.size ?: 0
            val text = when {
                status != null -> status!!
                bgStep != null -> bgStep!!
                unsure > 0 -> "Tap a dashed line: GPS was lost there, pick the way you went."
                else -> null
            }
            if (text != null) {
                Surface(shape = RoundedCornerShape(16.dp), color = Glass, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(
                        text,
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            cityCard?.let { c ->
                CityPanel(c, visited.firstOrNull { it.city.id == c.city?.id }?.visits.orEmpty(), onWhole = { holder.fit(it) }) { cityCard = null }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                // The one button: uploads what's new and signals Claude to make the red line now. Plain Sync is in the menu.
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (syncing || bgStep != null) {
                        CircularProgressIndicator(Modifier.size(48.dp), color = Color.White, strokeWidth = 2.dp)
                    }
                    RoundButton(Icons.Outlined.Route, "Make the red line", tint = Color(0xFFFF5252), onLongClick = { showSync = true }) {
                        RedLine.want(ctx, true) // remembered: a sync that's already running, or the next one, sends it
                        sync()
                    }
                }
                Spacer(Modifier.weight(1f))
                // No Start button: RoadTrace records by itself. A small chip says what it's doing.
                val chip = when {
                    !enabled -> "Paused"
                    needsSetup -> "Finish setup"
                    live != null -> "● Recording"
                    else -> null
                }
                if (chip != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Glass,
                        modifier = Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(16.dp)).clickable {
                            if (!enabled) Recorder.setEnabled(ctx, true).also { reload++ } else if (needsSetup) showSetup = true
                        },
                    ) {
                        Text(
                            if (!enabled) {
                                if (resumeAt > 0) "Paused until ${DateFormat.getTimeFormat(ctx).format(Date(resumeAt))} · tap to resume"
                                else "Off · tap to turn on"
                            } else chip,
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = if (chip == "● Recording") Color(0xFFFF8A80) else Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.End) {
                    RoundButton(Icons.Outlined.AddLocationAlt, "Drop a pin here") {
                        val p = holder.here()
                        openPin = Pins.add(ctx, p.latitude, p.longitude).id
                    }
                    RoundButton(Icons.Outlined.MyLocation, "Center on me") { holder.centerOnMe() }
                }
            }
        }
    }

    if (showSearch) CitySearchDialog(visited, data?.waiting?.size ?: 0, { holder.here() }, { showSearch = false }) { city ->
        showSearch = false
        viewPin = null
        cityCard = CityCard(
            city.name, city, if (city.border.isEmpty()) "The map has no border for this place, so visits can't be counted." else null, searched = true,
        )
        holder.fit(city)
    }
    if (showDrives) DrivesDialog({ showDrives = false }, { reload++ })
    if (showPlaces) PlacesDialog({ showPlaces = false }, onEdit = { pin -> showPlaces = false; openPin = pin.id }) { pin ->
        showPlaces = false
        holder.flyTo(pin.lat, pin.lon)
        viewPin = pin.id
    }
    viewPhotos?.let { (files, start) -> PhotoViewer(files, start, onDelete = null) { viewPhotos = null } }
    if (showSettings) SettingsDialog { showSettings = false }
    if (showUpdates) UpdateDialog { showUpdates = false }
    if (showSetup) SetupDialog(tick) { showSetup = false }
    if (showPause) {
        AlertDialog(
            onDismissRequest = { showPause = false },
            title = { Text("Pause recording") },
            text = {
                Column {
                    Text("It starts again by itself after:", style = MaterialTheme.typography.bodyMedium)
                    for (h in listOf(1, 3, 5, 8)) {
                        TextButton({
                            Recorder.pauseFor(ctx, h)
                            showPause = false
                            setupTick.value++
                        }) { Text(if (h == 1) "1 hour" else "$h hours") }
                    }
                    Text("Or turn GPS and recording off:", style = MaterialTheme.typography.bodyMedium)
                    TextButton({
                        Recorder.setEnabled(ctx, false)
                        showPause = false
                        setupTick.value++
                    }) { Text("Until I turn it back on") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ showPause = false }) { Text("Cancel") } },
        )
    }
    if (showSync) SyncDialog(syncing || bgStep != null, status ?: bgStep, { sync() }) { showSync = false }
    gap?.let { g ->
        GapDialog(g, onPick = { option ->
            Storage.setChoice(ctx, g.key, option)
            gap = null
            reload++
        }, onClose = { gap = null })
    }
    openPin?.let { id -> PinDialog(id, here = { holder.here() }) { openPin = null } }
}

private val Glass = Color(0xCC1E2226)

/** One line of the ⋮ menu: an icon, the name and, when there's something to say, a small note under it. */
@Composable
private fun MenuItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    note: String? = null,
    tint: Color = Color(0xFFCFD8DC),
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Column {
                Text(label, color = Color.White)
                note?.let { Text(it, color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall) }
            }
        },
        onClick = onClick,
        leadingIcon = { Icon(icon, null, tint = tint) },
    )
}

@Composable
private fun MenuLine() = HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Color(0x33FFFFFF))

private fun pausedText(ctx: Context, resumeAt: Long) =
    if (resumeAt > 0) "Paused until ${DateFormat.getTimeFormat(ctx).format(Date(resumeAt))}" else "Paused until you turn it on"

/** What the panel at the bottom shows after a tap on a city's name. */
private class CityCard(val name: String, val city: City?, val note: String? = null, val searched: Boolean = false)

/** The tapped city: when Eddy was there, newest first. */
@Composable
private fun CityPanel(card: CityCard, visits: List<Visit>, onWhole: (City) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    Surface(shape = RoundedCornerShape(16.dp), color = Color(0xF01E2226), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    card.name, Modifier.weight(1f),
                    color = if (visits.isEmpty()) Color.White else Color(0xFFFF8A80),
                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                )
                card.city?.let { c -> TextButton({ onWhole(c) }) { Text("Whole city") } }
                IconButton(onClose) { Icon(Icons.Outlined.Close, "Close", tint = Color.White) }
            }
            card.note?.let { Text(it, Modifier.padding(end = 12.dp), color = Color.White, style = MaterialTheme.typography.bodySmall) }
            if (card.city != null && card.city.border.isNotEmpty()) {
                Text(
                    when (visits.size) {
                        0 -> "Not visited yet"
                        1 -> "1 visit"
                        else -> "${visits.size} visits"
                    },
                    color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(Modifier.heightIn(max = 132.dp).padding(top = 4.dp, end = 12.dp)) {
                    items(visits) { v ->
                        Text(visitText(ctx, v), Modifier.padding(vertical = 3.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/** "Have you been to that city?": type any city or town and get yes with the visits, or no. */
@Composable
private fun CitySearchDialog(visited: List<VisitedCity>, waitingDrives: Int, near: () -> GeoPoint, onClose: () -> Unit, onPick: (City) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    val found = remember(typed, visited) { CityLogic.search(typed, visited) { it.city.name } }
    // Places looked up on the map for what's typed now; null until search is pressed.
    var others by remember(typed) { mutableStateOf<List<FoundCity>?>(null) }
    var looking by remember(typed) { mutableStateOf(false) }
    var problem by remember(typed) { mutableStateOf<String?>(null) }
    val unfinished = remember(visited) { Cities.unfinished(ctx) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val asking = typed.isNotBlank()

    fun lookUp() {
        if (!asking || looking || others != null) return
        looking = true
        problem = null
        val asked = typed
        scope.launch {
            val answer = try {
                withContext(Dispatchers.IO) { Cities.lookUp(asked.trim(), near()) }
            } catch (e: Exception) {
                null
            }
            if (typed != asked) return@launch // something else was typed meanwhile
            others = answer
            if (answer == null) problem = "Couldn't look it up. Looking up places you haven't visited needs internet."
            looking = false
        }
    }

    // A looked-up place that was visited shows with its visits, even if its name is spelled another way.
    val lookedUp = others.orEmpty()
    val shown = found + visited.filter { v -> lookedUp.any { it.city.id == v.city.id } && found.none { it.city.id == v.city.id } }
    val notVisited = lookedUp.filter { o -> visited.none { it.city.id == o.city.id } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Have I been there?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    typed, { typed = it },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    placeholder = { Text("City or town") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { lookUp() }),
                )
                Text(
                    when {
                        asking && shown.isNotEmpty() -> "Yes. Tap to see it on the map."
                        asking && others?.isEmpty() == true -> "No city or town found with that name."
                        asking -> "No visit to \"${typed.trim()}\" in your drives."
                        visited.isEmpty() -> "No visited cities yet."
                        else -> "${visited.size} visited so far"
                    },
                    fontWeight = if (asking) FontWeight.Bold else null,
                    style = MaterialTheme.typography.bodyMedium,
                )
                // A "no" is only as good as what's been worked out so far.
                if (shown.isEmpty() && (unfinished || waitingDrives > 0)) {
                    Text(
                        if (unfinished) "Some city borders are still to be downloaded, so this can change after the next sync."
                        else "Some drives aren't matched to roads yet, so this can change.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                problem?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shown, key = { it.city.id }) { v ->
                        // All the times are on the map's panel; here the newest few are enough.
                        CityRow(
                            v.city.name, if (v.visits.size == 1) "1 visit" else "${v.visits.size} visits",
                            v.visits.take(if (asking) 3 else 1).map { visitText(ctx, it) },
                        ) { onPick(v.city) }
                    }
                    items(notVisited, key = { it.city.id }) { o ->
                        CityRow(o.city.name, "Not visited", listOf(o.where)) { onPick(o.city) }
                    }
                    if (asking && others == null) item {
                        TextButton({ lookUp() }, enabled = !looking) {
                            Text(if (looking) "Looking…" else "Find \"${typed.trim()}\" on the map")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
    )
}

@Composable
private fun CityRow(name: String, right: String, lines: List<String>, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row {
                Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(right, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            lines.filter { it.isNotEmpty() }.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** "Dec 22, 2026, 11:20 AM to 11:34 AM", with the second date only when it's another day. */
private fun visitText(ctx: Context, v: Visit): String {
    val day = DateFormat.getMediumDateFormat(ctx)
    val time = DateFormat.getTimeFormat(ctx)
    val from = Date(v.from)
    val start = "${day.format(from)}, ${time.format(from)}"
    val to = v.to?.let { Date(it) } ?: return "$start, still there"
    return if (day.format(from) == day.format(to)) "$start to ${time.format(to)}" else "$start to ${day.format(to)}, ${time.format(to)}"
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun RoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: Int = 44,
    tint: Color = Color.White,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(Modifier.size(size.dp).background(Glass, CircleShape), contentAlignment = Alignment.Center) {
        if (onLongClick == null) {
            IconButton(onClick) { Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp)) }
        } else {
            Box(
                Modifier.size(size.dp).clip(CircleShape).combinedClickable(onClick = onClick, onLongClick = onLongClick),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp)) }
        }
    }
}

/** Sync in the menu (or holding the red button): what Sync does, where each drive is, and the recent history with any errors. */
@Composable
private fun SyncDialog(running: Boolean, step: String?, onSync: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val drives = remember { Storage.drives(ctx).sortedByDescending { it.id } }
    val uploaded = remember { Settings.uploaded(ctx) }
    val log = remember(running) { SyncLog.entries(ctx) }
    val recorder = remember(running) { RecorderLog.entries(ctx) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Sync") },
        text = {
            LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    if (running) {
                        Text("Working now", fontWeight = FontWeight.Bold)
                        Text(step ?: "Starting", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                    }
                    Text("What Sync does", fontWeight = FontWeight.Bold)
                    Text(
                        "1. Gets the streets around each new drive from OpenStreetMap.\n" +
                            "2. Uploads the drive and its streets to your private GitHub.\n" +
                            "3. GitHub matches the drive to the streets in 1 to 2 minutes.\n" +
                            "    The red button does this step now: it signals Claude to match the waiting drives.\n" +
                            "4. Downloads the red lines and draws them.\n" +
                            "5. Gets the borders of new cities from OpenStreetMap.\n" +
                            "It runs by itself after each drive and every hour, and tries again by itself after an error.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (drives.isNotEmpty()) {
                    item { Text("Drives", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
                    items(drives.take(15), key = { "d" + it.id }) { d ->
                        val state = when {
                            Storage.matchedFile(ctx, d.id).exists() -> "on the map"
                            d.id in uploaded -> "uploaded, being matched"
                            else -> "on the phone, not uploaded yet"
                        }
                        Text("${whenText(ctx, d.start)}: $state", style = MaterialTheme.typography.bodySmall)
                    }
                }
                item { Text("Recorder", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
                item {
                    Text(
                        (if (!Recorder.enabled(ctx)) "Paused or off" else if (RecordService.running) "Running" else "Not running") +
                            " · phone location: " + (if (Recorder.locationOn(ctx)) "on" else "OFF") +
                            " · location all the time: " + (if (hasBackground(ctx)) "yes" else "NO") +
                            " · battery unrestricted: " + (if (ignoresBattery(ctx)) "yes" else "NO"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                items(recorder.take(15)) { (time, text) ->
                    Text("${whenText(ctx, time)}  $text", style = MaterialTheme.typography.bodySmall)
                }
                item { Text("Recent syncs", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
                if (log.isEmpty()) item { Text("Nothing yet.", style = MaterialTheme.typography.bodySmall) }
                items(log.take(30)) { e ->
                    Text(
                        "${whenText(ctx, e.time)}  ${e.text}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (e.error) Color(0xFFE53935) else Color.Unspecified,
                    )
                }
            }
        },
        confirmButton = { TextButton({ if (!running) onSync() }, enabled = !running) { Text(if (running) "Syncing…" else "Sync now") } },
        dismissButton = { TextButton(onClose) { Text("Close") } },
    )
}

private fun whenText(ctx: Context, ms: Long): String =
    DateFormat.getMediumDateFormat(ctx).format(Date(ms)) + " " + DateFormat.getTimeFormat(ctx).format(Date(ms))

@Composable
private fun DrivesDialog(onClose: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var drives by remember { mutableStateOf(Storage.drives(ctx)) }
    var confirm by remember { mutableStateOf<DriveInfo?>(null) }
    val uploaded = remember(drives) { Settings.uploaded(ctx) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Drives") },
        text = {
            if (drives.isEmpty()) {
                Text("No drives yet. RoadTrace records by itself when you drive.")
            } else {
                LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(drives, key = { it.id }) { d ->
                        val state = when {
                            Storage.matchedFile(ctx, d.id).exists() -> "On the map"
                            d.id in uploaded -> "Uploaded, being matched"
                            else -> "On the phone, tap the red button to upload"
                        }
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(whenText(ctx, d.start), fontWeight = FontWeight.Bold)
                                    val mins = (d.end - d.start) / 60000
                                    Text("${"%.1f".format(d.km)} km, ${mins / 60}h ${mins % 60}m", style = MaterialTheme.typography.bodySmall)
                                    Text(state, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                }
                                IconButton({ shareDrive(ctx, d.id) }) { Icon(Icons.Outlined.Share, "Share the JSON file") }
                                IconButton({ confirm = d }) { Icon(Icons.Outlined.Delete, "Delete") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
    )
    confirm?.let { d ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this drive?") },
            text = { Text("Removes it and its red lines from this phone. A copy already uploaded stays in your GitHub repo.") },
            confirmButton = {
                TextButton({
                    Storage.delete(ctx, d.id)
                    drives = Storage.drives(ctx)
                    confirm = null
                    onChanged()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}

private fun shareDrive(ctx: Context, id: String) {
    try {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, "RoadTrace_$id.json.gz")
        Storage.driveFile(ctx, id).copyTo(out, overwrite = true)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", out)
        ctx.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("application/gzip").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                "Share drive",
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (e: Exception) {
    }
}

@Composable
private fun GapDialog(gap: UnsureGap, onPick: (Int) -> Unit, onClose: () -> Unit) {
    val mins = gap.seconds / 60
    val lost = if (mins >= 1) "$mins min" else "${gap.seconds} s"
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Which way did you go?") },
        text = {
            Text(
                "GPS was lost for $lost here and more than one route fits, so nothing was drawn. " +
                    "Pick the dashed route you took, or leave it blank.",
            )
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                gap.options.indices.forEach { i ->
                    TextButton({ onPick(i) }) {
                        Box(Modifier.size(14.dp).background(Color(OPTION_COLORS[i % OPTION_COLORS.size]), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text("${OPTION_NAMES[i % OPTION_NAMES.size]} route")
                    }
                }
                TextButton({ onPick(-1) }) { Text("Leave it blank") }
                TextButton(onClose) { Text("Decide later") }
            }
        },
    )
}

@Composable
private fun SettingsDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(Settings.token(ctx)) }
    var repo by remember { mutableStateOf(Settings.repo(ctx)) }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Sync puts your drives in your private GitHub repo. GitHub works out which streets you drove, " +
                        "usually in a minute or two, and Sync brings the red lines back.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    token, { token = it }, label = { Text("GitHub token") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(repo, { repo = it }, label = { Text("Repo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(
                    "Token: github.com > Settings > Developer settings > Fine-grained tokens > Generate. " +
                        "Repository access: only $repo. Permissions: Contents, Read and write.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                result?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                Text(
                    "Drives are also kept on the phone as JSON files in Android/data/com.example.roadtrace/files/drives.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton({
                Settings.save(ctx, token, repo)
                SyncWorker.soon(ctx)
                busy = true
                scope.launch {
                    result = try {
                        withContext(Dispatchers.IO) { GitHub(Settings.token(ctx), Settings.repo(ctx)).check() }
                        "Saved. The token works."
                    } catch (e: Exception) {
                        e.message ?: "That didn't work"
                    }
                    busy = false
                }
            }) { Text("Save and test") }
        },
        dismissButton = { TextButton(onClose) { Text("Close") } },
    )
}

// ---------------------------------------------------------------- Updates

private sealed interface UpdateState {
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data class Ready(val file: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

@Composable
private fun UpdateDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Checking) }
    LaunchedEffect(Unit) {
        state = try {
            val info = Updater.check()
            if (info.versionCode > BuildConfig.VERSION_CODE) UpdateState.Available(info) else UpdateState.UpToDate
        } catch (e: Exception) {
            UpdateState.Error("Couldn't check for updates: ${e.message}")
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("App updates") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
                when (val s = state) {
                    UpdateState.Checking -> {
                        Text("Checking for updates")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    UpdateState.UpToDate -> Text("You have the latest version.")
                    is UpdateState.Available -> {
                        Text("Version ${s.info.versionName} is available.")
                        if (s.info.notes.isNotBlank()) Text(s.info.notes, style = MaterialTheme.typography.bodySmall)
                    }
                    is UpdateState.Downloading -> {
                        Text("Downloading ${s.percent}%")
                        LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is UpdateState.Ready -> Text("Downloaded. Tap Install; Android asks you to confirm.")
                    is UpdateState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when (val s = state) {
                is UpdateState.Available -> TextButton({
                    scope.launch {
                        state = UpdateState.Downloading(0)
                        state = try {
                            UpdateState.Ready(Updater.download(ctx, s.info) { p -> state = UpdateState.Downloading(p) })
                        } catch (e: Exception) {
                            UpdateState.Error("Download failed: ${e.message}")
                        }
                    }
                }) { Text("Download ${s.info.versionName}") }
                is UpdateState.Ready -> TextButton({
                    if (!Updater.install(ctx, s.file)) state = UpdateState.Error("This phone has no installer to open")
                }) { Text("Install") }
                else -> {}
            }
        },
        dismissButton = { TextButton(onClose) { Text("Close") } },
    )
}


/** What always-on recording needs from Android, with a button for each missing piece. */
@Composable
private fun SetupDialog(tick: Int, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val fine = remember(tick) { hasLocation(ctx) }
    val bg = remember(tick) { hasBackground(ctx) }
    val battery = remember(tick) { ignoresBattery(ctx) }
    val phoneOn = remember(tick) { Recorder.locationOn(ctx) }
    val askFine = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        setupTick.value++
        Recorder.start(ctx)
    }
    val askBg = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        setupTick.value++
        Recorder.start(ctx)
    }
    fun openAppSettings() {
        ctx.startActivity(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}")),
        )
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Always-on recording") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "RoadTrace now records by itself, drives and walks: a trip starts when you move and ends about 10 minutes " +
                        "after you stay in one place. GPS stays on all the time, which uses more battery; turn it off from the ⋮ menu. It needs this from Android:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!phoneOn) {
                    SetupRow("Location is off on this phone: turn it on", false, action = "Turn on") {
                        ctx.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }
                }
                SetupRow("1. Location: precise", fine) {
                    val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
                    askFine.launch(perms.toTypedArray())
                }
                SetupRow("2. Location: Allow all the time", bg, enabled = fine) {
                    if (Build.VERSION.SDK_INT >= 29) {
                        try { askBg.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) } catch (e: Exception) { openAppSettings() }
                    }
                }
                SetupRow("3. Battery: Unrestricted (so Samsung doesn't put it to sleep)", battery) {
                    try {
                        ctx.startActivity(
                            Intent(
                                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:${ctx.packageName}"),
                            ),
                        )
                    } catch (e: Exception) {
                        openAppSettings()
                    }
                }
                Text(
                    "One silent notification stays while it runs (Android requires it). You can hide it, and pause " +
                        "recording from it or from the ⋮ menu.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClose) { Text(if (phoneOn && fine && bg && battery) "Done" else "Later") } },
    )
}

@Composable
private fun SetupRow(label: String, done: Boolean, enabled: Boolean = true, action: String = "Allow", onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (done) {
            Text("✓", color = Color(0xFF66BB6A), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp))
        } else {
            FilledTonalButton(onFix, enabled = enabled) { Text(action) }
        }
    }
}
