package app.filmy.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import app.filmy.ui.Focusable
import app.filmy.ui.PosterCard
import app.filmy.ui.PosterImage
import app.filmy.ui.rowBringIntoViewSpec
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filmy.data.MovieDetails
import app.filmy.data.PersonRef
import app.filmy.data.languageName
import app.filmy.di
import app.filmy.ui.ActionSheet
import app.filmy.ui.C
import app.filmy.ui.ContentRow
import app.filmy.ui.ErrorState
import app.filmy.ui.Eyebrow
import app.filmy.ui.FButton
import app.filmy.ui.Icons
import app.filmy.ui.IconBtn
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.MovieRow
import app.filmy.ui.PersonCard
import app.filmy.ui.RatingChip
import app.filmy.ui.SheetAction
import app.filmy.ui.Tag
import app.filmy.ui.TextEntryDialog
import app.filmy.ui.nav
import app.filmy.ui.rememberLoader
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.onFocusChanged

@Composable
fun DetailsScreen(id: Int) {
    val details = rememberLoader(id) { di.tmdb.details(id) }
    val d = details.value
    when {
        // Opening a film from another film's page reuses the page: the key starts it afresh, so the tab and
        // the remote's place don't carry over to the new film.
        d != null -> key(id) { DetailsContent(d) }
        details.error != null -> ErrorState(details.error?.message ?: "Couldn't load this film.", details.reload)
        else -> LoadingState()
    }
}

private fun runtimeLabel(min: Int) = if (min <= 0) "" else if (min < 60) "${min}m" else "${min / 60}h ${min % 60}m"
private fun money(v: Long) = if (v <= 0) null else if (v >= 1_000_000_000) String.format("$%.2f B", v / 1e9) else String.format("$%.1f M", v / 1e6)

