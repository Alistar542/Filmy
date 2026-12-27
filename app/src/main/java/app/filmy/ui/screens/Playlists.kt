package app.filmy.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filmy.data.AGAIN_MIN
import app.filmy.data.Movie
import app.filmy.data.Playlist
import app.filmy.data.watchAgain
import app.filmy.di
import app.filmy.ui.C
import app.filmy.ui.Chip
import app.filmy.ui.ContentRow
import app.filmy.ui.EmptyState
import app.filmy.ui.ErrorState
import app.filmy.ui.Eyebrow
import app.filmy.ui.FButton
import app.filmy.ui.FocusReturn
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.MovieMenu
import app.filmy.ui.PosterCard
import app.filmy.ui.PosterImage
import app.filmy.ui.ScreenTitle
import app.filmy.ui.autoFocus
import app.filmy.ui.nav
import coil.compose.AsyncImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay

/** Where the cursor was, so coming back lands on it. */
private object PlaylistSpot {
    var again = false
    var tile: String? = null
    var film: Int? = null
}

private fun countLine(p: Playlist, watched: Set<Int>): String {
    val seen = p.films.count { it.id in watched }
    return "${p.films.size} films" + if (seen > 0) " · $seen seen" else ""
}

/** A playlist as three of its posters fanned out, with its name underneath. */
@Composable
private fun PosterStack(p: Playlist, watched: Set<Int>, onClick: () -> Unit, modifier: Modifier = Modifier, focusModifier: Modifier = Modifier, onFocus: (() -> Unit)? = null, waiting: Boolean = false) {
    val tv = LocalIsTv.current
    val w = if (tv) 80.dp else 66.dp
    val step = if (tv) 34.dp else 28.dp
    Column(modifier) {
        Focusable(
            onClick = onClick,
            modifier = focusModifier.fillMaxWidth().height(w * 1.5f + 24.dp),
            onFocusChange = if (onFocus != null) { f -> if (f) onFocus() } else null,
        ) {
            Box(Modifier.fillMaxSize().background(C.Fg.copy(alpha = 0.05f)).alpha(if (waiting) 0.4f else 1f), contentAlignment = Alignment.Center) {
                // Drawn back to front, so the first film is on top, at the left.
                val fan = p.films.take(3)
                fan.indices.reversed().forEach { i ->
                    PosterImage(
                        fan[i].poster, fan[i].title,
                        Modifier.offset(x = step * (i - 1)).width(w).height(w * 1.5f).rotate(listOf(-5f, 1f, 7f)[i]).clip(RoundedCornerShape(6.dp)),
                    )
                }
                if (p.kept) Text("KEPT", Modifier.align(Alignment.TopEnd).padding(6.dp).background(C.Accent, RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp), color = C.Bg, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text(p.title, color = C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = LocalDimens.current.captionGap))
        Text(countLine(p, watched), color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}

/** Home's row of playlists. [itemModifier] and [onFocus] are told each list's first film, which stands for it. */
@Composable
fun PlaylistRow(
    title: String,
    subtitle: String?,
    state: LazyListState,
    modifier: Modifier = Modifier,
    itemModifier: (Int, Movie) -> Modifier,
    onFocus: (Movie) -> Unit,
) {
    val nav = nav()
    val made by di.playlists.state.collectAsState()
    val lib by di.library.state.collectAsState()
    val width = if (LocalIsTv.current) 188.dp else 160.dp
    ContentRow(title, modifier, subtitle, state = state) {
        itemsIndexed(made.lists, key = { _, p -> p.id }) { i, p ->
            PosterStack(p, lib.watchedIds, { nav.playlist(p.id) }, Modifier.width(width), itemModifier(i, p.films.first()), { onFocus(p.films.first()) })
        }
    }
}

@Composable
fun PlaylistsScreen() {
    val nav = nav()
    val d = LocalDimens.current
    val tv = LocalIsTv.current
    val made by di.playlists.state.collectAsState()
    val lib by di.library.state.collectAsState()
    val profile = di.library.activeId.collectAsState().value.orEmpty()
    LaunchedEffect(profile) { if (profile.isNotEmpty()) di.playlists.ensure(profile, lib) }
    var again by remember { mutableStateOf(PlaylistSpot.again) }
    val mine = made.profile == profile
    val seenLists = remember(lib, made.facts, made.againRound, made.stamp, mine) { if (mine) watchAgain(lib, made) else emptyList() }
    val lists = if (!mine) emptyList() else if (again) seenLists else made.lists
    val refreshing = !again && mine && made.loading

    val back = remember { FocusRequester() }
    val returning = remember { FocusReturn.pending && PlaylistSpot.tile != null }
    LaunchedEffect(returning, lists.isNotEmpty()) {
        if (!returning || lists.isEmpty()) return@LaunchedEffect
        FocusReturn.pending = false
        delay(200)
        try { back.requestFocus() } catch (_: Exception) {}
    }

    // As on a playlist's page: going back up stops at the tiles, leaving what is above them cut off.
    val scroll = rememberLazyGridState()
    var focused by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focused) {
        if (focused == null || !tv) return@LaunchedEffect
        // Only now is a tile that was off screen laid out, and can say which row it is in.
        delay(100)
        // Rows 0 and 1 are the tabs and the first group's heading.
        if (scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key == focused }?.row == 2) scroll.animateScrollToItem(0)
    }
    var onHeader by remember { mutableStateOf(false) }
    LaunchedEffect(onHeader) {
        if (!onHeader || !tv) return@LaunchedEffect
        delay(60)
        scroll.animateScrollToItem(0)
    }

    fun show(seen: Boolean) {
        again = seen
        PlaylistSpot.again = seen
        PlaylistSpot.tile = null
    }
    val status = when {
        again -> "Made from films you've seen"
        refreshing -> "Finding new films…"
        made.failed && lists.isNotEmpty() -> "Couldn't refresh everything. Some lists are from last time."
        made.builtAt > 0 -> "Updated ${dayLabel(made.builtAt)}"
        else -> ""
    }
    @Composable
    fun Tabs() {
        Chip("New to you", { show(false) }, selected = !again)
        Chip("Watch again", { show(true) }, selected = again)
    }
    @Composable
    fun Refresh() {
        // Stays pressable while working: a button that can't be pressed loses the remote's cursor.
        FButton(
            if (refreshing) "Refreshing…" else "Refresh",
            { if (again) di.playlists.refreshAgain() else di.playlists.refresh(profile, lib) },
            icon = Icons.Refresh,
        )
        Text(status, color = C.Dim, style = MaterialTheme.typography.bodySmall)
    }

    LazyVerticalGrid(
        state = scroll,
        columns = GridCells.Adaptive(if (tv) 180.dp else 150.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = d.pad, end = d.pad, top = 12.dp, bottom = 60.dp),
        horizontalArrangement = Arrangement.spacedBy(d.gap),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // On a TV the Playlists tab above already says so.
        if (!tv) item(span = { GridItemSpan(maxLineSpan) }) { ScreenTitle("Playlists") }
        item(key = "tabs", span = { GridItemSpan(maxLineSpan) }) {
            val row = Modifier.onFocusChanged { onHeader = it.hasFocus }.padding(horizontal = 4.dp, vertical = 2.dp)
            if (tv) Row(row, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Tabs()
                Refresh()
            } else Column(row, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Tabs() }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Refresh() }
            }
        }
        lists.groupBy { it.group }.forEach { (group, inGroup) ->
            item(key = "g:$group", span = { GridItemSpan(maxLineSpan) }) {
                Text(group, color = C.Fg, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 4.dp))
            }
            items(inGroup, key = { it.id }) { p ->
                PosterStack(
                    p, if (again) emptySet() else lib.watchedIds,
                    { PlaylistSpot.tile = p.id; PlaylistSpot.film = null; nav.playlist(p.id) },
                    focusModifier = if (p.id == PlaylistSpot.tile) Modifier.focusRequester(back) else Modifier,
                    onFocus = { focused = p.id },
                    waiting = refreshing && !p.kept,
                )
            }
        }
        if (lists.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().height(260.dp)) {
                when {
                    again -> EmptyState("Nothing to watch again yet", "Once $AGAIN_MIN films are marked seen or watched to the end, lists appear here.")
                    made.loading -> LoadingState()
                    made.failed -> ErrorState("Couldn't make your playlists. Check the connection.", { di.playlists.refresh(profile, lib) })
                    else -> EmptyState("No playlists yet", "Press Refresh to make them.")
                }
            }
        }
    }
}

