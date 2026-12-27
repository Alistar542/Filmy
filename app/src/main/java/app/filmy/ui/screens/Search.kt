package app.filmy.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.filmy.data.ApiException
import app.filmy.data.Movie
import app.filmy.data.SearchOutcome
import app.filmy.di
import app.filmy.ui.C
import app.filmy.ui.ErrorState
import app.filmy.ui.FButton
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import app.filmy.ui.IconBtn
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.MovieMenu
import app.filmy.ui.PosterCard
import app.filmy.ui.PosterImage
import app.filmy.ui.bleed
import app.filmy.ui.TextEntryDialog
import app.filmy.ui.nav
import app.filmy.ui.rowBringIntoViewSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SearchViewModel : ViewModel() {
    var query by mutableStateOf("")
    var outcome by mutableStateOf<SearchOutcome?>(null)
    var items by mutableStateOf<List<Movie>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var typed by mutableStateOf("")
    var trending by mutableStateOf<List<Movie>>(emptyList())
    var series by mutableStateOf<List<Movie>>(emptyList())
    /** The results the grid was last wound back to the top for. */
    var scrolledFor: SearchOutcome? = null
    /** The card a film or series was opened from, so Back can return to it. */
    var opened: String? = null

    private var page = 1
    private var totalPages = 1
    private var searchAs = ""
    private var job: Job? = null
    private var gen = 0

    fun updateQuery(q: String) {
        query = q
        job?.cancel()
        gen++
        val g = gen
        val t = q.trim()
        if (t.length < 2) {
            outcome = null; items = emptyList(); series = emptyList(); loading = false; error = null
            return
        }
        loading = true
        job = viewModelScope.launch {
            delay(380) // wait for the typing to pause
            run(t, exact = false, g)
        }
    }

    /** "Search instead for …": the exact words, without typo correction. */
    fun searchExact() {
        val t = query.trim()
        job?.cancel()
        gen++
        val g = gen
        loading = true
        job = viewModelScope.launch { run(t, exact = true, g) }
    }

    private suspend fun run(q: String, exact: Boolean, g: Int) {
        try {
            val (r, shows) = coroutineScope {
                val films = async { di.discovery.search(q, 1, exact) }
                val tv = async { searchShows(q) }
                val found = films.await()
                // Nothing under the typed words: try the spelling the film search settled on.
                found to tv.await().ifEmpty { found.corrected?.let { searchShows(it) }.orEmpty() }
            }
            if (g != gen) return
            series = shows
            outcome = r
            items = r.results
            page = 1
            totalPages = r.totalPages
            searchAs = r.searchAs.ifEmpty { q }
            typed = q
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (g == gen) error = e.message ?: "Search failed."
        } finally {
            if (g == gen) loading = false
        }
    }

    private suspend fun searchShows(q: String): List<Movie> = try {
        di.tmdb.searchSeries(q).filter { it.poster != null }.distinctBy { it.id }.take(20)
    } catch (e: ApiException) {
        emptyList()
    }

    fun loadMore() {
        if (loading || page >= totalPages || items.isEmpty()) return
        loading = true
        val g = gen
        viewModelScope.launch {
            try {
                val r = di.discovery.search(searchAs, page + 1, exact = true)
                if (g != gen) return@launch
                items = (items + r.results).distinctBy { it.id }
                page += 1
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                if (g == gen) loading = false
            }
        }
    }
}

internal val keyRows = listOf("abcdef", "ghijkl", "mnopqr", "stuvwx", "yz1234", "567890")

@Composable
fun SearchScreen() {
    val vm: SearchViewModel = viewModel()
    val tv = LocalIsTv.current
    LaunchedEffect(Unit) {
        if (vm.trending.isEmpty()) try { vm.trending = di.tmdb.trending(1).results } catch (_: Exception) {}
    }
    if (tv) SearchTv(vm) else SearchPhone(vm)
}

