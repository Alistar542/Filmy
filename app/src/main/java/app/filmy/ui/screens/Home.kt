package app.filmy.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.Job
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.unit.sp
import app.filmy.ui.PosterCard
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.filmy.di
import app.filmy.data.ApiException
import app.filmy.data.Channel
import app.filmy.data.GENRES
import app.filmy.data.LiveTvSource
import app.filmy.data.LibraryState
import app.filmy.data.LiveTvStore
import app.filmy.data.TV_NOISE_GENRES
import app.filmy.data.isSeries
import app.filmy.data.tmdbId
import app.filmy.data.MOODS
import app.filmy.data.Movie
import app.filmy.data.genreName
import app.filmy.data.languageName
import app.filmy.ui.BrowseTab
import app.filmy.ui.C
import app.filmy.ui.Chip
import app.filmy.ui.ContentRow
import app.filmy.ui.ErrorState
import app.filmy.ui.FButton
import app.filmy.ui.Icons
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.MovieMenu
import app.filmy.ui.MovieRow
import app.filmy.ui.RatingChip
import app.filmy.ui.Routes
import app.filmy.ui.Serif
import app.filmy.ui.SheetAction
import app.filmy.ui.nav
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** True until the first time Home puts focus on a film, so the TV starts with something selected (but never steals focus later). */
object StartFocus {
    var home = true
}

/** The poster whose menu was opened, and its place then. */
data class Held(val row: String, val rowAt: Int, val movie: Int, val at: Int, val arrows: Int, val lists: Any? = null)

class HomeViewModel : ViewModel() {
    var trending by mutableStateOf<List<Movie>?>(null)
    var cinemas by mutableStateOf<List<Movie>?>(null)
    var upcoming by mutableStateOf<List<Movie>?>(null)
    var personal by mutableStateOf<List<Movie>?>(null)
    var personalLoading by mutableStateOf(false)
    var because by mutableStateOf<List<Movie>?>(null)
    var becauseTitle by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var channels by mutableStateOf<List<Channel>?>(null)
    var channelsFailed by mutableStateOf(false)
    var trendingSeries by mutableStateOf<List<Movie>?>(null)
    val banner = Banner()
    var seriesPicks by mutableStateOf<List<Movie>?>(null)
    /** TV: the tab open in "For you" and in "At the cinema". */
    var forTab by mutableStateOf("picks")
    var cinemaTab by mutableStateOf("now")

    // The genre and language rows each show one tab at a time, fetched when first picked.
    var genreTabs by mutableStateOf<List<Int>>(emptyList())
    var genre by mutableStateOf(0)
    val genreFilms = mutableStateMapOf<Int, List<Movie>>()
    var languageTabs by mutableStateOf<List<String>>(emptyList())
    var language by mutableStateOf("")
    val languageFilms = mutableStateMapOf<String, List<Movie>>()

    private var seriesSeeds: List<Int>? = null
    private var picksVersion = 0
    private val loads = mutableListOf<Job>()

    // Where you were, so Back from a film puts the cursor on the same poster.
    val columnState = androidx.compose.foundation.lazy.LazyListState()
    val rowStates = HashMap<String, androidx.compose.foundation.lazy.LazyListState>()
    var lastRow: String? = null
    var lastMovie: Int? = null
    var lastChannel: String? = null
    val restore = FocusRequester()

    // A poster's menu can take that poster off the page ("I've seen it"). The cursor then goes to
    // whatever moved into its place, so these remember where it was.
    var held by mutableStateOf<Held?>(null)
    var landing by mutableStateOf<Pair<String, Any>?>(null)
    val landingFocus = FocusRequester()
    /** TV: the cursor is up on the banner's buttons rather than down in the rows. */
    var inBanner by mutableStateOf(true)

    init {
        load()
    }

