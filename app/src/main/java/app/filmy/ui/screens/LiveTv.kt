package app.filmy.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.text.format.DateFormat
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C as Media
import androidx.media3.ui.PlayerView
import app.filmy.R
import app.filmy.data.Channel
import app.filmy.data.Guide
import app.filmy.data.GuideSource
import app.filmy.data.OnAir
import app.filmy.data.Programme
import app.filmy.data.LiveTvSource
import app.filmy.data.LiveTvStore
import app.filmy.di
import app.filmy.ui.C
import app.filmy.ui.ErrorState
import app.filmy.ui.FButton
import app.filmy.ui.TextEntryDialog
import app.filmy.ui.autoFocus
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import app.filmy.ui.LiveRequest
import app.filmy.ui.LiveUi
import app.filmy.ui.LoadingState
import app.filmy.ui.LocalIsTv
import app.filmy.ui.PausedFilm
import app.filmy.ui.Watching
import app.filmy.ui.nav
import app.filmy.ui.rememberLoader
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

// Live TV, laid out for a remote: groups on the left, the group's channels in the middle and a live
// preview on the right. OK goes full screen, where the player controls (Up) include the channels.

private const val FAVOURITES = "fav"
private const val RECENT = "recent"
private const val ALL = "all"
private const val SEARCH = "search"

/** How long the focus has to rest on a channel before the preview tunes to it. */
private const val PREVIEW_DELAY_MS = 700L

private class Group(val key: String, val title: String, val channels: List<Channel>, val section: String? = null)

private fun groupsOf(all: List<Channel>, favourites: List<String>, recent: List<String>): List<Group> {
    val byId = all.associateBy { it.id }
    fun counted(key: (Channel) -> List<String>): List<Pair<String, List<Channel>>> {
        val map = LinkedHashMap<String, MutableList<Channel>>()
        all.forEach { c -> key(c).forEach { map.getOrPut(it) { mutableListOf() } += c } }
        return map.entries.map { it.key to it.value }.sortedWith(compareBy({ it.first == "Other" }, { -it.second.size }))
    }
    val languages = counted { it.languages }.filter { it.second.size >= 4 }
    return buildList {
        add(Group(FAVOURITES, "Favourites", favourites.mapNotNull { byId[it] }))
        add(Group(RECENT, "Recent", recent.mapNotNull { byId[it] }))
        add(Group(ALL, "All channels", all))
        languages.forEachIndexed { i, (name, list) -> add(Group("lang:$name", name, list, if (i == 0) "Language" else null)) }
        counted { it.groups }.forEachIndexed { i, (name, list) -> add(Group("cat:$name", name, list, if (i == 0) "Category" else null)) }
    }
}

/**
 * Moving into a column should land on its current item, not on whichever row happens to be level with where
 * the focus came from. (Compose's focus "enter" rule isn't applied to these scrolling lists.)
 */
private class ColumnEntry {
    var outside = true

    /** Call when a row gets focus. False means the focus is being passed on to [target]. */
    fun land(isTarget: Boolean, targetShown: Boolean, target: FocusRequester): Boolean {
        if (outside && !isTarget && targetShown) {
            // The row can be scrolled away between the check and the request.
            try {
                target.requestFocus()
                return false
            } catch (_: IllegalStateException) {
            }
        }
        outside = false
        return true
    }
}

/** Channels whose name matches, ignoring case, spaces and punctuation; names that start with it first. */
private fun matching(all: List<Channel>, query: String): List<Channel> {
    fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    val words = query.split(' ').map(::plain).filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    val whole = words.joinToString("")
    return all.filter { c -> val name = plain(c.name); words.all { it in name } }.sortedBy { !plain(it.name).startsWith(whole) }
}

