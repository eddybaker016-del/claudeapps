package com.example.approw

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.approw.allapps.AllAppsActivity
import com.example.approw.allapps.AllAppsWidget
import com.example.approw.calendar.AgendaWidget
import com.example.approw.calendar.MonthWidget
import com.example.approw.pills.FetchJob
import com.example.approw.pills.Pills
import com.example.approw.pills.PillsActivity
import com.example.approw.pills.PillsWidget
import kotlinx.coroutines.launch
import java.io.File
import kotlin.concurrent.thread

/** The app's own screen: add a widget, edit the ones on the home screen, check for updates. */
class MainActivity : ComponentActivity() {
    private val refresh = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { HomeScreen(refresh.intValue) } }
    }

    override fun onResume() {
        super.onResume()
        refresh.intValue++ // a widget may have been added or removed meanwhile
        thread { FetchJob.fetch(applicationContext) }
    }
}

private fun pinWidget(ctx: Context, widget: Class<*> = AppRowWidget::class.java): Boolean = try {
    val m = AppWidgetManager.getInstance(ctx)
    m.isRequestPinAppWidgetSupported &&
        m.requestPinAppWidget(ComponentName(ctx, widget), null, null)
} catch (e: Exception) {
    false
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(refresh: Int) {
    val ctx = LocalContext.current
    var showUpdates by remember { mutableStateOf(false) }
    var pinFailed by remember { mutableStateOf(false) }
    var allPinFailed by remember { mutableStateOf(false) }
    var calPinFailed by remember { mutableStateOf(false) }
    // Pills are fetched when the app opens, and that also tells if it is connected.
    val pillsVersion by Pills.version.collectAsState()
    val connected = remember(pillsVersion, refresh) { Cloud.connected(ctx) }
    val pillsProblem = remember(pillsVersion, refresh) { Pills.problem(ctx) }
    val ids = remember(refresh) { AppRowWidget.ids(ctx).toList() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Widget") },
                actions = { IconButton({ showUpdates = true }) { Icon(Icons.Outlined.SystemUpdate, "App updates") } },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!connected && pillsProblem != null) ConnectCard {}
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Put your apps in a row", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Each widget holds up to 5 rows of up to 6 apps. A row with fewer apps can have bigger icons: pick Auto, a preset or any size per row.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button({ pinFailed = !pinWidget(ctx) }, Modifier.fillMaxWidth()) { Text("Add a widget to the home screen") }
                    Text(
                        if (pinFailed) "This phone didn't allow adding it from here. Long-press an empty spot on the home screen, tap Widgets, then find Widget."
                        else "You can also long-press an empty spot on the home screen, tap Widgets, then find Widget.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pinFailed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("All your apps by category", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Every app on the phone under categories you can change, and hide the ones you don't use. Open it with its button on the home screen or with the All apps icon, which also fits in the bar at the bottom of the home screen.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button({ ctx.startActivity(Intent(ctx, AllAppsActivity::class.java)) }, Modifier.fillMaxWidth()) { Text("Open all apps") }
                    OutlinedButton({ allPinFailed = !pinWidget(ctx, AllAppsWidget::class.java) }, Modifier.fillMaxWidth()) {
                        Text("Add the All apps button")
                    }
                    if (allPinFailed) {
                        Text(
                            "This phone didn't allow adding it from here. Long-press an empty spot on the home screen, tap Widgets, then find Widget.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Calendar and agenda", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "A full month and a list of every event. Tell Claude what to add, change or remove; it shows here by itself, usually within 15 minutes.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button({ calPinFailed = !pinWidget(ctx, MonthWidget::class.java) }, Modifier.fillMaxWidth()) { Text("Add the calendar") }
                    OutlinedButton({ calPinFailed = !pinWidget(ctx, AgendaWidget::class.java) }, Modifier.fillMaxWidth()) { Text("Add the agenda") }
                    if (calPinFailed) {
                        Text(
                            "This phone didn't allow adding it from here. Long-press an empty spot on the home screen, tap Widgets, then find Widget.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pill reminder", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Rings every 10 minutes until you take your pills, and counts how many are left. Tell Claude about a refill or a new time.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button({ ctx.startActivity(Intent(ctx, PillsActivity::class.java)) }, Modifier.fillMaxWidth()) { Text("Open my pills") }
                    OutlinedButton({ calPinFailed = !pinWidget(ctx, PillsWidget::class.java) }, Modifier.fillMaxWidth()) { Text("Add the pills widget") }
                }
            }

            Text("Your widgets", style = MaterialTheme.typography.titleMedium)
            if (ids.isEmpty()) {
                Text(
                    "None on the home screen yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ids.forEach { id ->
                val cfg = remember(refresh, id) { Store.load(ctx, id) }
                val size = remember(refresh, id) { Sizing.widgetSize(ctx, id, cfg.rows.size) }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            ctx.startActivity(
                                Intent(ctx, ConfigActivity::class.java)
                                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                            )
                        },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WidgetPreview(cfg, size)
                    Text(
                        "Tap to edit",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                "Tip: on the home screen, long-press a widget and tap Settings to edit it there too.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedButton({ showUpdates = true }, Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.SystemUpdate, null)
                Spacer(Modifier.size(8.dp))
                Text("Check for updates (version ${BuildConfig.VERSION_NAME})")
            }
        }
    }
    if (showUpdates) UpdateDialog { showUpdates = false }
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
fun UpdateDialog(onClose: () -> Unit) {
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
                Text(
                    "Version ${BuildConfig.VERSION_NAME}. The internet is only used for app updates and to get your calendar and pills from your private GitHub repo.",
                    style = MaterialTheme.typography.bodySmall,
                )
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
