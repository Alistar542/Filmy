package app.filmy.ui.screens

import android.widget.Toast
import android.graphics.drawable.Drawable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.drawable.toBitmap
import coil.request.ImageRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.filmy.data.Channel
import app.filmy.data.LiveTvStore
import app.filmy.data.languageName
import app.filmy.di
import app.filmy.ui.navOnTop
import app.filmy.ui.C
import app.filmy.ui.ContentRow
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv
import app.filmy.ui.Routes
import app.filmy.ui.Shimmer
import app.filmy.ui.nav
import coil.compose.AsyncImage

// The channel strip on Home: your favourites first, then what you watched lately, then well-known
// channels in your languages so the row is useful before you've picked any.

/** How many tiles the strip is topped up to. Favourites are never cut off. */
private const val STRIP_SIZE = 18

/** Name starts that viewers are likely to know, used to choose the suggestions. */
private val WELL_KNOWN = listOf(
    "asianet news", "manorama news", "mazhavil manorama", "asianet", "mathrubhumi news", "24 news", "dd malayalam", "amrita tv", "kairali",
    "ndtv 24x7", "aaj tak", "india today", "ndtv india", "dd national", "dd news", "9xm", "b4u movies", "b4u music",
    "sun ", "dd tamil", "news18 tamil", "dd sports",
)

class ChannelStrip(val channels: List<Channel>, val favouriteCount: Int)

/** Picks and orders the channels for Home. */
fun channelStrip(all: List<Channel>, favourites: List<String>, recent: List<String>, tasteLanguages: List<String>): ChannelStrip {
    val byId = all.associateBy { it.id }
    val mine = (favourites + recent).distinct().mapNotNull { byId[it] }
    val favouriteCount = favourites.count { it in byId }

    val languages = (tasteLanguages.map { languageName(it) } + listOf("Malayalam", "Hindi", "English", "Tamil")).distinct()
    fun rank(c: Channel): Int {
        val name = c.name.lowercase()
        val known = WELL_KNOWN.indexOfFirst { name.startsWith(it) }
        if (known < 0) return Int.MAX_VALUE
        val language = c.languages.minOfOrNull { l -> languages.indexOf(l).let { if (it < 0) languages.size else it } } ?: languages.size
        return language * 1000 + known
    }
    val suggested = all
        .filter { it.logo != null && !it.geoBlocked && !it.partTime && rank(it) != Int.MAX_VALUE }
        .sortedBy { rank(it) }
        // "Aaj Tak" and "Aaj Tak HD" are the same thing to someone browsing.
        .distinctBy { it.name.lowercase().removeSuffix(" hd").trim() }

    val list = (mine + suggested).distinctBy { it.id }
    return ChannelStrip(list.take(maxOf(STRIP_SIZE, favouriteCount)), favouriteCount)
}

