package app.filmy.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filmy.BuildConfig
import app.filmy.data.CollectionSummary
import app.filmy.data.LANGUAGES
import app.filmy.data.LibraryEntry
import app.filmy.data.Movie
import app.filmy.data.languageName
import app.filmy.data.ServerKey
import app.filmy.di
import app.filmy.ui.C
import app.filmy.ui.Chip
import app.filmy.ui.ConfirmDialog
import app.filmy.ui.ContentRow
import app.filmy.ui.EmptyState
import app.filmy.ui.ErrorState
import app.filmy.ui.Eyebrow
import app.filmy.ui.FButton
import app.filmy.ui.Focusable
import app.filmy.ui.IconBtn
import app.filmy.ui.Icons
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.MovieMenu
import app.filmy.ui.MovieRow
import app.filmy.ui.PosterCard
import app.filmy.ui.PosterImage
import app.filmy.ui.Routes
import app.filmy.ui.ScreenTitle
import app.filmy.ui.SheetAction
import app.filmy.ui.TextEntryDialog
import app.filmy.ui.autoFocus
import app.filmy.ui.bleed
import app.filmy.ui.nav
import app.filmy.ui.rememberLoader
import coil.compose.AsyncImage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun BoxScope.PhoneBack() {
    val navigator = nav()
    if (!LocalIsTv.current) IconBtn(Icons.Back, "Back", { navigator.back() }, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(10.dp), size = 40.dp)
}

