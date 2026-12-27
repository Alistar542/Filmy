package app.filmy.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.filmy.data.Movie
import app.filmy.data.PersonDetails
import app.filmy.data.isSeries
import app.filmy.di
import app.filmy.ui.C
import app.filmy.ui.DialogFrame
import app.filmy.ui.ErrorState
import app.filmy.ui.Eyebrow
import app.filmy.ui.FButton
import app.filmy.ui.Focusable
import app.filmy.ui.IconBtn
import app.filmy.ui.Icons
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.PosterCard
import app.filmy.ui.PosterImage
import app.filmy.ui.autoFocus
import app.filmy.ui.nav
import app.filmy.ui.rememberLoader
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class PersonSort(val label: String) { Popular("Popular"), Newest("Newest"), Rated("Top rated") }

private class PersonTab(val label: String, val films: List<Movie>)

/** A character name that means the person appears as themself: interviews, documentaries, archive footage. */
private val AS_SELF = Regex("""\bsel(f|ves)\b|\b(him|her|them)sel(f|ves)\b|\barchive\b""", RegexOption.IGNORE_CASE)

/** News, reality and talk shows: with no character named, the person was on as themself. */
private val AS_SELF_SERIES = setOf(10763, 10764, 10767)

private fun isAsSelf(m: Movie) =
    m.character?.let { AS_SELF.containsMatchIn(it) } ?: (m.isSeries && m.genreIds.any { it in AS_SELF_SERIES })

/** Films and series each get a tab for what the person is known for; the other roles keep the two together. */
private fun tabsOf(p: PersonDetails): List<PersonTab> {
    val dated = { l: List<Movie> -> l.filter { it.year.isNotEmpty() } }
    val (selfFilms, actedFilms) = dated(p.acting).partition(::isAsSelf)
    val (selfSeries, actedSeries) = dated(p.actingSeries).partition(::isAsSelf)
    val directedFilms = dated(p.directing)
    val directedSeries = dated(p.directingSeries)
    val selfLabel = when (p.gender) { 1 -> "As herself"; 2 -> "As himself"; else -> "As themself" }
    val main = if (p.knownFor == "Directing") {
        listOf(PersonTab("Movies", directedFilms), PersonTab("Series", directedSeries), PersonTab("Acting", actedFilms + actedSeries))
    } else {
        listOf(PersonTab("Movies", actedFilms), PersonTab("Series", actedSeries), PersonTab("Directing", directedFilms + directedSeries))
    }
    return (main + PersonTab(selfLabel, selfFilms + selfSeries)).filter { it.films.isNotEmpty() }
}

/** "Acting · Directing", the one the person is known for first. */
private fun rolesOf(p: PersonDetails): String {
    val acting = "Acting".takeIf { (p.acting + p.actingSeries).any { it.year.isNotEmpty() && !isAsSelf(it) } }
    val directing = "Directing".takeIf { (p.directing + p.directingSeries).any { it.year.isNotEmpty() } }
    val roles = if (p.knownFor == "Directing") listOf(directing, acting) else listOf(acting, directing)
    return roles.filterNotNull().joinToString(" · ")
}

private fun sorted(films: List<Movie>, sort: PersonSort, today: String): List<Movie> {
    val upcoming = { m: Movie -> m.releaseDate > today }
    return when (sort) {
        // What isn't out yet goes last: TMDB ranks it as popular, but there is nothing to watch.
        // A series they only dropped in on for an episode or two follows the ones they were really in.
        PersonSort.Popular -> films.sortedWith(compareBy<Movie> { upcoming(it) }.thenBy { it.episodes in 1..2 }.thenByDescending { it.popularity })
        PersonSort.Newest -> films.sortedByDescending { it.releaseDate }
        PersonSort.Rated -> films.sortedWith(compareBy<Movie> { upcoming(it) }.thenByDescending { it.votes >= 50 }.thenByDescending { it.rating })
    }
}

private fun longDate(date: String): String =
    runCatching { LocalDate.parse(date).format(DateTimeFormatter.ofPattern("d MMMM yyyy")) }.getOrDefault(date)

@Composable
fun PersonScreen(id: Int) {
    val loader = rememberLoader(id) { di.tmdb.person(id) }
    val p = loader.value
    when {
        p != null -> PersonPage(p)
        loader.error != null -> ErrorState(loader.error?.message ?: "Couldn't load this person.", loader.reload)
        else -> LoadingState()
    }
}

