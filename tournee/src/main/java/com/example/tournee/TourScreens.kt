package com.example.tournee

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val INK = Color(0xFF10212B)
val MUTED = Color(0xFF4C5C64)
val RULE = Color(0xFFC5CED2)
private val YELLOW = Color(0xFFFFE08A)
private val YELLOW_INK = Color(0xFF3A2A00)
private val DONE_BG = Color(0xFFDDEFE3)
private val DONE_INK = Color(0xFF0F4A28)
private val LATE = Color(0xFFB3261E)

/** Under this many minutes left in the block, the margin turns amber. */
private const val TIGHT_MIN = 30

/** Text on a block's colour: white is hard to read on the orange. */
private fun onBlock(block: String): Color = if (block == "13-17") Color(0xFF1B1200) else Color.White

private fun blockTint(block: String): Color = when (block) {
    "8-13" -> Color(0xFFD6E6FB)
    "13-17" -> Color(0xFFFDE3C6)
    else -> Color(0xFFECDCF3)
}

/** What the list and the map need to know about the day on screen. */
data class DayView(
    val stops: List<Stop>,
    val done: Map<Int, Long>,
    /** Stop n° -> number shown: 1, 2, 3… within its block. */
    val number: Map<Int, Int>,
    /** Stop n° -> estimated arrival, minutes after midnight. */
    val arrivals: Map<Int, Int>,
    /** Block -> first arrival and end of the last delivery. */
    val blocks: Map<String, Pair<Int, Int>>,
    /** Minutes after midnight, or null when the day on screen isn't today. */
    val now: Int?,
    /** The next client: the first one not delivered. */
    val next: Stop?,
)

private const val DAY_START = 8 * 60
private const val DAY_END = 21 * 60

/** The day from 8 h to 21 h: the three blocks, one mark per stop (green once delivered) and the time it is. */
@Composable
fun DayStrip(v: DayView, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val family = androidx.compose.material3.LocalTextStyle.current.fontFamily
    // Stops with no arrival time yet are spread over their block.
    val at = remember(v.stops, v.arrivals) {
        v.stops.groupBy { it.block }.flatMap { (b, ss) ->
            val from = blockStart(b)
            val long = (margin(b, from) ?: 60).coerceAtLeast(1)
            ss.mapIndexed { i, s -> s to (v.arrivals[s.n] ?: (from + long * (2 * i + 1) / (2 * ss.size))) }
        }
    }
    Canvas(modifier.fillMaxWidth().height(62.dp).padding(horizontal = 16.dp)) {
        fun x(min: Int) = size.width * (min.coerceIn(DAY_START, DAY_END) - DAY_START) / (DAY_END - DAY_START)
        val top = 20.dp.toPx()
        for (b in listOf("8-13", "13-17", "17-21")) {
            val from = x(blockStart(b))
            val to = x(blockStart(b) + (margin(b, blockStart(b)) ?: 0))
            drawRoundRect(blockTint(b), Offset(from, top), Size(to - from - 2.dp.toPx(), 22.dp.toPx()), CornerRadius(3.dp.toPx()))
        }
        fun mark(min: Int, color: Color, w: Float, h: Float) {
            val left = (x(min) - w / 2).coerceIn(0f, size.width - w)
            drawRoundRect(color, Offset(left, top + 11.dp.toPx() - h / 2), Size(w, h), CornerRadius(2.dp.toPx()))
        }
        for ((s, min) in at) if (s.n != v.next?.n) {
            mark(min, if (s.n in v.done) GREEN else blockColor(s.block), 7.dp.toPx(), 14.dp.toPx())
        }
        at.firstOrNull { it.first.n == v.next?.n }?.let { mark(it.second, INK, 11.dp.toPx(), 30.dp.toPx()) }
        fun label(text: String, center: Float, y: Float, color: Color, weight: FontWeight) {
            val t = measurer.measure(text, TextStyle(color = color, fontSize = 13.sp, fontWeight = weight, fontFamily = family), softWrap = false, maxLines = 1)
            drawText(t, topLeft = Offset((center - t.size.width / 2).coerceIn(0f, (size.width - t.size.width).coerceAtLeast(0f)), y))
        }
        for (h in listOf(8, 13, 17, 21)) label("$h h", x(h * 60), 45.dp.toPx(), MUTED, FontWeight.Normal)
        v.now?.let {
            drawLine(INK, Offset(x(it), top - 4.dp.toPx()), Offset(x(it), top + 26.dp.toPx()), 2.dp.toPx())
            label(clock(it), x(it), 0f, INK, FontWeight.Bold)
        }
    }
}

private sealed interface Item {
    data class Head(val block: String, val closed: Boolean) : Item
    data class Client(val stop: Stop) : Item
}

