package com.example.tournee

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
                App(holder, imported) { openFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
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

    override fun onStart() { super.onStart(); holder.onStart() }
    override fun onResume() { super.onResume(); holder.onResume() }
    override fun onPause() { holder.onPause(); super.onPause() }
    override fun onStop() { holder.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); holder.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); holder.onSaveInstanceState(outState) }
    override fun onDestroy() { holder.onDestroy(); super.onDestroy() }
}

private fun loadSaved(ctx: android.content.Context): Tour? =
    Store.tourText(ctx)?.let { try { TourParser.parse(it) } catch (e: Exception) { null } }

/** Today's day if the tour has it, else the first day with something left to deliver. */
private fun startDay(t: Tour, done: Map<Int, Long>): String {
    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    if (t.days.any { it.key == today }) return today
    return t.days.firstOrNull { d -> t.stops.any { it.day == d.key && it.n !in done } }?.key ?: t.days.firstOrNull()?.key ?: ""
}

@Composable
fun App(holder: MapHolder, imported: MutableState<Uri?>, onOpenFile: () -> Unit) {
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

    fun use(name: String, text: String, t: Tour) {
        Store.saveTour(ctx, name, text)
        tour = t
        tourName = name
        done = Store.done(ctx, t.id)
        day = startDay(t, done)
        cur = null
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
    fun go(s: Stop) {
        cur = s.n
        if (s.hasPlace) holder.panTo(s.lat!!, s.lon!!)
    }

    LaunchedEffect(dayStops, done, route, current?.n) {
        holder.show(
            dayStops.filter { it.hasPlace }.map {
                MapPin(it.n, it.lat!!, it.lon!!, (if (it.n in done) GREEN else blockColor(it.block)).argb(), it.approx, it.n == current?.n)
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
            "Trajet camion : ${r.meters / 1000} km · ${if (h > 0) "$h h " else ""}$min min de route" +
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
                            text = { Text("Ouvrir une tournée") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                            onClick = { menu = false; onOpenFile() },
                        )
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
            status?.let { Banner(it, "OK") { status = null } }

            if (t == null) {
                EmptyState(onOpenFile)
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

            // One client at a time: the card, then previous / next.
            if (current == null) {
                Text("Aucun arrêt ce jour-là.", color = GREY, modifier = Modifier.padding(14.dp))
            } else {
                StopCard(
                    current,
                    doneAt = done[current.n],
                    onShow = { if (current.hasPlace) holder.flyTo(current.lat!!, current.lon!!) },
                    onDone = {
                        done = Store.setDone(ctx, t.id, current.n, if (current.n in done) null else System.currentTimeMillis())
                    },
                )
                val blockLeft = dayStops.filter { it.block == current.block && it.n !in done }
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { dayStops.getOrNull(pos - 1)?.let { go(it) } },
                        enabled = pos > 0,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) { Text("←", fontSize = 18.sp) }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${pos + 1} / ${dayStops.size}", fontSize = 13.sp, color = GREY)
                        if (blockLeft.isNotEmpty()) {
                            TextButton(onClick = { Handoff.googleBlock(ctx, blockLeft) }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                                Text("Itinéraire du bloc · ${blockLeft.size}", fontSize = 12.5.sp)
                            }
                        } else {
                            Text("Bloc terminé", fontSize = 12.5.sp, color = GREEN, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    OutlinedButton(
                        onClick = { dayStops.getOrNull(pos + 1)?.let { go(it) } },
                        enabled = pos < dayStops.size - 1,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) { Text("→", fontSize = 18.sp) }
                }
            }

            // The day's map underneath, filling the rest of the screen.
            Box(
                Modifier.fillMaxWidth().weight(1f).padding(start = 10.dp, end = 10.dp, top = 6.dp)
                    .clip(RoundedCornerShape(14.dp)).border(1.dp, LINE, RoundedCornerShape(14.dp)),
            ) {
                AndroidView(factory = { holder.map }, modifier = Modifier.fillMaxSize())
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Legend(BLUE, "8–13")
                Legend(ORANGE, "13–17")
                Legend(PURPLE, "17–21")
                Legend(GREEN, "Livré")
            }
            routeMsg?.let {
                Text(it, fontSize = 11.sp, color = GREY, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 4.dp))
            }
            }
        }
    }

    if (showSettings) {
        SettingsScreen(
            onClose = { showSettings = false },
            onSaved = { key, tr ->
                tomtomKey = key
                truck = tr
                showSettings = false
            },
        )
    }
}

@Composable
private fun Banner(text: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp).clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF15171A)).padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        TextButton(onClick = onAction) { Text(action, color = Color(0xFF9FDCB5)) }
    }
}