private fun dayLabel(at: Long): String {
    val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when {
        day == today -> "today"
        day == today.minusDays(1) -> "yesterday"
        day > today.minusDays(7) -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        else -> "${day.dayOfMonth} ${day.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"
    }
}

@Composable
fun PlaylistScreen(key: String) {
    val nav = nav()
    val d = LocalDimens.current
    val tv = LocalIsTv.current
    val made by di.playlists.state.collectAsState()
    val lib by di.library.state.collectAsState()
    val days by di.settings.playlistDays.collectAsState()
    val again = key.startsWith("again-")
    val seenLists = remember(lib, made.facts, made.againRound, made.stamp) { if (again) watchAgain(lib, made) else emptyList() }
    val live = (if (again) seenLists else made.lists).firstOrNull { it.id == key }
    // A rebuild that finishes while this page is open doesn't change it under the person reading it.
    val openedAt = remember(key) { made.builtAt }
    val last = remember(key) { mutableStateOf<Playlist?>(null) }
    if (live != null && (made.builtAt == openedAt || last.value == null)) last.value = live
    val p = last.value
    var menu by remember { mutableStateOf<Movie?>(null) }

    val back = remember { FocusRequester() }
    val returning = remember { FocusReturn.pending && PlaylistSpot.film != null }
    LaunchedEffect(returning) {
        if (!returning) return@LaunchedEffect
        FocusReturn.pending = false
        delay(200)
        try { back.requestFocus() } catch (_: Exception) {}
    }
    fun open(m: Movie) {
        PlaylistSpot.film = m.id
        nav.movie(m.id)
    }

    if (p == null) {
        EmptyState("This playlist has moved on", "It was replaced when the lists were refreshed.")
        return
    }
    val seen = p.films.count { it.id in lib.watchedIds }
    // Watching again, everything is seen: offer the first.
    val next = if (again) p.films.firstOrNull() else p.films.firstOrNull { it.id !in lib.watchedIds && it.releaseDate <= LocalDate.now().toString() }
    val art = p.films.firstNotNullOfOrNull { it.backdrop }
    // The remote only scrolls far enough to show what has the focus, which on the way back up is just the
    // header's buttons with the title cut off above them. So on reaching them, go all the way to the top.
    val scroll = rememberLazyGridState()
    var onHeader by remember { mutableStateOf(false) }
    LaunchedEffect(onHeader) {
        if (!onHeader || !tv) return@LaunchedEffect
        delay(60) // after the scroll that moving the focus starts, or that one would cancel this
        scroll.animateScrollToItem(0)
    }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = scroll,
            columns = GridCells.Adaptive(d.posterW + d.gap),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = d.pad, end = d.pad, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(d.gap),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().height(if (tv) 230.dp else 300.dp)) {
                    AsyncImage(art, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to C.Bg, 0.6f to C.Bg.copy(alpha = 0.7f), 1f to Color.Transparent)))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to C.Bg)))
                    Column(Modifier.align(Alignment.BottomStart).padding(bottom = 14.dp).fillMaxWidth(if (tv) 0.75f else 1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Eyebrow(if (p.kept) "Playlist · Kept" else "Playlist")
                        Text(p.title, color = C.Fg, style = MaterialTheme.typography.displayMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${p.why} · ${countLine(p, if (again) emptySet() else lib.watchedIds)}", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            when {
                                again -> "Films you've seen, to watch again."
                                seen == p.films.size -> "You've finished this one."
                                p.kept -> "These films stay as they are until you finish or remove it."
                                days == 1 -> "Refreshes tomorrow. Keep it to hold on to these films."
                                days == 7 -> "Refreshes on Monday. Keep it to hold on to these films."
                                else -> "Changes when you press Refresh. Keep it to hold on to these films."
                            },
                            color = C.Muted, style = MaterialTheme.typography.bodySmall,
                        )
                        Row(Modifier.onFocusChanged { onHeader = it.hasFocus }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (next != null) FButton(if (!tv) "Up next" else if (again) "Start with ${next.title}" else "Up next: ${next.title}", { open(next) }, primary = true, icon = Icons.Play, modifier = Modifier.autoFocus(tv && !returning))
                            if (!again) FButton(if (p.kept) "Kept" else "Keep", { di.playlists.toggleKeep(p.id) }, icon = if (p.kept) Icons.Check else Icons.Bookmark)
                        }
                    }
                }
            }
            items(p.films) { m ->
                PosterCard(
                    m, { open(m) },
                    modifier = if (m.id == PlaylistSpot.film) Modifier.focusRequester(back) else Modifier,
                    onLongClick = { menu = m },
                    seen = m.id in lib.watchedIds, saved = m.id in lib.savedIds,
                    number = p.films.indexOf(m) + 1,
                )
            }
        }
        PhoneBack()
    }
    menu?.let { m ->
        MovieMenu(m, { menu = null }, onSeen = {
            di.library.markSeenBefore(it)
            di.playlists.swapOut(p.id, it.id, di.library.state.value.watchedIds)
        })
    }
}