    private fun <T> go(block: suspend () -> T, set: (T) -> Unit, onError: ((Exception) -> Unit)? = null) {
        loads += viewModelScope.launch {
            try {
                set(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError?.invoke(e)
            }
        }
    }

    fun load() {
        // "Try again" must not leave the first attempt running and filling things in twice.
        loads.forEach { it.cancel() }
        loads.clear()
        error = null
        seriesSeeds = null
        loadSeries()
        val history = di.library.state.value.history.map { it.movie }.filter { !it.isSeries }
        val taste = di.discovery.taste(history)

        go({ di.tmdb.trendingNow() }, { trending = it; app.filmy.data.TitleIndex.remember(it) }) { error = it.message }
        go({ di.tmdb.trendingSeries().filter { s -> s.genreIds.none { it in TV_NOISE_GENRES } } }, { trendingSeries = it }) { trendingSeries = emptyList() }
        go({ di.tmdb.inCinemas() }, { cinemas = it }) { cinemas = emptyList() }
        go({ di.tmdb.upcoming().results.sortedBy { it.releaseDate } }, { upcoming = it }) { upcoming = emptyList() }

        channelsFailed = false
        // The row shows as soon as the small list is in; languages (a far bigger file) follow.
        go({ LiveTvSource.playlist() }, { quick ->
            channels = quick
            go({ LiveTvSource.channels() }, { channels = it })
        }) { channelsFailed = true }

        history.firstOrNull()?.let { last ->
            becauseTitle = last.title
            go({ di.tmdb.recommendations(last.id) }, { because = it }) { because = emptyList() }
        }
        if (history.isNotEmpty()) refreshPicks(first = true)

        // The genre and language you watch most come first (this is a catalogue for Indian cinema first).
        genreTabs = (listOfNotNull(taste.topGenres.firstOrNull()) + listOf(28, 35, 53, 878, 18)).distinct().take(5)
        languageTabs = (listOfNotNull(taste.topLanguages.firstOrNull { it != "en" }) + listOf("hi", "ml", "ta", "te", "kn")).distinct().take(5)
        genreFilms.clear()
        languageFilms.clear()
        showGenre(genreTabs.first())
        showLanguage(languageTabs.first())
    }

    fun showGenre(id: Int) {
        genre = id
        if (!genreFilms[id].isNullOrEmpty()) return
        genreFilms.remove(id)
        go({ di.tmdb.discover(genres = listOf(id), minRating = 7.0).results }, { genreFilms[id] = it }) { genreFilms[id] = emptyList() }
    }

    fun showLanguage(code: String) {
        language = code
        if (!languageFilms[code].isNullOrEmpty()) return
        languageFilms.remove(code)
        go({ di.tmdb.discover(language = code, minRating = 6.5).results }, { languageFilms[code] = it }) { languageFilms[code] = emptyList() }
    }

    /** Series suggestions; worked out again only when what you're watching or have saved changes. */
    fun loadSeries() {
        val lib = di.library.state.value
        val seeds = seriesSeedsOf(lib)
        if (seeds.map { it.id } == seriesSeeds) return
        seriesSeeds = seeds.map { it.id }
        val history = lib.history.map { it.movie }
        val skip = (seeds + history).mapTo(HashSet()) { it.id }
        go({ di.discovery.seriesPicks(seeds, history, skip) }, { seriesPicks = it }) { if (seriesPicks == null) seriesPicks = emptyList() }
    }

    fun refreshPicks(first: Boolean = false) {
        val history = di.library.state.value.history.map { it.movie }.filter { !it.isSeries }
        if (history.isEmpty()) return
        if (!first) picksVersion++
        personalLoading = true
        viewModelScope.launch {
            try {
                personal = di.discovery.personalized(history, variety = if (picksVersion > 0) 0.35 else 0.0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (personal == null) personal = emptyList()
            } finally {
                personalLoading = false
            }
        }
    }
}

/** The series you're into, most relevant first: what you're watching, then seen, then saved. */
private fun seriesSeedsOf(lib: LibraryState): List<Movie> =
    (lib.series.values.sortedByDescending { it.at }.filter { it.watched.isNotEmpty() || it.positions.isNotEmpty() }.map { it.show } +
        lib.history.map { it.movie } + lib.watchlist.map { it.movie })
        .filter { it.isSeries }.distinctBy { it.id }

private enum class Kind { Normal, Continue, Ranked, Mood, Picks, Watchlist, Channels, Series, Genre, Language, Playlists, ForYou, Cinema }

/** The headings the rows are gathered under. */
private object Section {
    const val Resume = "Jump back in"
    const val Trending = "Trending now"
    const val Live = "Live now"
    const val ForYou = "For you"
    const val Cinema = "At the cinema"
    const val Explore = "Explore"
}

private class RowSpec(
    val key: String,
    val section: String,
    val title: String,
    val kind: Kind = Kind.Normal,
    val subtitle: String? = null,
    val movies: List<Movie> = emptyList(),
    val loading: Boolean = false,
    /** The line under a poster; the year when null. */
    val caption: ((Movie) -> String?)? = null,
    /** What the TV's top panel says about a film picked from this row. */
    val eyebrow: (Movie) -> String? = { null },
    /** The choices in a merged row's heading, and the one showing. */
    val tabs: List<String> = emptyList(),
    val tab: String = "",
)

/** What a row's scroll position is kept under: each tab has its own. */
private fun stateKey(row: RowSpec, vm: HomeViewModel) = when (row.kind) {
    Kind.Genre -> "genre:${vm.genre}"
    Kind.Language -> "language:${vm.language}"
    Kind.ForYou, Kind.Cinema -> "${row.key}:${row.tab}"
    else -> row.key
}

@Composable
fun HomeScreen() {
    val vm: HomeViewModel = viewModel()
    val lib by di.library.state.collectAsState()
    val keys by di.settings.keys.collectAsState()
    val nav = nav()

    if (keys.tmdb.isBlank()) {
        ErrorState("Add your free TMDB API key in Settings to load films.", null, action = { FButton("Open Settings", { nav.topLevel(Routes.Settings) }, primary = true) })
        return
    }
    if (vm.error != null && vm.trending == null) {
        ErrorState(vm.error ?: "Couldn't load films.", { vm.load() }, action = { FButton("Settings", { nav.topLevel(Routes.Settings) }) })
        return
    }

    val unseen: (List<Movie>?) -> List<Movie> = { l -> (l ?: emptyList()).filter { it.id !in lib.watchedIds } }
    val continuing = lib.continueWatching
    // Decided once per visit, so favouriting a tile doesn't reshuffle the row you're on.
    val context = LocalContext.current
    val profile = di.library.activeId.collectAsState().value.orEmpty()
    val order = remember(vm.channels != null, profile) {
        vm.channels?.let { all ->
            val store = LiveTvStore(context, profile)
            channelStrip(all, store.favourites.value, store.recent.value, di.discovery.taste(lib.history.map { it.movie }).topLanguages)
        }
    }
    // When the languages arrive the tiles keep their places and only their details are filled in.
    val strip = remember(order, vm.channels) {
        order?.let { o ->
            val byId = vm.channels.orEmpty().associateBy { it.id }
            ChannelStrip(o.channels.map { byId[it.id] ?: it }, o.favouriteCount)
        }
    }
    val films = lib.history.count { !it.movie.isSeries }
    val seriesSeeds = remember(lib.series, lib.history, lib.watchlist) { seriesSeedsOf(lib).map { it.id } }
    LaunchedEffect(seriesSeeds) { vm.loadSeries() }
    val made by di.playlists.state.collectAsState()
    LaunchedEffect(profile, lib.history.size, lib.plays.size) { if (profile.isNotEmpty()) di.playlists.ensure(profile, lib) }
    val playlists = if (made.profile == profile) made.lists else emptyList()

    val topFilms = vm.trending.orEmpty().take(10)
    // Well reviewed among what's trending, leaving out what the Top 10 already shows.
    val viral = remember(vm.trending) {
        vm.trending.orEmpty().drop(10).filter { it.rating >= 7 && it.votes >= 150 }
            .sortedByDescending { it.rating * kotlin.math.log10(it.popularity + 10) }
    }
    val today = java.time.LocalDate.now().toString()
    val continueMap = remember(lib.progress, lib.series, lib.history, lib.seenBefore) { continuing.associateBy { it.movie.id } }
    fun continueLabel(m: Movie): String? = continueMap[m.id]?.let { p ->
        val left = if (p.d > 0) "${p.minutesLeft} min left" else "up next"
        p.episode?.let { "${it.label} · $left" } ?: left
    }
    val like: (Movie) -> String? = { m -> m.because.firstOrNull()?.let { "like $it" } }
    val inLanguage: (Movie) -> String? = { m -> languageName(m.language) }

    val tvRow = if (vm.channelsFailed) null else RowSpec(
        "tv", if (continuing.isNotEmpty()) Section.Resume else Section.Live, "Live TV", Kind.Channels, loading = strip == null,
    )
    val tv = LocalIsTv.current
    val phoneRows = buildList {
        if (continuing.isNotEmpty()) {
            add(RowSpec("continue", Section.Resume, "Continue watching", Kind.Continue, movies = continuing.map { it.movie }, caption = ::continueLabel, eyebrow = { m -> "Continue watching" + (continueLabel(m)?.let { " · $it" } ?: "") }))
            // Live TV is one press down.
            tvRow?.let { add(it) }
        }
        add(RowSpec("top10", Section.Trending, "Top 10 films", Kind.Ranked, "streaming and rentable, today", topFilms, vm.trending == null, eyebrow = { m -> "#${topFilms.indexOfFirst { it.id == m.id } + 1} in films today" }))
        val series = vm.trendingSeries.orEmpty().take(10)
        add(RowSpec("topSeries", Section.Trending, "Top 10 series", Kind.Ranked, "this week", series, vm.trendingSeries == null, eyebrow = { m -> "#${series.indexOfFirst { it.id == m.id } + 1} in series this week" }))
        if (continuing.isEmpty()) tvRow?.let { add(it) }

        if (playlists.isNotEmpty()) add(RowSpec("playlists", Section.ForYou, "Your playlists", Kind.Playlists, "made from what you watch", playlists.map { it.films.first() }, eyebrow = { m -> "Playlist · " + playlists.firstOrNull { it.films.first().id == m.id }?.title.orEmpty() }))
        if (films > 0) add(RowSpec("picks", Section.ForYou, "Picked for you", Kind.Picks, "from the $films film${if (films > 1) "s" else ""} you've seen", unseen(vm.personal), vm.personal == null, like, { m -> m.because.firstOrNull()?.let { "Because you liked $it" } }))
        if (vm.becauseTitle != null) add(RowSpec("because", Section.ForYou, "Because you watched ${vm.becauseTitle}", movies = unseen(vm.because), loading = vm.because == null, eyebrow = { "Because you watched ${vm.becauseTitle}" }))
        add(RowSpec("viral", Section.ForYou, "Viral & actually good", subtitle = "trending, rated 7+", movies = unseen(viral), loading = vm.trending == null, eyebrow = { "Viral now · you haven't seen it" }))
        add(RowSpec("series", Section.ForYou, "Series for you", Kind.Series, if (seriesSeeds.isEmpty()) "worth starting" else "from what you watch and save", unseen(vm.seriesPicks).filter { it.id !in seriesSeeds }, vm.seriesPicks == null, like, { m -> m.because.firstOrNull()?.let { "Because you watch $it" } }))
        if (lib.watchlist.isNotEmpty()) add(RowSpec("watchlist", Section.ForYou, "Your watchlist", Kind.Watchlist, "${lib.watchlist.size} saved for later", lib.watchlist.map { it.movie }, eyebrow = { "On your watchlist" }))

        add(RowSpec("cinemas", Section.Cinema, "In cinemas now", subtitle = "opened in India recently", movies = unseen(vm.cinemas).take(16), loading = vm.cinemas == null, caption = inLanguage, eyebrow = { "In cinemas now" }))
        add(RowSpec("upcoming", Section.Cinema, "Coming soon", subtitle = "next releases across India", movies = vm.upcoming.orEmpty().filter { it.releaseDate > today }.take(16), loading = vm.upcoming == null, caption = { m -> whenLabel(m.releaseDate) }, eyebrow = { m -> "Coming soon · ${whenLabel(m.releaseDate)}" }))

        add(RowSpec("mood", Section.Explore, "What are you in the mood for?", Kind.Mood))
        add(RowSpec("genre", Section.Explore, "Best in", Kind.Genre, movies = unseen(vm.genreFilms[vm.genre]), loading = vm.genreFilms[vm.genre] == null))
        add(RowSpec("language", Section.Explore, "Popular in", Kind.Language, movies = unseen(vm.languageFilms[vm.language]), loading = vm.languageFilms[vm.language] == null))
    }.filter { it.loading || it.kind == Kind.Mood || it.kind == Kind.Genre || it.kind == Kind.Language || it.kind == Kind.Channels || it.movies.isNotEmpty() }

    // A TV's page: what's on first, then what you're part way through, then fewer and fuller rows.
    fun tvRows(): List<RowSpec> {
        val old = phoneRows.associateBy { it.key }

        fun merged(key: String, title: String, kind: Kind, parts: List<Pair<String, String>>, chosen: String): RowSpec? {
            val there = parts.filter { (_, of) -> old[of] != null }
            val tab = there.firstOrNull { it.first == chosen } ?: there.firstOrNull() ?: return null
            val row = old.getValue(tab.second)
            return RowSpec(key, row.section, title, kind, movies = row.movies, loading = row.loading, caption = row.caption, eyebrow = row.eyebrow, tabs = there.map { it.first }, tab = tab.first)
        }
        return listOfNotNull(
            tvRow,
            old["continue"],
            old["top10"],
            old["topSeries"],
            old["playlists"],
            merged("forYou", "For you", Kind.ForYou, listOf("picks" to "picks", "because" to "because", "viral" to "viral", "series" to "series"), vm.forTab),
            old["watchlist"],
            merged("cinema", "At the cinema", Kind.Cinema, listOf("now" to "cinemas", "soon" to "upcoming"), vm.cinemaTab),
            old["mood"],
            old["genre"],
            old["language"],
        )
    }
    val rows = if (tv) tvRows() else phoneRows

    // The banner's candidates, once trending (and your picks, if you have any) are in.
    val picksDue = films > 0 && vm.personal == null
    LaunchedEffect(vm.trending != null, picksDue) {
        val trending = vm.trending ?: return@LaunchedEffect
        if (picksDue) return@LaunchedEffect
        val today = java.time.LocalDate.now().toString()
        // Trending is already clear of cinema-only films; your picks have to be asked about.
        val picks = vm.personal.orEmpty()
            .filter { it.releaseDate.isNotEmpty() && it.releaseDate <= today }
            .take(12)
            .filter { di.tmdb.outOfCinemas(it) }
            .map { BannerFilm(it, it.because.firstOrNull()?.let { t -> "Ready to play \u00b7 because you liked $t" } ?: "Ready to play \u00b7 picked for you") }
        val viralIds = viral.map { it.id }.toSet()
        val now = trending.map { BannerFilm(it, if (it.id in viralIds) "Ready to play \u00b7 viral now" else "Ready to play \u00b7 trending today") }
        vm.banner.fill(vm.viewModelScope, (picks + now).filter { it.movie.id !in lib.watchedIds && it.movie.backdrop != null })
    }
    val leadEntry = continuing.firstOrNull()?.takeIf { tv && it.movie.backdrop != null }
    LaunchedEffect(leadEntry?.movie?.id, tv) { vm.banner.lead(leadEntry?.let { BannerFilm(it.movie, "Where you left off") }) }
    val current = vm.banner.slides.getOrNull(vm.banner.index)?.takeIf { it.movie.id == vm.banner.lead?.movie?.id || it.movie.id !in lib.watchedIds }
    // Seen it since it was chosen: move straight on.
    LaunchedEffect(current == null, vm.banner.films.size) {
        if (current == null && vm.banner.films.any { it.movie.id !in lib.watchedIds }) vm.banner.next()
    }
    val featured = current?.movie
    val featuredReason = current?.reason

    if (tv) HomeTv(vm, rows, strip, featured, featuredReason) else HomePhone(vm, rows, strip, featured, featuredReason)
}

/** Carry on with the copy that was being watched: the free one, else the person's own. */
private fun resume(nav: app.filmy.ui.Navigator, m: Movie, entry: app.filmy.data.ProgressEntry?) {
    val episode = entry?.episode
    val free = entry?.free == true
    when {
        episode != null ->
            if (free && di.free.knownEpisode(m, episode) != null) nav.playFreeEpisode(m.id, episode)
            else nav.playEpisode(m.id, episode)
        free && di.free.known(m.id) != null -> nav.playFree(m.id)
        else -> nav.play(m.id)
    }
}

/** The heading above the first row of each section. */
@Composable
private fun SectionHeader(title: String) {
    val d = LocalDimens.current
    Row(
        Modifier.fillMaxWidth().padding(start = d.pad, end = d.pad, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(3.dp).height(13.dp).background(C.Accent))
        app.filmy.ui.Eyebrow(title)
        Box(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(C.Surface3, Color.Transparent))))
    }
}