// ---------------------------------------------------------------------------------------------
// My list
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyListScreen() {
    val lib by di.library.state.collectAsState()
    val nav = nav()
    val d = LocalDimens.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<Movie?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val entries = when (tab) {
        0 -> lib.watchlist
        1 -> lib.history
        else -> lib.plays.map { LibraryEntry(it.movie, it.at) }
    }
    val plays = remember(lib.plays) { lib.plays.associateBy { it.movie.id } }
    val dateFmt = remember { DateTimeFormatter.ofPattern("d MMM") }

    // Moving back up to the tabs only scrolls far enough to show them, which left the title cut off.
    val gridState = rememberLazyGridState()
    var headerFocused by remember { mutableStateOf(false) }

    // A poster's menu can take that poster off the list ("Not seen after all"). The cursor then goes to
    // the one that moved into its place, or to the tab when nothing is left.
    var held by remember { mutableStateOf<Held?>(null) }
    var landing by remember { mutableStateOf<Int?>(null) }
    var focusedId by remember { mutableStateOf<Int?>(null) }
    val landingFocus = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    fun tabModifier(i: Int) = if (tab == i) Modifier.focusRequester(tabFocus) else Modifier
    val lost = held?.takeIf { h -> entries.none { it.movie.id == h.movie } }
    LaunchedEffect(lost) {
        val was = lost ?: return@LaunchedEffect
        // An arrow since then means you have moved on by yourself.
        if (app.filmy.ui.Arrows.presses == was.arrows) {
            if (entries.isEmpty()) {
                delay(60)
                try { tabFocus.requestFocus() } catch (_: Exception) {}
            } else {
                val at = was.at.coerceIn(0, entries.lastIndex)
                // The heading is the grid's first item, so posters start at 1.
                if (gridState.layoutInfo.visibleItemsInfo.none { it.index == at + 1 }) gridState.scrollToItem(at + 1)
                val target = entries[at].movie.id
                landing = target
                focusedId = null
                var tries = 0
                while (tries++ < 6 && focusedId != target && app.filmy.ui.Arrows.presses == was.arrows) {
                    delay(60)
                    try { landingFocus.requestFocus() } catch (_: Exception) {}
                }
                landing = null
            }
        }
        held = null
    }

    LaunchedEffect(headerFocused) {
        if (!headerFocused) return@LaunchedEffect
        delay(120) // after the focus scroll, which would otherwise cancel this one
        gridState.animateScrollToItem(0)
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(d.posterW + d.gap),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = d.pad, end = d.pad, top = 20.dp, bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(d.gap),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 6.dp).onFocusChanged { headerFocused = it.hasFocus }) {
                ScreenTitle("My list", subtitle = "Saved for later, what you've seen and what you've played. Your profile: ${di.library.active?.name ?: ""}")
                // Wraps on a phone, where the three tabs and Clear all don't fit on one line.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Chip("Watchlist · ${lib.watchlist.size}", { tab = 0 }, tabModifier(0), selected = tab == 0, icon = Icons.Bookmark)
                    Chip("Seen · ${lib.history.size}", { tab = 1 }, tabModifier(1), selected = tab == 1, icon = Icons.Check)
                    Chip("History · ${lib.plays.size}", { tab = 2 }, tabModifier(2), selected = tab == 2, icon = Icons.History)
                    if (entries.isNotEmpty()) Chip("Clear all", { confirmClear = true }, Modifier.padding(start = 20.dp), icon = Icons.Delete)
                }
            }
        }
        items(entries, key = { it.movie.id }) { e ->
            val m = e.movie
            val date = java.time.Instant.ofEpochMilli(e.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(dateFmt)
            // Only History shows how far you got; a finished film or episode just shows when.
            val play = if (tab == 2) plays[m.id] else null
            val unfinished = play?.takeIf { it.d > 0 && it.fraction < 0.9f && (it.episode != null || m.id !in lib.watchedIds) }
            val caption = when {
                tab == 0 -> "Saved $date"
                tab == 1 -> "Seen $date"
                play?.episode != null -> "${play.episode.label} · $date"
                unfinished != null -> "${unfinished.minutesLeft} min left · $date"
                else -> "Watched $date"
            }
            PosterCard(
                m,
                { nav.movie(m.id) },
                if (landing == m.id) Modifier.focusRequester(landingFocus) else Modifier,
                onLongClick = {
                    held = Held("", 0, m.id, entries.indexOfFirst { it.movie.id == m.id }, app.filmy.ui.Arrows.presses)
                    menu = m
                },
                onFocus = { focusedId = it.id },
                caption = caption,
                progress = unfinished?.fraction,
            )
        }
        if (entries.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().height(260.dp)) {
                if (tab == 0) EmptyState("Your watchlist is empty", "Select a film and choose Watchlist (or press and hold a poster) to save it for later.")
                else if (tab == 1) EmptyState("Nothing seen yet", "Mark films as seen and Filmy will learn what you like and hide them from suggestions.")
                else EmptyState("Nothing played yet", "Films and episodes you play in Filmy show up here, newest first.")
            }
        }
    }
    menu?.let { m ->
        val extra = if (tab == 2) listOf(SheetAction("Remove from history", Icons.Delete) { di.library.removePlay(m.id) }) else emptyList()
        MovieMenu(m, { menu = null }, extra)
    }
    if (confirmClear) ConfirmDialog(
        when (tab) { 0 -> "Clear your watchlist?"; 1 -> "Clear your seen list?"; else -> "Clear your history?" },
        when (tab) {
            0 -> "All ${entries.size} saved titles will be removed."
            1 -> "All ${entries.size} titles will be marked as not seen, and your picks will be reset."
            else -> "All ${entries.size} titles will be removed from History. Seen and Continue watching stay as they are."
        },
        "Clear",
        onConfirm = {
            // Clear all goes with the posters, so this lands on the tab too.
            entries.firstOrNull()?.let { held = Held("", 0, it.movie.id, 0, app.filmy.ui.Arrows.presses) }
            when (tab) { 0 -> di.library.clearWatchlist(); 1 -> di.library.clearHistory(); else -> di.library.clearPlays() }
        },
        onDismiss = { confirmClear = false },
    )
}

// ---------------------------------------------------------------------------------------------
// Franchises
// ---------------------------------------------------------------------------------------------

@Composable
private fun CollectionCard(c: CollectionSummary, onClick: () -> Unit) {
    val w = LocalDimens.current.posterW
    Column(Modifier.width(w)) {
        Focusable(onClick = onClick, modifier = Modifier.fillMaxWidth().height(w * 1.5f)) { PosterImage(c.poster, c.name, Modifier.fillMaxSize()) }
        Text(c.name.removeSuffix(" Collection"), color = C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = LocalDimens.current.captionGap))
    }
}

