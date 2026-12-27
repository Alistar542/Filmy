package app.filmy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.filmy.data.Availability
import app.filmy.data.GENRES
import app.filmy.data.LANGUAGES
import app.filmy.data.Movie
import app.filmy.data.SORTS
import app.filmy.data.TV_GENRES
import app.filmy.data.TV_SORTS
import app.filmy.data.genreName
import app.filmy.data.languageName
import app.filmy.di
import app.filmy.ui.BrowsePreset
import app.filmy.ui.C
import app.filmy.ui.Chip
import app.filmy.ui.EmptyState
import app.filmy.ui.ErrorState
import app.filmy.ui.FButton
import app.filmy.ui.Icons
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalDimens
import app.filmy.ui.MovieMenu
import app.filmy.ui.PickerDialog
import app.filmy.ui.PosterCard
import app.filmy.ui.bleed
import app.filmy.ui.ScreenTitle
import app.filmy.ui.nav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class BrowseViewModel(private val series: Boolean = false) : ViewModel() {
    var genres by mutableStateOf<Set<Int>>(emptySet())
    var language by mutableStateOf("")
    var sort by mutableStateOf("popularity.desc")
    var minRating by mutableStateOf(6.0)
    var hideSeen by mutableStateOf(true)
    var title by mutableStateOf<String?>(null)
    // Series have no cinema run to wait out.
    val defaultAvailability = if (series) Availability.Everything else Availability.OutOfCinemas
    var availability by mutableStateOf(defaultAvailability)

    var items by mutableStateOf<List<Movie>>(emptyList())
    var total by mutableStateOf(0)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    private var page = 0
    private var totalPages = 1
    private var job: Job? = null
    private var gen = 0

    init {
        reload()
    }

    fun reload() {
        job?.cancel()
        gen++
        items = emptyList()
        page = 0
        totalPages = 1
        total = 0
        error = null
        loading = false
        loadMore()
    }

    val canLoadMore get() = !loading && page < totalPages

    fun loadMore() {
        if (loading || page >= totalPages) return
        loading = true
        val g = gen
        job = viewModelScope.launch {
            try {
                val r = if (series) di.tmdb.discoverSeries(genres.toList(), language, minRating, sort, page + 1, availability == Availability.OnOtt)
                else di.tmdb.discover(genres.toList(), language, minRating, sort, page + 1, availability)
                if (g != gen) return@launch
                items = (items + r.results).distinctBy { it.id }
                page = r.page
                totalPages = r.totalPages
                total = r.totalResults
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (g == gen) error = e.message ?: "Couldn't load ${if (series) "series" else "films"}."
            } finally {
                if (g == gen) loading = false
            }
        }
    }
}

/**
 * Calls [onMore] when the grid is scrolled close to its end, and again after each page arrives if it still
 * is: a TV shows enough posters that one new page doesn't always move the end out of reach.
 */
@Composable
fun LoadMoreEffect(state: LazyGridState, loaded: Int, onMore: () -> Unit) {
    LaunchedEffect(state, loaded) {
        // Let the new page be laid out before measuring.
        withFrameNanos {}
        snapshotFlow {
            val info = state.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 14
        }.distinctUntilChanged().collect { near -> if (near) onMore() }
    }
}