// ---------------------------------------------------------------------------------------------
// Rows (shared by the TV and phone layouts)
// ---------------------------------------------------------------------------------------------

@Composable
private fun HomeRow(
    row: RowSpec,
    vm: HomeViewModel,
    strip: ChannelStrip?,
    modifier: Modifier = Modifier,
    onFocusMovie: ((Movie) -> Unit)? = null,
    firstCardRequester: FocusRequester? = null,
    onFocusChannel: ((Channel) -> Unit)? = null,
    onHold: (Movie) -> Unit = {},
) {
    val nav = nav()
    val lib by di.library.state.collectAsState()
    var menu by remember { mutableStateOf<Movie?>(null) }

    val stateKey = stateKey(row, vm)
    fun listState() = vm.rowStates.getOrPut(stateKey) { androidx.compose.foundation.lazy.LazyListState() }

    when (row.kind) {
        Kind.Mood -> MoodRow(modifier)
        Kind.Playlists -> PlaylistRow(
            title = row.title,
            subtitle = row.subtitle,
            state = listState(),
            modifier = modifier,
            itemModifier = { i, m ->
                when {
                    row.key == vm.lastRow && m.id == vm.lastMovie -> Modifier.focusRequester(vm.restore)
                    i == 0 && firstCardRequester != null -> Modifier.focusRequester(firstCardRequester)
                    else -> Modifier
                }.then(if (vm.landing == (row.key to m.id)) Modifier.focusRequester(vm.landingFocus) else Modifier)
            },
            onFocus = { m -> vm.lastRow = row.key; vm.lastMovie = m.id; vm.lastChannel = null; onFocusMovie?.invoke(m) },
        )
        Kind.Channels -> HomeChannelRow(
            strip = strip,
            state = listState(),
            modifier = modifier,
            itemModifier = { i, c ->
                when {
                    row.key == vm.lastRow && c.id == vm.lastChannel -> Modifier.focusRequester(vm.restore)
                    i == 0 && firstCardRequester != null -> Modifier.focusRequester(firstCardRequester)
                    else -> Modifier
                }.then(if (vm.landing == (row.key to c.id)) Modifier.focusRequester(vm.landingFocus) else Modifier)
            },
            onFocusChannel = { c -> vm.lastRow = row.key; vm.lastMovie = null; vm.lastChannel = c.id; onFocusChannel?.invoke(c) },
        )
        else -> {
            val continueMap = remember(lib.progress, lib.series, lib.history, lib.seenBefore) { lib.continueWatching.associateBy { it.movie.id } }
            MovieRow(
                title = row.title,
                subtitle = row.subtitle,
                movies = row.movies,
                loading = row.loading,
                modifier = modifier,
                listState = listState(),
                itemModifier = { i, m ->
                    when {
                        row.key == vm.lastRow && m.id == vm.lastMovie -> Modifier.focusRequester(vm.restore)
                        i == 0 && firstCardRequester != null -> Modifier.focusRequester(firstCardRequester)
                        else -> Modifier
                    }.then(if (vm.landing == (row.key to m.id)) Modifier.focusRequester(vm.landingFocus) else Modifier)
                },
                onOpen = { m -> if (row.kind != Kind.Continue) nav.movie(m.id) else resume(nav, m, continueMap[m.id]) },
                onFocusMovie = { m -> vm.lastRow = row.key; vm.lastMovie = m.id; vm.lastChannel = null; onFocusMovie?.invoke(m) },
                onLongPress = { onHold(it); menu = it },
                caption = row.caption,
                progress = if (row.kind == Kind.Continue) { m -> continueMap[m.id]?.fraction } else null,
                seenIds = lib.watchedIds,
                savedIds = if (row.kind == Kind.Watchlist) emptySet() else lib.savedIds,
                ranked = row.kind == Kind.Ranked,
                wide = row.kind == Kind.Continue,
                trailing = when {
                    row.kind == Kind.Series || row.tab == "series" -> {
                        { AllSeriesTile() }
                    }
                    (row.kind == Kind.Genre || row.kind == Kind.Language) && row.movies.isEmpty() && !row.loading -> {
                        {
                            FButton("Couldn't find any. Try again", {
                                if (row.kind == Kind.Genre) vm.showGenre(vm.genre) else vm.showLanguage(vm.language)
                            }, icon = Icons.Refresh)
                        }
                    }
                    else -> null
                },
                actions = when (row.kind) {
                    Kind.Picks -> {
                        { Chip(if (vm.personalLoading) "Refreshing…" else "Refresh", { if (!vm.personalLoading) vm.refreshPicks() }, icon = Icons.Refresh) }
                    }
                    // Tabs switch on OK, so passing over them never changes the row by itself.
                    Kind.Genre -> {
                        { Tabs(vm.genreTabs, vm.genre, ::genreName) { vm.showGenre(it) } }
                    }
                    Kind.Language -> {
                        { Tabs(vm.languageTabs, vm.language, ::languageName) { vm.showLanguage(it) } }
                    }
                    Kind.ForYou -> {
                        {
                            Tabs(row.tabs, row.tab, { forLabel(it, vm.becauseTitle) }) { vm.forTab = it }
                            if (row.tab == "picks") Chip(if (vm.personalLoading) "Refreshing…" else "Refresh", { if (!vm.personalLoading) vm.refreshPicks() }, icon = Icons.Refresh)
                        }
                    }
                    Kind.Cinema -> {
                        { Tabs(row.tabs, row.tab, { if (it == "now") "In cinemas now" else "Coming soon" }) { vm.cinemaTab = it } }
                    }
                    else -> null
                },
            )
        }
    }
    menu?.let { m ->
        val extra = if (row.kind == Kind.Continue) listOf(SheetAction("Remove from Continue watching", Icons.Close) { di.library.dropProgress(m.id) }) else emptyList()
        MovieMenu(m, { menu = null }, extra)
    }
}

