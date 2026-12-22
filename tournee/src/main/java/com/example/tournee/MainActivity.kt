package com.example.tournee

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Pin and badge colours: one per time block, green once delivered.
val BLUE = Color(0xFF1E6FD9)
val ORANGE = Color(0xFFF28C28)
val PURPLE = Color(0xFF8E44AD)
val GREEN = Color(0xFF17703C)
val GREEN_SOFT = Color(0xFFE8F2EA)
val AMBER = Color(0xFF8A5A00)
val AMBER_SOFT = Color(0xFFFDF3DD)
val GREY = Color(0xFF5C6168)
val LINE = Color(0xFFE3E5E1)

fun blockColor(block: String): Color = when (block) {
    "8-13" -> BLUE
    "13-17" -> ORANGE
    "17-21" -> PURPLE
    else -> GREY
}

private fun Color.argb(): Int =
    (0xFF shl 24) or ((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt()

class MainActivity : ComponentActivity() {
    private lateinit var holder: MapHolder
    private val imported = mutableStateOf<Uri?>(null)
    /** Goes up each time the app comes to the front, to look for new tours. */
    private val opened = mutableIntStateOf(0)
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> imported.value = uri }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        holder = MapHolder(this)
        holder.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeFile(intent)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = GREEN,
                    background = Color(0xFFF4F5F3),
                    surface = Color.White,
                ),
            ) {
                App(holder, imported, opened.intValue) { openFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeFile(intent)
    }

    /** A tour file tapped in the chat, Downloads or a share sheet, opened with Tournée. */
    private fun takeFile(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri != null) imported.value = uri
    }

    override fun onStart() { super.onStart(); holder.onStart(); opened.intValue++ }
    override fun onResume() { super.onResume(); holder.onResume() }
    override fun onPause() { holder.onPause(); super.onPause() }
    override fun onStop() { holder.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); holder.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); holder.onSaveInstanceState(outState) }
    override fun onDestroy() { holder.onDestroy(); super.onDestroy() }
}

private fun loadSaved(ctx: android.content.Context): Tour? =
    Store.tourText(ctx)?.let { try { TourParser.parse(it) } catch (e: Exception) { null } }

/** After this long without an answer, stop waiting for a requested tour. */
private const val REQUEST_LIMIT_MS = 60 * 60 * 1000L

private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

/** Today's day if the tour has it, else the first day with something left to deliver. */
private fun startDay(t: Tour, done: Map<Int, Long>): String {
    val today = today()
    if (t.days.any { it.key == today }) return today
    return t.days.firstOrNull { d -> t.stops.any { it.day == d.key && it.n !in done } }?.key ?: t.days.firstOrNull()?.key ?: ""
}

