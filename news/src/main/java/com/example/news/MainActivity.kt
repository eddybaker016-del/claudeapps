package com.example.news

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalTextApi::class)
private fun archivo(width: Float, vararg weights: Int) = FontFamily(
    weights.map { w ->
        Font(R.font.archivo, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.width(width)))
    },
)
private val Body = archivo(100f, 400, 500, 600, 700)
private val Headline = archivo(92f, 500, 600)
private val Big = archivo(80f, 800)

private data class Look(val field: Color, val on: Color)

/** Each tab has its own colour, with a deeper one at night. */
private fun look(tab: Tab, dark: Boolean) = when (tab) {
    Tab.Economy -> if (dark) Look(Color(0xFF6B2F12), Color(0xFFFFE9DD)) else Look(Color(0xFFFFC7A8), Color(0xFF2B1206))
    Tab.Canada -> Look(if (dark) Color(0xFF8C131C) else Color(0xFFD3202C), Color.White)
    Tab.Usa -> Look(if (dark) Color(0xFF173A8A) else Color(0xFF1D4FC4), Color.White)
    Tab.Global -> if (dark) Look(Color(0xFF5A4500), Color(0xFFFFF0B8)) else Look(Color(0xFFFFD02E), Color(0xFF241C00))
}

private val Light = lightColorScheme(
    primary = Color(0xFF161616), onPrimary = Color.White, background = Color.White, surface = Color.White,
    onBackground = Color(0xFF161616), onSurface = Color(0xFF161616), onSurfaceVariant = Color(0xFF5C5C5C),
    outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFFDEDEDE), surfaceVariant = Color(0xFFEEEEEE), surfaceContainerHighest = Color(0xFFE4E4E4),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFF3F3F3), onPrimary = Color(0xFF141414), background = Color(0xFF141414), surface = Color(0xFF141414),
    onBackground = Color(0xFFF3F3F3), onSurface = Color(0xFFF3F3F3), onSurfaceVariant = Color(0xFFADADAD),
    outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFF333333), surfaceVariant = Color(0xFF262626), surfaceContainerHighest = Color(0xFF333333),
)

class MainActivity : ComponentActivity() {
    private val model: NewsModel by viewModels()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge()
        if (saved == null) model.checkUpdate()
        setContent {
            val dark = isSystemInDarkTheme()
            val darkIcons = !dark && (model.showing == Tab.Economy || model.showing == Tab.Global)
            LaunchedEffect(darkIcons, dark) {
                WindowCompat.getInsetsController(window, window.decorView).run {
                    isAppearanceLightStatusBars = darkIcons
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MaterialTheme(if (dark) Dark else Light) {
                CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = Body, letterSpacing = 0.sp)) { NewsApp(model, dark) }
            }
        }
    }

    override fun onResume() { super.onResume(); model.refresh(model.settings.tab) }
}

private fun openStory(ctx: Context, m: NewsModel, s: Story, field: Color) {
    m.markRead(s)
    val uri = Uri.parse(s.link)
    val params = CustomTabColorSchemeParams.Builder().setToolbarColor(field.toArgb()).build()
    runCatching { CustomTabsIntent.Builder().setShowTitle(true).setDefaultColorSchemeParams(params).build().launchUrl(ctx, uri) }
        .recoverCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { m.message = "No browser found to open the story" }
}

