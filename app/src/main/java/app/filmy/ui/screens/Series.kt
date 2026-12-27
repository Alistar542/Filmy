package app.filmy.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filmy.data.Episode
import app.filmy.data.EpisodeRef
import app.filmy.data.FreeResult
import app.filmy.data.SeriesDetails
import app.filmy.data.SeriesProgress
import app.filmy.data.languageName
import app.filmy.data.tmdbId
import app.filmy.di
import app.filmy.ui.ActionSheet
import app.filmy.ui.C
import app.filmy.ui.Chip
import app.filmy.ui.ContentRow
import app.filmy.ui.ErrorState
import app.filmy.ui.Eyebrow
import app.filmy.ui.FButton
import app.filmy.ui.Focusable
import app.filmy.ui.IconBtn
import app.filmy.ui.Icons
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.MovieRow
import app.filmy.ui.PersonCard
import app.filmy.ui.PosterImage
import app.filmy.ui.RatingChip
import app.filmy.ui.SheetAction
import app.filmy.ui.TextEntryDialog
import app.filmy.ui.autoFocus
import app.filmy.ui.nav
import app.filmy.ui.rememberLoader
import coil.compose.AsyncImage
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The player asks the series page to carry on with another episode. */
object NextEpisode {
    var request: Pair<Int, EpisodeRef>? = null
}

private val Episode.aired get() = airDate.isNotEmpty() && airDate <= LocalDate.now().toString()

/** The episode after [ref] that is already out: later in the season, else the start of the next one. */
suspend fun nextAiredEpisode(showId: Int, ref: EpisodeRef): EpisodeRef? {
    suspend fun season(n: Int) = try {
        di.tmdb.season(showId, n)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }
    season(ref.season).firstOrNull { it.number > ref.episode && it.aired }?.let { return it.ref }
    if (ref.season == 0) return null // specials don't lead anywhere
    return season(ref.season + 1).firstOrNull { it.aired }?.ref
}