@Composable
fun App(holder: MapHolder, imported: MutableState<Uri?>, opened: Int, onOpenFile: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var tour by remember { mutableStateOf(loadSaved(ctx)) }
    var tourName by remember { mutableStateOf(Store.tourName(ctx)) }
    var done by remember { mutableStateOf(tour?.let { Store.done(ctx, it.id) } ?: emptyMap()) }
    var day by remember { mutableStateOf(tour?.let { startDay(it, done) } ?: "") }
    var status by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // The stop shown in the card (stop n°); null = first stop of the day not yet delivered.
    var cur by remember { mutableStateOf<Int?>(null) }
    var tomtomKey by remember { mutableStateOf(Store.tomtomKey(ctx)) }
    var truck by remember { mutableStateOf(Store.truck(ctx)) }
    var route by remember { mutableStateOf<TruckRoute?>(null) }
    var routeMsg by remember { mutableStateOf<String?>(null) }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    var githubKey by remember { mutableStateOf(Store.githubKey(ctx)) }
    // "Faire ma tournée": the albums to choose from, and what Claude is doing with the last request.
    var albums by remember { mutableStateOf<List<Album>?>(null) }
    var waiting by remember { mutableStateOf<String?>(null) }
    // "Faire ma comptabilité": the albums to choose from, the reports to open, and a report that just arrived.
    var receiptAlbums by remember { mutableStateOf<List<Album>?>(null) }
    var weekTours by remember { mutableStateOf(emptyList<String>()) }
    var reports by remember { mutableStateOf<List<Report>?>(null) }
    var reportReady by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    // A tour found online while another is in progress, and the ones put off with "Plus tard".
    var offer by remember { mutableStateOf<CloudTour?>(null) }
    var later by remember { mutableStateOf(emptySet<CloudTour>()) }
    var cloudList by remember { mutableStateOf<List<CloudTour>?>(null) }

    fun use(name: String, text: String, t: Tour) {
        // A corrected tour can have other stop numbers: the green stops follow their client.
        val before = tour?.takeIf { it.id == t.id }
        val keys = Store.stopKeys(ctx, t.id) ?: before?.let { stopKeys(it) }
        if (keys != null) Store.setAllDone(ctx, t.id, moveDone(keys, t, Store.done(ctx, t.id)))
        Store.saveStopKeys(ctx, t.id, stopKeys(t))
        Store.saveTour(ctx, name, text)
        Store.setRemoved(ctx, t.id, false)
        tour = t
        tourName = name
        done = Store.done(ctx, t.id)
        // Stay on the day being looked at when it's the same tour.
        if (before == null || t.days.none { it.key == day }) day = startDay(t, done)
        cur = null
        offer = null
    }

    /** Takes the open tour off the phone; it can be opened again from the online list. */
    fun removeTour(t: Tour) {
        Store.setRemoved(ctx, t.id, true)
        Store.removeTour(ctx)
        tour = null
        tourName = null
        done = emptyMap()
        day = ""
        cur = null
        status = "${t.title} retirée de l'app."
    }

    /** Downloads a tour and opens it, unless another one was opened in the meantime. */
    suspend fun openCloud(c: CloudTour, message: String?) {
        val before = tour
        val text = Cloud.fetch(githubKey, c)
        val t = TourParser.parse(text)
        if (tour !== before || imported.value != null) return
        use(Cloud.nameFor(c.version), text, t)
        if (message != null) status = message
    }

    fun openCloudNow(c: CloudTour) {
        cloudList = null
        scope.launch {
            try {
                openCloud(c, "${c.title} ouverte.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Tournée non téléchargée : ${e.message}"
            }
        }
    }

    /** Runs something that needs the GitHub key, with a message while it works and if it fails. */
    fun online(working: String, work: suspend () -> Unit) {
        if (githubKey.isBlank()) {
            status = "Collez d'abord la clé GitHub de la galerie dans les réglages."
            showSettings = true
            return
        }
        scope.launch {
            status = working
            try {
                work()
                if (status == working) status = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = e.message ?: "GitHub ne répond pas."
            }
        }
    }

    /** The list of tours online, to open any of them by hand. */
    fun showCloudList() = online("Recherche des tournées…") { cloudList = Cloud.list(githubKey) }

    fun showAlbums() {
        if (waiting != null) status = "Claude travaille déjà sur une demande."
        else online("Vérification des photos…") { albums = Cloud.albums(githubKey) }
    }

    fun showReceiptAlbums() {
        if (waiting != null) status = "Claude travaille déjà sur une demande."
        else online("Vérification des photos…") {
            weekTours = Cloud.weekTours(Cloud.list(githubKey), tour?.id, today())
            receiptAlbums = Cloud.albums(githubKey)
        }
    }

    fun showReports() = online("Recherche des rapports…") { reports = Cloud.reports(githubKey) }

    fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** "Faire ma comptabilité": asks Claude for the week's expense report. */
    fun requestReport(tourIds: List<String>, folders: List<String>) {
        receiptAlbums = null
        online("Demande envoyée à Claude…") {
            Store.setRequest(ctx, Cloud.requestReport(githubKey, tourIds, folders, stamp()))
            waiting = "Demande envoyée. Le rapport arrivera ici."
        }
    }

    /** Opens a report in the phone's PDF app, or shares it (e-mail to accounting...). */
    fun openReport(r: Report, share: Boolean) {
        reports = null
        online("Téléchargement du rapport…") {
            val file = Cloud.download(githubKey, r, File(ctx.cacheDir, "rapports"))
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val intent = if (share) {
                val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
                send.clipData = ClipData.newRawUri(r.name, uri)
                Intent.createChooser(send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), r.name)
            } else {
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                ctx.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                error("Aucune app pour ouvrir les PDF sur ce téléphone.")
            }
        }
    }

    /** "Faire ma tournée": asks Claude to make the tour from an album. */
    fun requestTour(a: Album) {
        albums = null
        online("Demande envoyée à Claude…") {
            Store.setRequest(ctx, Cloud.requestTour(githubKey, a.folder, stamp()))
            waiting = "Demande envoyée. La tournée arrivera ici."
        }
    }

    /** Claude's answer to the request, if there is one waiting. */
    suspend fun checkRequest() {
        val (tag, at) = Store.request(ctx) ?: return
        val report = tag.startsWith(Cloud.REPORT_REQUEST)
        val s = Cloud.status(githubKey, tag)
        when {
            s != null && s.state != "working" -> {
                Store.setRequest(ctx, null)
                waiting = null
                if (report && s.state == "ready") reportReady = s.message else status = s.message
            }
            System.currentTimeMillis() - at > REQUEST_LIMIT_MS -> {
                Store.setRequest(ctx, null)
                waiting = null
                status = "Claude n'a pas répondu. Réessayez, ou demandez dans le chat."
            }
            else -> waiting = s?.message ?: if (report) "Demande envoyée. Le rapport arrivera ici." else "Demande envoyée. La tournée arrivera ici."
        }
    }

    // Each time the app comes to the front (or the key changes): get new and corrected tours.
    // While Claude is making one, look again every 30 seconds.
    LaunchedEffect(opened, githubKey, waiting != null) {
        while (githubKey.isNotBlank() && imported.value == null) {
            try {
                val online = Cloud.list(githubKey).filter { it.id !in Store.removed(ctx) }
                offer = null
                val finished = online.map { it.id }.filter { Store.isFinished(ctx, it) }.toSet()
                when (val step = Cloud.next(online, tour, tourName, done.keys, today(), finished)) {
                    is CloudStep.Open -> openCloud(step.tour, if (step.corrected) "${step.tour.title} : corrections reçues." else "${step.tour.title} reçue.")
                    is CloudStep.Offer -> if (step.tour !in later) offer = step.tour
                    null -> {}
                }
                checkRequest()
            } catch (e: CancellationException) {
                throw e
            } catch (e: BadKey) {
                status = e.message
                break
            } catch (e: Exception) {
                // No network: keep working with the tour already on the phone.
            }
            if (Store.request(ctx) == null) break
            delay(30_000)
        }
    }

    fun install(u: UpdateInfo) {
        update = null
        scope.launch {
            status = "Téléchargement de la mise à jour…"
            status = try {
                val f = Updater.download(ctx, u) {}
                if (Updater.install(ctx, f)) "Mise à jour ${u.versionName} : suivez l'installateur." else "Impossible d'ouvrir l'installateur."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Mise à jour impossible : ${e.message}"
            }
        }
    }

    /** The update button: checks now, and installs straight away if there's a newer version. */
    fun checkUpdate() {
        scope.launch {
            status = "Recherche de mise à jour…"
            try {
                val u = Updater.check()
                if (u.versionCode > BuildConfig.VERSION_CODE) install(u)
                else status = "L'app est à jour (version ${BuildConfig.VERSION_NAME})."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Impossible de vérifier les mises à jour (${e.message})."
            }
        }
    }

    // First open: look for an app update.
    LaunchedEffect(Unit) {
        try {
            val u = Updater.check()
            if (u.versionCode > BuildConfig.VERSION_CODE) update = u
        } catch (e: Exception) {
        }
    }

    // A tour file: opened from the app, or tapped in the chat / Downloads and opened with Tournée.
    LaunchedEffect(imported.value) {
        val uri = imported.value ?: return@LaunchedEffect
        // Cleared only once the file is read: clearing it first restarts this effect and cancels the read.
        try {
            val text = withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } ?: error("Fichier illisible")
            }
            val t = TourParser.parse(text)
            use("fichier:${t.id}", text, t)
            status = "${t.title} ouverte."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Ce fichier n'est pas une tournée (${e.message})."
        }
        imported.value = null
    }

    val t = tour
    val dayStops = remember(t, day) { t?.stops?.filter { it.day == day }.orEmpty() }
    LaunchedEffect(tomtomKey) { holder.setTomtomKey(tomtomKey) }
    val current = dayStops.firstOrNull { it.n == cur } ?: dayStops.firstOrNull { it.n !in done } ?: dayStops.firstOrNull()
    val pos = dayStops.indexOf(current)
    // Estimated arrival at each stop and each block's start / end, from the truck route + 16 min per client.
    val arr = remember(dayStops, done, route) { arrivals(dayStops, done, route?.legSeconds) }
    // Numbers on the map and the card restart at 1 in each time block.
    val inBlock = remember(dayStops) {
        dayStops.groupBy { it.block }.values.flatMap { ss -> ss.mapIndexed { i, s -> s.n to i + 1 } }.toMap()
    }
    val blocks = remember(dayStops, arr) { blockTimes(dayStops, arr) }

    fun go(s: Stop) {
        cur = s.n
        if (s.hasPlace) holder.panTo(s.lat!!, s.lon!!)
    }

    LaunchedEffect(dayStops, done, route, current?.n) {
        holder.show(
            dayStops.filter { it.hasPlace }.map {
                MapPin(
                    it.n, it.lat!!, it.lon!!, (if (it.n in done) GREEN else blockColor(it.block)).argb(), it.approx,
                    it.n == current?.n, (inBlock[it.n] ?: it.n).toString(),
                )
            },
            route?.legs,
        )
    }
    LaunchedEffect(t?.id, day) {
        holder.fit(dayStops.filter { it.hasPlace }.map { MapPin(it.n, it.lat!!, it.lon!!, 0, false, false) })
    }
    // The truck route for the day, once a TomTom key is entered.
    LaunchedEffect(dayStops, tomtomKey, truck) {
        route = null
        routeMsg = null
        val pts = dayStops.filter { it.hasPlace }.map { doubleArrayOf(it.lat!!, it.lon!!) }
        if (tomtomKey.isBlank()) {
            if (pts.size >= 2) routeMsg = "Ligne pointillée : l'ordre des arrêts. Le trajet camion s'affichera avec une clé TomTom (réglages)."
            return@LaunchedEffect
        }
        if (pts.size < 2) return@LaunchedEffect
        routeMsg = "Calcul du trajet camion…"
        routeMsg = try {
            val r = Routing.truckRoute(tomtomKey, truck, pts)
            route = r
            val h = r.seconds / 3600
            val min = (r.seconds % 3600) / 60
            "Trajet camion : ${r.meters / 1000} km · ${if (h > 0) "$h h " else ""}$min min de route + $SERVICE_MIN min par client" +
                if (truck.isEmpty) " (ajoutez les mesures du camion dans les réglages)" else ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: "Trajet camion indisponible."
        }
    }

    holder.onPinTapped = { n -> cur = n }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Header: tour, progress, open a file, menu.
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t?.title ?: "Tournée", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    if (t != null) {
                        val nd = t.stops.count { it.n in done }
                        Text("${t.dates} · $nd / ${t.stops.size} livrées", fontSize = 12.sp, color = GREY)
                    }
                }
                IconButton(onClick = { checkUpdate() }) { Icon(Icons.Default.SystemUpdate, "Mettre à jour l'app") }
                IconButton(onClick = onOpenFile) { Icon(Icons.Default.FolderOpen, "Ouvrir une tournée") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Tournées en ligne") },
                            leadingIcon = { Icon(Icons.Default.CloudDownload, null) },
                            onClick = { menu = false; showCloudList() },
                        )
                        DropdownMenuItem(
                            text = { Text("Faire ma tournée") },
                            leadingIcon = { Icon(Icons.Default.AutoAwesome, null) },
                            onClick = { menu = false; showAlbums() },
                        )
                        DropdownMenuItem(
                            text = { Text("Faire ma comptabilité") },
                            leadingIcon = { Icon(Icons.Default.Receipt, null) },
                            onClick = { menu = false; showReceiptAlbums() },
                        )
                        DropdownMenuItem(
                            text = { Text("Mes rapports") },
                            leadingIcon = { Icon(Icons.Default.Description, null) },
                            onClick = { menu = false; showReports() },
                        )
                        DropdownMenuItem(
                            text = { Text("Ouvrir un fichier") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                            onClick = { menu = false; onOpenFile() },
                        )
                        if (t != null) {
                            DropdownMenuItem(
                                text = { Text("Retirer cette tournée") },
                                leadingIcon = { Icon(Icons.Default.Delete, null) },
                                onClick = { menu = false; confirmRemove = true },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Mettre à jour l'app") },
                            leadingIcon = { Icon(Icons.Default.SystemUpdate, null) },
                            onClick = { menu = false; checkUpdate() },
                        )
                        DropdownMenuItem(
                            text = { Text("Réglages") },
                            leadingIcon = { Icon(Icons.Default.Settings, null) },
                            onClick = { menu = false; showSettings = true },
                        )
                    }
                }
            }
            if (t != null) {
                LinearProgressIndicator(
                    progress = { if (t.stops.isEmpty()) 0f else t.stops.count { it.n in done } / t.stops.size.toFloat() },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = GREEN,
                    trackColor = LINE,
                )
            }

            update?.let { u ->
                Banner("Nouvelle version ${u.versionName} disponible.", "Installer") { install(u) }
            }
            offer?.let { o ->
                Banner("${o.title} (${o.dates}) est prête en ligne.", "Ouvrir", onLater = { later = later + o; offer = null }) { openCloudNow(o) }
            }
            waiting?.let { Banner(it, "Arrêter d'attendre") { Store.setRequest(ctx, null); waiting = null } }
            reportReady?.let { Banner(it, "Voir", onLater = { reportReady = null }) { reportReady = null; showReports() } }
            status?.let { Banner(it, "OK") { status = null } }

            if (t == null) {
                EmptyState({ showAlbums() }, { showCloudList() }, onOpenFile)
            } else {

            // Day chips.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                t.days.forEach { d ->
                    val ds = t.stops.filter { it.day == d.key }
                    val on = d.key == day
                    Column(
                        Modifier.clip(RoundedCornerShape(9.dp))
                            .background(if (on) Color(0xFF15171A) else Color.White)
                            .border(1.dp, if (on) Color(0xFF15171A) else LINE, RoundedCornerShape(9.dp))
                            .clickable { day = d.key; cur = null }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(d.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else Color(0xFF15171A))
                        Text("${ds.count { it.n in done }} / ${ds.size}", fontSize = 11.sp, color = if (on) Color(0xFFCCCCCC) else GREY)
                    }
                }
            }

            // One client at a time, kept small so the map gets the screen.
            if (current == null) {
                Text("Aucun arrêt ce jour-là.", color = GREY, modifier = Modifier.padding(14.dp))
            } else {
                StopCard(
                    current,
                    arrival = arr[current.n],
                    number = inBlock[current.n] ?: current.n,
                    pos = pos,
                    count = dayStops.size,
                    doneAt = done[current.n],
                    onPrev = { dayStops.getOrNull(pos - 1)?.let { go(it) } },
                    onNext = { dayStops.getOrNull(pos + 1)?.let { go(it) } },
                    onDone = {
                        done = Store.setDone(ctx, t.id, current.n, if (current.n in done) null else System.currentTimeMillis())
                    },
                )
            }

            // The day's map underneath, filling the rest of the screen.
            Box(
                Modifier.fillMaxWidth().weight(1f).padding(start = 10.dp, end = 10.dp, top = 2.dp)
                    .clip(RoundedCornerShape(14.dp)).border(1.dp, LINE, RoundedCornerShape(14.dp)),
            ) {
                AndroidView(
                    // The same map comes back after a tour was removed: take it out of its old place first.
                    factory = { holder.map.also { m -> (m.parent as? ViewGroup)?.removeView(m) } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp)) {
                if (blocks.isEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Legend(BLUE, "8–13")
                        Legend(ORANGE, "13–17")
                        Legend(PURPLE, "17–21")
                        Legend(GREEN, "Livré")
                    }
                } else {
                    // Each block of the day: from its first arrival to the end of its last delivery.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        dayStops.map { it.block }.distinct().forEach { b ->
                            blocks[b]?.let { (from, to) ->
                                Column {
                                    Legend(blockColor(b), blockLabel(b))
                                    Text(
                                        "${clock(from)}–${clock(to)} · ${duration(to - from)}",
                                        fontSize = 11.sp, color = Color(0xFF15171A), fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
                routeMsg?.let {
                    Text(it, fontSize = 11.sp, color = GREY, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            }
        }
    }

    if (confirmRemove && t != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Retirer ${t.title} ?") },
            text = { Text("Elle disparaît de l'app. Si elle est en ligne, vous pourrez la rouvrir avec « Tournées en ligne ».") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; removeTour(t) }) { Text("Retirer") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Annuler") } },
        )
    }
    albums?.let { l -> AlbumsDialog(l, onPick = { requestTour(it) }) { albums = null } }
    receiptAlbums?.let { l -> ReportDialog(l, weekTours, onMake = { ids, folders -> requestReport(ids, folders) }) { receiptAlbums = null } }
    reports?.let { l -> ReportsDialog(l, onOpen = { r, share -> openReport(r, share) }) { reports = null } }
    cloudList?.let { l -> CloudDialog(l, tour?.id, onOpen = { openCloudNow(it) }) { cloudList = null } }

    if (showSettings) {
        SettingsScreen(
            onClose = { showSettings = false },
            onSaved = { key, tr ->
                tomtomKey = key
                truck = tr
                githubKey = Store.githubKey(ctx)
                showSettings = false
            },
        )
    }
}

@Composable
private fun Banner(text: String, action: String, onLater: (() -> Unit)? = null, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp).clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF15171A)).padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        onLater?.let { TextButton(onClick = it) { Text("Plus tard", color = Color(0xFFCCCCCC)) } }
        TextButton(onClick = onAction) { Text(action, color = Color(0xFF9FDCB5)) }
    }
}

