package com.example.tournee

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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
val AMBER = Color(0xFF8A5A00)
val GREY = Color(0xFF5C6168)
val LINE = Color(0xFFE3E5E1)

fun blockColor(block: String): Color = when (block) {
    "8-13" -> BLUE
    "13-17" -> ORANGE
    "17-21" -> PURPLE
    else -> GREY
}

class MainActivity : ComponentActivity() {
    private lateinit var holder: MapHolder
    private val imported = mutableStateOf<Uri?>(null)
    /** Goes up each time the app comes to the front, to look for new tours. */
    private val opened = mutableIntStateOf(0)
    /** On screen: the clock and the live traffic only run then. */
    private val visible = mutableStateOf(false)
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
                    background = Color.White,
                    surface = Color.White,
                ),
                typography = overpassTypography(),
            ) {
                App(holder, imported, opened.intValue, visible.value) { openFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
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

    override fun onStart() { super.onStart(); holder.onStart(); opened.intValue++; visible.value = true }
    override fun onResume() { super.onResume(); holder.onResume() }
    override fun onPause() { holder.onPause(); super.onPause() }
    override fun onStop() { visible.value = false; holder.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); holder.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); holder.onSaveInstanceState(outState) }
    override fun onDestroy() { holder.onDestroy(); super.onDestroy() }
}