@Composable
fun FranchisesScreen() {
    val nav = nav()
    val d = LocalDimens.current
    val loader = rememberLoader { di.discovery.featuredFranchises() }
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<Pair<String, List<CollectionSummary>>?>(null) }
    var searchError by remember { mutableStateOf<String?>(null) }

    when {
        loader.loading -> LoadingState()
        loader.error != null -> ErrorState(loader.error?.message ?: "Couldn't load franchises.", loader.reload)
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 20.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Row(Modifier.padding(horizontal = d.pad), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ScreenTitle("Franchises", subtitle = "Every part in order, with your progress", modifier = Modifier.weight(1f))
                    FButton("Find a franchise", { ask = true }, icon = Icons.Search)
                }
            }
            results?.let { (q, list) ->
                item {
                    if (list.isEmpty()) Text("No franchise found for “$q”.", color = C.Muted, modifier = Modifier.padding(horizontal = d.pad, vertical = 12.dp))
                    else ContentRow("Results for “$q”") { items(list, key = { it.id }) { c -> CollectionCard(c) { nav.collection(c.id) } } }
                }
            }
            val groups = loader.value.orEmpty().groupBy { it.group }
            groups.forEach { (group, list) ->
                item(key = "g:$group") {
                    ContentRow(group) { items(list, key = { it.id }) { c -> CollectionCard(c) { nav.collection(c.id) } } }
                }
            }
        }
    }
    if (ask) TextEntryDialog("Find a franchise", "", hint = "e.g. Bourne, Rocky, Premam", confirmLabel = "Search", onDone = { q ->
        if (q.isNotBlank()) scope.launch {
            try { results = q to di.tmdb.searchCollections(q) } catch (e: Exception) { searchError = e.message }
        }
    }, onDismiss = { ask = false })
}

@Composable
fun CollectionScreen(id: Int) {
    val loader = rememberLoader(id) { di.tmdb.collection(id) }
    val lib by di.library.state.collectAsState()
    val nav = nav()
    val d = LocalDimens.current
    val tv = LocalIsTv.current
    val c = loader.value
    when {
        c != null -> Box(Modifier.fillMaxSize()) {
            val today = LocalDate.now().toString()
            val released = c.parts.filter { it.releaseDate.isNotEmpty() && it.releaseDate <= today }
            val seen = released.count { it.id in lib.watchedIds }
            val next = released.firstOrNull { it.id !in lib.watchedIds }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(d.posterW + d.gap),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = d.pad, end = d.pad, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(d.gap),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().height(if (tv) 250.dp else 280.dp)) {
                        AsyncImage(c.backdrop ?: c.poster, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg, 0.6f to C.Bg.copy(alpha = 0.7f), 1f to Color.Transparent)))
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to C.Bg)))
                        Column(Modifier.align(Alignment.BottomStart).padding(bottom = 14.dp).fillMaxWidth(0.6f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Eyebrow("Franchise")
                            Text(c.name, color = C.Fg, style = MaterialTheme.typography.displayMedium, maxLines = 2)
                            Text("You've seen $seen of ${released.size} released films" + if (c.parts.size > released.size) " · ${c.parts.size - released.size} to come" else "", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                            if (next != null) FButton("Up next: ${next.title}", { nav.movie(next.id) }, primary = true, icon = Icons.Play, modifier = Modifier.autoFocus())
                            else if (released.isNotEmpty()) Text("You're all caught up.", color = C.Good, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
                items(c.parts, key = { it.id }) { m ->
                    val future = m.releaseDate.isEmpty() || m.releaseDate > today
                    PosterCard(m, { nav.movie(m.id) }, caption = if (future) "Coming ${m.releaseDate.ifEmpty { "soon" }}" else m.year, seen = m.id in lib.watchedIds, saved = m.id in lib.savedIds)
                }
            }
            PhoneBack()
        }
        loader.error != null -> ErrorState(loader.error?.message ?: "Couldn't load this franchise.", loader.reload)
        else -> LoadingState()
    }
}

// ---------------------------------------------------------------------------------------------
// Coming soon
// ---------------------------------------------------------------------------------------------

