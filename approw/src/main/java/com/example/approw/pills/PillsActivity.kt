package com.example.approw.pills

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import com.example.approw.Cloud
import com.example.approw.ConnectCard
import com.example.approw.UpdateDialog
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.concurrent.thread

/** How many pills are left, and the same buttons as the reminder. */
class PillsActivity : ComponentActivity() {
    private val resumed = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF17171A), surface = Color(0xFF17171A))) {
                PillsScreen(resumed.intValue)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed.intValue++
        Pills.update(this)
        FetchJob.keepGoing(this)
        thread { FetchJob.fetch(applicationContext) }
    }
}

private val Yellow = Color(0xFFFFD23F) // running low: not red, because a pill can be red
private val Dim = Color(0xFFC3C3C8)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PillsScreen(resumed: Int) {
    val ctx = LocalContext.current
    val version by Pills.version.collectAsState()
    val items = remember(version, resumed) { Pills.items(ctx) }
    val problem = remember(version, resumed) { Pills.problem(ctx) }
    var showUpdates by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("My pills") },
                actions = { IconButton({ showUpdates = true }) { Icon(Icons.Outlined.SystemUpdate, "App updates") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Setup(resumed)
            if (remember(version, resumed) { !Cloud.connected(ctx) } && problem != null) ConnectCard {}
            if (items.isEmpty()) {
                Text(problem ?: "No pills yet. Tell Claude their names, times and how many you have.")
            }
            items.forEach { PillCard(it) }
            if (items.isNotEmpty()) {
                Text(
                    problem ?: "For a refill, a new time or a new pill, tell Claude. It shows here within about 15 minutes, or when you open the app.",
                    style = MaterialTheme.typography.bodyMedium, color = Dim,
                )
            }
            AddWidget()
        }
    }
    if (showUpdates) UpdateDialog { showUpdates = false }
}

@Composable
private fun PillCard(item: Pills.Item) {
    val ctx = LocalContext.current
    val (med, s) = item
    val days = Logic.daysLeft(med, s)
    val low = days != null && days <= LOW_DAYS
    val icon = remember(med.color) { PillsWidget.pill(med.color, 96).asImageBitmap() }
    fun change(f: (State) -> State) = Pills.update(ctx) { m, st -> if (m.id == med.id) f(st) else st }

    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF292929), contentColor = Color(0xFFF4F4F6)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(icon, null, Modifier.size(32.dp))
                Column(Modifier.weight(1f)) {
                    Text(med.name, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    Text("${Logic.pills(med.pills)} at ${Logic.list(med.times.map { Pills.clock(ctx, it) })}", color = Dim, fontSize = 14.sp)
                }
                if (s.left != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${s.left}", fontSize = 38.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black, color = if (low) Yellow else Color.Unspecified)
                        Text(if (s.left == 1) "pill left" else "pills left", fontSize = 14.sp, color = if (low) Yellow else Color.Unspecified)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    when {
                        days == null -> Text("Tell Claude how many you have left.", fontSize = 14.sp)
                        low -> Text("Refill soon, ${if (days == 1) "1 day" else "$days days"} left", fontSize = 14.sp, color = Yellow)
                        else -> Text("Enough for $days days", fontSize = 14.sp)
                    }
                    s.missed?.let { Text("Missed ${day(it)}${Pills.clock(ctx, it.toLocalTime())}", fontSize = 14.sp) }
                    s.takenAt?.let { Text("Taken ${day(it)}at ${Pills.clock(ctx, it.toLocalTime())}", fontSize = 14.sp, color = Dim) }
                }
                if (s.left != null) {
                    FilledTonalIconButton({ change { it.copy(left = maxOf(0, (it.left ?: 0) - 1)) } }) { Icon(Icons.Filled.Remove, "One pill less") }
                    FilledTonalIconButton({ change { it.copy(left = (it.left ?: 0) + 1) } }) { Icon(Icons.Filled.Add, "One pill more") }
                }
            }
            if (s.due) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        { change { Logic.take(med, it, s.seen, LocalDateTime.now()) } }, Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(Color(0xFF1D5FD1), Color.White),
                    ) { Text("Taken") }
                    TextButton({ change { Logic.take(med, it, s.seen, LocalDateTime.now(), skip = true) } }) { Text("Skip this one") }
                }
            } else if (s.canUndo) {
                OutlinedButton({ change { Logic.undo(it, System.currentTimeMillis()) } }) { Text(if (s.takenAt == null) "Undo skip" else "Undo taken") }
            }
        }
    }
}

/** "" for today, so the line stays short. */
private fun day(t: LocalDateTime) = when (t.toLocalDate()) {
    LocalDate.now() -> ""
    LocalDate.now().minusDays(1) -> "yesterday "
    else -> "${t.month.name.lowercase().replaceFirstChar(Char::uppercase)} ${t.dayOfMonth} "
}

/** What the phone must allow for the reminders to ring on time. Shows nothing once all is allowed. */
@SuppressLint("BatteryLife") // a pill reminder has to ring while the phone sleeps
@Composable
private fun Setup(resumed: Int) {
    val ctx = LocalContext.current
    var asked by remember { mutableIntStateOf(0) }
    val notes = remember(resumed, asked) { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
    val battery = remember(resumed) { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    fun settings() = ctx.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
    )
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        asked++
        if (ok) Pills.update(ctx) else settings()
    }
    if (!notes) {
        Step("Reminders are off", "Allow notifications, or nothing will ring.", "Allow notifications") {
            if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else settings()
        }
    }
    if (!battery) {
        Step("Ring on time while the phone sleeps", "Tap, then choose Allow.", "Let it run") {
            try {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            } catch (e: Exception) {
                ctx.startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }
}

@Composable
private fun Step(title: String, text: String, button: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Button(onClick, Modifier.fillMaxWidth()) { Text(button) }
        }
    }
}

@Composable
private fun AddWidget() {
    val ctx = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    OutlinedButton({ failed = !pin(ctx) }, Modifier.fillMaxWidth()) { Text("Add the widget to the home screen") }
    if (failed) Text("Long-press an empty spot on the home screen, tap Widgets, then find Widget.", color = Yellow)
}

private fun pin(ctx: Context): Boolean = try {
    val m = AppWidgetManager.getInstance(ctx)
    m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(ctx, PillsWidget::class.java), null, null)
} catch (e: Exception) {
    false
}
