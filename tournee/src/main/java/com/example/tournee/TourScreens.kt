package com.example.tournee

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val INK = Color(0xFF10212B)
val MUTED = Color(0xFF4C5C64)
val RULE = Color(0xFFC5CED2)
private val YELLOW = Color(0xFFFFE08A)
private val YELLOW_INK = Color(0xFF3A2A00)
private val DONE_BG = Color(0xFFBFE5CB)
private val DONE_INK = Color(0xFF0F4A28)
private val LATE = Color(0xFFB3261E)

/** Under this many minutes left in the block, the margin turns amber. */
private const val TIGHT_MIN = 30

/** Text on a block's colour: white is hard to read on the orange. */
private fun onBlock(block: String): Color = if (block == "13-17") Color(0xFF1B1200) else Color.White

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
)

/**
 * Every client of the day with all the info on the papers, grouped by time block. A delivered one turns green and stays as it is.
 * A tap on a block's title closes or reopens it; nothing closes on its own.
 */
@Composable
fun ClientList(
    v: DayView,
    dayKey: String,
    /** The client to start at: the pin tapped on the map, else the next one to deliver. */
    start: Stop?,
    /** The blocks closed by hand: only their title shows. */
    closed: Set<String>,
    modifier: Modifier = Modifier,
    onBlock: (String) -> Unit,
    onDone: (Stop) -> Unit,
    onTomtom: (Stop) -> Unit,
    onGoogle: (Stop) -> Unit,
    onCall: (String) -> Unit,
    onCopy: (Stop) -> Unit,
) {
    val groups = remember(v.stops) { v.stops.groupBy { it.block } }
    val list = rememberLazyListState()
    // Starts at that client, or at its block's title when it's the first one there or the block is closed.
    LaunchedEffect(dayKey) {
        if (start == null) return@LaunchedEffect
        val title = groups.entries.takeWhile { it.key != start.block }.sumOf { (b, ss) -> if (b in closed) 1 else 1 + ss.size }
        val i = groups[start.block].orEmpty().indexOfFirst { it.n == start.n }
        list.scrollToItem(if (i < 1 || start.block in closed) title else title + 1 + i)
    }

    LazyColumn(modifier.fillMaxWidth(), state = list) {
        groups.forEach { (block, ss) ->
            item(key = "b$block", contentType = "head") {
                BlockHead(block, ss.count { it.n in v.done }, ss.size, v.blocks[block], block !in closed) { onBlock(block) }
            }
            if (block !in closed) items(ss, key = { it.n }, contentType = { "client" }) { s ->
                ClientCard(
                    s, v.number[s.n] ?: s.n, v.arrivals[s.n], v.done[s.n],
                    onDone = { onDone(s) }, onTomtom = { onTomtom(s) }, onGoogle = { onGoogle(s) }, onCall = onCall, onCopy = { onCopy(s) },
                )
            }
        }
    }
}

private val HEAD = 48.dp

@Composable
private fun BlockHead(block: String, done: Int, count: Int, times: Pair<Int, Int>?, open: Boolean, onClick: () -> Unit) {
    val ink = onBlock(block)
    Row(
        Modifier.fillMaxWidth().height(HEAD).background(blockColor(block))
            .clickable(onClickLabel = if (open) "Réduire" else "Ouvrir", onClick = onClick).padding(start = 16.dp, end = 10.dp),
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
        Icon(
            if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, if (open) "Réduire" else "Ouvrir",
            tint = ink, modifier = Modifier.padding(start = 6.dp).size(28.dp),
        )
    }
}

/** "14 h 02" for a Livré time. */
private fun clockOf(ms: Long): String {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    return clock(c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE))
}