@Composable
private fun SearchTv(vm: SearchViewModel) {
    var systemKeyboard by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(310.dp).fillMaxSize().padding(start = 28.dp, top = 24.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Search", color = C.Fg, style = MaterialTheme.typography.headlineMedium)
            Box(Modifier.fillMaxWidth().height(44.dp).background(C.Surface2, RoundedCornerShape(50)).border(2.dp, C.Accent, RoundedCornerShape(50)).padding(horizontal = 18.dp), contentAlignment = Alignment.CenterStart) {
                if (vm.query.isEmpty()) Text("Film, series or actor", color = C.Dim, style = MaterialTheme.typography.bodyMedium)
                else Text(vm.query, color = C.Fg, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                keyRows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { ch -> KeyButton(ch.toString().uppercase(), Modifier.size(38.dp)) { vm.updateQuery(vm.query + ch) } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeyButton("SPACE", Modifier.width(84.dp).height(38.dp)) { if (vm.query.isNotEmpty() && !vm.query.endsWith(" ")) vm.updateQuery(vm.query + " ") }
                    KeyButton(null, Modifier.width(84.dp).height(38.dp), Icons.Backspace) { vm.updateQuery(vm.query.dropLast(1)) }
                    KeyButton("CLEAR", Modifier.width(84.dp).height(38.dp)) { vm.updateQuery("") }
                }
            }
            FButton("TV keyboard / voice", { systemKeyboard = true }, icon = Icons.Keyboard, modifier = Modifier.padding(top = 4.dp))
        }
        SearchResults(vm, Modifier.weight(1f).fillMaxSize())
    }
    if (systemKeyboard) TextEntryDialog("Search", vm.query, onDone = { vm.updateQuery(it) }, onDismiss = { systemKeyboard = false }, hint = "Film, series or actor", confirmLabel = "Search")
}

@Composable
internal fun KeyButton(label: String?, modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val tv = LocalIsTv.current
    // Small letters on a TV, as on its own keyboard.
    val text = label.orEmpty().let { if (!tv) it else it.lowercase().let { l -> if (l.length > 1) l.replaceFirstChar(Char::uppercase) else l } }
    Focusable(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(if (tv) 10.dp else 6.dp), focusScale = 1.08f, ring = tv) { focused ->
        Box(Modifier.fillMaxSize().background(if (focused) C.Focus else C.Surface2), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, "Delete", tint = if (focused) C.Bg else C.Fg, modifier = Modifier.size(20.dp))
            else Text(text, color = if (focused) C.Bg else C.Fg, style = if (label.orEmpty().length > 1) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SearchPhone(vm: SearchViewModel) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp).background(C.Surface2, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Search, null, tint = C.Muted, modifier = Modifier.size(22.dp))
            BasicTextField(
                value = vm.query,
                onValueChange = { vm.updateQuery(it) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = C.Fg),
                cursorBrush = SolidColor(C.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box { if (vm.query.isEmpty()) Text("Film, series or actor", color = C.Dim, style = MaterialTheme.typography.bodyLarge); inner() }
                },
            )
            if (vm.query.isNotEmpty()) IconBtn(Icons.Close, "Clear", { vm.updateQuery("") }, size = 30.dp)
        }
        SearchResults(vm, Modifier.weight(1f).fillMaxWidth())
    }
}

/** Title and year under a poster, with the gap above them. */
private val captionHeight = 52.dp

/**
 * On a TV the grid does not follow focus by itself: each card asks for its own row to be put at the top,
 * so the row above is either wholly on screen or wholly gone, never sliced.
 */
