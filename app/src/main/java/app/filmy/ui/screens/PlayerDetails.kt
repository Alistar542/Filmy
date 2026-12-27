package app.filmy.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filmy.data.Episode
import app.filmy.data.Movie
import app.filmy.data.MovieDetails
import app.filmy.data.PersonRef
import app.filmy.data.SeriesDetails
import app.filmy.ui.C
import app.filmy.ui.Focusable
import app.filmy.ui.LocalIsTv
import app.filmy.ui.PosterCard
import app.filmy.ui.PosterImage
import app.filmy.ui.nav
import kotlinx.coroutines.delay

/** What a player knows about the thing it is playing: the line under the title, and the Details panel. */
class PlayerInfo(
    val movie: Movie,
    /** Year, length, rating, age rating and genres. */
    val line: String,
    /** The episode's name, for a series. */
    val heading: String?,
    val overview: String,
    val facts: List<Pair<String, String>>,
    val cast: List<PersonRef>,
    val more: List<Movie>,
)

private fun parts(vararg values: String) = values.filter { it.isNotEmpty() }.joinToString("  \u00b7  ")

private fun stars(rating: Double) = if (rating > 0) "\u2605 " + String.format("%.1f", rating) else ""

private fun length(minutes: Int) = when {
    minutes <= 0 -> ""
    minutes < 60 -> "${minutes}m"
    else -> "${minutes / 60}h ${minutes % 60}m"
}

fun MovieDetails.playerInfo(): PlayerInfo {
    val genre = genres.take(2).joinToString(", ") { it.name }
    return PlayerInfo(
        movie = movie,
        line = parts(movie.year, length(runtime), stars(movie.rating), certification, genre),
        heading = null,
        overview = movie.overview,
        facts = buildList {
            if (directors.isNotEmpty()) add("Director" to directors.joinToString(", ") { it.name })
            if (writers.isNotEmpty()) add("Writers" to writers.joinToString(", "))
            if (spokenLanguages.isNotEmpty()) add("Language" to spokenLanguages.joinToString(", "))
        },
        cast = cast,
        more = recommendations,
    )
}

fun SeriesDetails.playerInfo(episode: Episode? = null): PlayerInfo {
    val genre = genres.take(2).joinToString(", ") { it.name }
    return PlayerInfo(
        movie = show,
        line = parts(show.year, length(episode?.runtime?.takeIf { it > 0 } ?: episodeRuntime), stars(show.rating), certification, genre),
        heading = episode?.let { "${it.ref.label}  \u00b7  ${it.name}" },
        overview = episode?.overview?.ifEmpty { null } ?: show.overview,
        facts = buildList {
            if (creators.isNotEmpty()) add("Created by" to creators.joinToString(", "))
            if (networks.isNotEmpty()) add("Network" to networks.joinToString(", "))
        },
        cast = cast,
        more = recommendations,
    )
}

private enum class InfoTab(val label: String) { About("About"), Cast("Cast"), More("More like this") }

/** How wide the Details card is, on a screen [screen] wide. */
private fun cardWidth(screen: Dp) = minOf(screen * 0.52f, 440.dp)

private fun cardMargin(tv: Boolean) = if (tv) 20.dp else 10.dp

/** Under the small picture: the progress bar, the times and the hint. */
private val UNDER_PICTURE = 76.dp

/** Where the picture goes while the card is up: 16:9, in the room to the card's left. In pixels. */
private fun Density.pictureSpot(width: Int, height: Int, tv: Boolean): IntRect {
    val margin = cardMargin(tv).roundToPx()
    val w = (width - cardWidth(width.toDp()).roundToPx() - margin * 3).coerceAtLeast(1)
    val h = minOf(w * 9 / 16, height)
    val top = ((height - h - UNDER_PICTURE.roundToPx()) / 2).coerceAtLeast(0)
    return IntRect(margin, top, margin + w, top + h)
}

/** The player's picture: the whole screen, or a smaller one beside the Details card while it is open. */
fun Modifier.besideDetails(open: Boolean, tv: Boolean): Modifier = if (!open) fillMaxSize() else fillMaxSize().layout { picture, room ->
    val spot = pictureSpot(room.maxWidth, room.maxHeight, tv)
    val placed = picture.measure(Constraints.fixed(spot.width, spot.height))
    layout(room.maxWidth, room.maxHeight) { placed.place(spot.left, spot.top) }
}