private fun describe(c: Channel) = listOfNotNull(
    c.languages.joinToString(", ").ifEmpty { null },
    c.groups.joinToString(", "),
    c.quality.ifEmpty { null },
    if (c.geoBlocked) "Region locked" else null,
    if (c.partTime) "Not 24/7" else null,
).joinToString("  ·  ")

/** What a channel is showing, from the guide; kept current while Live TV is open. */
internal val LocalOnAir = compositionLocalOf<(Channel) -> OnAir> { { OnAir() } }

@Composable
internal fun WithGuide(channels: List<Channel>, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var guide by remember { mutableStateOf(Guide()) }
    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(channels) {
        var minutes = 0
        while (true) {
            // Looked at again every hour: it downloads only when the saved copy is old.
            if (minutes % 120 == 0) GuideSource.load(context.cacheDir, channels).collect { if (!it.isEmpty) guide = it }
            time = System.currentTimeMillis()
            delay(30_000)
            minutes++
        }
    }
    CompositionLocalProvider(LocalOnAir provides { guide.onAir(it, time) }, content = content)
}

@Composable
private fun timeOfDay(at: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(at))

/** "Now: News  ·  10:00 – 10:30" and what follows, or null without listings. */
@Composable
internal fun listing(channel: Channel): String? {
    val onAir = LocalOnAir.current(channel)
    fun line(label: String, p: Programme, times: String) = "$label: ${p.title}  ·  $times"
    return listOfNotNull(
        onAir.now?.let { line("Now", it, "${timeOfDay(it.start)} – ${timeOfDay(it.stop)}") },
        onAir.next?.let { line("Next", it, timeOfDay(it.start)) },
    ).joinToString("\n").ifEmpty { null }
}