@Composable
private fun DetailsContent(d: MovieDetails) {
    val nav = nav()
    val tv = LocalIsTv.current
    val dims = LocalDimens.current
    val m = d.movie
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val lib by di.library.state.collectAsState()
    val freeEntries by di.free.entries.collectAsState()
    val free = freeEntries[m.id]?.takeIf { it.found }
    var lookingUp by remember(m.id) { mutableStateOf(false) }
    var lookupError by remember(m.id) { mutableStateOf<String?>(null) }
    var showMore by remember { mutableStateOf(false) }
    var askLink by remember { mutableStateOf(false) }
    var linkError by remember { mutableStateOf<String?>(null) }
    val imdb = rememberLoader(d.imdbId) { di.tmdb.imdb(d.imdbId) }
    val sources by di.sources.list.collectAsState()
    val ownLookup = rememberLoader(m.id, sources) { di.sources.movie(m.id) }
    val own = ownLookup.value?.video

    // Look for a free, official copy once per film (cached afterwards).
    LaunchedEffect(m.id) {
        lookingUp = true
        lookupError = null
        try {
            di.free.find(d)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lookupError = e.message
        } finally {
            lookingUp = false
        }
    }

    val saved = m.id in lib.savedIds
    val seen = m.id in lib.watchedIds
    val progress = lib.progress.firstOrNull { it.movie.id == m.id }
    val resume = progress?.takeIf { it.t >= 60 && it.fraction < 0.9f }

    val people = remember(d) { (d.directors + d.cast).distinctBy { it.id } }
    val trailer = d.trailerKey
    val playLabel = if (resume != null) "Resume · ${resume.minutesLeft} min left" else "Play"
    val toggleSeen = { if (seen) di.library.removeWatched(m.id) else di.library.markWatched(m) }

    // Where a copy comes from, or why there isn't one yet.
    val status: @Composable () -> Unit = {
        ownLookup.value?.problem?.let { Text(it, color = C.Danger, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        when {
            // There is a copy: the tag in the corner says so.
            own != null || free != null -> Unit
            lookingUp -> Text("Checking for a free, official copy…", color = C.Dim, style = MaterialTheme.typography.bodySmall)
            lookupError != null -> Text("Couldn't check for a free copy: $lookupError", color = C.Dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            !di.settings.keys.value.youtube.isNotBlank() -> Text("Add a YouTube key in Settings to find free official copies automatically.", color = C.Dim, style = MaterialTheme.typography.bodySmall)
        }
    }

    // The title and what there is to know before pressing Play.
    val intro: @Composable () -> Unit = {
        Column(Modifier.widthIn(max = if (tv) 520.dp else 640.dp), verticalArrangement = Arrangement.spacedBy(if (tv) 6.dp else 10.dp)) {
            val eyebrow = d.collection?.name ?: d.originalTitle.takeIf { it.isNotEmpty() && it != m.title }
            if (eyebrow != null) Eyebrow(eyebrow)
            Text(m.title, color = C.Fg, style = if (tv) MaterialTheme.typography.displayMedium else MaterialTheme.typography.displayLarge, maxLines = if (tv) 1 else 2, overflow = TextOverflow.Ellipsis)
            // On a TV the tagline is under About, to leave room for the tabs.
            if (!tv && d.tagline.isNotEmpty()) Tagline(d.tagline)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RatingChip(m.rating)
                imdb.value?.rating?.let { Text("IMDb $it", color = C.Gold, style = MaterialTheme.typography.labelLarge) }
                imdb.value?.rottenTomatoes?.let { Text("RT $it", color = C.Gold, style = MaterialTheme.typography.labelLarge) }
                if (d.certification.isNotEmpty()) Tag(d.certification)
                Text(listOf(m.year, runtimeLabel(d.runtime), if (m.language.isNotEmpty()) languageName(m.language) else "").filter { it.isNotEmpty() }.joinToString("  ·  "), color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
            if (d.genres.isNotEmpty()) Text(d.genres.joinToString("  ·  ") { it.name }, color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = if (tv) 1 else 2, overflow = TextOverflow.Ellipsis)
            if (m.overview.isNotEmpty()) Text(m.overview, color = C.Fg.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium, maxLines = if (tv) 3 else 6, overflow = TextOverflow.Ellipsis)
        }
    }

    val available = own != null || free != null

    if (tv) {
        TvDetails(
            d, people, imdb.value?.awards, lib.watchedIds, lib.savedIds, available, intro, status,
            actions = { playButton ->
                FButton(playLabel, { nav.play(m.id) }, icon = Icons.Play, primary = true, modifier = playButton)
                if (free != null) FButton("Watch free", { nav.playFree(m.id) }, icon = Icons.Play)
                if (trailer != null) FButton("Trailer", { nav.trailer(m.id, trailer) }, icon = Icons.Film)
                FButton(if (saved) "Saved" else "Watchlist", { di.library.toggleWatchlist(m) }, icon = if (saved) Icons.Bookmark else Icons.BookmarkBorder)
                IconBtn(Icons.Check, if (seen) "Seen" else "Mark seen", toggleSeen, size = 40.dp, active = seen)
                d.collection?.let { c -> FButton("Franchise", { nav.collection(c.id) }, icon = Icons.Collections) }
                IconBtn(Icons.More, "More", { showMore = true }, size = 40.dp)
            },
        )
    } else {
        PhoneDetails(
            d, people, imdb.value?.awards, lib.watchedIds, lib.savedIds, available, intro, status,
            actions = {
                // One button in the first slot whose meaning changes, so focus is never lost when the free-film lookup finishes.
                FButton(playLabel, { nav.play(m.id) }, icon = Icons.Play, primary = true)
                if (free != null) FButton("Watch free", { nav.playFree(m.id) }, icon = Icons.Play)
                if (trailer != null) FButton("Trailer", { nav.trailer(m.id, trailer) }, icon = Icons.Film)
                FButton(if (saved) "Saved" else "Watchlist", { di.library.toggleWatchlist(m) }, icon = if (saved) Icons.Bookmark else Icons.BookmarkBorder)
                FButton(if (seen) "Seen ✓" else "Mark seen", toggleSeen, icon = Icons.Check)
                d.collection?.let { c -> FButton("Franchise", { nav.collection(c.id) }, icon = Icons.Collections) }
                FButton("More", { showMore = true }, icon = Icons.More)
            },
        )
    }

    if (showMore) {
        val actions = buildList {
            add(SheetAction("Film page on TMDB", Icons.OpenInNew) { nav.filmWeb(m.id) })
            add(SheetAction("Link a free YouTube copy", Icons.OpenInNew) { linkError = null; askLink = true })
            if (free != null) add(SheetAction("Not the right film?", Icons.Close) { di.free.dismiss(m.id) })
            if (free != null) add(SheetAction("Check again", Icons.Refresh) {
                scope.launch {
                    lookingUp = true
                    try { di.free.find(d, force = true) } catch (e: Exception) { lookupError = e.message }
                    lookingUp = false
                }
            })
            if (resume != null) add(SheetAction("Start from the beginning", Icons.Rewind) { di.library.dropProgress(m.id); nav.play(m.id) })
        }
        // Which free copy this is, for deciding whether it's the right one.
        val copy = free?.let { "Free on YouTube · ${it.channel}${if (it.producer) " (from the producer)" else ""}${if (it.minutes > 0) " · ${it.minutes} min" else ""}" }
        ActionSheet(m.title, actions, { showMore = false }, subtitle = listOfNotNull(m.year, if (m.language.isNotEmpty()) languageName(m.language) else null, copy).filter { it.isNotEmpty() }.joinToString(" · "))
    }
    if (askLink) TextEntryDialog(
        "Paste a YouTube link",
        "",
        hint = "https://www.youtube.com/watch?v=…",
        onDone = { link ->
            if (link.isNotBlank()) scope.launch {
                try {
                    di.free.attachLink(m.id, link)
                    linkError = null
                } catch (e: Exception) {
                    lookupError = e.message
                }
            }
        },
        onDismiss = { askLink = false },
        confirmLabel = "Attach",
    )
}

@Composable
private fun Tagline(text: String) =
    Text("“$text”", color = C.Muted, fontFamily = app.filmy.ui.Serif, fontStyle = FontStyle.Italic, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)

/** Says the film can be watched. Shaped like the app's other pills; it only informs, so it takes no focus. */
@Composable
private fun AvailableTag(modifier: Modifier = Modifier) {
    Row(
        modifier.background(C.Surface2, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(7.dp).background(C.Good, CircleShape))
        Text("Available now", color = C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 1)
    }
}

/** The picture behind the page. */
@Composable
private fun Backdrop(d: MovieDetails, modifier: Modifier = Modifier) {
    val tv = LocalIsTv.current
    Box(modifier.fillMaxSize()) {
        AsyncImage(
            model = d.movie.backdrop ?: d.movie.posterLarge,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopEnd,
            modifier = Modifier.fillMaxWidth(if (tv) 0.82f else 1f).fillMaxHeight(if (tv) 0.9f else 0.45f).align(Alignment.TopEnd),
        )
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg, 0.35f to C.Bg.copy(alpha = if (tv) 0.9f else 0.4f), 0.75f to C.Bg.copy(alpha = if (tv) 0.25f else 0.4f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Transparent, (if (tv) 0.85f else 0.5f) to C.Bg)))
    }
}

private enum class Shelf(val label: String) { Cast("Cast & crew"), More("More like this"), About("About") }

/**
 * TV: one screen that never scrolls up or down. The buttons, then tabs, then one shelf showing the chosen
 * tab, so each press of Up or Down moves exactly one line.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun TvDetails(
    d: MovieDetails,
    people: List<PersonRef>,
    awards: String?,
    seenIds: Set<Int>,
    savedIds: Set<Int>,
    available: Boolean,
    intro: @Composable () -> Unit,
    status: @Composable () -> Unit,
    actions: @Composable (playButton: Modifier) -> Unit,
) {
    val nav = nav()
    val dims = LocalDimens.current
    val tabs = buildList {
        if (people.isNotEmpty()) add(Shelf.Cast)
        if (d.recommendations.isNotEmpty()) add(Shelf.More)
        add(Shelf.About)
    }
    var tab by rememberSaveable { mutableStateOf(tabs.first()) }
    // The face or poster last opened, to return to it after its page.
    var openedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val returnTo = remember { openedId }
    val play = remember { FocusRequester() }
    val entry = remember { FocusRequester() }
    val selectedTab = remember { FocusRequester() }
    val castState = rememberLazyListState()
    val moreState = rememberLazyListState()
    val entryFor = { id: Int -> if (id == returnTo) Modifier.focusRequester(entry) else Modifier }

    LaunchedEffect(Unit) {
        openedId = null
        delay(150)
        try {
            if (returnTo != null) entry.requestFocus() else play.requestFocus()
        } catch (_: Exception) {
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(d)
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().padding(start = dims.pad, end = dims.pad, top = 28.dp)) {
                intro()
                FlowRow(Modifier.padding(top = 14.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    actions(Modifier.focusRequester(play))
                }
                status()
            }
            Spacer(Modifier.weight(1f))
            // Coming from above or below lands on the open tab, not whichever happens to be nearest.
            Row(
                Modifier.padding(horizontal = dims.pad).focusProperties { enter = { selectedTab } }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tabs.forEach { t ->
                    val at = if (t == tab) Modifier.focusRequester(selectedTab) else Modifier
                    TabPill(t.label, null, t == tab, { tab = t }, at.onFocusChanged { if (it.isFocused) tab = t })
                }
            }
            // A fixed height, so the tabs stay put when the shelf changes.
            Box(Modifier.fillMaxWidth().height(SHELF_HEIGHT)) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides rowBringIntoViewSpec(dims.pad, 72.dp)) {
                    when (tab) {
                        Shelf.Cast -> LazyRow(
                            state = castState,
                            modifier = Modifier.fillMaxSize().focusRestorer(),
                            contentPadding = PaddingValues(horizontal = dims.pad, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(dims.gap),
                        ) {
                            items(people, key = { it.id }) { p -> CastFace(p, entryFor(p.id)) { openedId = p.id; nav.person(p.id) } }
                        }
                        Shelf.More -> LazyRow(
                            state = moreState,
                            modifier = Modifier.fillMaxSize().focusRestorer(),
                            contentPadding = PaddingValues(horizontal = dims.pad, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(dims.gap),
                        ) {
                            items(d.recommendations, key = { it.id }) { r ->
                                PosterCard(
                                    r, { openedId = r.id; nav.movie(r.id) }, modifier = entryFor(r.id), width = 108.dp,
                                    showTitle = false, seen = r.id in seenIds, saved = r.id in savedIds,
                                )
                            }
                        }
                        Shelf.About -> TvAbout(d, awards)
                    }
                }
            }
        }
        if (available) AvailableTag(Modifier.align(Alignment.TopEnd).padding(top = 28.dp, end = dims.pad))
    }
}

private val SHELF_HEIGHT = 196.dp

/** A round face with the name under it. */
@Composable
private fun CastFace(person: PersonRef, modifier: Modifier, onClick: () -> Unit) {
    Column(Modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Focusable(onClick = onClick, modifier = modifier.size(68.dp), shape = CircleShape, focusScale = 1.08f) {
            PosterImage(person.photo, person.name.take(1), Modifier.fillMaxSize())
        }
        Text(person.name, color = C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        if (person.role.isNotEmpty()) Text(person.role, color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

/** The facts in two columns. Nothing here takes the remote, so it all has to fit on the shelf. */
@Composable
private fun TvAbout(d: MovieDetails, awards: String?) {
    val dims = LocalDimens.current
    val rows = factRows(d, awards)
    Column(Modifier.fillMaxSize().padding(horizontal = dims.pad, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (d.tagline.isNotEmpty()) Tagline(d.tagline)
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            rows.chunked((rows.size + 1) / 2).forEach { column ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    column.forEach { (k, v) -> Fact(k, v, 112.dp, maxLines = 2) }
                }
            }
        }
    }
}

/** Phone: one scroll, with the picture dimming as the rows come up. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhoneDetails(
    d: MovieDetails,
    people: List<PersonRef>,
    awards: String?,
    seenIds: Set<Int>,
    savedIds: Set<Int>,
    available: Boolean,
    intro: @Composable () -> Unit,
    status: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    val nav = nav()
    val dims = LocalDimens.current
    val listState = rememberLazyListState()
    val backdropAlpha by remember { derivedStateOf { if (listState.firstVisibleItemIndex > 0) 0.18f else (1f - listState.firstVisibleItemScrollOffset / 900f).coerceIn(0.18f, 1f) } }

    Box(Modifier.fillMaxSize()) {
        Backdrop(d, Modifier.alpha(backdropAlpha))
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            item {
                Box {
                    Column(
                        Modifier.fillParentMaxHeight(0.72f).fillMaxWidth().padding(horizontal = dims.pad),
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Spacer(Modifier.height(48.dp))
                        intro()
                        Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { actions() }
                            status()
                        }
                    }
                    // In the first item, so it scrolls away with the picture.
                    if (available) AvailableTag(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 14.dp, end = dims.pad))
                }
            }

            if (people.isNotEmpty()) item {
                ContentRow("Cast & crew", itemHeight = 190.dp) {
                    items(people, key = { it.id }) { p -> PersonCard(p, { nav.person(p.id) }) }
                }
            }

            item { Facts(d, awards) }

            if (d.recommendations.isNotEmpty()) item {
                MovieRow("More like this", d.recommendations, onOpen = { nav.movie(it.id) }, seenIds = seenIds, savedIds = savedIds)
            }
        }

        IconBtn(Icons.Back, "Back", { nav.back() }, modifier = Modifier.statusBarsPadding().padding(10.dp), size = 40.dp)
    }
}

private fun factRows(d: MovieDetails, awards: String?): List<Pair<String, String>> = buildList {
    if (d.directors.isNotEmpty()) add("Directed by" to d.directors.joinToString(", ") { it.name })
    if (d.writers.isNotEmpty()) add("Written by" to d.writers.joinToString(", "))
    d.releaseDateIN?.let { add("Released in India" to it) }
    if (d.movie.releaseDate.isNotEmpty()) add("Released" to d.movie.releaseDate)
    if (d.spokenLanguages.isNotEmpty()) add("Languages" to d.spokenLanguages.joinToString(", "))
    money(d.budget)?.let { add("Budget" to it) }
    money(d.revenue)?.let { add("Box office" to it) }
    if (d.productionCompanies.isNotEmpty()) add("Production" to d.productionCompanies.take(4).joinToString(", "))
    if (!awards.isNullOrBlank()) add("Awards" to awards)
    if (d.status.isNotEmpty() && d.status != "Released") add("Status" to d.status)
}

@Composable
private fun Fact(key: String, value: String, keyWidth: Dp, maxLines: Int = Int.MAX_VALUE) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(key, color = C.Dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(keyWidth))
        Text(value, color = C.Fg.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Facts(d: MovieDetails, awards: String?) {
    val dims = LocalDimens.current
    val rows = factRows(d, awards)
    if (rows.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = dims.pad, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("About this film", color = C.Fg, style = MaterialTheme.typography.titleLarge)
        rows.forEach { (k, v) -> Fact(k, v, 150.dp) }
    }
}