/** Overpass, made from the lettering of road signs: big, wide figures that read well at arm's length. */
@OptIn(ExperimentalTextApi::class)
private val OVERPASS = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map {
        Font(R.font.overpass, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

private fun overpassTypography(): Typography = Typography().run {
    // The font is already wide: Material's extra space between letters only makes the lines longer.
    copy(
        headlineSmall = headlineSmall.copy(fontFamily = OVERPASS, letterSpacing = 0.sp),
        titleLarge = titleLarge.copy(fontFamily = OVERPASS, letterSpacing = 0.sp),
        titleMedium = titleMedium.copy(fontFamily = OVERPASS, letterSpacing = 0.sp),
        bodyLarge = bodyLarge.copy(fontFamily = OVERPASS, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(fontFamily = OVERPASS, letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(fontFamily = OVERPASS, letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(fontFamily = OVERPASS, letterSpacing = 0.sp),
    )
}

private fun loadSaved(ctx: android.content.Context): Tour? =
    Store.tourText(ctx)?.let { try { TourParser.parse(it) } catch (e: Exception) { null } }

/** After this long without an answer, stop waiting for a requested tour. */
private const val REQUEST_LIMIT_MS = 60 * 60 * 1000L

private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

/** How often the traffic is asked again while the app is on screen. */
private const val TRAFFIC_EVERY_MS = 5 * 60 * 1000L

/** Today's day if the tour has it, else the first day with something left to deliver. */
private fun startDay(t: Tour, done: Map<Int, Long>): String {
    val today = today()
    if (t.days.any { it.key == today }) return today
    return t.days.firstOrNull { d -> t.stops.any { it.day == d.key && it.n !in done } }?.key ?: t.days.firstOrNull()?.key ?: ""
}

@Composable
fun App(holder: MapHolder, imported: MutableState<Uri?>, opened: Int, visible: Boolean, onOpenFile: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var tour by remember { mutableStateOf(loadSaved(ctx)) }
    var tourName by remember { mutableStateOf(Store.tourName(ctx)) }
    var done by remember { mutableStateOf(tour?.let { Store.done(ctx, it.id) } ?: emptyMap()) }
    var day by remember { mutableStateOf(tour?.let { startDay(it, done) } ?: "") }
    var status by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // The date [day] was chosen on. The app can stay in memory for days, so a new date chooses again.
    var chosenOn by remember { mutableStateOf(today()) }
    // The stop shown in the card (stop n°); null = first stop of the day not yet delivered.
    var cur by remember { mutableStateOf<Int?>(null) }
    var tomtomKey by remember { mutableStateOf(Store.tomtomKey(ctx)) }
    var truck by remember { mutableStateOf(Store.truck(ctx)) }
    var route by remember { mutableStateOf<TruckRoute?>(null) }
    var lastDoneTap by remember { mutableLongStateOf(0L) }
    // The day's map, opened with the Carte button; the list otherwise.
    var showMap by rememberSaveable { mutableStateOf(false) }
    /** The time blocks closed by a tap on their title: "tour day block". */
    var closed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // The real time, kept going while the app is on screen.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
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
    var deleteTour by remember { mutableStateOf<CloudTour?>(null) }
    var deleteReport by remember { mutableStateOf<Report?>(null) }
    // The people at work, opened with the phone icon.
    var contacts by remember { mutableStateOf(parseContacts(Store.contacts(ctx))) }
    var showContacts by remember { mutableStateOf(false) }

    LaunchedEffect(opened) {
        val now = today()
        if (now != chosenOn) {
            chosenOn = now
            tour?.let { day = startDay(it, done); cur = null }
        }
    }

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

    /** Deletes a tour online, then shows the list again without it. */
    fun deleteOnline(c: CloudTour) {
        val left = cloudList?.minus(c)
        cloudList = null
        online("Suppression…") {
            Cloud.delete(githubKey, c)
            if (offer?.id == c.id) offer = null
            status = "${c.title} supprimée."
            cloudList = left
        }
    }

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

    /** Deletes a report online, then shows the list again without it. */
    fun deleteOnline(r: Report) {
        val left = reports?.minus(r)
        reports = null
        online("Suppression…") {
            Cloud.delete(githubKey, r, File(ctx.cacheDir, "rapports"))
            status = "Rapport supprimé."
            reports = left
        }
    }

    suspend fun loadContacts() {
        val text = Cloud.contacts(githubKey)
        Store.setContacts(ctx, text)
        contacts = parseContacts(text)
    }

    /** The phone icon: at once with the contacts already on the phone, else downloads them first. */
    fun openContacts() {
        if (contacts.isNotEmpty()) showContacts = true
        else online("Recherche des contacts…") { loadContacts(); showContacts = true }
    }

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
                loadContacts()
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
    LaunchedEffect(visible) {
        while (visible) {
            nowMs = System.currentTimeMillis()
            delay(15_000)
        }
    }
    // Minutes after midnight when the day on screen is today, else null: only today follows the real time.
    val now = minutesOfDay(nowMs, day)
    val isToday = now != null
    var live by remember(dayStops, tomtomKey, truck) { mutableStateOf<LiveRoute?>(null) }
    var liveFailed by remember(dayStops, tomtomKey, truck) { mutableStateOf(false) }
    // Estimated arrivals: the real time, the drives (live traffic when there is some) and 16 min per client.
    val legs = remember(dayStops, route, live) {
        legTimes(dayStops.filter { it.hasPlace }, route?.legSeconds.orEmpty()) +
            (live?.let { legTimes(it.stops, it.route.legSeconds) } ?: emptyMap())
    }
    val arr = remember(dayStops, done, legs, now) { arrivals(dayStops, done, legs, now) }
    // Numbers on the map and the card restart at 1 in each time block.
    val inBlock = remember(dayStops) {
        dayStops.groupBy { it.block }.values.flatMap { ss -> ss.mapIndexed { i, s -> s.n to i + 1 } }.toMap()
    }
    val blocks = remember(dayStops, arr) { blockTimes(dayStops, arr) }

    LaunchedEffect(dayStops, done, route, live, current?.n) {
        holder.show(
            dayStops.filter { it.hasPlace }.map {
                MapPin(
                    it.n, it.lat!!, it.lon!!, (if (it.n in done) GREEN else blockColor(it.block)).toArgb(), it.approx,
                    it.n == current?.n, (inBlock[it.n] ?: it.n).toString(),
                )
            },
            routeLines(dayStops, done, route, live),
        )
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

    // Today: the drives still to do, with the traffic of this moment. Asked when the app opens, after each
    // Livré and every 5 minutes while it's on screen. Without network the last known times stay.
    LaunchedEffect(visible, isToday, dayStops, done, tomtomKey, truck) {
        if (!visible || !isToday || tomtomKey.isBlank()) return@LaunchedEffect
        val left = liveStops(dayStops, done)
        if (left.size < 2 || dayStops.all { it.n in done }) return@LaunchedEffect
        while (true) {
            try {
                val r = Routing.truckRoute(tomtomKey, truck, left.map { doubleArrayOf(it.lat!!, it.lon!!) }, live = true)
                minutesOfDay(System.currentTimeMillis(), day)?.let { live = LiveRoute(left, r, it) }
                liveFailed = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                liveFailed = true
            }
            delay(TRAFFIC_EVERY_MS)
        }
    }
    // Only said when the arrival times are missing something.
    val timesMsg = when {
        dayStops.isEmpty() || dayStops.all { it.n in done } -> null
        tomtomKey.isBlank() -> "Pour les heures d'arrivée, ajoutez la clé TomTom dans les réglages."
        isToday && liveFailed -> live?.let { "TomTom ne répond pas. Trafic de ${clock(it.at)}." } ?: "TomTom ne répond pas. Heures sans le trafic."
        route == null && live == null -> routeMsg
        else -> null
    }

    // A pin leads to its client in the list.
    holder.onPinTapped = { n ->
        // A client picked on the map must show, even in a closed block.
        dayStops.firstOrNull { it.n == n }?.let { closed = closed - "${t?.id} $day ${it.block}" }
        cur = n
        showMap = false
    }
    BackHandler(enabled = showMap && t != null) { cur = null; showMap = false }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (!showMap || t == null) {
            // Header: the day, the tour, how many are delivered, and the menu.
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val single = t?.days?.singleOrNull()
                    Text(single?.label ?: t?.title ?: "Tournée", fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp, color = INK)
                    if (t != null) {
                        val nd = t.stops.count { it.n in done }
                        val count = "$nd livré${if (nd > 1) "s" else ""} sur ${t.stops.size}"
                        val km = route?.let { ", ${it.meters / 1000} km" }.orEmpty()
                        Text((if (single != null) "${t.title}, $count" else count) + km, fontSize = 15.sp, lineHeight = 19.sp, color = MUTED)
                    }
                }
                IconButton(onClick = { openContacts() }) { Icon(Icons.Default.Phone, "Contacts") }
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

            // The days, when the tour has several.
            if (t.days.size > 1 && !showMap) Row(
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

            val view = DayView(dayStops, done, inBlock, arr, blocks)
            if (!showMap) timesMsg?.let { Text(it, fontSize = 13.sp, lineHeight = 16.sp, color = MUTED, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) }

            // The map stays loaded under the list, so Carte opens it at once.
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                AndroidView(
                    // The same map comes back after a tour was removed: take it out of its old place first.
                    factory = { holder.map.also { m -> (m.parent as? ViewGroup)?.removeView(m) } },
                    modifier = Modifier.fillMaxSize(),
                )
                if (!showMap) Surface(Modifier.fillMaxSize(), color = Color.White) {
                    if (dayStops.isEmpty()) Text("Aucun arrêt ce jour-là.", color = MUTED, modifier = Modifier.padding(16.dp))
                    else ClientList(
                        view, "${t.id} $day", current,
                        closed = dayStops.map { it.block }.filter { "${t.id} $day $it" in closed }.toSet(),
                        onBlock = { b -> "${t.id} $day $b".let { closed = if (it in closed) closed - it else closed + it } },
                        onDone = tap@{ s ->
                            // Annuler takes the place of Livré: a double tap must not undo it at once.
                            if (System.currentTimeMillis() - lastDoneTap < 800) return@tap
                            lastDoneTap = System.currentTimeMillis()
                            done = Store.setDone(ctx, t.id, s.n, if (s.n in done) null else System.currentTimeMillis())
                            nowMs = System.currentTimeMillis()
                            cur = null
                        },
                        onTomtom = { Handoff.tomtom(ctx, it) },
                        onGoogle = { Handoff.google(ctx, it) },
                        onCall = { Handoff.call(ctx, it) },
                        onCopy = { Handoff.copy(ctx, it.fullAddress) },
                    )
                } else ListButton(Modifier.padding(12.dp)) { cur = null; showMap = false }
            }
            // The whole day, each time the map opens.
            LaunchedEffect(t.id, day, showMap) {
                holder.fit(dayStops.filter { it.hasPlace }.map { MapPin(it.n, it.lat!!, it.lon!!, 0, false, false) })
            }
            if (!showMap) MapBar { cur = null; showMap = true }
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
    if (showContacts) ContactsDialog(
        contacts,
        onCall = { showContacts = false; Handoff.call(ctx, it.number) },
        onText = { showContacts = false; Handoff.text(ctx, it.number) },
    ) { showContacts = false }
    albums?.let { l -> AlbumsDialog(l, onPick = { requestTour(it) }) { albums = null } }
    receiptAlbums?.let { l -> ReportDialog(l, weekTours, onMake = { ids, folders -> requestReport(ids, folders) }) { receiptAlbums = null } }
    reports?.let { l -> ReportsDialog(l, onOpen = { r, share -> openReport(r, share) }, onDelete = { deleteReport = it }) { reports = null } }
    cloudList?.let { l -> CloudDialog(l, tour?.id, onOpen = { openCloudNow(it) }, onDelete = { deleteTour = it }) { cloudList = null } }
    deleteTour?.let { c ->
        val open = if (c.id == tour?.id) " Elle reste ouverte sur ce téléphone jusqu'à ce que vous la retiriez." else ""
        ConfirmDelete("Supprimer ${c.title} ?", "Elle sera supprimée en ligne, pour tous vos appareils.$open", { deleteOnline(c) }) { deleteTour = null }
    }
    deleteReport?.let { r ->
        ConfirmDelete("Supprimer ce rapport ?", "${r.name}\n\nIl sera supprimé en ligne. Vos photos de reçus restent.", { deleteOnline(r) }) { deleteReport = null }
    }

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

/** Asks before deleting something online. */
@Composable
private fun ConfirmDelete(title: String, text: String, onDelete: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onClose(); onDelete() }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } },
    )
}

/** The expense reports: tap one to open the PDF, share it, or delete it online. */
@Composable
private fun ReportsDialog(reports: List<Report>, onOpen: (Report, Boolean) -> Unit, onDelete: (Report) -> Unit, onClose: () -> Unit) {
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
                        IconButton(onClick = { onDelete(r) }) { Icon(Icons.Default.Delete, "Supprimer", tint = GREY) }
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

/** The tours online, newest day first; tap one to open it, or delete it online. */
@Composable
private fun CloudDialog(tours: List<CloudTour>, openId: String?, onOpen: (CloudTour) -> Unit, onDelete: (CloudTour) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tournées en ligne") },
        text = {
            if (tours.isEmpty()) Text("Aucune tournée en ligne pour le moment.")
            LazyColumn {
                items(tours.sortedByDescending { it.first }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { onOpen(c) }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(c.title + if (c.id == openId) " (ouverte)" else "", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Text(c.dates, fontSize = 13.sp, color = GREY)
                        }
                        IconButton(onClick = { onDelete(c) }) { Icon(Icons.Default.Delete, "Supprimer", tint = GREY) }
                    }
                    HorizontalDivider(color = LINE)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fermer") } },
    )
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
    BackHandler(onBack = onClose)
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