/**
 * The card at the right, beside the film, which plays on. Choosing a person or another title leaves the
 * player for their page; the place in the film is saved, and Back returns to it.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun DetailsFlyout(info: PlayerInfo, transport: Transport, target: Long?, onClose: () -> Unit) {
    val tv = LocalIsTv.current
    val nav = nav()
    val tabs = buildList {
        add(InfoTab.About)
        if (info.cast.isNotEmpty()) add(InfoTab.Cast)
        if (info.more.isNotEmpty()) add(InfoTab.More)
    }
    var tab by remember { mutableStateOf(InfoTab.About) }
    val selected = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // The panel may take a few frames to appear on a slow TV.
        for (attempt in 1..10) {
            delay(50)
            try {
                selected.requestFocus()
                break
            } catch (_: Exception) {
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panel = cardWidth(maxWidth)
        val spot = with(LocalDensity.current) { pictureSpot(constraints.maxWidth, constraints.maxHeight, tv) }
        // A tap on the film, or anywhere beside the card, gives the film the screen back.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } })
        UnderPicture(spot, transport, target)
        // A solid card in the profile's colour, like the More menu and the dialogs.
        val corner = RoundedCornerShape(if (tv) 24.dp else 14.dp)
        Column(
            Modifier.align(Alignment.CenterEnd)
                .padding(cardMargin(tv))
                .width(panel)
                .fillMaxHeight()
                .clip(corner)
                .background(C.Surface.copy(alpha = 0.97f))
                .border(1.dp, C.Surface3, corner)
                // Taps on the card stay on it.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 14.dp, end = 14.dp, top = if (tv) 18.dp else 12.dp)
                // The arrows stay inside: there is nothing behind to move to.
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup(),
        ) {
            Row(
                // Coming up from below lands on the open tab, not whichever is nearest.
                Modifier.padding(horizontal = 6.dp).focusProperties { enter = { selected } }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tabs.forEach { t ->
                    val at = if (t == tab) Modifier.focusRequester(selected) else Modifier
                    TabPill(t.label, null, t == tab, { tab = t }, at.onFocusChanged { if (it.isFocused) tab = t })
                }
            }
            when (tab) {
                InfoTab.About -> About(info)
                InfoTab.Cast -> LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 16.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(info.cast, key = { it.id }) { p -> CastCard(p) { nav.person(p.id) } }
                }
                InfoTab.More -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val poster = (maxWidth - 12.dp - 24.dp) / 3
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 16.dp, bottom = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(info.more, key = { it.id }) { m -> PosterCard(m, { nav.movie(m.id) }, width = poster) }
                    }
                }
            }
        }
    }
}

/** How far through the film is, under the small picture. */
@Composable
private fun UnderPicture(spot: IntRect, transport: Transport, target: Long?) {
    val tv = LocalIsTv.current
    val position = target ?: transport.position
    val duration = transport.duration
    val (width, gap) = with(LocalDensity.current) { spot.width.toDp() to 12.dp.roundToPx() }
    Column(Modifier.offset { IntOffset(spot.left, spot.bottom + gap) }.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (duration > 0 && transport.seekable) {
            Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(C.Fg.copy(alpha = 0.22f))) {
                Box(Modifier.fillMaxWidth((position.toFloat() / duration).coerceIn(0f, 1f)).fillMaxHeight().background(C.Accent))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clock(position), color = C.Muted, style = MaterialTheme.typography.labelMedium)
                Text("-" + clock(duration - position), color = C.Muted, style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(
            if (tv) "Play / pause still works  \u00b7  Back makes the film full screen" else "Tap the film to make it full screen",
            color = C.Muted, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun About(info: PlayerInfo) {
    // Scrolls by touch. Not on a TV: there it would take the remote's focus and show nothing for it.
    val scroll = if (LocalIsTv.current) Modifier else Modifier.verticalScroll(rememberScrollState())
    Column(
        Modifier.fillMaxSize().then(scroll).padding(horizontal = 6.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(info.movie.title, color = C.Fg, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (info.line.isNotEmpty()) Text(info.line, color = C.Muted, style = MaterialTheme.typography.bodyMedium)
        info.heading?.let { Text(it, color = C.Fg, style = MaterialTheme.typography.titleSmall) }
        if (info.overview.isNotEmpty()) {
            Text(info.overview, color = C.Fg, style = MaterialTheme.typography.bodyLarge, maxLines = 9, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            info.facts.forEach { (name, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(name, color = C.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(86.dp))
                    Text(value, color = C.Fg, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun CastCard(person: PersonRef, onClick: () -> Unit) {
    Focusable(onClick = onClick, shape = RoundedCornerShape(12.dp), focusScale = 1.03f) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) C.Focus else C.Fg.copy(alpha = 0.08f)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PosterImage(person.photo, person.name.take(1), Modifier.size(48.dp).clip(CircleShape))
            Column {
                Text(person.name, color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (person.role.isNotEmpty()) {
                    Text(person.role, color = if (focused) C.Bg else C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