@Composable
fun BrowseScreen(series: Boolean = false) {
    val vm: BrowseViewModel = viewModel(key = if (series) "series" else "films") { BrowseViewModel(series) }
    val genreList = if (series) TV_GENRES else GENRES
    val sorts = if (series) TV_SORTS else SORTS
    val noun = if (series) "series" else "films"
    val lib by di.library.state.collectAsState()
    val nav = nav()
    val d = LocalDimens.current
    val gridState = rememberLazyGridState()
    var menu by remember { mutableStateOf<Movie?>(null) }
    var picker by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (!series && BrowsePreset.pending) {
            BrowsePreset.pending = false
            vm.genres = BrowsePreset.genres.toSet()
            vm.title = BrowsePreset.title
            vm.language = ""
            vm.reload()
        }
    }

    val visible = remember(vm.items, vm.hideSeen, lib.watchedIds) { if (vm.hideSeen) vm.items.filter { it.id !in lib.watchedIds } else vm.items }
    // Hiding seen films can leave a page nearly empty: keep fetching until there is something to look at.
    LaunchedEffect(visible.size, vm.items.size, vm.loading) {
        if (visible.size < 18 && vm.canLoadMore) vm.loadMore()
    }
    LoadMoreEffect(gridState, vm.items.size) { vm.loadMore() }

    // Moving back up to the filters only scrolls far enough to show them, which left the title cut off.
    var headerFocused by remember { mutableStateOf(false) }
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
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 6.dp).onFocusChanged { headerFocused = it.hasFocus }) {
                ScreenTitle(vm.title ?: if (series) "Series" else "Browse", subtitle = if (vm.total > 0 && vm.availability != Availability.OutOfCinemas) "${"%,d".format(vm.total)} $noun" else null)
                LazyRow(Modifier.bleed(d.focusRoom), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = d.focusRoom, vertical = 8.dp)) {
                    item { Chip(if (vm.genres.isEmpty()) "Genre" else vm.genres.take(2).joinToString(", ") { genreName(it) } + if (vm.genres.size > 2) " +${vm.genres.size - 2}" else "", { picker = "genre" }, selected = vm.genres.isNotEmpty()) }
                    item { Chip(if (vm.language.isEmpty()) "Language" else languageName(vm.language), { picker = "language" }, selected = vm.language.isNotEmpty()) }
                    item { Chip(sorts.first { it.value == vm.sort }.label, { picker = "sort" }) }
                    item { Chip(if (vm.minRating > 0) "Rating ${vm.minRating.toInt()}+" else "Any rating", { picker = "rating" }, selected = vm.minRating >= 7) }
                    item { Chip(vm.availability.label, { picker = "availability" }, selected = vm.availability == Availability.OnOtt) }
                    item { Chip(if (vm.hideSeen) "Hiding seen" else "Showing seen", { vm.hideSeen = !vm.hideSeen }, selected = vm.hideSeen, icon = Icons.Check) }
                    if (vm.genres.isNotEmpty() || vm.language.isNotEmpty() || vm.title != null || vm.availability != vm.defaultAvailability) item {
                        Chip("Reset", { vm.genres = emptySet(); vm.language = ""; vm.title = null; vm.availability = vm.defaultAvailability; vm.reload() }, icon = Icons.Close)
                    }
                }
            }
        }
        items(visible, key = { it.id }) { m ->
            PosterCard(
                m, { nav.movie(m.id) },
                onLongClick = { menu = m },
                seen = m.id in lib.watchedIds,
                saved = m.id in lib.savedIds,
            )
        }
        if (vm.error != null && visible.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().height(260.dp)) { ErrorState(vm.error ?: "", { vm.reload() }) }
        } else if (vm.loading) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().height(120.dp)) { LoadingState() }
        } else if (visible.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().height(260.dp)) { EmptyState("Nothing here", "No $noun match these filters. Try fewer filters or a lower rating.") }
        }
    }

    menu?.let { MovieMenu(it, { menu = null }) }
    when (picker) {
        "genre" -> PickerDialog(
            "Genres", genreList.map { it.name to it.id }, vm.genres, multi = true,
            onPick = { id -> vm.genres = if (id in vm.genres) vm.genres - id else vm.genres + id; vm.title = null; vm.reload() },
            onDismiss = { picker = null },
            onClear = { vm.genres = emptySet(); vm.reload() },
        )
        "language" -> PickerDialog(
            "Original language", listOf("Any language" to "") + LANGUAGES.map { it.name to it.code }, setOf(vm.language), multi = false,
            onPick = { vm.language = it; vm.reload() }, onDismiss = { picker = null },
        )
        "sort" -> PickerDialog(
            "Sort by", sorts.map { it.label to it.value }, setOf(vm.sort), multi = false,
            onPick = { vm.sort = it; vm.reload() }, onDismiss = { picker = null },
        )
        "availability" -> PickerDialog(
            "Availability", Availability.entries.filter { !series || it != Availability.OutOfCinemas }.map { it.label to it }, setOf(vm.availability), multi = false,
            onPick = { vm.availability = it; vm.reload() }, onDismiss = { picker = null },
        )
        "rating" -> PickerDialog(
            "Minimum rating", listOf("Any rating" to 0.0, "6+" to 6.0, "7+" to 7.0, "8+" to 8.0), setOf(vm.minRating), multi = false,
            onPick = { vm.minRating = it; vm.reload() }, onDismiss = { picker = null },
        )
    }
}