@Composable
private fun <T> Tabs(tabs: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = LocalDimens.current.focusRoom), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEach { tab -> Chip(label(tab), { onPick(tab) }, selected = tab == selected) }
    }
}

private fun forLabel(tab: String, because: String?) = when (tab) {
    "picks" -> "Picked for you"
    "because" -> "Because you watched " + because.orEmpty().let { if (it.length > 18) it.take(17).trimEnd() + "…" else it }
    "viral" -> "Viral & good"
    else -> "Series"
}

@Composable
private fun AllSeriesTile() {
    val nav = nav()
    val d = LocalDimens.current
    app.filmy.ui.Focusable(
        onClick = {
            BrowseTab.open(BrowseTab.Series)
            nav.topLevel(Routes.Browse)
        },
        modifier = Modifier.width(d.posterW).height(d.posterH),
    ) { focused ->
        Box(Modifier.fillMaxSize().background(if (focused) C.Focus else C.Surface2), contentAlignment = Alignment.Center) {
            Text("All series", color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun MoodRow(modifier: Modifier = Modifier) {
    val nav = nav()
    val tv = LocalIsTv.current
    ContentRow("What are you in the mood for?", modifier, itemHeight = 64.dp) {
        item {
            Chip("Surprise me", {
                if (tv) {
                    BrowseTab.open(BrowseTab.Surprise)
                    nav.topLevel(Routes.Browse)
                } else nav.topLevel(Routes.Surprise)
            }, icon = Icons.Shuffle, selected = true)
        }
        items(MOODS) { mood -> Chip(mood.label, { nav.browse(mood.genres, mood.label) }) }
    }
}

fun whenLabel(date: String): String = try {
    val d = java.time.LocalDate.parse(date)
    val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), d)
    when {
        days <= 0 -> "Out now"
        days == 1L -> "Tomorrow"
        days < 7 -> "In $days days"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))
    }
} catch (e: Exception) {
    date
}