@Composable
private fun StopNumber(s: Stop, number: Int, isDone: Boolean) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(if (isDone) GREEN else blockColor(s.block)), contentAlignment = Alignment.Center) {
        Text("$number", color = if (isDone) Color.White else onBlock(s.block), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** How long before the block closes the truck gets there: "45 min avant 13 h", amber when it's tight, red and "après" when late. */
@Composable
private fun Margin(s: Stop, arrival: Int) {
    val left = margin(s.block, arrival) ?: return
    val end = s.block.substringAfter("-")
    Text(
        if (left < 0) "${duration(-left)} après $end h" else "${duration(left)} avant $end h",
        color = if (left < 0) LATE else if (left < TIGHT_MIN) AMBER else GREEN,
        fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
}

/** Money to collect, a call to make first, a missing address: on yellow. */
@Composable
private fun Urgent(s: Stop) {
    val urgent = s.urgent()
    if (urgent.isNotEmpty()) Text(
        urgent.joinToString("\n"), color = YELLOW_INK, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(YELLOW).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun Address(s: Stop, modifier: Modifier = Modifier) {
    Text(
        listOfNotNull(
            listOfNotNull(s.street, s.apartment()).joinToString(", ").ifBlank { null },
            listOfNotNull(s.city, s.postal).joinToString(" ").ifBlank { null },
        ).joinToString("\n"),
        color = INK, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, modifier = modifier,
    )
}

@Composable
private fun ClientCard(
    s: Stop,
    number: Int,
    arrival: Int?,
    doneAt: Long?,
    onDone: () -> Unit,
    onTomtom: () -> Unit,
    onGoogle: () -> Unit,
    onCall: (String) -> Unit,
    onCopy: () -> Unit,
) {
    Column(Modifier.background(if (doneAt != null) DONE_BG else Color.White)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StopNumber(s, number, doneAt != null)
                Text(s.client, color = INK, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (doneAt != null) {
                        Text("Livré ${clockOf(doneAt)}", color = DONE_INK, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    } else if (arrival != null && s.hasPlace) { // no time for a stop that isn't on the map: its drive isn't known
                        Text(clock(arrival), color = INK, fontSize = 22.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
                        Margin(s, arrival)
                    }
                }
            }
            Urgent(s)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Address(s, Modifier.weight(1f))
                if (s.street != null) IconButton(onClick = onCopy) { Icon(Icons.Default.ContentCopy, "Copier l'adresse", tint = INK) }
            }
            s.uniquePhones().chunked(2).forEach { two ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { two.forEach { PhoneButton(it, Modifier.weight(1f)) { onCall(it.number) } } }
            }
            Column {
                Text(
                    (listOfNotNull(s.s?.let { "S $it" }, s.e?.let { "E $it" }) + s.details()).joinToString("   "),
                    color = INK, fontSize = 17.sp, lineHeight = 23.sp,
                )
                s.checks().forEach { Text("À vérifier : $it", color = if (doneAt != null) DONE_INK else AMBER, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (doneAt != null) Act("Annuler", Color.White, INK, Modifier.weight(1f), outlined = true, onClick = onDone)
                else Act("Livré", GREEN, Color.White, Modifier.weight(1f), onClick = onDone)
                if (s.street != null || s.hasPlace) {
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
            Text(p.number, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            p.label?.let { Text(it.replaceFirstChar { c -> c.uppercase() }, color = MUTED, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun Act(text: String, fill: Color, ink: Color, modifier: Modifier, outlined: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier.heightIn(min = 44.dp), shape = RoundedCornerShape(10.dp),
        border = if (outlined) BorderStroke(1.5.dp, RULE) else null, contentPadding = PaddingValues(horizontal = 4.dp),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = ink),
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** Under the list: opens the day's map. */
@Composable
fun MapBar(onMap: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White)) {
        HorizontalDivider(color = RULE)
        Button(
            onClick = onMap, modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp).height(44.dp),
            shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = INK, contentColor = Color.White),
        ) {
            Icon(Icons.Default.Map, null)
            Text("Carte", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** On the full-screen map: the way back to the list. */
@Composable
fun ListButton(modifier: Modifier = Modifier, onList: () -> Unit) {
    Button(
        onClick = onList, modifier = modifier.height(48.dp), shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = INK, contentColor = Color.White),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp), contentPadding = PaddingValues(start = 8.dp, end = 16.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null)
        Text("Liste", fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}