/** The grid is scrolled by hand on a TV (the focused row goes to the top), so focus must not scroll it too. */
@OptIn(ExperimentalFoundationApi::class)
private val stayPut = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonPage(p: PersonDetails) {
    val tv = LocalIsTv.current
    val d = LocalDimens.current
    val nav = nav()
    val scope = rememberCoroutineScope()
    val lib by di.library.state.collectAsState()
    val today = remember { LocalDate.now().toString() }
    val tabs = remember(p) { tabsOf(p) }
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableStateOf(PersonSort.Popular) }
    val tab = tabs.getOrNull(tabIndex)
    val films = remember(tab, sort) { tab?.let { sorted(it.films, sort, today) }.orEmpty() }
    var readBio by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()

    val pickTab: (Int) -> Unit = { i ->
        if (i != tabIndex) {
            tabIndex = i
            scope.launch { grid.scrollToItem(0) }
        }
    }
    val pickSort: (PersonSort) -> Unit = { s ->
        if (s != sort) {
            sort = s
            scope.launch { grid.scrollToItem(0) }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // As many posters across as fit at about the usual size, never fewer than three.
        val columns = ((maxWidth - d.pad * 2 + d.gap) / (d.posterW + d.gap)).toInt().coerceAtLeast(3)
        val cardW = (maxWidth - d.pad * 2 - d.gap * (columns - 1)) / columns

        val caption = { m: Movie ->
            val year = if (m.releaseDate > today) "Coming ${m.year}" else m.year
            listOfNotNull(year, m.character).joinToString(" · ")
        }
        val card: @Composable (Movie, Modifier, ((Movie) -> Unit)?) -> Unit = { m, modifier, onFocus ->
            PosterCard(
                m, { nav.movie(m.id) }, modifier = modifier, width = cardW, onFocus = onFocus, caption = caption(m),
                seen = m.id in lib.watchedIds, saved = m.id in lib.savedIds,
            )
        }

        if (tv) TvBody(p, tabs, tabIndex, pickTab, sort, pickSort, films, columns, grid, { readBio = true }, card)
        else PhoneBody(p, tabs, tabIndex, pickTab, sort, pickSort, films, columns, grid, { readBio = true }, card)
    }

    if (readBio) BioDialog(p.name, p.bio) { readBio = false }
}