/** Every client of the day with all the info on the papers, grouped by time block. Delivered ones take one line. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClientList(
    v: DayView,
    dayKey: String,
    modifier: Modifier = Modifier,
    onDone: (Stop) -> Unit,
    onTomtom: (Stop) -> Unit,
    onGoogle: (Stop) -> Unit,
    onCall: (String) -> Unit,
    onCopy: (Stop) -> Unit,
) {
    // Opened again by a tap: finished blocks and delivered clients.
    var openBlocks by remember(dayKey) { mutableStateOf(emptySet<String>()) }
    var openStops by remember(dayKey) { mutableStateOf(emptySet<Int>()) }
    val groups = remember(v.stops) { v.stops.groupBy { it.block } }
    val finished = groups.filterValues { ss -> ss.all { it.n in v.done } }.keys
    val items = groups.flatMap { (b, ss) ->
        val closed = b in finished && b !in openBlocks
        listOf(Item.Head(b, closed)) + if (closed) emptyList() else ss.map { Item.Client(it) }
    }

    val list = rememberLazyListState()
    val header = with(LocalDensity.current) { HEAD.roundToPx() }
    // Starts at the next client, under its block's title.
    LaunchedEffect(dayKey) {
        val i = items.indexOfFirst { it is Item.Client && it.stop.n == v.next?.n }
        if (i > 1) list.scrollToItem(i, -header)
    }

    LazyColumn(modifier.fillMaxWidth(), state = list) {
        items.forEach { row ->
            when (row) {
                is Item.Head -> stickyHeader(key = "b${row.block}", contentType = "head") {
                    val ss = groups.getValue(row.block)
                    BlockHead(
                        row.block, ss.count { it.n in v.done }, ss.size, v.blocks[row.block],
                        closed = row.closed,
                        onToggle = if (row.block !in finished) null else {
                            { openBlocks = if (row.closed) openBlocks + row.block else openBlocks - row.block }
                        },
                    )
                }
                is Item.Client -> item(key = row.stop.n, contentType = "client") {
                    val s = row.stop
                    val at = v.done[s.n]
                    val number = v.number[s.n] ?: s.n
                    if (at != null && s.n !in openStops) {
                        DoneLine(s, number, at) { openStops = openStops + s.n }
                    } else {
                        ClientCard(
                            s, number, v.arrivals[s.n], at,
                            onClose = if (at == null) null else { { openStops = openStops - s.n } },
                            onDone = { openStops = openStops - s.n; onDone(s) },
                            onTomtom = { onTomtom(s) }, onGoogle = { onGoogle(s) }, onCall = onCall, onCopy = { onCopy(s) },
                        )
                    }
                }
            }
        }
    }
}

private val HEAD = 44.dp

@Composable
private fun BlockHead(block: String, done: Int, count: Int, times: Pair<Int, Int>?, closed: Boolean, onToggle: (() -> Unit)?) {
    val ink = onBlock(block)
    Row(
        Modifier.fillMaxWidth().height(HEAD).background(blockColor(block))
            .then(if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(blockLabel(block), color = ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        // From the first arrival to the end of the last delivery, and how long that is.
        times?.let { (from, to) ->
            Text(
                "fin ${clock(to)} (${duration(to - from)})", color = ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp).weight(1f),
            )
        } ?: Spacer(Modifier.weight(1f))
        Text("$done sur $count", color = ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (onToggle != null) {
            Icon(if (closed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp, if (closed) "Ouvrir le bloc" else "Fermer le bloc", tint = ink)
        }
    }
}

@Composable
private fun DoneLine(s: Stop, number: Int, at: Long, onOpen: () -> Unit) {
    Column(Modifier.background(DONE_BG).clickable(onClick = onOpen)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$number", color = DONE_INK, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(26.dp))
            Text(s.client, color = DONE_INK, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                s.city.orEmpty(), color = DONE_INK, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
            Text("Livré ${clockOf(at)}", color = DONE_INK, fontSize = 16.sp, maxLines = 1)
        }
        HorizontalDivider(color = Color(0xFFB9D6C3))
    }
}

/** "14 h 02" for a Livré time. */
private fun clockOf(ms: Long): String {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    return clock(c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE))
}