// ---------------------------------------------------------------------------------------------
// TV: a big "what's selected" panel on top, rows underneath (the Android TV home pattern)
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun HomeTv(vm: HomeViewModel, rows: List<RowSpec>, strip: ChannelStrip?, featured: Movie?, featuredReason: String?) {
    val d = LocalDimens.current
    // The film under the cursor, with what its row says about it.
    var pending by remember { mutableStateOf<Pair<Movie, String?>?>(null) }
    var hero by remember { mutableStateOf<Pair<Movie, String?>?>(null) }
    var focusedRow by remember { mutableStateOf<String?>(null) }
    // Set while the cursor is on the channel strip, when the top panel shows that channel instead.
    var channel by remember { mutableStateOf<Channel?>(null) }
    LaunchedEffect(pending) {
        if (pending != null) {
            delay(140) // don't flicker while the cursor is flying past posters
            hero = pending
        }
    }
    val first = remember { FocusRequester() }
    val play = remember { FocusRequester() }
    val ready = rows.firstOrNull()?.let { if (it.kind == Kind.Channels) strip != null else it.movies.isNotEmpty() } == true
    LaunchedEffect(ready, featured != null, vm.banner.settled) {
        if (!StartFocus.home) return@LaunchedEffect
        // Start on the banner's Play; with nothing to put in the banner, on the first film instead.
        val target = when {
            featured != null && vm.inBanner -> play
            ready && vm.trending != null && vm.banner.settled -> first.also { vm.inBanner = false }
            else -> return@LaunchedEffect
        }
        delay(250)
        try {
            target.requestFocus()
            StartFocus.home = false
        } catch (_: Exception) {
        }
    }
    // Up from the first row: bring the banner back, then put the cursor on it.
    var toBanner by remember { mutableStateOf(0) }
    LaunchedEffect(toBanner) {
        if (toBanner == 0) return@LaunchedEffect
        vm.columnState.animateScrollToItem(0)
        delay(60)
        try { play.requestFocus() } catch (_: Exception) {}
    }

    // The list doesn't chase the focused card (that drifted by a few pixels as cards grew, and jumped for
    // buttons in a row's heading). Instead the row you're on is brought to the top as a whole.
    val columnSpec = remember {
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
        }
    }
    val listState = vm.columnState
    // Also re-runs when rows arrive above the one you're on.
    val focusedAt = rows.indexOfFirst { it.key == focusedRow }
    LaunchedEffect(focusedRow, focusedAt) {
        if (focusedAt >= 0) listState.animateScrollToItem(focusedAt)
    }
    LaunchedEffect(Unit) {
        if (app.filmy.ui.FocusReturn.pending && vm.inBanner && vm.lastChannel == null && vm.lastMovie == null) {
            // Back from something opened off the banner.
            app.filmy.ui.FocusReturn.pending = false
            StartFocus.home = false
            delay(200)
            try { play.requestFocus() } catch (_: Exception) {}
        } else if (app.filmy.ui.FocusReturn.pending && (vm.lastMovie != null || vm.lastChannel != null)) {
            app.filmy.ui.FocusReturn.pending = false
            StartFocus.home = false
            val target = vm.lastChannel
            val tile = vm.lastMovie
            if (target == null && vm.lastRow == "playlists" && tile != null) {
                // The first return to this row can hand the focus to its first tile, which then counts
                // as the last one. So hold on to the tile that was opened and ask for it until you move.
                vm.landing = "playlists" to tile
                val before = app.filmy.ui.Arrows.presses
                var tries = 0
                while (tries++ < 8 && app.filmy.ui.Arrows.presses == before) {
                    delay(80)
                    try { vm.landingFocus.requestFocus() } catch (_: Exception) {}
                }
                vm.landing = null
            } else if (target == null) {
                delay(200)
                try { vm.restore.requestFocus() } catch (_: Exception) {}
            } else {
                // A just-watched channel may have moved along the strip; bring it back on screen first.
                val at = strip?.channels?.indexOfFirst { it.id == target } ?: -1
                if (at >= 0) vm.rowStates["tv"]?.scrollToItem((at - 2).coerceAtLeast(0))
                // As the full-screen picture leaves, Android hands the focus to the first film on the page,
                // so keep asking until it has stayed on the channel.
                var tries = 0
                var settled = 0
                val before = app.filmy.ui.Arrows.presses
                while (tries++ < 10 && settled < 2) {
                    delay(200)
                    // Once you move, stop asking.
                    if (app.filmy.ui.Arrows.presses != before) break
                    if (channel?.id == target) {
                        settled++
                    } else {
                        settled = 0
                        vm.lastRow = "tv"
                        vm.lastMovie = null
                        vm.lastChannel = target
                        try { vm.restore.requestFocus() } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    // Something done from a poster's menu changes your lists, and with them the page: the poster may
    // leave its row, or a row may come or go. Put the cursor back on the poster, or on the one now in
    // its place, or if the whole row went, on the row now there. Otherwise it can land on the menu.
    val held = vm.held
    val lists by di.library.state.collectAsState()
    // Forgotten only at the end: clearing it sooner restarts this and stops it.
    val changed = held.takeIf { it != null && it.lists !== lists }
    LaunchedEffect(changed) {
        val was = changed ?: return@LaunchedEffect
        // An arrow since then means you have moved on by yourself.
        if (app.filmy.ui.Arrows.presses != was.arrows) return@LaunchedEffect
        fun usable(r: RowSpec) = r.movies.isNotEmpty() || (r.kind == Kind.Channels && !strip?.channels.isNullOrEmpty())
        val row = rows.firstOrNull { it.key == was.row && usable(it) }
            ?: rows.drop(was.rowAt).firstOrNull(::usable)
            ?: rows.take(was.rowAt).lastOrNull(::usable)
            ?: return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.key == row.key }) listState.scrollToItem(rows.indexOf(row))
        val across = vm.rowStates[stateKey(row, vm)]
        val target: Any = if (row.kind == Kind.Channels) {
            val channels = strip?.channels.orEmpty()
            channels[(across?.firstVisibleItemIndex ?: 0).coerceIn(0, channels.lastIndex)].id
        } else {
            // In the same row, the same poster or else the same position; in another, the first on screen.
            val same = row.movies.indexOfFirst { it.id == was.movie }
            val at = if (row.key != was.row) across?.firstVisibleItemIndex ?: 0 else if (same >= 0) same else was.at
            val index = at.coerceIn(0, row.movies.lastIndex)
            if (across != null && across.layoutInfo.visibleItemsInfo.none { it.index == index }) across.scrollToItem(index)
            row.movies[index].id
        }
        vm.landing = row.key to target
        val before = app.filmy.ui.Arrows.presses
        var tries = 0
        // Asked a few times over, as rows coming and going can move the focus a moment later.
        while (tries++ < 6 && app.filmy.ui.Arrows.presses == before) {
            delay(60)
            try { vm.landingFocus.requestFocus() } catch (_: Exception) {}
        }
        vm.landing = null
        vm.held = null
    }

    // With nothing to put in the banner yet, the top panel shows the film under the cursor instead.
    val banner = vm.inBanner && featured != null
    // Trending can arrive after you have moved into the rows: the banner must not push in over them then.
    LaunchedEffect(featured != null) {
        if (featured != null && !StartFocus.home && focusedRow != null && focusedRow != "tv") vm.inBanner = false
    }
    // The full-screen picture waits for the cursor to rest, so it doesn't flash past as you scroll.
    val shown = if (banner || channel != null) null else hero?.first ?: featured
    var art by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(shown?.backdrop) {
        if (art != null && shown?.backdrop != null) delay(300)
        art = shown?.backdrop
    }
    val heroHeight by animateDpAsState(if (banner) 316.dp else 190.dp, tween(220), label = "heroHeight")
    // Until a key is pressed, focus landing in the rows is Android's doing, not yours: the banner stays.
    val leaveBanner = { if (!StartFocus.home) vm.inBanner = false }
    BannerTimer(vm.banner, banner)
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) { StartFocus.home = false; vm.banner.pokes++ }; false }) {
        // The banner's picture runs on behind the top of the first row.
        if (banner) Backdrop(featured, Modifier.fillMaxWidth().height(400.dp))
        else FullBackdrop(art, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            val onChannel = channel
            val heroModifier = Modifier.fillMaxWidth().height(heroHeight)
            when {
                banner -> BannerHero(featured, featuredReason, play, vm.banner, heroModifier) { vm.lastRow = null; vm.lastMovie = null; vm.lastChannel = null }
                onChannel != null -> WithGuide(strip?.channels.orEmpty()) { ChannelHero(onChannel, heroModifier) }
                else -> BrowsingHero(hero?.first ?: featured, if (hero == null) featuredReason else hero?.second, heroModifier)
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides columnSpec) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().weight(1f).focusRestorer(),
                    contentPadding = PaddingValues(bottom = 240.dp),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.key }) { i, row ->
                        Column(
                            Modifier
                                .onFocusChanged {
                                    if (it.hasFocus) {
                                        focusedRow = row.key
                                        // What's on now sits under the banner, which stays while you are there.
                                        if (row.kind == Kind.Channels && featured != null) {
                                            if (!StartFocus.home) vm.inBanner = true
                                        } else leaveBanner()
                                    }
                                }
                                .onPreviewKeyEvent { ev ->
                                    if (i != 0 || featured == null || ev.key != Key.DirectionUp || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    vm.inBanner = true
                                    focusedRow = null
                                    pending = null
                                    hero = null
                                    channel = null
                                    toBanner++
                                    true
                                },
                        ) {
                            HomeRow(
                                row = row,
                                vm = vm,
                                strip = strip,
                                onFocusMovie = { pending = it to row.eyebrow(it); channel = null; leaveBanner() },
                                onFocusChannel = { channel = it; if (featured == null) leaveBanner() },
                                firstCardRequester = if (i == 0) first else null,
                                onHold = { m -> vm.held = Held(row.key, i, m.id, row.movies.indexOfFirst { it.id == m.id }, app.filmy.ui.Arrows.presses, di.library.state.value) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A film's picture, faded into the page on the left and along the bottom. */
@Composable
private fun Backdrop(movie: Movie?, modifier: Modifier) {
    Box(modifier) {
        Crossfade(movie?.backdrop ?: movie?.posterLarge, animationSpec = tween(400), label = "bannerImage", modifier = Modifier.fillMaxHeight().fillMaxWidth(0.8f).align(Alignment.TopEnd)) { url ->
            if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg, 0.22f to C.Bg, 0.45f to C.Bg.copy(alpha = 0.75f), 0.72f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 0.97f to C.Bg)))
    }
}

/** The picture of the film under the cursor behind the whole page, shaded where there is text and posters. */
@Composable
private fun FullBackdrop(url: String?, modifier: Modifier) {
    // A film with no wide picture leaves the page plain.
    Crossfade(url, modifier = modifier, animationSpec = tween(500), label = "fullBackdrop") { shown ->
        if (shown == null) return@Crossfade
        Box(Modifier.fillMaxSize()) {
            AsyncImage(model = shown, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg, 0.1f to C.Bg, 0.37f to C.Bg.copy(alpha = 0.66f), 0.65f to C.Bg.copy(alpha = 0.12f), 1f to C.Bg.copy(alpha = 0.1f))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.22f to Color.Transparent, 0.45f to C.Bg.copy(alpha = 0.72f), 0.75f to C.Bg.copy(alpha = 0.88f), 1f to C.Bg)))
        }
    }
}