/** A channel logo on a mid-grey plate (some logos are white, some black), with its initials as a fallback. */
@Composable
fun ChannelLogo(channel: Channel, modifier: Modifier, padding: Dp = 8.dp) {
    Box(modifier.background(Color(0xFF8B867D), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        Text(channel.name.take(2).uppercase(), color = Color(0x990C0B0A), style = MaterialTheme.typography.titleLarge)
        if (channel.logo != null) AsyncImage(
            model = channel.logo,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().background(Color(0xFF8B867D), RoundedCornerShape(8.dp)).padding(padding),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeChannelRow(
    strip: ChannelStrip?,
    state: LazyListState,
    itemModifier: (Int, Channel) -> Modifier,
    onFocusChannel: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val nav = nav()
    val tv = LocalIsTv.current
    val profile = di.library.activeId.collectAsState().value.orEmpty()
    val store = remember(profile) { LiveTvStore(context, profile) }
    // The stars follow changes at once; the order only changes next time, so nothing jumps under the cursor.
    val favourites by store.favourites.collectAsState()
    // On a TV the channel you are on opens into a large card with what is on; the others stay small.
    // The phone keeps its small logo tiles.
    val width = 104.dp
    val height = if (tv) 75.dp else width * 0.6f
    // The large card stays where you last were, also after watching it or going further down the page.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val title = when {
        tv -> "On TV now"
        (strip?.favouriteCount ?: 0) > 0 -> "Your channels"
        else -> "Live TV"
    }

    val row: @Composable () -> Unit = { ContentRow(
        title = title,
        modifier = modifier,
        subtitle = if (tv) "OK to watch · hold OK to favourite" else "tap to watch · hold to favourite",
        state = state,
    ) {
        // Placeholders and channels are the same tiles, keyed by position: the loading ones can be focused
        // (so the TV cursor doesn't jump over the row) and the cursor stays put when the channels arrive.
        items(strip?.channels?.size ?: 8) { i ->
            val c = strip?.channels?.getOrNull(i)
            var focused by remember { mutableStateOf(false) }
            val large = tv && if (c == null) i == 0 else c.id == (strip.channels.firstOrNull { it.id == opened } ?: strip.channels.first()).id
            val view = remember { BringIntoViewRequester() }
            LaunchedEffect(focused, c) { if (focused && c != null) onFocusChannel(c) }
            // The card grows after it takes the focus, so scroll again once it has its full width.
            LaunchedEffect(focused, large) { if (focused && large) { withFrameNanos { }; view.bringIntoView() } }
            Column(Modifier.width(if (large) LARGE_WIDTH else width).then(if (tv) Modifier.height(LARGE_HEIGHT) else Modifier).bringIntoViewRequester(view)) {
                Focusable(
                    onClick = { if (c != null) nav.watchChannel(c.id, strip.channels.map { it.id }) },
                    onLongClick = {
                        if (c != null) {
                            val on = store.toggleFavourite(c.id)
                            Toast.makeText(context, if (on) "${c.name} added to favourites" else "${c.name} removed from favourites", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = (if (c != null) itemModifier(i, c) else Modifier).fillMaxWidth().height(if (large) LARGE_HEIGHT else height),
                    focusScale = if (large) 1.02f else 1.06f,
                    onFocusChange = { focused = it; if (it && c != null) opened = c.id },
                ) {
                    if (c == null) {
                        Shimmer(Modifier.fillMaxSize())
                    } else if (large) {
                        OnNowCard(c, c.id in favourites)
                    } else if (tv) {
                        Box(Modifier.fillMaxSize().background(C.Surface2), contentAlignment = Alignment.Center) {
                            DarkLogo(c, Modifier.fillMaxSize(), 14.dp)
                        }
                    } else {
                        ChannelLogo(c, Modifier.fillMaxSize(), 10.dp)
                        if (c.id in favourites) Icon(
                            Icons.Star, "Favourite", tint = C.Gold,
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0xCC0C0B0A), RoundedCornerShape(50)).padding(3.dp).size(12.dp),
                        )
                    }
                }
                // A blank line while loading keeps the row the same height, so nothing below it moves.
                if (!tv) Text(c?.name ?: " ", color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                else if (!large && c != null) OnNowCaption(c)
            }
        }
        if (strip != null) item(key = "all") {
            Focusable(
                onClick = { if (tv) nav.topLevel(Routes.LiveTv) else nav.browseChannels() },
                modifier = Modifier.width(width).height(height),
            ) { focused ->
                Box(Modifier.fillMaxSize().background(if (focused) C.Focus else C.Surface2), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Tv, null, tint = if (focused) C.Bg else C.Fg, modifier = Modifier.size(22.dp))
                        Text("All channels", color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    } }
    // The listings are fetched and matched for the strip only on a TV, where they are shown.
    if (tv) WithGuide(strip?.channels.orEmpty(), row) else row()
}

private val LARGE_WIDTH = 320.dp
private val LARGE_HEIGHT = 115.dp

@Composable
private fun until(channel: Channel): String? {
    val now = LocalOnAir.current(channel).now ?: return null
    return "till " + android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(now.stop))
}

/** The channel you are on: its logo, the programme, and how far through it is. */
@Composable
private fun OnNowCard(channel: Channel, favourite: Boolean) {
    val onAir = LocalOnAir.current(channel)
    val now = onAir.now
    Row(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(C.Surface3, C.Surface2))).padding(13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        DarkLogo(channel, Modifier.width(110.dp).fillMaxHeight(), 12.dp, C.Bg)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(channel.name, color = C.Accent, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (favourite) Icon(Icons.Star, "Favourite", tint = C.Gold, modifier = Modifier.size(12.dp))
            }
            Text(now?.title ?: "Live", color = C.Fg, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(until(channel) ?: "Press OK to watch", color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(3.dp).background(C.Fg.copy(alpha = 0.18f))) {
                if (now != null) Box(Modifier.fillMaxWidth(onAir.progress.coerceIn(0f, 1f)).height(3.dp).background(C.Accent))
            }
        }
    }
}

/** Under a small tile: what is on, and until when. */
@Composable
private fun OnNowCaption(channel: Channel) {
    val now = LocalOnAir.current(channel).now
    Text(now?.title ?: channel.name, color = C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
    Text(until(channel) ?: "Live", color = C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
}

/**
 * A logo straight on the dark page. One drawn mostly in black would vanish there,
 * so that one gets the grey plate the other screens use.
 */
@Composable
private fun DarkLogo(channel: Channel, modifier: Modifier, padding: Dp, plate: Color = Color.Transparent) {
    var loaded by remember(channel.logo) { mutableStateOf(false) }
    var black by remember(channel.logo) { mutableStateOf(false) }
    Box(modifier.background(if (black) Color(0xFF8B867D) else plate, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        if (!loaded) Text(channel.name.take(2).uppercase(), color = C.Muted, style = MaterialTheme.typography.titleLarge)
        if (channel.logo != null) AsyncImage(
            // The pixels are read below, which a hardware bitmap does not allow.
            model = ImageRequest.Builder(LocalContext.current).data(channel.logo).allowHardware(false).build(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            onSuccess = { black = mostlyBlack(it.result.drawable); loaded = true },
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

private fun mostlyBlack(logo: Drawable): Boolean {
    val small = logo.toBitmap(32, 32)
    val pixels = IntArray(32 * 32).also { small.getPixels(it, 0, 32, 0, 0, 32, 32) }
    val inked = pixels.filter { android.graphics.Color.alpha(it) > 128 }
    return inked.isNotEmpty() && inked.count { Color(it).luminance() < 0.08f } > inked.size * 0.6f
}

/** The top panel on a TV while a channel is selected. */
@Composable
fun ChannelHero(channel: Channel, modifier: Modifier = Modifier) {
    val d = LocalDimens.current
    // Under the top bar there is less height: a smaller logo, low down, and no heading over the name.
    val top = d.tv && navOnTop()
    Box(modifier) {
        val logo = if (top) Modifier.align(Alignment.BottomEnd).padding(end = d.pad, bottom = 14.dp).width(200.dp).height(120.dp)
        else Modifier.align(Alignment.CenterEnd).padding(end = d.pad).width(260.dp).height(156.dp)
        ChannelLogo(channel, logo, 22.dp)
        Column(Modifier.fillMaxHeight().fillMaxWidth(0.6f).padding(start = d.pad, top = 20.dp, bottom = 14.dp), verticalArrangement = Arrangement.Bottom) {
            if (!top) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                Box(Modifier.size(8.dp).background(C.Danger, RoundedCornerShape(50)))
                app.filmy.ui.Eyebrow("Live TV")
            }
            Text(channel.name, color = C.Fg, style = MaterialTheme.typography.displayMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(channel.languages.joinToString(", ").ifEmpty { null }, channel.groups.joinToString(", "), channel.quality.ifEmpty { null }).joinToString("  ·  "),
                color = C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp),
            )
            // What's on, from the guide; without listings, just how to start watching.
            Text(
                listing(channel) ?: "Press OK to watch.",
                color = C.Fg.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