@Composable
fun UpcomingScreen() {
    val nav = nav()
    val d = LocalDimens.current
    val lib by di.library.state.collectAsState()
    var language by remember { mutableStateOf("") }
    val loader = rememberLoader(language) {
        val first = di.tmdb.upcoming(language, 1)
        val more = if (first.totalPages > 1) try { di.tmdb.upcoming(language, 2).results } catch (e: Exception) { emptyList() } else emptyList()
        (first.results + more).distinctBy { it.id }.sortedBy { it.releaseDate }
    }
    val today = remember { LocalDate.now() }
    val monthFmt = remember { DateTimeFormatter.ofPattern("MMMM yyyy") }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 20.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Column(Modifier.padding(horizontal = d.pad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ScreenTitle("Coming soon", subtitle = "Films arriving in Indian cinemas over the next four months")
                LazyRow(Modifier.bleed(d.focusRoom), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = d.focusRoom, vertical = 8.dp)) {
                    item { Chip("All languages", { language = "" }, selected = language.isEmpty()) }
                    items(listOf("hi", "ml", "ta", "te", "kn", "en", "bn", "mr")) { code -> Chip(languageName(code), { language = code }, selected = language == code) }
                }
            }
        }
        when {
            loader.loading -> item { Box(Modifier.fillMaxWidth().height(240.dp)) { LoadingState() } }
            loader.error != null -> item { Box(Modifier.fillMaxWidth().height(260.dp)) { ErrorState(loader.error?.message ?: "", loader.reload) } }
            else -> {
                val list = loader.value.orEmpty()
                if (list.isEmpty()) item { Box(Modifier.fillMaxWidth().height(240.dp)) { EmptyState("Nothing announced", "No upcoming releases found for this language.") } }
                val groups = list.groupBy { m ->
                    val days = try { ChronoUnit.DAYS.between(today, LocalDate.parse(m.releaseDate)) } catch (e: Exception) { 999 }
                    when {
                        days < 7 -> "This week"
                        days < 14 -> "Next week"
                        else -> try { LocalDate.parse(m.releaseDate).format(monthFmt) } catch (e: Exception) { "Later" }
                    }
                }
                groups.forEach { (label, movies) ->
                    item(key = label) {
                        MovieRow(label, movies, { nav.movie(it.id) }, caption = { m -> "${whenLabel(m.releaseDate)} · ${languageName(m.language)}" }, seenIds = lib.watchedIds, savedIds = lib.savedIds)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Surprise me
// ---------------------------------------------------------------------------------------------

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SurpriseScreen() {
    val nav = nav()
    val lib by di.library.state.collectAsState()
    val tv = LocalIsTv.current
    val d = LocalDimens.current
    var mood by remember { mutableStateOf<app.filmy.data.Mood?>(null) }
    var current by remember { mutableStateOf<Movie?>(null) }
    var shown by remember { mutableStateOf(setOf<Int>()) }
    val pool = rememberLoader(mood) {
        di.discovery.surprisePool(mood?.genres.orEmpty(), history = lib.history.map { it.movie }, watched = lib.watchedIds)
    }
    val list = pool.value
    androidx.compose.runtime.LaunchedEffect(list) {
        if (list != null) {
            shown = emptySet()
            current = di.discovery.pickFrom(list)
            current?.let { shown = setOf(it.id) }
        }
    }
    fun another() {
        val next = list?.let { di.discovery.pickFrom(it, shown) } ?: list?.let { shown = emptySet(); di.discovery.pickFrom(it) }
        if (next != null) { current = next; shown = shown + next.id }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = d.pad, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle("Surprise me", subtitle = "One good film you haven't seen. Pick a mood, or leave it open.")
        LazyRow(Modifier.bleed(d.focusRoom), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = d.focusRoom, vertical = 8.dp)) {
            item { Chip("Anything", { mood = null }, selected = mood == null) }
            items(app.filmy.data.MOODS) { m -> Chip(m.label, { mood = m }, selected = mood == m) }
        }
        val m = current
        when {
            pool.loading -> Box(Modifier.fillMaxWidth().weight(1f)) { LoadingState() }
            pool.error != null -> Box(Modifier.fillMaxWidth().weight(1f)) { ErrorState(pool.error?.message ?: "", pool.reload) }
            m == null -> Box(Modifier.fillMaxWidth().weight(1f)) { EmptyState("Nothing left to suggest", "You've seen everything in this mood. Try another one.") }
            else -> Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                Box(Modifier.width(if (tv) 150.dp else 120.dp).height(if (tv) 225.dp else 180.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))) { PosterImage(m.posterLarge ?: m.poster, m.title, Modifier.fillMaxSize()) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(m.title, color = C.Fg, style = MaterialTheme.typography.displayMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    MetaLine(m)
                    Text(m.overview, color = C.Fg.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium, maxLines = if (tv) 4 else 5, overflow = TextOverflow.Ellipsis)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                        FButton("Details", { nav.movie(m.id) }, primary = true, icon = Icons.Info, modifier = Modifier.autoFocus(tv))
                        FButton("Another one", { another() }, icon = Icons.Shuffle)
                        FButton(if (m.id in lib.savedIds) "Saved" else "Watchlist", { di.library.toggleWatchlist(m) }, icon = Icons.Bookmark)
                        FButton("Seen it", { di.library.markWatched(m); another() }, icon = Icons.Check)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------------------------

@Composable
fun SettingsScreen() {
    val keys by di.settings.keys.collectAsState()
    val serverKey by di.settings.serverKey.collectAsState()
    val d = LocalDimens.current
    var edit by remember { mutableStateOf<String?>(null) }
    val mask = { s: String -> if (s.isBlank()) "Not set" else "••••" + s.takeLast(4) }
    if (LocalIsTv.current) {
        SettingsTv()
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = d.pad, end = d.pad, top = 20.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenTitle("Settings") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Profile", color = C.Fg, style = MaterialTheme.typography.titleLarge)
                FButton("Switch profile (${di.library.active?.name ?: ""})", { di.library.switchProfile() }, icon = Icons.Person)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("API keys", color = C.Fg, style = MaterialTheme.typography.titleLarge)
                Text("Free keys. TMDB gives films, posters and search; YouTube finds free official full movies; OMDb adds IMDb and Rotten Tomatoes ratings. A built-in key from the web app's .env is used until you set your own.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FButton("TMDB · ${mask(keys.tmdb)}", { edit = "tmdb" }, icon = Icons.Film)
                    FButton("YouTube · ${mask(keys.youtube)}", { edit = "youtube" }, icon = Icons.Play)
                }
                FButton("OMDb · ${mask(keys.omdb)}", { edit = "omdb" }, icon = Icons.Star)
                FButton("Server key · ${mask(serverKey.first)}", { edit = "server" }, icon = Icons.Settings)
            }
        }
        item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { PlaylistSettings() } }
        item { SourcesSettings() }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("About", color = C.Fg, style = MaterialTheme.typography.titleLarge)
                Text("Filmy ${BuildConfig.VERSION_NAME} · native app", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                Text("This product uses the TMDB API but is not endorsed or certified by TMDB. Where-to-watch information is from JustWatch. Free films are official uploads by their rights holders, played through YouTube. Your sources play only what you point them at.", color = C.Dim, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    edit?.let { which ->
        val (title, current) = when (which) {
            "server" -> "Your server's API key" to serverKey.first
            "tmdb" -> "TMDB API key or read token" to keys.tmdb
            "youtube" -> "YouTube Data API key" to keys.youtube
            else -> "OMDb API key" to keys.omdb
        }
        TextEntryDialog(title, current, hint = "Paste your key", secret = which == "server", onDone = { v ->
            when (which) {
                "tmdb" -> di.settings.save(v, keys.omdb, keys.youtube)
                "youtube" -> di.settings.save(keys.tmdb, keys.omdb, v)
                "server" -> ServerKey.save(v)
                else -> di.settings.save(keys.tmdb, v, keys.youtube)
            }
        }, onDismiss = { edit = null })
    }
}

// ---------------------------------------------------------------------------------------------
// More (phone only)
// ---------------------------------------------------------------------------------------------

@Composable
fun MoreScreen() {
    val nav = nav()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenTitle("More")
        FButton("Franchises", { nav.topLevel(Routes.Franchises) }, icon = Icons.Collections, modifier = Modifier.fillMaxWidth())
        FButton("Playlists", { nav.topLevel(Routes.Playlists) }, icon = Icons.Playlist, modifier = Modifier.fillMaxWidth())
        FButton("Coming soon", { nav.topLevel(Routes.Upcoming) }, icon = Icons.Calendar, modifier = Modifier.fillMaxWidth())
        FButton("Surprise me", { nav.topLevel(Routes.Surprise) }, icon = Icons.Shuffle, modifier = Modifier.fillMaxWidth())
        FButton("Settings", { nav.topLevel(Routes.Settings) }, icon = Icons.Settings, modifier = Modifier.fillMaxWidth())
        FButton("Switch profile", { di.library.switchProfile() }, icon = Icons.Person, modifier = Modifier.fillMaxWidth())
    }
}