/** The top of Home: today's pick, with the things you can do with it. */
@Composable
private fun BannerHero(movie: Movie?, eyebrow: String?, play: FocusRequester, turns: Banner, modifier: Modifier, onButtons: () -> Unit) {
    val d = LocalDimens.current
    val nav = nav()
    val lib by di.library.state.collectAsState()
    // The film you left off offers to carry on; the others offer to start.
    val entry = movie?.takeIf { it.id == turns.lead?.movie?.id }?.let { m -> lib.continueWatching.firstOrNull { it.movie.id == m.id } }
    val partWay = entry != null && entry.t >= 60
    Box(modifier.onFocusChanged { if (it.hasFocus) onButtons() }) {
        if (movie == null) return@Box
        Column(Modifier.fillMaxSize().padding(start = d.pad, bottom = 22.dp), verticalArrangement = Arrangement.Bottom) {
            Column(Modifier.width(470.dp)) {
                if (eyebrow != null) app.filmy.ui.Eyebrow(eyebrow, Modifier.padding(bottom = 6.dp))
                Text(movie.title, color = C.Fg, style = MaterialTheme.typography.displayLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                MetaLine(movie, Modifier.padding(top = 8.dp))
                if (entry != null) Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (partWay) Box(Modifier.width(240.dp).height(3.dp).background(C.Fg.copy(alpha = 0.25f))) {
                        Box(Modifier.fillMaxWidth(entry.fraction.coerceIn(0f, 1f)).height(3.dp).background(C.Accent))
                    }
                    val left = if (entry.d > 0) "${entry.minutesLeft} min left" else "up next"
                    Text(entry.episode?.let { "${it.label} · $left" } ?: left, color = C.Muted, style = MaterialTheme.typography.bodySmall)
                } else if (movie.overview.isNotEmpty()) Text(movie.overview, color = C.Fg.copy(alpha = 0.86f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 16.dp)) {
                // The same two buttons for every film, so the cursor keeps its place as the banner turns.
                FButton(if (partWay) "Resume" else "Play", { if (entry != null) resume(nav, movie, entry) else nav.play(movie.id) }, primary = true, icon = Icons.Play, modifier = Modifier.focusRequester(play))
                val saved = movie.id in lib.savedIds
                FButton(
                    if (partWay) "Start over" else if (saved) "In my list" else "My list",
                    {
                        if (partWay && entry != null) { FromStart.id = movie.id; resume(nav, movie, entry) }
                        else di.library.toggleWatchlist(movie)
                    },
                    icon = if (partWay) Icons.Replay else if (saved) Icons.Bookmark else Icons.BookmarkBorder,
                )
                // Right from the last button turns to the next film.
                FButton("Details", { nav.movie(movie.id) }, icon = Icons.Info, modifier = Modifier.onPreviewKeyEvent { ev ->
                    if (ev.key != Key.DirectionRight) return@onPreviewKeyEvent false
                    if (ev.type == KeyEventType.KeyDown) turns.next()
                    true
                })
            }
        }
        BannerDots(turns, Modifier.align(Alignment.BottomEnd).padding(end = d.pad, bottom = 26.dp))
    }
}

/** The shorter top panel while you are down in the rows: what the cursor is on. */
@Composable
private fun BrowsingHero(movie: Movie?, eyebrow: String?, modifier: Modifier) {
    val d = LocalDimens.current
    Box(modifier) {
        Crossfade(movie, animationSpec = tween(250), label = "browsingText") { m ->
            if (m == null) return@Crossfade
            Column(Modifier.fillMaxSize().padding(start = d.pad, end = d.pad, bottom = 14.dp), verticalArrangement = Arrangement.Bottom) {
                val over = eyebrow ?: if (m.isSeries) "Series" else null
                if (over != null) app.filmy.ui.Eyebrow(over, Modifier.padding(bottom = 4.dp))
                Text(m.title, color = C.Fg, style = MaterialTheme.typography.displayMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                MetaLine(m, Modifier.padding(top = 6.dp))
                // One line, so that more of the picture shows.
                if (m.overview.isNotEmpty()) Text(m.overview, color = C.Fg.copy(alpha = 0.86f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp).width(430.dp))
            }
        }
    }
}

@Composable
fun HeroPanel(movie: Movie?, eyebrow: String?, modifier: Modifier = Modifier) {
    val d = LocalDimens.current
    Box(modifier) {
        Crossfade(movie?.backdrop ?: movie?.posterLarge, animationSpec = tween(400), label = "heroImage", modifier = Modifier.fillMaxHeight().fillMaxWidth(0.78f).align(Alignment.TopEnd)) { url ->
            if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg, 0.3f to C.Bg.copy(alpha = 0.92f), 0.62f to C.Bg.copy(alpha = 0.35f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to C.Bg)))
        Crossfade(movie, animationSpec = tween(250), label = "heroText") { m ->
            if (m != null) {
                Column(Modifier.fillMaxHeight().fillMaxWidth(0.52f).padding(start = d.pad, top = 20.dp, bottom = 14.dp), verticalArrangement = Arrangement.Bottom) {
                    val over = eyebrow ?: if (m.isSeries) "Series" else null
                    if (over != null) app.filmy.ui.Eyebrow(over, Modifier.padding(bottom = 6.dp))
                    Text(m.title, color = C.Fg, style = MaterialTheme.typography.displayMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    MetaLine(m, Modifier.padding(top = 8.dp))
                    if (m.overview.isNotEmpty()) Text(m.overview, color = C.Fg.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
fun MetaLine(m: Movie, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RatingChip(m.rating)
        val parts = listOf(m.year, if (m.language.isNotEmpty()) languageName(m.language) else "", m.genreIds.take(3).joinToString(" · ") { genreName(it) }).filter { it.isNotEmpty() }
        Text(parts.joinToString("  ·  "), color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------------------------
// Phone
// ---------------------------------------------------------------------------------------------

@Composable
private fun HomePhone(vm: HomeViewModel, rows: List<RowSpec>, strip: ChannelStrip?, featured: Movie?, reason: String?) {
    val nav = nav()
    val lib by di.library.state.collectAsState()
    BannerTimer(vm.banner, true)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Box(Modifier.fillMaxWidth().height(300.dp)) {
                AsyncImage(model = featured?.backdrop ?: featured?.posterLarge, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.25f to Color.Transparent, 1f to C.Bg)))
                BannerDots(vm.banner, Modifier.align(Alignment.TopEnd).padding(16.dp))
                if (featured != null) Column(Modifier.align(Alignment.BottomStart).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (reason != null) app.filmy.ui.Eyebrow(reason)
                    Text(featured.title, color = C.Fg, style = MaterialTheme.typography.displayMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    MetaLine(featured)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                        FButton("Details", { nav.movie(featured.id) }, primary = true, icon = Icons.Info)
                        FButton(if (featured.id in lib.savedIds) "Saved" else "Watchlist", { di.library.toggleWatchlist(featured) }, icon = Icons.Bookmark)
                    }
                }
            }
        }
        itemsIndexed(rows, key = { _, row -> row.key }) { i, row ->
            Column {
                if (row.section != rows.getOrNull(i - 1)?.section) SectionHeader(row.section)
                HomeRow(row, vm, strip)
            }
        }
    }
}
