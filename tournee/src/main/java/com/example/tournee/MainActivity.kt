package com.example.tournee

import android.net.Uri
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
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

private sealed interface ListRow {
    data class Block(val block: String, val stops: List<Stop>) : ListRow
    data class Item(val stop: Stop) : ListRow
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
    var loading by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf<List<String>>(emptyList()) }
    var showPicker by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var tomtomKey by remember { mutableStateOf(Store.tomtomKey(ctx)) }
    var truck by remember { mutableStateOf(Store.truck(ctx)) }
    var route by remember { mutableStateOf<TruckRoute?>(null) }
    var routeMsg by remember { mutableStateOf<String?>(null) }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    val listState = rememberLazyListState()

    fun use(name: String, text: String, t: Tour) {
        Store.saveTour(ctx, name, text)
        tour = t
        tourName = name
        done = Store.done(ctx, t.id)
        day = startDay(t, done)
        selected = null
    }

    fun refresh(manual: Boolean) {
        if (loading) return
        scope.launch {
            loading = true
            try {
                val a = withContext(Dispatchers.IO) { Cloud.access(ctx) }
                if (a == null) {
                    if (manual || tour == null) {
                        status = "Pour recevoir les tournées toutes seules : mettez RoadTrace à jour (il prête son jeton GitHub), ou collez un jeton dans les réglages."
                    }
                    return@launch
                }
                val names = Cloud.list(a)
                remote = names
                val newest = names.firstOrNull()
                if (newest == null) {
                    if (manual) status = "Aucune tournée dans le dépôt pour l'instant."
                    return@launch
                }
                // A tour file that wasn't there before opens by itself; otherwise the current one is refreshed.
                val target = if (newest != Store.newestSeen(ctx) || tourName == null) newest else tourName!!
                val text = Cloud.fetch(a, target)
                val t = withContext(Dispatchers.Default) { TourParser.parse(text) }
                Store.setNewestSeen(ctx, newest)
                val changed = target != tourName
                if (changed || text != Store.tourText(ctx)) use(target, text, t)
                status = when {
                    changed -> "${t.title} chargée."
                    manual -> "À jour."
                    else -> null
                }
            } catch (e: Exception) {
                if (manual || tour == null) status = e.message ?: "Impossible de charger les tournées."
            } finally {
                loading = false
            }
        }
    }

    fun pick(name: String) {
        showPicker = false
        scope.launch {
            loading = true
            try {
                val a = withContext(Dispatchers.IO) { Cloud.access(ctx) } ?: throw CloudError("Pas de jeton GitHub.")
                val text = Cloud.fetch(a, name)
                use(name, text, withContext(Dispatchers.Default) { TourParser.parse(text) })
                status = "${tour?.title} chargée."
            } catch (e: Exception) {
                status = e.message
            } finally {
                loading = false
            }
        }
    }

    // First open: load the newest tour and look for an app update.
    LaunchedEffect(Unit) {
        refresh(manual = false)
        try {
            val u = Updater.check()
            if (u.versionCode > BuildConfig.VERSION_CODE) update = u
        } catch (e: Exception) {
        }
    }

    // A tour file opened from the phone (backup way in).
    LaunchedEffect(imported.value) {
        val uri = imported.value ?: return@LaunchedEffect
        imported.value = null
        try {
            val text = withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } ?: error("Fichier illisible")
            }
            val t = TourParser.parse(text)
            use("fichier:${t.id}", text, t)
            status = "${t.title} chargée depuis le fichier."
        } catch (e: Exception) {
            status = "Ce fichier n'est pas une tournée (${e.message})."
        }
    }

    val t = tour
    val dayStops = remember(t, day) { t?.stops?.filter { it.day == day }.orEmpty() }
    val rows = remember(dayStops) {
        val out = ArrayList<ListRow>()
        // Stops stay in tour order; a block header starts each run of the same block.
        var last: String? = null
        val byBlock = dayStops.groupBy { it.block }
        for (s in dayStops) {
            if (s.block != last) {
                last = s.block
                out.add(ListRow.Block(s.block, byBlock[s.block].orEmpty()))
            }
            out.add(ListRow.Item(s))
        }
        out
    }

    LaunchedEffect(tomtomKey) { holder.setTomtomKey(tomtomKey) }
    LaunchedEffect(dayStops, done, route) {
        holder.show(
            dayStops.filter { it.hasPlace }.map {
                MapPin(it.n, it.lat!!, it.lon!!, (if (it.n in done) GREEN else blockColor(it.block)).argb(), it.approx)
            },
            route?.legs,
        )
    }
    LaunchedEffect(t?.id, day) {
        holder.fit(dayStops.filter { it.hasPlace }.map { MapPin(it.n, it.lat!!, it.lon!!, 0, false) })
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
        } catch (e: Exception) {
            e.message ?: "Trajet camion indisponible."
        }
    }

    holder.onPinTapped = { n ->
        selected = n
        val i = rows.indexOfFirst { it is ListRow.Item && it.stop.n == n }
        if (i >= 0) scope.launch { listState.animateScrollToItem(i) }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Header: tour, progress, refresh, menu.
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t?.title ?: "Tournée", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    if (t != null) {
                        val nd = t.stops.count { it.n in done }
                        Text("${t.dates} · $nd / ${t.stops.size} livrées", fontSize = 12.sp, color = GREY)
                    }
                }
                IconButton(onClick = { refresh(manual = true) }) { Icon(Icons.Default.Refresh, "Actualiser") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Autres tournées") }, onClick = { menu = false; showPicker = true; refresh(manual = true) })
                        DropdownMenuItem(
                            text = { Text("Ouvrir un fichier") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                            onClick = { menu = false; onOpenFile() },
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
            } else if (loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp))
            }

            update?.let { u ->
                Banner("Nouvelle version ${u.versionName} disponible.", "Installer") {
                    update = null
                    scope.launch {
                        status = "Téléchargement de la mise à jour…"
                        status = try {
                            val f = Updater.download(ctx, u) {}
                            if (Updater.install(ctx, f)) null else "Impossible d'ouvrir l'installateur."
                        } catch (e: Exception) {
                            "Mise à jour impossible : ${e.message}"
                        }
                    }
                }
            }
            status?.let { Banner(it, "OK") { status = null } }

            if (t == null) {
                EmptyState(loading, onOpenFile) { showSettings = true }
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
                            .clickable { day = d.key; selected = null }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(d.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else Color(0xFF15171A))
                        Text("${ds.count { it.n in done }} / ${ds.size}", fontSize = 11.sp, color = if (on) Color(0xFFCCCCCC) else GREY)
                    }
                }
            }

            // Map.
            Box(Modifier.fillMaxWidth().weight(0.42f).padding(horizontal = 10.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, LINE, RoundedCornerShape(14.dp))) {
                AndroidView(factory = { holder.map }, modifier = Modifier.fillMaxSize())
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Legend(BLUE, "8–13")
                Legend(ORANGE, "13–17")
                Legend(PURPLE, "17–21")
                Legend(GREEN, "Livré")
            }
            routeMsg?.let { Text(it, fontSize = 11.5.sp, color = GREY, modifier = Modifier.padding(horizontal = 14.dp)) }

            // Stops of the day.
            LazyColumn(
                Modifier.fillMaxWidth().weight(0.58f),
                state = listState,
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                items(rows, key = { r -> if (r is ListRow.Item) "s${r.stop.n}" else "b${(r as ListRow.Block).block}${r.stops.first().n}" }) { r ->
                    when (r) {
                        is ListRow.Block -> BlockHeader(r, done)
                        is ListRow.Item -> StopCard(
                            r.stop,
                            doneAt = done[r.stop.n],
                            selected = selected == r.stop.n,
                            onShow = {
                                selected = r.stop.n
                                if (r.stop.hasPlace) holder.flyTo(r.stop.lat!!, r.stop.lon!!)
                            },
                            onDone = {
                                done = Store.setDone(ctx, t.id, r.stop.n, if (r.stop.n in done) null else System.currentTimeMillis())
                            },
                        )
                    }
                }
            }
            }
        }
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("Tournées") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (remote.isEmpty()) Text(if (loading) "Chargement…" else "Aucune tournée trouvée dans le dépôt.", color = GREY)
                    remote.forEach { name ->
                        val label = name.removeSuffix(".json").split("_").let { p -> if (p.size == 2) "Tournée ${p[1]} · ${p[0]}" else name }
                        TextButton(onClick = { pick(name) }, modifier = Modifier.fillMaxWidth()) {
                            Text(label + if (name == tourName) "  (ouverte)" else "", modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPicker = false }) { Text("Fermer") } },
        )
    }

    if (showSettings) {
        SettingsScreen(
            onClose = { showSettings = false },
            onSaved = { key, tr ->
                tomtomKey = key
                truck = tr
                showSettings = false
                refresh(manual = false)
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
private fun EmptyState(loading: Boolean, onOpenFile: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (loading) "Chargement de la tournée…" else "Aucune tournée chargée", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Les tournées arrivent toutes seules depuis votre dépôt privé. Il faut RoadTrace à jour sur ce téléphone, ou un jeton GitHub dans les réglages.",
            color = GREY, fontSize = 14.sp,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onSettings) { Text("Réglages") }
        TextButton(onClick = onOpenFile) { Text("Ouvrir un fichier de tournée") }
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

@Composable
private fun BlockHeader(b: ListRow.Block, done: Map<Int, Long>) {
    val ctx = LocalContext.current
    val left = b.stops.filter { it.n !in done }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(blockColor(b.block)))
        Spacer(Modifier.width(6.dp))
        Text(blockLabel(b.block), fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (left.isEmpty()) {
            Text("Bloc terminé", fontSize = 12.5.sp, color = GREEN, fontWeight = FontWeight.SemiBold)
        } else {
            TextButton(onClick = { Handoff.googleBlock(ctx, left) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("Itinéraire du bloc · ${left.size} arrêt${if (left.size > 1) "s" else ""}", fontSize = 12.5.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StopCard(s: Stop, doneAt: Long?, selected: Boolean, onShow: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val isDone = doneAt != null
    val shape = RoundedCornerShape(13.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (isDone) GREEN_SOFT else Color.White)
            .border(if (selected) 2.dp else 1.dp, if (isDone) GREEN else if (selected) Color(0xFF15171A) else LINE, shape)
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
                Text(s.street, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(s.city.orEmpty() + if (s.approx) " · position approximative" else "", fontSize = 13.sp, color = GREY)
                Text("Toucher : voir sur la carte · appui long : copier", fontSize = 11.sp, color = Color(0xFF1557B0))
            } else {
                Text("Adresse non disponible" + (s.city?.let { " · $it" } ?: ""), fontSize = 14.sp, color = AMBER)
            }
        }
        s.note?.let {
            Text(
                "Consignes  $it", fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF6F7F4)).padding(8.dp),
            )
        }
        s.check?.let { c ->
            c.split(" | ").forEach { w ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(AMBER_SOFT).padding(8.dp),
                ) {
                    Icon(Icons.Default.Warning, null, tint = AMBER, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(w, fontSize = 12.5.sp, color = AMBER)
                }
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
    var token by remember { mutableStateOf(Store.token(ctx)) }
    var height by remember { mutableStateOf(f(t0.height)) }
    var width by remember { mutableStateOf(f(t0.width)) }
    var length by remember { mutableStateOf(f(t0.length)) }
    var weight by remember { mutableStateOf(f(t0.weight)) }
    var axleWeight by remember { mutableStateOf(f(t0.axleWeight)) }
    var axles by remember { mutableStateOf(t0.axles?.toString() ?: "") }
    val access = remember { Cloud.access(ctx) }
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

            Section("Tournées (dépôt GitHub privé)")
            Text(
                when {
                    token.isNotBlank() -> "Jeton collé ci-dessous."
                    access?.fromRoadTrace == true -> "Jeton prêté par RoadTrace : rien à faire."
                    else -> "RoadTrace n'a pas prêté de jeton (pas installé, pas à jour, ou pas de jeton dedans). Collez un jeton GitHub qui peut lire Claude-apps."
                },
                fontSize = 12.5.sp, color = GREY,
            )
            OutlinedTextField(
                token, { token = it }, label = { Text("Jeton GitHub (facultatif)") }, singleLine = true,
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
                        Store.setToken(ctx, token)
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