@Composable
fun SeriesScreen(id: Int) {
    val details = rememberLoader(id) { di.tmdb.seriesDetails(id) }
    val d = details.value
    when {
        d != null -> SeriesContent(d)
        details.error != null -> ErrorState(details.error?.message ?: "Couldn't load this series.", details.reload)
        else -> LoadingState()
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SeriesContent(d: SeriesDetails) {
    val nav = nav()
    val tv = LocalIsTv.current
    val dims = LocalDimens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val show = d.show
    val lib by di.library.state.collectAsState()
    val progress = lib.series[show.id] ?: SeriesProgress(show)

    val regular = d.seasons.filter { it.number > 0 }
    val firstSeason = (regular.firstOrNull() ?: d.seasons.firstOrNull())?.number ?: 1
    var season by rememberSaveable(show.id) { mutableStateOf(progress.current?.season ?: firstSeason) }
    val episodes = rememberLoader(show.id, season) { di.tmdb.season(show.id, season) }

    var busy by remember { mutableStateOf<EpisodeRef?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<Episode?>(null) }
    var askLink by remember { mutableStateOf<Episode?>(null) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    /** The person's own source if they have it, else the server: the player sorts that out. */
    fun play(episode: Episode) = nav.playEpisode(show.id, episode.ref)

    fun playRef(ref: EpisodeRef) {
        scope.launch {
            try {
                season = ref.season
                di.tmdb.season(show.id, ref.season).firstOrNull { it.number == ref.episode }?.let { play(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Couldn't load that episode.")
            }
        }
    }

    fun markWatched(ref: EpisodeRef) {
        scope.launch { di.library.markEpisodeWatched(show, ref, nextAiredEpisode(show.id, ref)) }
    }

    LaunchedEffect(show.id) {
        NextEpisode.request?.takeIf { it.first == show.id }?.let {
            NextEpisode.request = null
            playRef(it.second)
        }
    }

    // What the main button does: the episode you're on, else the first you haven't seen.
    val started = progress.current != null || progress.watched.isNotEmpty()
    val unseen = regular.firstNotNullOfOrNull { s ->
        (1..s.episodes).firstOrNull { "${s.number}:$it" !in progress.watched }?.let { EpisodeRef(s.number, it) }
    }
    val target = progress.current ?: unseen ?: EpisodeRef(firstSeason, 1)
    val partWay = (progress.positions[target.key]?.first ?: 0.0) >= 60
    val primary = when {
        partWay -> "Resume ${target.label}"
        !started -> "Play ${target.label}"
        unseen == null && progress.current == null -> "Watch again"
        else -> "Play next · ${target.label}"
    }
    val saved = show.id in lib.savedIds
    val seen = show.id in lib.watchedIds

    val listState = rememberLazyListState()
    // The top of the list is rebuilt every time it scrolls back into reach. The main button asks for the
    // remote only the first time, or it would take it from whatever row the person is on the way up through.
    var opened by remember { mutableStateOf(false) }
    val backdropAlpha by remember { derivedStateOf { if (listState.firstVisibleItemIndex > 0) 0.15f else (1f - listState.firstVisibleItemScrollOffset / 700f).coerceIn(0.15f, 1f) } }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().alpha(backdropAlpha)) {
            AsyncImage(
                model = show.backdrop ?: show.posterLarge,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopEnd,
                modifier = Modifier.fillMaxWidth(if (tv) 0.82f else 1f).fillMaxHeight(if (tv) 0.9f else 0.45f).align(Alignment.TopEnd),
            )
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg, 0.35f to C.Bg.copy(alpha = if (tv) 0.9f else 0.4f), 0.75f to C.Bg.copy(alpha = if (tv) 0.25f else 0.4f), 1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Transparent, (if (tv) 0.85f else 0.5f) to C.Bg)))
        }

        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 60.dp)) {
            item {
                val top = rememberCoroutineScope()
                Column(
                    Modifier
                        .onFocusChanged { if (it.hasFocus) top.launch { listState.scrollToItem(0) } }
                        .fillMaxWidth()
                        .padding(start = dims.pad, end = dims.pad, top = if (tv) 40.dp else 180.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.widthIn(max = if (tv) 520.dp else 640.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Eyebrow(if (d.networks.isEmpty()) "Series" else "Series · ${d.networks.first()}")
                        Text(show.title, color = C.Fg, style = if (tv) MaterialTheme.typography.displayMedium else MaterialTheme.typography.displayLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RatingChip(show.rating)
                            val count = if (regular.size == 1) "1 season" else "${regular.size} seasons"
                            Text(listOf(show.year, count, if (show.language.isNotEmpty()) languageName(show.language) else "", if (d.status == "Ended") "Ended" else "").filter { it.isNotEmpty() }.joinToString("  ·  "), color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        }
                        if (d.genres.isNotEmpty()) Text(d.genres.joinToString("  ·  ") { it.name }, color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                        if (show.overview.isNotEmpty()) Text(show.overview, color = C.Fg.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium, maxLines = if (tv) 3 else 6, overflow = TextOverflow.Ellipsis)
                        if (d.creators.isNotEmpty()) Text("Created by ${d.creators.joinToString(", ")}", color = C.Dim, style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FButton(if (busy == target) "Looking…" else primary, { playRef(target) }, icon = Icons.Play, primary = true, modifier = Modifier.autoFocus(!opened).onFocusChanged { if (it.isFocused) opened = true })
                        d.trailerKey?.let { key -> FButton("Trailer", { nav.trailer(show.id, key) }, icon = Icons.Film) }
                        FButton(if (saved) "Saved" else "Watchlist", { di.library.toggleWatchlist(show) }, icon = if (saved) Icons.Bookmark else Icons.BookmarkBorder)
                        FButton(if (seen) "Seen ✓" else "Mark seen", { if (seen) di.library.removeWatched(show.id) else di.library.markWatched(show) }, icon = Icons.Check)
                    }
                    Text("Press an episode to play it. Hold it for more: mark watched, or link a copy.", color = C.Dim, style = MaterialTheme.typography.bodySmall)
                }
            }

            if (d.seasons.size > 1) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = dims.pad, vertical = 8.dp)) {
                    items(d.seasons, key = { it.number }) { s ->
                        Chip(if (s.number == 0) "Specials" else "Season ${s.number}", { season = s.number }, selected = s.number == season)
                    }
                }
            }

            val list = episodes.value
            when {
                episodes.loading -> item { Box(Modifier.fillMaxWidth().height(160.dp)) { LoadingState() } }
                list == null -> item { Box(Modifier.fillMaxWidth().height(240.dp)) { ErrorState(episodes.error?.message ?: "Couldn't load the episodes.", episodes.reload) } }
                else -> items(list, key = { "${it.season}:${it.number}" }) { e ->
                    val pos = progress.positions[e.ref.key]
                    EpisodeRow(
                        e,
                        watched = e.ref.key in progress.watched,
                        fraction = if (pos != null && pos.second > 0) (pos.first / pos.second).toFloat() else null,
                        busy = busy == e.ref,
                        onClick = { if (e.aired) play(e) else toast("Not released yet.") },
                        onLongClick = { message = null; sheet = e },
                    )
                }
            }

            if (d.cast.isNotEmpty()) item {
                ContentRow("Cast", itemHeight = if (app.filmy.ui.LocalIsTv.current) 96.dp else 190.dp) {
                    items(d.cast, key = { it.id }) { p -> PersonCard(p, { nav.person(p.id) }) }
                }
            }
            if (d.recommendations.isNotEmpty()) item {
                MovieRow("More like this", d.recommendations, onOpen = { nav.movie(it.id) }, seenIds = lib.watchedIds, savedIds = lib.savedIds)
            }
        }

        if (!tv) IconBtn(Icons.Back, "Back", { nav.back() }, modifier = Modifier.statusBarsPadding().padding(10.dp), size = 40.dp)
    }

    sheet?.let { e ->
        val watched = e.ref.key in progress.watched
        val copy = di.free.knownEpisode(show, e.ref)
        val actions = buildList {
            add(SheetAction("Play", Icons.Play, primary = true) { nav.playEpisode(show.id, e.ref) })
            if (copy != null) add(SheetAction("Watch free copy", Icons.Play) { nav.playFreeEpisode(show.id, e.ref) })
            add(SheetAction("Link a YouTube copy", Icons.OpenInNew) { askLink = e })
            if (watched) add(SheetAction("Mark as not watched", Icons.Close) { di.library.unmarkEpisode(show, e.ref) })
            else add(SheetAction("Mark as watched", Icons.Check) { markWatched(e.ref) })
            if (copy != null) add(SheetAction("Not the right episode?", Icons.Close) { di.free.dismissEpisode(show, e.ref) })
        }
        ActionSheet("${e.ref.label} · ${e.name}", actions, { sheet = null }, subtitle = message ?: copy?.let { "Free copy from ${it.channel}" })
    }
    askLink?.let { e ->
        TextEntryDialog(
            "Paste a YouTube link for ${e.ref.label}",
            "",
            hint = "https://www.youtube.com/watch?v=…",
            onDone = { link ->
                if (link.isNotBlank()) scope.launch {
                    try {
                        di.free.attachEpisodeLink(show, e.ref, link)
                        nav.playFreeEpisode(show.id, e.ref)
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        toast(ex.message ?: "Couldn't use that link.")
                    }
                }
            },
            onDismiss = { askLink = null },
            confirmLabel = "Attach",
        )
    }
}