@Composable
private fun EmptyState(onOpenFile: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Aucune tournée ouverte", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Touchez le fichier de tournée reçu (par exemple tournee-36141.json) et choisissez Tournée, ou ouvrez-le ici.",
            color = GREY, fontSize = 14.sp,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onOpenFile) { Text("Ouvrir une tournée") }
    }
}

@Composable
private fun Legend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.5.sp, color = GREY)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StopCard(s: Stop, doneAt: Long?, onShow: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val isDone = doneAt != null
    val shape = RoundedCornerShape(13.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(shape)
            .background(if (isDone) GREEN_SOFT else Color.White)
            .border(1.dp, if (isDone) GREEN else LINE, shape)
            .padding(11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(if (isDone) GREEN else blockColor(s.block)),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (isDone) "✓" else s.n.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Client ${s.client}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (isDone) GREEN else Color(0xFF15171A))
                val qty = listOfNotNull(s.s?.let { "S $it" }, s.e?.let { "E $it" }).joinToString(" · ")
                Text(
                    "Arrêt ${s.n} · ${blockLabel(s.block)}" + (if (qty.isNotEmpty()) " · $qty" else "") +
                        (doneAt?.let { " · livré à " + SimpleDateFormat("HH:mm", Locale.CANADA_FRENCH).format(Date(it)) } ?: ""),
                    fontSize = 12.5.sp, color = GREY,
                )
            }
        }
        // Address: tap shows it on the map, long-press copies it.
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp))
                .background(Color(0xFFFAFBF9)).border(1.dp, LINE, RoundedCornerShape(10.dp))
                .combinedClickable(onClick = onShow, onLongClick = { Handoff.copy(ctx, s.fullAddress) })
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            if (s.street != null) {
                Text(s.street, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    s.city.orEmpty() + (if (s.approx) " · position approximative" else "") + "  ·  appui long : copier",
                    fontSize = 12.sp, color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text("Adresse non disponible" + (s.city?.let { " · $it" } ?: ""), fontSize = 14.sp, color = AMBER)
            }
        }
        s.note?.let {
            Text(
                "Consignes  $it", fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF6F7F4)).padding(8.dp),
            )
        }
        s.check?.let { c ->
            // Things to check: short by default so the map stays on screen; tap to read it all.
            var open by remember(s.n) { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(AMBER_SOFT)
                    .clickable { open = !open }.padding(8.dp),
            ) {
                Icon(Icons.Default.Warning, null, tint = AMBER, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    c.split(" | ").joinToString("\n"), fontSize = 12.5.sp, color = AMBER,
                    maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = onDone,
                modifier = Modifier.weight(1.2f),
                colors = if (isDone) ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = GREY)
                else ButtonDefaults.buttonColors(containerColor = GREEN),
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) { Text(if (isDone) "Annuler" else "Livré", fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = { Handoff.tomtom(ctx, s) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("TomTom", fontSize = 13.sp)
            }
            OutlinedButton(onClick = { Handoff.google(ctx, s) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) {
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
    var height by remember { mutableStateOf(f(t0.height)) }
    var width by remember { mutableStateOf(f(t0.width)) }
    var length by remember { mutableStateOf(f(t0.length)) }
    var weight by remember { mutableStateOf(f(t0.weight)) }
    var axleWeight by remember { mutableStateOf(f(t0.axleWeight)) }
    var axles by remember { mutableStateOf(t0.axles?.toString() ?: "") }
    fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text("Réglages", fontWeight = FontWeight.Bold, fontSize = 20.sp)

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
                        val tr = Truck(num(height), num(width), num(length), num(weight), num(axleWeight), axles.trim().toIntOrNull()?.takeIf { it > 0 })
                        Store.setTruck(ctx, tr)
                        Store.setTomtomKey(ctx, key)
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