@Composable
private fun EmptyState(onMake: () -> Unit, onCloud: () -> Unit, onOpenFile: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Aucune tournée ouverte", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Les tournées arrivent toutes seules une fois la clé GitHub collée dans les réglages. Vous pouvez aussi ouvrir un fichier de tournée.",
            color = GREY, fontSize = 14.sp,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onMake) { Text("Faire ma tournée") }
        OutlinedButton(onClick = onCloud) { Text("Tournées en ligne") }
        OutlinedButton(onClick = onOpenFile) { Text("Ouvrir un fichier") }
    }
}

/** "Faire ma tournée": the albums shared from the gallery, with how many photos have arrived. Tap one to start. */
@Composable
private fun AlbumsDialog(albums: List<Album>, onPick: (Album) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Faire ma tournée") },
        text = {
            Column {
                Text(
                    if (albums.isEmpty()) "Aucune photo en ligne. Partagez d'abord l'album des bons avec Claude dans la galerie."
                    else "Choisissez l'album avec le Schedule et les bons. Vérifiez que toutes les photos y sont.",
                    fontSize = 13.sp, color = GREY,
                )
                LazyColumn {
                    items(albums) { a ->
                        Column(Modifier.fillMaxWidth().clickable(enabled = a.complete) { onPick(a) }.padding(vertical = 10.dp)) {
                            Text(a.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = if (a.complete) Color(0xFF15171A) else GREY)
                            Text(
                                photoCount(a),
                                fontSize = 13.sp, color = if (a.complete) GREY else AMBER,
                            )
                        }
                        HorizontalDivider(color = LINE)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fermer") } },
    )
}

private val RECEIPT_ALBUM = Regex("re[cç]u|receipt|d[ée]pense|pump|pompe|gas|essence", RegexOption.IGNORE_CASE)

/** "Faire ma comptabilité": the week's tour numbers and the albums with the receipts and the pump photos. */
@Composable
private fun ReportDialog(albums: List<Album>, weekTours: List<String>, onMake: (List<String>, List<String>) -> Unit, onClose: () -> Unit) {
    var typed by remember { mutableStateOf(weekTours.joinToString(", ")) }
    val ids = Cloud.tourNumbers(typed)
    var picked by remember {
        mutableStateOf(albums.filter { it.complete && RECEIPT_ALBUM.containsMatchIn(it.name) }.map { it.folder }.toSet())
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Faire ma comptabilité") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (albums.isEmpty()) {
                    Text("Aucune photo en ligne. Partagez d'abord l'album des reçus avec Claude dans la galerie.", fontSize = 13.sp, color = GREY)
                } else {
                    OutlinedTextField(typed, { typed = it }, label = { Text("Tournées de la semaine") }, modifier = Modifier.fillMaxWidth())
                    Text("Un seul rapport pour la semaine. Séparez les numéros par des virgules.", fontSize = 12.5.sp, color = GREY)
                    Spacer(Modifier.height(10.dp))
                    Text("Cochez les albums des reçus et des pompes. Vérifiez que toutes les photos y sont.", fontSize = 13.sp, color = GREY)
                    albums.forEach { a ->
                        val on = a.folder in picked
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = a.complete) { picked = if (on) picked - a.folder else picked + a.folder },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null, enabled = a.complete, modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp))
                            Column(Modifier.padding(start = 6.dp)) {
                                Text(a.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(photoCount(a), fontSize = 12.5.sp, color = if (a.complete) GREY else AMBER)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { ids?.let { n -> onMake(n, albums.map { it.folder }.filter { it in picked }) } },
                enabled = picked.isNotEmpty() && ids != null,
            ) { Text("Faire le rapport") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Fermer") } },
    )
}

/** The expense reports: tap one to open the PDF, or share it. */
@Composable
private fun ReportsDialog(reports: List<Report>, onOpen: (Report, Boolean) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Mes rapports") },
        text = {
            if (reports.isEmpty()) Text("Aucun rapport pour le moment.")
            LazyColumn {
                items(reports) { r ->
                    Row(Modifier.fillMaxWidth().clickable { onOpen(r, false) }, verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name.removeSuffix(".pdf"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                        IconButton(onClick = { onOpen(r, true) }) { Icon(Icons.Default.Share, "Partager", tint = GREEN) }
                    }
                    HorizontalDivider(color = LINE)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fermer") } },
    )
}

private fun photoCount(a: Album): String {
    val n = "${a.uploaded} photo${if (a.uploaded > 1) "s" else ""}"
    return if (a.complete) n else "Envoi en cours : $n pour le moment. Réessayez dans un instant."
}

/** The tours online, newest day first; tap one to open it. */
@Composable
private fun CloudDialog(tours: List<CloudTour>, openId: String?, onOpen: (CloudTour) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tournées en ligne") },
        text = {
            if (tours.isEmpty()) Text("Aucune tournée en ligne pour le moment.")
            LazyColumn {
                items(tours.sortedByDescending { it.first }) { c ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(c) }.padding(vertical = 10.dp)) {
                        Text(c.title + if (c.id == openId) " (ouverte)" else "", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(c.dates, fontSize = 13.sp, color = GREY)
                    }
                    HorizontalDivider(color = LINE)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fermer") } },
    )
}

@Composable
private fun Legend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.5.sp, color = GREY)
    }
}

/** Long-press window: every phone number on the receipt; tap one to call. */
@Composable
private fun PhonesDialog(s: Stop, number: Int, isDone: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(22.dp), color = Color.White, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(if (isDone) GREEN else blockColor(s.block)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (isDone) "✓" else number.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Client ${s.client}", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Color(0xFF15171A))
                        Text(blockLabel(s.block), fontSize = 13.sp, color = GREY)
                    }
                }
                Spacer(Modifier.height(14.dp))
                if (s.phones.isEmpty()) {
                    Text("Aucun numéro sur le bon pour ce client.", color = GREY, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
                }
                s.phones.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFF4F5F3))
                            .clickable {
                                try {
                                    ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + p.number.filter { it.isDigit() })))
                                } catch (e: Exception) {
                                }
                            }
                            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.number, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color(0xFF15171A))
                            p.label?.let { Text(it.replaceFirstChar { c -> c.uppercase() }, fontSize = 12.5.sp, color = GREY) }
                        }
                        Box(Modifier.size(42.dp).clip(CircleShape).background(GREEN), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Phone, "Appeler", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().height(44.dp)) { Text("Fermer") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
/** The client card: stop and client n°, time block, ← →, Livré, TomTom GO and Google Maps. Nothing else. */
@Composable
private fun StopCard(
    s: Stop,
    arrival: Int?,
    number: Int,
    pos: Int,
    count: Int,
    doneAt: Long?,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDone: () -> Unit,
) {
    val ctx = LocalContext.current
    val isDone = doneAt != null
    val shape = RoundedCornerShape(12.dp)
    var phones by remember(s.n) { mutableStateOf(false) }
    if (phones) PhonesDialog(s, number, isDone) { phones = false }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(shape)
            .background(if (isDone) GREEN_SOFT else Color.White)
            .border(1.dp, if (isDone) GREEN else LINE, shape)
            // Long-press the card: the client's phone numbers (the card stays small for the map).
            .combinedClickable(onClick = {}, onLongClick = { phones = true })
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onPrev, enabled = pos > 0, contentPadding = PaddingValues(0.dp), modifier = Modifier.width(40.dp)) {
                Text("←", fontSize = 20.sp)
            }
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(if (isDone) GREEN else blockColor(s.block)),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (isDone) "✓" else number.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Client ${s.client}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (isDone) GREEN else Color(0xFF15171A))
                Text(
                    blockLabel(s.block) + "  ·  ${pos + 1} / $count" +
                        (doneAt?.let { "  ·  livré " + SimpleDateFormat("HH:mm", Locale.CANADA_FRENCH).format(Date(it)) }
                            ?: arrival?.let { "  ·  arrivée ~${clock(it)}" } ?: ""),
                    fontSize = 12.sp, color = GREY, maxLines = 1,
                )
            }
            TextButton(onClick = onNext, enabled = pos < count - 1, contentPadding = PaddingValues(0.dp), modifier = Modifier.width(40.dp)) {
                Text("→", fontSize = 20.sp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = onDone,
                modifier = Modifier.weight(1f).height(40.dp),
                colors = if (isDone) ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = GREY)
                else ButtonDefaults.buttonColors(containerColor = GREEN),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) { Text(if (isDone) "Annuler" else "Livré", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            OutlinedButton(onClick = { Handoff.tomtom(ctx, s) }, modifier = Modifier.weight(1f).height(40.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("TomTom GO", fontSize = 13.sp)
            }
            OutlinedButton(onClick = { Handoff.google(ctx, s) }, modifier = Modifier.weight(1f).height(40.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("Google", fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SettingsScreen(onClose: () -> Unit, onSaved: (String, Truck) -> Unit) {
    val ctx = LocalContext.current
    val t0 = remember { Store.truck(ctx) }
    fun f(d: Double?) = d?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: ""
    var key by remember { mutableStateOf(Store.tomtomKey(ctx)) }
    var github by remember { mutableStateOf(Store.githubKey(ctx)) }
    var height by remember { mutableStateOf(f(t0.height)) }
    var width by remember { mutableStateOf(f(t0.width)) }
    var length by remember { mutableStateOf(f(t0.length)) }
    var weight by remember { mutableStateOf(f(t0.weight)) }
    var axleWeight by remember { mutableStateOf(f(t0.axleWeight)) }
    var axles by remember { mutableStateOf(t0.axles?.toString() ?: "") }
    var maxSpeed by remember { mutableStateOf(t0.maxSpeed?.toString() ?: "") }
    fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text("Réglages", fontWeight = FontWeight.Bold, fontSize = 20.sp)

            Section("Tournées en ligne")
            Text("Collez une seule fois la même clé GitHub que la galerie : les tournées et les corrections arrivent quand vous ouvrez l'app, et « Faire ma tournée » fonctionne.", fontSize = 12.5.sp, color = GREY)
            OutlinedTextField(
                github, { github = it }, label = { Text("Clé GitHub") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )

            Section("Camion (pour le trajet TomTom)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Hauteur (m)", height, Modifier.weight(1f)) { height = it }
                NumField("Largeur (m)", width, Modifier.weight(1f)) { width = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Longueur (m)", length, Modifier.weight(1f)) { length = it }
                NumField("Poids total (kg)", weight, Modifier.weight(1f)) { weight = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Poids par essieu (kg)", axleWeight, Modifier.weight(1f)) { axleWeight = it }
                NumField("Essieux", axles, Modifier.weight(1f)) { axles = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Vitesse max (km/h)", maxSpeed, Modifier.weight(1f)) { maxSpeed = it }
                Spacer(Modifier.weight(1f))
            }

            Section("Clé TomTom")
            Text(
                "Gratuite : developer.tomtom.com > Register, puis Dashboard > Keys, copiez « My first API key ». Sans clé, la carte gratuite est utilisée et le trajet camion n'est pas calculé.",
                fontSize = 12.5.sp, color = GREY,
            )
            OutlinedTextField(
                key, { key = it }, label = { Text("Clé API TomTom") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("Annuler") }
                Button(
                    onClick = {
                        val tr = Truck(num(height), num(width), num(length), num(weight), num(axleWeight), axles.trim().toIntOrNull()?.takeIf { it > 0 }, maxSpeed.trim().toIntOrNull()?.takeIf { it > 0 })
                        Store.setTruck(ctx, tr)
                        Store.setTomtomKey(ctx, key)
                        Store.setGithubKey(ctx, github)
                        onSaved(key.trim(), tr)
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Enregistrer") }
            }
            Spacer(Modifier.height(10.dp))
            Text("Version ${BuildConfig.VERSION_NAME}", fontSize = 12.sp, color = GREY)
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(16.dp))
    HorizontalDivider(color = LINE)
    Spacer(Modifier.height(10.dp))
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun NumField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label, fontSize = 12.sp) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = modifier.padding(bottom = 6.dp),
    )
}