@Composable
private fun EpisodeRow(e: Episode, watched: Boolean, fraction: Float?, busy: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val dims = LocalDimens.current
    val tv = LocalIsTv.current
    val width = if (tv) 160.dp else 124.dp
    Focusable(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.padding(horizontal = dims.pad, vertical = 5.dp).fillMaxWidth().alpha(if (e.aired) 1f else 0.5f),
        focusScale = 1.02f,
    ) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) C.Surface3 else C.Surface).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.width(width).height(width * 9 / 16)) {
                PosterImage(e.still, "Episode ${e.number}", Modifier.fillMaxSize())
                if (watched) Icon(Icons.Check, "Watched", tint = C.Bg, modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(18.dp).background(C.Good, CircleShape).padding(2.dp))
                if (fraction != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF))) {
                    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(C.Accent))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${e.number}. ${e.name}", color = C.Fg, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = listOf(
                    when {
                        busy -> "Looking for a free copy…"
                        !e.aired -> if (e.airDate.isEmpty()) "Coming soon" else "Coming ${e.airDate}"
                        else -> e.airDate
                    },
                    if (e.runtime > 0) "${e.runtime} min" else "",
                ).filter { it.isNotEmpty() }.joinToString("  ·  ")
                Text(meta, color = if (busy) C.Accent else C.Dim, style = MaterialTheme.typography.bodySmall)
                if (e.overview.isNotEmpty()) Text(e.overview, color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