@Composable
private fun NewsApp(m: NewsModel, dark: Boolean) {
    val pager = rememberPagerState(m.settings.tab.ordinal) { Tab.entries.size }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    // A swipe and a tap both end here, once the page has settled.
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { m.open(Tab.entries[it]) } }
    LaunchedEffect(Unit) { while (true) { delay(60_000); m.tick() } }
    LaunchedEffect(m.message) { m.message?.let { snack.showSnackbar(it, duration = SnackbarDuration.Short); m.message = null } }
    BackHandler(m.view != View.News) { m.view = View.News }

    val tab = if (m.view == View.News) Tab.entries[pager.currentPage] else m.settings.tab
    SideEffect { m.showing = tab }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            // Keeps the clock and battery readable while the page scrolls under them.
            Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(look(tab, dark).field))
            Box(Modifier.weight(1f)) {
                when (m.view) {
                    View.News -> HorizontalPager(pager, key = { it }) { NewsPage(m, Tab.entries[it], dark) }
                    View.Saved -> SavedPage(m, look(m.settings.tab, dark))
                    View.Feeds -> key(m.settings.tab) { FeedsPage(m, m.settings.tab, look(m.settings.tab, dark)) }
                }
            }
            SnackbarHost(snack)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(6.dp),
            ) {
                Tab.entries.forEach { t ->
                    val here = t == tab && m.view != View.Saved
                    val l = look(t, dark)
                    Box(
                        Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (here) l.field else Color.Transparent)
                            .semantics { selected = here }
                            .clickable(role = Role.Tab) {
                                if (m.view == View.Saved) m.view = View.News
                                if (m.view == View.Feeds) m.open(t)
                                scope.launch { pager.scrollToPage(t.ordinal) }
                            }.padding(4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(t.label, color = if (here) l.on else MaterialTheme.colorScheme.onBackground, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** The coloured top of every page. */
@Composable
private fun Head(m: NewsModel, title: String, under: String, look: Look, more: @Composable ColumnScope.() -> Unit = {}) {
    CompositionLocalProvider(LocalContentColor provides look.on) {
        Column(Modifier.fillMaxWidth().background(look.field).padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                for (v in listOf(View.Saved, View.Feeds)) {
                    val on = m.view == v
                    Text(
                        v.name,
                        Modifier.clip(CircleShape).background(if (on) look.on else Color.Transparent)
                            .semantics { selected = on }
                            .clickable(role = Role.Button) { m.view = if (on) View.News else v }
                            .heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 12.dp),
                        color = if (on) look.field else look.on, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (under.isNotEmpty()) Text(under, fontSize = 13.sp)
            m.update?.let { u ->
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Update ${u.versionName} is ready", Modifier.weight(1f), fontSize = 15.sp)
                    Button({ m.installUpdate(u) }, colors = ButtonDefaults.buttonColors(look.on, look.field)) { Text("Install") }
                }
            }
            more()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsPage(m: NewsModel, tab: Tab, dark: Boolean) {
    val look = look(tab, dark)
    val ctx = LocalContext.current
    val stories = m.stories(tab)
    val lead = lead(stories) { it in m.broken }
    var pulled by remember { mutableStateOf(false) }
    val loading = m.isLoading(tab)
    LaunchedEffect(loading) { if (!loading) pulled = false }
    PullToRefreshBox(pulled && loading, { pulled = true; m.refresh(tab, force = true) }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item("head") {
                Head(m, tab.label, m.status(tab), look) {
                    if (lead != null) Column(Modifier.padding(top = 12.dp)) {
                        Column(Modifier.fillMaxWidth().clickable { openStory(ctx, m, lead, look.field) }) {
                            Picture(m, lead, Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(14.dp)))
                            Text(lead.title, Modifier.padding(top = 12.dp), fontFamily = Big, fontWeight = FontWeight.ExtraBold, fontSize = 31.sp, lineHeight = 34.sp)
                        }
                        Meta(m, lead, look.on)
                    }
                }
            }
            item("sources") { Sources(m, tab) }
            items(stories.filter { it !== lead }, key = { it.link }) { StoryRow(m, it, look) }
            if (stories.isEmpty()) item("none") {
                Note(if (loading) "Loading the news…" else if (m.feeds(tab).none(m::isOn)) "Every source in this tab is off. Turn one on under Feeds." else "No stories yet. Pull down to try again.")
            }
        }
    }
}

@Composable
private fun Sources(m: NewsModel, tab: Tab) {
    val list = m.sources(tab)
    if (list.size < 2) return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf<Feed?>(null) + list).forEach { f ->
            val on = m.only[tab] == f?.url
            val c = MaterialTheme.colorScheme
            Text(
                f?.name ?: "All",
                Modifier.clip(CircleShape).background(if (on) c.onBackground else c.background).border(1.dp, if (on) c.onBackground else c.outlineVariant, CircleShape)
                    .semantics { selected = on }
                    .clickable(role = Role.Button) { if (f == null) m.only.remove(tab) else m.only[tab] = f.url }
                    .heightIn(min = 44.dp).wrapContentHeight().padding(horizontal = 15.dp),
                color = if (on) c.background else c.onBackground, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun StoryRow(m: NewsModel, s: Story, look: Look) {
    val ctx = LocalContext.current
    val c = MaterialTheme.colorScheme
    val read = s.link in m.settings.read
    Column(Modifier.fillMaxWidth().clickable { openStory(ctx, m, s, look.field) }.padding(horizontal = 18.dp)) {
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                s.title, Modifier.weight(1f), color = if (read) c.onSurfaceVariant else c.onBackground, fontFamily = Headline,
                fontWeight = if (read) FontWeight.Medium else FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 23.sp, maxLines = 6, overflow = TextOverflow.Ellipsis,
            )
            Picture(m, s, Modifier.size(104.dp, 78.dp).clip(RoundedCornerShape(10.dp)))
        }
        Meta(m, s, c.onSurfaceVariant)
        HorizontalDivider(color = c.outlineVariant)
    }
}

/** Shows nothing at all when the feed has no picture or it can't be loaded. */
@Composable
private fun Picture(m: NewsModel, s: Story, modifier: Modifier) {
    val image = s.image ?: return
    if (image in m.broken) return
    var full by remember(image) { mutableStateOf(false) }
    val url = if (full) Pictures.full(image) else Pictures.small(image)
    AsyncImage(
        url, null, modifier.background(LocalContentColor.current.copy(alpha = 0.1f)), contentScale = ContentScale.Crop,
        onError = { if (!full && Pictures.full(image) != url) full = true else m.broken[image] = true },
    )
}

@Composable
private fun Meta(m: NewsModel, s: Story, color: Color) {
    val saved = m.isSaved(s)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(s.source) }
                s.time?.let { append("  ·  " + age(it, m.now)) }
            },
            Modifier.weight(1f), color = color, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        IconButton({ m.toggleSaved(s) }, Modifier.offset(x = 12.dp)) {
            Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, if (saved) "Remove from saved" else "Save story", tint = color)
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 18.dp, vertical = 32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)

@Composable
private fun SavedPage(m: NewsModel, look: Look) {
    LazyColumn(Modifier.fillMaxSize()) {
        item("head") { Head(m, "Saved stories", "", look) }
        items(m.settings.saved, key = { it.link }) { StoryRow(m, it, look) }
        if (m.settings.saved.isEmpty()) item("none") { Note("Nothing saved yet. Tap the bookmark on a story to keep it here.") }
    }
}

@Composable
private fun FeedsPage(m: NewsModel, tab: Tab, look: Look) {
    val c = MaterialTheme.colorScheme
    var typed by rememberSaveable { mutableStateOf("") }
    val add = { m.add(typed, tab) { typed = "" } }
    LazyColumn(Modifier.fillMaxSize().imePadding()) {
        item("head") { Head(m, "${tab.label} feeds", "Turn off a source you don’t want to see.", look) }
        items(m.feeds(tab), key = { it.url }) { f ->
            Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.onBackground)
                    val bad = m.isOn(f) && m.failed(f)
                    Text(if (bad) "Didn’t answer last time" else f.note, fontSize = 14.sp, lineHeight = 18.sp, color = c.onSurfaceVariant)
                }
                if (f.mine) IconButton({ m.remove(f) }) { Icon(Icons.Outlined.Delete, "Remove ${f.name}", tint = c.onBackground) }
                Switch(m.isOn(f), { m.toggle(f) })
            }
            HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = c.outlineVariant)
        }
        item("add") {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Add a feed to this tab", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.onBackground)
                OutlinedTextField(
                    typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("site.com or site.com/rss") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { add() },
                )
                Button(add, enabled = !m.adding && typed.isNotBlank()) { Text(if (m.adding) "Looking…" else "Add") }
            }
        }
    }
}