@Composable
fun LiveTvScreen() {
    val request = remember { LiveUi.request.also { LiveUi.request = null } }
    val list = rememberLoader(Unit) { LiveTvSource.channels() }
    val channels = list.value
    when {
        list.error != null -> ErrorState(list.error?.message ?: "The channel list didn't load.", list.reload)
        channels == null -> LoadingState()
        else -> WithGuide(channels) { LiveTv(channels, request) }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun LiveTv(all: List<Channel>, request: LiveRequest?) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val profile = di.library.activeId.value.orEmpty()
    val store = remember(profile) { LiveTvStore(context, profile) }
    val favourites by store.favourites.collectAsState()
    val recent by store.recent.collectAsState()
    val engine = remember { LiveEngine(context, scope) }

    val groups = remember(all, favourites, recent) { groupsOf(all, favourites, recent) }
    var groupKey by remember { mutableStateOf(store.group ?: if (favourites.isNotEmpty()) FAVOURITES else ALL) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var systemKeyboard by remember { mutableStateOf(false) }
    val results = remember(all, query) { matching(all, query) }
    // Searching shows the matches in place of the group, which is still selected when you leave.
    val group = if (searching) Group(SEARCH, "Search", results) else groups.firstOrNull { it.key == groupKey } ?: groups.first { it.key == ALL }
    var leftSearch by remember { mutableStateOf(false) }

    var focused by remember { mutableStateOf<Channel?>(null) }
    var full by remember { mutableStateOf(request != null) }
    val nav = nav()
    val tv = LocalIsTv.current
    /** What Up / Down step through: the list as it was when full screen opened. */
    var zapList by remember { mutableStateOf(all) }
    var fit by remember { mutableStateOf(PictureFit.Fit) }
    var returnTo by remember { mutableStateOf<String?>(null) }

    val groupFocus = remember { FocusRequester() }
    val rowFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val groupState = rememberLazyListState()
    val groupsEntry = remember { ColumnEntry() }
    val listEntry = remember { ColumnEntry() }

    // The channel a Right press from the groups lands on.
    // (Search results start from the top instead of jumping to something watched earlier.)
    val entryId = listOfNotNull(focused?.id, engine.channel?.id, recent.firstOrNull().takeUnless { searching })
        .firstOrNull { id -> group.channels.any { it.id == id } } ?: group.channels.firstOrNull()?.id

    DisposableEffect(Unit) {
        onDispose {
            LiveUi.fullscreen = false
            if (!tv) view.keepScreenOn = false
            engine.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { engine.stop() }
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { resumed++ }
    // Back from the TV's home screen: pick the picture up again.
    LaunchedEffect(resumed) { engine.channel?.let { if (engine.state == Tuning.Idle) engine.tune(it) } }

    // A TV's screen is looked after by the screensaver, which LiveWatch keeps informed.
    LaunchedEffect(engine.state) { if (!tv) view.keepScreenOn = engine.state == Tuning.Playing || engine.state == Tuning.Loading }
    if (tv) LiveWatch(engine)
    LaunchedEffect(full) { LiveUi.fullscreen = full }

    // Preview whatever the focus rests on.
    LaunchedEffect(focused?.id) {
        val c = focused ?: return@LaunchedEffect
        if (full) return@LaunchedEffect
        delay(PREVIEW_DELAY_MS)
        engine.tune(c)
    }
    // Only something actually watched full screen counts as recent, not every preview passed over.
    LaunchedEffect(full, engine.channel?.id, engine.state) {
        val c = engine.channel ?: return@LaunchedEffect
        if (full && engine.state == Tuning.Playing) {
            delay(4000)
            store.watched(c.id)
        }
    }

    // A group's list starts at the top, or at the channel that is playing if it is in there.
    LaunchedEffect(group.key, query) {
        val at = group.channels.indexOfFirst { it.id == engine.channel?.id }
        listState.scrollToItem((at - 2).coerceAtLeast(0))
    }
    LaunchedEffect(Unit) {
        val at = groups.indexOfFirst { it.key == group.key }
        groupState.scrollToItem((at - 3).coerceAtLeast(0))
    }

    // Leaving full screen puts the focus back on the channel being watched.
    LaunchedEffect(full, returnTo) {
        val id = returnTo ?: return@LaunchedEffect
        if (full) return@LaunchedEffect
        val at = group.channels.indexOfFirst { it.id == id }
        if (at >= 0) listState.scrollToItem((at - 2).coerceAtLeast(0))
        delay(120)
        try {
            if (at >= 0) rowFocus.requestFocus() else groupFocus.requestFocus()
        } catch (_: Exception) {
        }
        returnTo = null
    }

    fun open(c: Channel) {
        zapList = group.channels
        focused = c
        engine.tune(c)
        full = true
    }

    // Opened from Home: straight to the picture.
    LaunchedEffect(Unit) {
        if (request == null) return@LaunchedEffect
        val byId = all.associateBy { it.id }
        zapList = request.channelIds.mapNotNull { byId[it] }.ifEmpty { all }
        val c = byId[request.channelId] ?: recent.firstNotNullOfOrNull { byId[it] } ?: favourites.firstNotNullOfOrNull { byId[it] } ?: zapList.first()
        focused = c
        engine.tune(c)
    }

    // A phone watches in landscape with the system bars out of the way.
    if (!tv && full) Immersive()

    fun close() {
        if (tv) LiveUi.closing = true
        if (request != null) {
            nav.back()
            return
        }
        full = false
        focused = engine.channel
        returnTo = engine.channel?.id
    }

    BackHandler(enabled = searching && !full) {
        searching = false
        leftSearch = true
    }
    LaunchedEffect(leftSearch) {
        if (!leftSearch) return@LaunchedEffect
        delay(120)
        try { groupFocus.requestFocus() } catch (_: Exception) {}
        leftSearch = false
    }

    var previewAt by remember { mutableStateOf(IntOffset.Zero) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var rootAt by remember { mutableStateOf(IntOffset.Zero) }

    Box(
        Modifier.fillMaxSize().onGloballyPositioned {
            val p = it.positionInRoot()
            rootAt = IntOffset(p.x.toInt(), p.y.toInt())
        },
    ) {
        if (!full) Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 32.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // Search by name, or the groups (focusing one switches to it)
            if (searching) ChannelSearch(query, { query = it }, onSystemKeyboard = { systemKeyboard = true }, returning = returnTo != null)
            else Box(
                Modifier.width(168.dp).fillMaxHeight()
                    .onFocusChanged { if (!it.hasFocus) groupsEntry.outside = true }
                    .focusGroup(),
            ) { Column {
                Focusable(
                    onClick = { searching = true },
                    onFocusChange = { if (it) groupsEntry.land(false, groupState.layoutInfo.visibleItemsInfo.any { i -> i.key == group.key }, groupFocus) },
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 24.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    ring = false,
                    focusScale = 1.03f,
                ) { focused ->
                    Row(Modifier.fillMaxWidth().background(if (focused) C.Focus else C.Surface2).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Search, null, tint = if (focused) C.Bg else C.Fg, modifier = Modifier.size(18.dp))
                        Text("Search", color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall)
                    }
                }
                LazyColumn(
                state = groupState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp, start = 4.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(groups, key = { it.key }) { g ->
                    Column {
                        if (g.section != null) Text(g.section.uppercase(), color = C.Accent, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 4.dp))
                        GroupRow(
                            g,
                            selected = g.key == group.key,
                            modifier = if (g.key == group.key) Modifier.focusRequester(groupFocus) else Modifier,
                            onPick = {
                                val shown = groupState.layoutInfo.visibleItemsInfo.any { it.key == group.key }
                                if (groupsEntry.land(g.key == group.key, shown, groupFocus)) {
                                    groupKey = g.key
                                    store.group = g.key
                                }
                            },
                        )
                    }
                }
            } } }

            // Channels in the group
            Box(
                Modifier.width(280.dp).fillMaxHeight()
                    .onFocusChanged { if (!it.hasFocus) listEntry.outside = true }
                    .focusGroup(),
            ) {
                if (group.channels.isEmpty()) {
                    Text(
                        when (group.key) {
                            SEARCH -> if (query.isBlank()) "Type part of a channel's name." else "No channel matches “${query.trim()}”."
                            FAVOURITES -> "No favourites yet.\n\nPress and hold OK on any channel to add it here."
                            else -> "Channels you watch full screen show up here."
                        },
                        color = C.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 32.dp, start = 8.dp),
                    )
                } else LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 24.dp, horizontal = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(if (tv) 8.dp else 4.dp),
                ) {
                    items(group.channels, key = { it.id }) { c ->
                        ChannelRow(
                            c,
                            favourite = c.id in favourites,
                            playing = c.id == engine.channel?.id,
                            dead = c.id in engine.dead,
                            modifier = if (c.id == entryId) Modifier.focusRequester(rowFocus) else Modifier,
                            onFocus = {
                                val shown = listState.layoutInfo.visibleItemsInfo.any { it.key == entryId }
                                if (listEntry.land(c.id == entryId, shown, rowFocus)) focused = c
                            },
                            onClick = { open(c) },
                            onLongClick = { store.toggleFavourite(c.id) },
                        )
                    }
                }
            }

            // Preview and details
            Column(Modifier.weight(1f).padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black).onGloballyPositioned {
                        val p = it.positionInRoot()
                        previewAt = IntOffset(p.x.toInt(), p.y.toInt())
                        previewSize = it.size
                    },
                )
                val shown = engine.channel
                if (shown != null) {
                    Text(shown.name, color = C.Fg, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(describe(shown), color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    listing(shown)?.let { Text(it, color = C.Fg, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    Text("OK  Watch full screen\nHold OK  ${if (shown.id in favourites) "Remove from" else "Add to"} favourites", color = C.Dim, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Rest on a channel to preview it.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
                }
                Text("${all.size} channels from India · public streams listed by iptv-org · guide from open-epg.com, iptv-epg.org and epgshare01.online", color = C.Dim, style = MaterialTheme.typography.labelSmall)
            }
        }

        if (systemKeyboard) TextEntryDialog("Find a channel", query, onDone = { query = it }, onDismiss = { systemKeyboard = false }, hint = "Channel name", confirmLabel = "Search")

        // One video surface for both sizes, so going full screen doesn't restart the stream.
        if (full || previewSize != IntSize.Zero) {
            val frame = if (full) Modifier.fillMaxSize() else with(density) {
                Modifier.offset { previewAt - rootAt }.size(previewSize.width.toDp(), previewSize.height.toDp())
            }
            Box(frame) {
                // The small preview always shows the whole picture.
                VideoPicture(engine.player, if (full) fit else PictureFit.Fit, Modifier.fillMaxSize()) { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.live_player, null) as PlayerView).apply { player = engine.player }
                }
                TuningCover(engine, small = !full)
            }
        }

        if (full) FullScreen(
            engine = engine,
            channels = zapList,
            favourites = favourites,
            previous = recent.firstOrNull { it != engine.channel?.id }?.let { id -> all.firstOrNull { it.id == id } },
            onFavourite = { store.toggleFavourite(it) },
            fit = fit,
            onFit = { fit = it },
            onClose = ::close,
            startWithList = request != null && request.channelId == null,
        )
    }
}

/** On its own, so the player's half-second ticks don't redraw the channel lists. */
@Composable
private fun LiveWatch(engine: LiveEngine) {
    val exo = exoTransport(engine.player)
    val on = engine.state == Tuning.Playing || engine.state == Tuning.Loading
    val going = on && exo.playing
    Watching(
        playing = going,
        paused = if (on && !going) engine.channel?.let { PausedFilm(it.name, null) } else null,
        stop = { engine.player.pause() },
        volume = { engine.player.volume = it },
    )
}

@Composable
private fun Immersive() {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = view.context as? Activity
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

@Composable
private fun ChannelSearch(query: String, onQuery: (String) -> Unit, onSystemKeyboard: () -> Unit, returning: Boolean) {
    // Start on the keyboard, except when coming back from full screen: then the focus belongs on the channel.
    val startOnKeys = remember { !returning }
    Column(Modifier.width(270.dp).fillMaxHeight().padding(top = 24.dp, start = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().height(44.dp).background(C.Surface2, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text("Channel name", color = C.Dim, style = MaterialTheme.typography.bodyMedium)
            else Text(query, color = C.Fg, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        keyRows.forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEachIndexed { i, ch ->
                    KeyButton(ch.uppercase(), Modifier.size(40.dp).then(if (r == 0 && i == 0) Modifier.autoFocus(startOnKeys) else Modifier)) { onQuery(query + ch) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            KeyButton("SPACE", Modifier.width(85.dp).height(40.dp)) { if (query.isNotEmpty() && !query.endsWith(" ")) onQuery("$query ") }
            KeyButton(null, Modifier.width(85.dp).height(40.dp), Icons.Backspace) { onQuery(query.dropLast(1)) }
            KeyButton("CLEAR", Modifier.width(85.dp).height(40.dp)) { onQuery("") }
        }
        FButton("TV keyboard / voice", onSystemKeyboard, icon = Icons.Keyboard)
        Text("Back returns to the groups", color = C.Dim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TuningCover(engine: LiveEngine, small: Boolean) {
    if (engine.state == Tuning.Playing || engine.state == Tuning.Idle) return
    // Rewinding or a short stall: the controls show their own spinner over the picture.
    if (engine.state == Tuning.Loading && engine.started && !small) return
    Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(16.dp)) {
            if (engine.state == Tuning.Loading) {
                CircularProgressIndicator(color = C.Accent, strokeWidth = 3.dp, modifier = Modifier.size(if (small) 28.dp else 44.dp))
                if (engine.attempt > 1) Text("Trying another source (${engine.attempt})…", color = C.Muted, style = MaterialTheme.typography.bodySmall)
            } else {
                Text("This channel isn't playing right now", color = C.Fg, style = if (small) MaterialTheme.typography.titleSmall else MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                if (!small) Text("Open the channel list to pick another one.", color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun GroupRow(group: Group, selected: Boolean, modifier: Modifier, onPick: () -> Unit) {
    Focusable(
        onClick = onPick,
        onFocusChange = { if (it) onPick() },
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(50),
        ring = false,
        focusScale = 1.03f,
    ) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) C.Focus else if (selected) C.Container else Color.Transparent).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(group.title, color = if (focused) C.Bg else if (selected) C.Fg else C.Muted, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("${group.channels.size}", color = if (focused) C.Bg else C.Dim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Logo(channel: Channel, width: Dp, corner: Dp = 4.dp) {
    // Some logos are white and some black; a mid-grey plate keeps both readable.
    Box(Modifier.size(width, width * 0.66f).background(Color(0xFF8B867D), RoundedCornerShape(corner)), contentAlignment = Alignment.Center) {
        Text(channel.name.take(2).uppercase(), color = Color(0x990C0B0A), style = MaterialTheme.typography.labelLarge)
        if (channel.logo != null) AsyncImage(
            model = channel.logo,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().background(Color(0xFF8B867D), RoundedCornerShape(corner)).padding(if (corner > 4.dp) 8.dp else 3.dp),
        )
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    favourite: Boolean,
    playing: Boolean,
    dead: Boolean,
    modifier: Modifier,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val onAir = LocalOnAir.current(channel)
    val now = onAir.now?.takeUnless { dead }
    Focusable(
        onClick = onClick,
        onLongClick = onLongClick,
        onFocusChange = { if (it) onFocus() },
        modifier = modifier.fillMaxWidth(),
        ring = LocalIsTv.current,
        focusScale = 1.03f,
    ) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) C.Focus else if (playing) C.Surface3 else C.Surface).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Logo(channel, 52.dp)
            Column(Modifier.weight(1f)) {
                Text(channel.name, color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (dead) "Not responding" else now?.title ?: (channel.languages.firstOrNull() ?: channel.groups.first()) + if (channel.quality.isEmpty()) "" else " · ${channel.quality}",
                    color = if (dead) C.Danger else if (focused) C.Bg.copy(alpha = 0.7f) else C.Dim,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (now != null) Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(2.dp).background(if (focused) C.Bg.copy(alpha = 0.2f) else C.Fg.copy(alpha = 0.15f))) {
                    Box(Modifier.fillMaxWidth(onAir.progress.coerceIn(0f, 1f)).fillMaxHeight().background(C.Accent))
                }
            }
            if (favourite) Icon(Icons.Star, "Favourite", tint = if (focused) C.Bg else C.Gold, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * Full screen. Up or Down opens the player controls, and nothing changes until you pick it
 * (only the remote's own CH + / - buttons change channel directly).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FullScreen(
    engine: LiveEngine,
    channels: List<Channel>,
    favourites: List<String>,
    previous: Channel?,
    onFavourite: (String) -> Unit,
    fit: PictureFit,
    onFit: (PictureFit) -> Unit,
    onClose: () -> Unit,
    startWithList: Boolean,
) {
    val channel = engine.channel ?: return
    val current = remember { FocusRequester() }
    var listOpen by remember { mutableStateOf(startWithList) }
    var tracksOpen by remember { mutableStateOf<Int?>(null) }
    var banner by remember { mutableStateOf(true) }
    val chrome = remember { ChromeState() }
    val favourite = channel.id in favourites

    fun step(by: Int) {
        if (channels.isEmpty()) return
        val at = channels.indexOfFirst { it.id == channel.id }
        engine.tune(if (at < 0) channels.first() else channels[(at + by + channels.size) % channels.size])
        chrome.poke()
    }

    LaunchedEffect(channel.id, engine.state) {
        banner = true
        if (engine.state == Tuning.Playing) {
            delay(4000)
            banner = false
        }
    }
    // A channel that won't play: put the other channels within reach.
    LaunchedEffect(engine.state) { if (engine.state == Tuning.Failed && !listOpen) chrome.show() }
    LaunchedEffect(listOpen) {
        if (!listOpen) return@LaunchedEffect
        delay(80)
        try {
            current.requestFocus()
        } catch (_: Exception) {
        }
    }

    val exo = exoTransport(engine.player)
    val playing = exo.playing && engine.state != Tuning.Failed
    val transport = Transport(
        position = exo.position,
        duration = exo.duration,
        buffered = exo.buffered,
        playing = playing,
        buffering = engine.state == Tuning.Loading && engine.started,
        ended = false,
        seekable = exo.seekable && engine.started,
        live = true,
        behindLive = exo.behindLive,
        toggle = exo.toggle,
        setPlaying = exo.setPlaying,
        seekTo = exo.seekTo,
    )
    val tv = LocalIsTv.current
    val back = { exo.seekTo((engine.player.currentPosition - 10_000).coerceAtLeast(0)) }
    val forward = { exo.seekTo((engine.player.currentPosition + 10_000).coerceAtMost(exo.duration)) }
    val goLive = { engine.player.seekToDefaultPosition(); engine.player.play() }
    val buttons = if (tv) listOf(
        PlayerButton(Icons.SkipPrevious, "Previous channel", { step(-1) }),
        PlayerButton(Icons.Replay10, "Back 10 seconds", back, enabled = transport.seekable),
        PlayerButton(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause" else "Play", transport.toggle, main = true),
        PlayerButton(Icons.Forward10, "Forward 10 seconds", forward, enabled = transport.seekable),
        PlayerButton(Icons.SkipNext, "Next channel", { step(1) }),
        PlayerButton(if (favourite) Icons.Star else Icons.StarBorder, "Favourite", { onFavourite(channel.id) }, slot = Slot.Left, iconOnly = true),
        PlayerButton(Icons.History, "Last channel", { previous?.let { engine.tune(it) } }, enabled = previous != null, slot = Slot.Left, iconOnly = true),
        PlayerButton(Icons.ChannelList, "Channels", { chrome.hide(); listOpen = true }, slot = Slot.Right, iconOnly = true),
        PlayerButton(Icons.More, "More", {}, slot = Slot.Right, iconOnly = true, panel = {
            panelPage(
                "More",
                listOf(
                    trackRow(engine.player, Media.TRACK_TYPE_AUDIO),
                    trackRow(engine.player, Media.TRACK_TYPE_TEXT),
                    fitRow(fit, onFit),
                    sleepRow(),
                    PanelRow("Go to live", if (exo.behindLive >= 15_000) null else "Already live", enabled = exo.behindLive >= 15_000, onClick = goLive),
                ),
            )
        }),
    ) else listOf(
        PlayerButton(Icons.SkipPrevious, "Previous channel", { step(-1) }),
        PlayerButton(Icons.Replay10, "Back 10 seconds", back, enabled = transport.seekable),
        PlayerButton(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause" else "Play", transport.toggle, main = true),
        PlayerButton(Icons.Forward10, "Forward 10 seconds", forward, enabled = transport.seekable),
        PlayerButton(Icons.SkipNext, "Next channel", { step(1) }),
        PlayerButton(Icons.GoLive, "Go to live", goLive, enabled = exo.behindLive >= 15_000),
        PlayerButton(if (favourite) Icons.Star else Icons.StarBorder, if (favourite) "Remove favourite" else "Add to favourites", { onFavourite(channel.id) }, active = favourite, option = true),
        PlayerButton(Icons.History, if (previous != null) "Back to ${previous.name}" else "Last channel", { previous?.let { engine.tune(it) } }, enabled = previous != null, option = true),
        PlayerButton(Icons.ChannelList, "Channel list", { chrome.hide(); listOpen = true }, option = true),
        PlayerButton(Icons.Audio, "Audio", { tracksOpen = Media.TRACK_TYPE_AUDIO }, option = true),
        PlayerButton(Icons.Subtitles, "Subtitles", { tracksOpen = Media.TRACK_TYPE_TEXT }, option = true),
        PlayerButton(Icons.Aspect, "Picture: ${fit.label}", { onFit(fit.next()) }, option = true),
    )

    Box(Modifier.fillMaxSize()) {
        PlayerChrome(
            transport = transport,
            title = channel.name,
            subtitle = listing(channel)?.replace("\n", "     ") ?: describe(channel),
            buttons = buttons,
            onExit = { if (listOpen) listOpen = false else onClose() },
            state = chrome,
            enabled = !listOpen,
            holdOpen = tracksOpen != null,
            pauseOnOk = false,
            leading = { Logo(channel, 64.dp) },
            banner = if (banner || engine.state == Tuning.Failed) {
                { ChannelBanner(channel, favourite, live = engine.state != Tuning.Failed) }
            } else null,
            onChannel = ::step,
        )

        tracksOpen?.let { type -> TracksDialog(engine.player, type) { tracksOpen = null } }

        if (listOpen) {
            val at = channels.indexOfFirst { it.id == channel.id }
            val state = rememberLazyListState((at - 3).coerceAtLeast(0))
            val target = channels.getOrNull(at.coerceAtLeast(0))?.id
            // Touch: a tap beside the list closes it.
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { listOpen = false } })
            LazyColumn(
                state = state,
                modifier = Modifier.width(340.dp).fillMaxHeight().background(C.Bg.copy(alpha = 0.95f))
                    .focusProperties { exit = { FocusRequester.Cancel } }
                    .focusGroup(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(channels, key = { it.id }) { c ->
                    ChannelRow(
                        c,
                        favourite = c.id in favourites,
                        playing = c.id == channel.id,
                        dead = c.id in engine.dead,
                        modifier = if (c.id == target) Modifier.focusRequester(current) else Modifier,
                        onFocus = {},
                        onClick = {
                            engine.tune(c)
                            listOpen = false
                        },
                        onLongClick = { onFavourite(c.id) },
                    )
                }
            }
        }
    }
}

/** What's on screen for a few seconds after a channel change, with the controls closed. */
@Composable
private fun ChannelBanner(channel: Channel, favourite: Boolean, live: Boolean) {
    val onAir = LocalOnAir.current(channel)
    // A small pill, centred near the bottom, so it covers as little of the picture as it can.
    Box(Modifier.fillMaxWidth().padding(bottom = if (LocalIsTv.current) 28.dp else 16.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .shadow(14.dp, CircleShape)
                .background(C.Surface2, CircleShape)
                .border(1.dp, C.Fg.copy(alpha = 0.08f), CircleShape)
                .padding(start = 12.dp, top = 10.dp, end = 26.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Logo(channel, 72.dp, corner = 24.dp)
            Column(Modifier.width(230.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(channel.name, color = C.Fg, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (favourite) Icon(Icons.Star, "Favourite", tint = C.Gold, modifier = Modifier.size(14.dp))
                }
                onAir.now?.let {
                    Text(it.title, color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(C.Fg.copy(alpha = 0.22f))) {
                        Box(Modifier.fillMaxWidth(onAir.progress.coerceIn(0f, 1f)).fillMaxHeight().background(C.Accent))
                    }
                }
            }
            if (live) Row(
                Modifier.background(C.Fg.copy(alpha = 0.12f), CircleShape).padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(7.dp).background(C.Danger, CircleShape))
                Text("LIVE", color = C.Fg, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