/**
 * TV: header, then the tabs, then the grid, stacked. The header makes way once the remote is below the first
 * row and is back as soon as it returns there, so it can always be reached again.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun TvBody(
    p: PersonDetails,
    tabs: List<PersonTab>,
    tabIndex: Int,
    pickTab: (Int) -> Unit,
    sort: PersonSort,
    pickSort: (PersonSort) -> Unit,
    films: List<Movie>,
    columns: Int,
    grid: LazyGridState,
    onReadBio: () -> Unit,
    card: @Composable (Movie, Modifier, ((Movie) -> Unit)?) -> Unit,
) {
    val d = LocalDimens.current
    val scope = rememberCoroutineScope()
    var row by rememberSaveable { mutableIntStateOf(0) }
    // The film last under the remote, to return to it after its own page.
    var lastId by rememberSaveable { mutableStateOf<Int?>(null) }
    val entryId = remember { lastId ?: films.firstOrNull()?.id }
    val entry = remember { FocusRequester() }
    val selectedTab = remember { FocusRequester() }
    val compact = row > 0

    val toTop = {
        row = 0
        scope.launch { grid.animateScrollToItem(0) }
        Unit
    }

    LaunchedEffect(Unit) {
        val at = films.indexOfFirst { it.id == entryId }
        if (at >= 0) grid.scrollToItem(at / columns * columns)
        delay(150)
        try {
            if (at >= 0) entry.requestFocus() else selectedTab.requestFocus()
        } catch (_: Exception) {
        }
    }

    Column(Modifier.fillMaxSize()) {
        AnimatedVisibility(!compact, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            PersonHeader(p, onReadBio, Modifier.padding(top = 24.dp).onFocusChanged { if (it.hasFocus) toTop() })
        }
        Row(
            Modifier.fillMaxWidth().padding(start = d.pad, end = d.pad, top = if (compact) 16.dp else 10.dp, bottom = 4.dp)
                .onFocusChanged { if (it.hasFocus) toTop() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(compact, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
                NameChip(p, Modifier.padding(end = 24.dp))
            }
            // Coming up from the posters lands on the open tab, not whichever happens to be nearest.
            Row(Modifier.focusProperties { enter = { selectedTab } }.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { i, t ->
                    TabPill(t.label, t.films.size, i == tabIndex, { pickTab(i) }, if (i == tabIndex) Modifier.focusRequester(selectedTab) else Modifier)
                }
            }
            Spacer(Modifier.weight(1f))
            if (films.size > 1) SortPills(sort, pickSort)
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides stayPut) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = grid,
                modifier = Modifier.fillMaxWidth().weight(1f),
                // Deep enough at the bottom for the last row to reach the top like every other.
                contentPadding = PaddingValues(start = d.pad, end = d.pad, top = 12.dp, bottom = 220.dp),
                horizontalArrangement = Arrangement.spacedBy(d.gap),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(films, key = { _, m -> m.id }) { i, m ->
                    card(m, if (m.id == entryId) Modifier.focusRequester(entry) else Modifier) {
                        lastId = m.id
                        row = i / columns
                        scope.launch { grid.animateScrollToItem(i / columns * columns) }
                    }
                }
            }
        }
    }
}

/** Phone: one scroll. The header goes up with it and the tabs stay under the top bar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneBody(
    p: PersonDetails,
    tabs: List<PersonTab>,
    tabIndex: Int,
    pickTab: (Int) -> Unit,
    sort: PersonSort,
    pickSort: (PersonSort) -> Unit,
    films: List<Movie>,
    columns: Int,
    grid: LazyGridState,
    onReadBio: () -> Unit,
    card: @Composable (Movie, Modifier, ((Movie) -> Unit)?) -> Unit,
) {
    val d = LocalDimens.current
    val nav = nav()
    val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Back, "Back", { nav.back() }, size = 40.dp)
            if (scrolled) Text(p.name, color = C.Fg, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = grid,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = d.pad, end = d.pad, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(d.gap),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { PersonHeader(p, onReadBio) }
            stickyHeader {
                Row(Modifier.fillMaxWidth().background(C.Bg).horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tabs.forEachIndexed { i, t -> TabPill(t.label, t.films.size, i == tabIndex, { pickTab(i) }) }
                }
            }
            if (films.size > 1) item(span = { GridItemSpan(maxLineSpan) }) { SortPills(sort, pickSort) }
            itemsIndexed(films, key = { _, m -> m.id }) { _, m -> card(m, Modifier, null) }
        }
    }
}

/** Photo, name, dates and the start of the biography. */
@Composable
private fun PersonHeader(p: PersonDetails, onReadBio: () -> Unit, modifier: Modifier = Modifier) {
    val tv = LocalIsTv.current
    val d = LocalDimens.current
    var cut by remember(p.id) { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().padding(horizontal = if (tv) d.pad else 0.dp), horizontalArrangement = Arrangement.spacedBy(if (tv) 20.dp else 14.dp)) {
        Box(Modifier.size(if (tv) 112.dp else 84.dp).clip(CircleShape)) { PosterImage(p.photo, p.name.take(1), Modifier.fillMaxSize()) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val roles = remember(p) { rolesOf(p) }
            if (roles.isNotEmpty()) Eyebrow(roles)
            Text(p.name, color = C.Fg, style = if (tv) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineMedium, maxLines = 2)
            val facts = listOfNotNull(p.birthday?.let { "Born ${longDate(it)}" }, p.deathday?.let { "Died ${longDate(it)}" }, p.place).joinToString("  ·  ")
            if (facts.isNotEmpty()) Text(facts, color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            if (p.bio.isNotEmpty()) {
                Text(p.bio, color = C.Fg.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = { cut = it.hasVisualOverflow })
                if (cut) FButton("Read more", onReadBio, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Who this page is about, once the header has made way. */
@Composable
private fun NameChip(p: PersonDetails, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(34.dp).clip(CircleShape)) { PosterImage(p.photo, p.name.take(1), Modifier.fillMaxSize()) }
        Text(p.name, color = C.Fg, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp))
    }
}

/** A tab or a sort choice. The chosen one is filled quietly, so it can't be mistaken for where the remote is. */
@Composable
internal fun TabPill(text: String, count: Int?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, small: Boolean = false) {
    val tv = LocalIsTv.current
    Focusable(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(50), focusScale = 1.05f, ring = tv) { focused ->
        val bg = when {
            tv && focused -> C.Focus
            selected -> if (tv) C.Container else C.Accent
            else -> C.Surface2
        }
        val fg = if ((tv && focused) || (!tv && selected)) C.Bg else C.Fg
        Row(
            Modifier.background(bg).padding(horizontal = if (small) 11.dp else 15.dp, vertical = if (small) 5.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text, color = fg, style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.titleSmall, maxLines = 1)
            if (count != null) Text("$count", color = fg.copy(alpha = 0.65f), style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun SortPills(sort: PersonSort, pick: (PersonSort) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Sort", color = C.Dim, style = MaterialTheme.typography.bodySmall)
        PersonSort.entries.forEach { s -> TabPill(s.label, null, s == sort, { pick(s) }, small = true) }
    }
}

/** The whole biography. On a TV, Up and Down scroll it while the remote stays on Close. */
@Composable
private fun BioDialog(name: String, bio: String, onDismiss: () -> Unit) {
    val tv = LocalIsTv.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    DialogFrame(onDismiss, if (tv) Modifier.widthIn(min = 640.dp) else Modifier.padding(16.dp)) {
        Text(name, color = C.Fg, style = MaterialTheme.typography.headlineSmall)
        Box(Modifier.heightIn(max = if (tv) 320.dp else 420.dp).verticalScroll(scroll)) {
            Text(bio, color = C.Fg.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
        }
        FButton("Close", onDismiss, modifier = Modifier.autoFocus(tv).onPreviewKeyEvent { e ->
            val step = when (e.key) {
                Key.DirectionDown -> 240f
                Key.DirectionUp -> -240f
                else -> return@onPreviewKeyEvent false
            }
            if (e.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(step) }
            true
        })
    }
}