@Composable
private fun StopNumber(s: Stop, number: Int, isDone: Boolean) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(if (isDone) GREEN else blockColor(s.block)), contentAlignment = Alignment.Center) {
        Text("$number", color = if (isDone) Color.White else onBlock(s.block), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** What's left before the block closes once there: green, amber when it gets tight, red when late. */
@Composable
private fun Margin(s: Stop, arrival: Int, modifier: Modifier = Modifier) {
    val left = margin(s.block, arrival) ?: return
    Text(
        if (left < 0) "${duration(-left)} de retard" else "${duration(left)} de marge",
        color = if (left < 0) LATE else if (left < TIGHT_MIN) AMBER else GREEN,
        fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = modifier,
    )
}

@Composable
private fun ClientCard(
    s: Stop,
    number: Int,
    arrival: Int?,
    doneAt: Long?,
    onClose: (() -> Unit)?,
    onDone: () -> Unit,
    onTomtom: () -> Unit,
    onGoogle: () -> Unit,
    onCall: (String) -> Unit,
    onCopy: () -> Unit,
) {
    Column(Modifier.background(if (doneAt != null) DONE_BG else Color.White)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                (if (onClose != null) Modifier.clickable(onClick = onClose) else Modifier).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StopNumber(s, number, doneAt != null)
                Text(s.client, color = INK, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (doneAt != null) {
                        Text("Livré ${clockOf(doneAt)}", color = DONE_INK, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    } else if (arrival != null) {
                        Text(clock(arrival), color = INK, fontSize = 18.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
                        Margin(s, arrival)
                    }
                }
            }
            val urgent = s.urgent()
            if (urgent.isNotEmpty()) {
                Text(
                    urgent.joinToString("\n"), color = YELLOW_INK, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(YELLOW).padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(
                        listOfNotNull(s.street, s.apartment()).joinToString(", ").ifBlank { null },
                        listOfNotNull(s.city, s.postal).joinToString(" ").ifBlank { null },
                    ).joinToString("\n"),
                    color = INK, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                if (s.street != null) IconButton(onClick = onCopy) { Icon(Icons.Default.ContentCopy, "Copier l'adresse", tint = INK) }
            }
            s.uniquePhones().chunked(2).forEach { two ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { two.forEach { PhoneButton(it, Modifier.weight(1f)) { onCall(it.number) } } }
            }
            Column {
                Text(
                    (listOfNotNull(s.s?.let { "S $it" }, s.e?.let { "E $it" }) + s.details()).joinToString("   "),
                    color = INK, fontSize = 16.sp, lineHeight = 22.sp,
                )
                s.checks().forEach { Text("À vérifier : $it", color = AMBER, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (doneAt != null) Act("Annuler Livré", Color.White, INK, Modifier.weight(1f), outlined = true, onClick = onDone)
                else Act("Livré", GREEN, Color.White, Modifier.weight(1f), onClick = onDone)
                if (doneAt == null && (s.street != null || s.hasPlace)) {
                    Act("TomTom GO", INK, Color.White, Modifier.weight(1.1f), onClick = onTomtom)
                    Act("Google", Color.White, INK, Modifier.weight(0.75f), outlined = true, onClick = onGoogle)
                }
            }
        }
        HorizontalDivider(color = RULE)
    }
}

@Composable
private fun PhoneButton(p: Phone, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier.heightIn(min = 50.dp), shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.5.dp, RULE), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = INK),
    ) {
        Icon(Icons.Default.Phone, "Appeler", tint = GREEN, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(p.number, fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            p.label?.let { Text(it.replaceFirstChar { c -> c.uppercase() }, color = MUTED, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun Act(text: String, fill: Color, ink: Color, modifier: Modifier, outlined: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(10.dp),
        border = if (outlined) BorderStroke(1.5.dp, RULE) else null, contentPadding = PaddingValues(horizontal = 4.dp),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = ink),
    ) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** Under the list: opens the day's map. */
@Composable
fun MapBar(onMap: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White)) {
        HorizontalDivider(color = RULE)
        Button(
            onClick = onMap, modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).height(56.dp),
            shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = INK, contentColor = Color.White),
        ) {
            Icon(Icons.Default.Map, null)
            Text("Carte", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Under the map: the client whose pin is selected, ← → to go through the stops, and back to the list. */
@Composable
fun MapPanel(v: DayView, s: Stop?, route: String?, onGo: (Stop) -> Unit, onList: () -> Unit, onTomtom: (Stop) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White)) {
        HorizontalDivider(color = RULE)
        Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s != null) {
                val pos = v.stops.indexOfFirst { it.n == s.n }
                val at = v.done[s.n]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StopNumber(s, v.number[s.n] ?: s.n, at != null)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Client ${s.client}", color = INK, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.ExtraBold)
                        val arrival = v.arrivals[s.n]
                        if (at != null) Text("Livré ${clockOf(at)}", color = DONE_INK, fontSize = 16.sp)
                        else if (arrival != null) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Arrivée ${clock(arrival)}", color = INK, fontSize = 16.sp)
                            Margin(s, arrival, Modifier.padding(start = 8.dp))
                        }
                    }
                    IconButton(onClick = { onGo(v.stops[pos - 1]) }, enabled = pos > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Client précédent") }
                    IconButton(onClick = { onGo(v.stops[pos + 1]) }, enabled = pos >= 0 && pos < v.stops.size - 1) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Client suivant") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Act("Liste", INK, Color.White, Modifier.weight(1f), onClick = onList)
                if (s != null && (s.street != null || s.hasPlace)) Act("TomTom GO", Color.White, INK, Modifier.weight(1f), outlined = true) { onTomtom(s) }
            }
            route?.let { Text(it, color = MUTED, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}