@OptIn(ExperimentalFoundationApi::class)
private val stayPut = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResults(vm: SearchViewModel, modifier: Modifier = Modifier) {
    val d = LocalDimens.current
    val tv = LocalIsTv.current
    val nav = nav()
    val lib by di.library.state.collectAsState()
    val state = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<Movie?>(null) }
    LoadMoreEffect(state, vm.items.size) { vm.loadMore() }

    val searching = vm.query.trim().length >= 2
    val list = if (searching) vm.items else vm.trending
    val o = vm.outcome
    val person = if (searching) o?.person else null
    val shown = if (person != null && list.isEmpty()) person.films else list
    val series = if (searching) vm.series else emptyList()
    val corrected = if (searching) o?.corrected else null
    val extras = corrected != null || person != null
    val seriesAt = if (extras) 1 else 0
    val filmsAt = seriesAt + if (series.isNotEmpty()) 1 else 0

    // New results start from the top; coming back from a film keeps your place.
    LaunchedEffect(o) {
        if (o !== vm.scrolledFor) {
            vm.scrolledFor = o
            state.scrollToItem(0)
        }
    }
    // Coming back from a film, the remote lands on its card again instead of the side menu.
    val back = remember { FocusRequester() }
    var returnTo by remember { mutableStateOf(if (tv) vm.opened else null) }
    LaunchedEffect(Unit) {
        vm.opened = null
        if (returnTo == null) return@LaunchedEffect
        delay(250) // after the screen has faded in
        try { back.requestFocus() } catch (_: Exception) {}
        returnTo = null
    }
    fun open(card: String, id: Int) {
        vm.opened = card
        nav.movie(id)
    }
    fun returning(card: String) = if (returnTo == card) Modifier.focusRequester(back) else Modifier
    fun snap(index: Int) {
        if (tv) scope.launch { state.animateScrollToItem(index) }
    }

    val start = if (tv) 12.dp else d.pad
    Column(modifier) {
        // The heading stays put; only the posters scroll, underneath it.
        Row(
            Modifier.fillMaxWidth().padding(start = start, end = d.pad, top = if (tv) 24.dp else 0.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val heading = when {
                !searching -> "Popular right now"
                corrected != null -> "Showing results for $corrected"
                shown.isNotEmpty() || series.isNotEmpty() -> "Results for “${vm.typed}”"
                vm.loading -> "Searching…"
                else -> "Results"
            }
            Text(heading, color = C.Fg, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (vm.loading && (shown.isNotEmpty() || series.isNotEmpty())) CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Cards are sized to their grid cell, so posters keep their 2:3 shape.
            val room = maxWidth - start - d.pad
            val columns = if (tv) 4 else ((room + d.gap) / (d.posterW + d.gap)).toInt().coerceAtLeast(1)
            val cardW = (room - d.gap * (columns - 1)) / columns
            // Enough space at the end for the last row to reach the top too.
            val bottom = if (tv) (maxHeight - cardW * 1.5f - captionHeight).coerceAtLeast(40.dp) else 40.dp
            val rowSpec = rowBringIntoViewSpec(4.dp, 24.dp)

            CompositionLocalProvider(LocalBringIntoViewSpec provides if (tv) stayPut else LocalBringIntoViewSpec.current) {
                LazyVerticalGrid(
                    state = state,
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    // The top padding is smaller than the row gap, so nothing of the row above shows.
                    contentPadding = PaddingValues(start = start, end = d.pad, top = 14.dp, bottom = bottom),
                    horizontalArrangement = Arrangement.spacedBy(d.gap),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (extras) item(key = "extras", span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (corrected != null) FButton("Search instead for “${vm.typed}”", { vm.searchExact() }, icon = Icons.Search, onFocusChange = { if (it) snap(0) })
                            if (person != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Focusable(onClick = { nav.person(person.id) }, shape = CircleShape, modifier = Modifier.size(56.dp), onFocusChange = { if (it) snap(0) }) { PosterImage(person.photo, person.name.take(1), Modifier.fillMaxSize()) }
                                Column {
                                    Text("Films with ${person.name}", color = C.Fg, style = MaterialTheme.typography.titleMedium)
                                    Text("Select their picture for the full filmography", color = C.Dim, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (series.isNotEmpty()) item(key = "series", span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Series", color = C.Fg, style = MaterialTheme.typography.titleMedium)
                            CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                                LazyRow(Modifier.bleed(d.focusRoom), horizontalArrangement = Arrangement.spacedBy(d.gap), contentPadding = PaddingValues(horizontal = d.focusRoom, vertical = 12.dp)) {
                                    items(items = series, key = { it.id }) { m ->
                                        PosterCard(m, { open("series${m.id}", m.id) }, returning("series${m.id}"), width = cardW, onLongClick = { menu = m }, onFocus = { snap(seriesAt) }, seen = m.id in lib.watchedIds, saved = m.id in lib.savedIds)
                                    }
                                }
                            }
                            if (shown.isNotEmpty()) Text("Films", color = C.Fg, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    itemsIndexed(shown, key = { _, m -> m.id }) { i, m ->
                        PosterCard(m, { open("film${m.id}", m.id) }, returning("film${m.id}"), width = cardW, onLongClick = { menu = m }, onFocus = { snap(filmsAt + i) }, seen = m.id in lib.watchedIds, saved = m.id in lib.savedIds)
                    }
                    if (searching && !vm.loading && vm.error == null && shown.isEmpty() && vm.series.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("Nothing found for “${vm.query.trim()}”. Check the spelling or try a shorter name.", color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Start)
                    }
                }
            }
            if (vm.loading && list.isEmpty() && vm.series.isEmpty()) LoadingState()
            if (vm.error != null && list.isEmpty() && vm.series.isEmpty()) ErrorState(vm.error ?: "", { vm.updateQuery(vm.query) })
        }
    }
    menu?.let { MovieMenu(it, { menu = null }) }
}
