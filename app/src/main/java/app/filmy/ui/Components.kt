package app.filmy.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.filmy.data.Movie
import app.filmy.data.PersonRef
import app.filmy.data.isSeries
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------------------------
// Focus
// ---------------------------------------------------------------------------------------------

/**
 * Anything you can select with a remote or a finger. On a TV it grows and gets a bright ring when focused;
 * on a phone it is a plain tap target.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape? = null,
    focusScale: Float = 1.06f,
    ring: Boolean = true,
    enabled: Boolean = true,
    onFocusChange: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val tv = LocalIsTv.current
    val outline = shape ?: RoundedCornerShape(if (tv) 12.dp else 8.dp)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused && tv) focusScale else 1f, tween(140), label = "focusScale")
    if (onFocusChange != null) LaunchedEffect(focused) { onFocusChange(focused) }
    Box(
        modifier
            .zIndex(if (focused) 2f else 0f)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        propagateMinConstraints = true,
    ) {
        // The growth is drawn on an inner layer. Scaling the focused node itself changes the bounds that
        // lists scroll to, which made rows creep a few pixels as you moved between posters.
        Box(
            Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .then(
                    when {
                        !focused || !ring -> Modifier
                        tv -> Modifier.focusRing(outline)
                        else -> Modifier.border(3.dp, C.Fg, outline)
                    },
                )
                .clip(outline),
        ) { content(focused) }
    }
}

/** The TV focus ring: in the profile's colour, standing a little off whatever it surrounds. */
private fun Modifier.focusRing(shape: Shape): Modifier = drawWithContent {
    drawContent()
    val width = 2.5.dp.toPx()
    val out = 3.dp.toPx() + width / 2
    val ring = shape.createOutline(Size(size.width + out * 2, size.height + out * 2), layoutDirection, this)
    translate(-out, -out) { drawOutline(ring, C.Accent, style = Stroke(width)) }
}

/**
 * Fades a control without clipping it. `Modifier.alpha` cuts to the element's rectangle, which turns the
 * focus ring (drawn outside it) and the grown round button into a square.
 */
fun Modifier.dim(alpha: Float): Modifier = if (alpha >= 1f) this else graphicsLayer {
    this.alpha = alpha
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** Requests focus for this element once it is on screen (used for the first control of a screen or dialog). */
fun Modifier.autoFocus(enabled: Boolean = true): Modifier = composed {
    val requester = remember { FocusRequester() }
    if (enabled) {
        LaunchedEffect(Unit) {
            delay(120)
            try {
                requester.requestFocus()
            } catch (_: Exception) {
            }
        }
    }
    focusRequester(requester)
}

// ---------------------------------------------------------------------------------------------
// Buttons, chips, tags
// ---------------------------------------------------------------------------------------------

@Composable
fun FButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
) {
    val tv = LocalIsTv.current
    Focusable(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        onFocusChange = onFocusChange,
        modifier = modifier.dim(if (enabled) 1f else 0.4f),
        shape = RoundedCornerShape(if (tv) 50 else 18),
        focusScale = 1.05f,
        ring = tv,
    ) { focused ->
        val bg = when {
            focused -> C.Focus
            primary -> C.Accent
            tv -> C.Fg.copy(alpha = 0.12f)
            else -> C.Surface3
        }
        val fg = if (focused || primary) C.Bg else C.Fg
        Row(
            Modifier.background(bg).padding(horizontal = if (tv) 18.dp else 16.dp, vertical = if (tv) 10.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
            Text(text, color = fg, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
fun IconBtn(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    onFocusChange: ((Boolean) -> Unit)? = null,
) {
    val idle = if (LocalIsTv.current) C.Fg.copy(alpha = 0.12f) else C.Surface3
    Focusable(onClick = onClick, modifier = modifier.size(size), shape = CircleShape, focusScale = 1.1f, ring = LocalIsTv.current, onFocusChange = onFocusChange) { focused ->
        Box(
            Modifier.fillMaxSize().background(if (focused) C.Focus else if (active) C.Accent else idle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, description, tint = if (focused || active) C.Bg else C.Fg, modifier = Modifier.size(size * 0.5f))
        }
    }
}

@Composable
fun Chip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    icon: ImageVector? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
) {
    Focusable(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(50), focusScale = 1.05f, ring = LocalIsTv.current, onFocusChange = onFocusChange) { focused ->
        val bg = when {
            focused -> C.Focus
            selected -> C.Accent
            else -> C.Surface2
        }
        val fg = if (focused || selected) C.Bg else C.Fg
        Row(
            Modifier.background(bg).padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp))
            Text(text, color = fg, style = androidx.compose.material3.MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}

@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = C.Muted) {
    Text(
        text.uppercase(),
        modifier = modifier.border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        color = color,
        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
    )
}

@Composable
fun RatingChip(rating: Double, modifier: Modifier = Modifier) {
    if (rating <= 0) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(Icons.Star, null, tint = C.Gold, modifier = Modifier.size(14.dp))
        Text(String.format("%.1f", rating), color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
    }
}

// ---------------------------------------------------------------------------------------------
// Text helpers
// ---------------------------------------------------------------------------------------------

@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = C.Accent) {
    Text(if (LocalIsTv.current) text else text.uppercase(), modifier, color = color, style = androidx.compose.material3.MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun ScreenTitle(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
        if (subtitle != null) Text(subtitle, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
    }
}

// ---------------------------------------------------------------------------------------------
// States
// ---------------------------------------------------------------------------------------------

@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = C.Accent, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
    }
}

@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Something went wrong", color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
            Text(message, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onRetry != null) FButton("Try again", onRetry, icon = Icons.Refresh, primary = true, modifier = Modifier.autoFocus())
                action?.invoke()
            }
        }
    }
}

@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
            Text(text, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
            action?.invoke()
        }
    }
}

@Composable
fun Shimmer(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(8.dp)) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val a by t.animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(modifier.clip(shape).background(C.Surface2.copy(alpha = a)))
}

// ---------------------------------------------------------------------------------------------
// Posters and cards
// ---------------------------------------------------------------------------------------------

@Composable
fun PosterImage(url: String?, title: String, modifier: Modifier = Modifier) {
    Box(modifier.background(C.Surface2), contentAlignment = Alignment.Center) {
        if (url == null) {
            Text(
                title,
                color = C.Muted,
                style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(10.dp),
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            AsyncImage(model = url, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
fun PosterCard(
    movie: Movie,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = LocalDimens.current.posterW,
    onLongClick: (() -> Unit)? = null,
    onFocus: ((Movie) -> Unit)? = null,
    caption: String? = null,
    progress: Float? = null,
    seen: Boolean = false,
    saved: Boolean = false,
    showTitle: Boolean = true,
    /** Its place in a playlist. */
    number: Int? = null,
) {
    Column(Modifier.width(width)) {
        Focusable(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier.fillMaxWidth().height(width * 1.5f),
            onFocusChange = if (onFocus != null) { f -> if (f) onFocus(movie) } else null,
        ) {
            PosterImage(movie.poster, movie.title, Modifier.fillMaxSize())
            // Bottom scrim so badges stay readable on bright posters.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(40.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
            if (movie.rating > 0 && progress == null) RatingChip(movie.rating, Modifier.align(Alignment.BottomStart).padding(6.dp))
            if (movie.isSeries) Text("SERIES", Modifier.align(Alignment.TopStart).padding(6.dp).background(C.Bg.copy(alpha = 0.8f), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 2.dp), color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            if (number != null) Text("$number", Modifier.align(Alignment.TopStart).padding(6.dp).background(C.Bg.copy(alpha = 0.8f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp), color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            if (seen) Icon(Icons.Check, "Seen", tint = C.Bg, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).background(C.Good, CircleShape).padding(2.dp))
            else if (saved) Icon(Icons.Bookmark, "Saved", tint = C.Gold, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp))
            if (progress != null) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF))) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(C.Accent))
                }
            }
        }
        if (showTitle) {
            Text(movie.title, color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = LocalDimens.current.captionGap))
            // Always two lines: a missing year used to make the row shorter and everything under it jump.
            Text(caption ?: movie.year.ifEmpty { " " }, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun PersonCard(person: PersonRef, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 84.dp) {
    if (LocalIsTv.current) {
        PersonPill(person, onClick, modifier)
        return
    }
    Column(modifier.width(size + 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Focusable(onClick = onClick, shape = CircleShape, modifier = Modifier.size(size), focusScale = 1.08f) {
            PosterImage(person.photo, person.name.take(1), Modifier.fillMaxSize())
        }
        Text(person.name, color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.titleSmall, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        if (person.role.isNotEmpty()) Text(person.role, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

/** A cast member on a TV: face beside name, in one rounded card. */
@Composable
private fun PersonPill(person: PersonRef, onClick: () -> Unit, modifier: Modifier) {
    Focusable(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(50), focusScale = 1.05f) { focused ->
        Row(
            Modifier.background(if (focused) C.Focus else C.Surface2).padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PosterImage(person.photo, person.name.take(1), Modifier.size(52.dp).clip(CircleShape))
            Column(Modifier.widthIn(max = 160.dp)) {
                Text(person.name, color = if (focused) C.Bg else C.Fg, style = androidx.compose.material3.MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (person.role.isNotEmpty()) Text(person.role, color = if (focused) C.Bg else C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Rows
// ---------------------------------------------------------------------------------------------

/**
 * Widens a scrolling line by [room] on each side without moving what is in it. Scrolling containers cut
 * off at their edges, so give the line the same [room] as content padding and a focused button can grow.
 */
fun Modifier.bleed(room: Dp): Modifier = layout { measurable, constraints ->
    val extra = room.roundToPx() * 2
    val wide = if (constraints.hasBoundedWidth) constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra) else constraints
    val placeable = measurable.measure(wide)
    layout((placeable.width - extra).coerceAtLeast(0), placeable.height) { placeable.place(-extra / 2, 0) }
}

/** Scrolls a row like a TV app: only as far as needed, keeping a little room so the next card peeks in. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rowBringIntoViewSpec(startMargin: Dp, endMargin: Dp): BringIntoViewSpec {
    val density = LocalDensity.current
    val start = with(density) { startMargin.toPx() }
    val end = with(density) { endMargin.toPx() }
    return remember(start, end) {
        object : BringIntoViewSpec {
            override val scrollAnimationSpec = tween<Float>(90, easing = androidx.compose.animation.core.LinearEasing)
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val leading = offset - start
                val trailing = offset + size + end - containerSize
                return when {
                    leading < 0f -> leading
                    trailing > 0f -> minOf(trailing, leading)
                    else -> 0f
                }
            }
        }
    }
}

/** A titled, horizontally scrolling row. [content] adds the items. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun ContentRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: (@Composable () -> Unit)? = null,
    itemHeight: Dp? = null,
    state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    startRoom: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    val d = LocalDimens.current
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(d.rowHeader).padding(horizontal = d.pad), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = C.Dim, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            actions?.invoke()
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides rowBringIntoViewSpec(d.pad + startRoom, 72.dp)) {
            LazyRow(
                state = state,
                modifier = Modifier.fillMaxWidth().then(if (itemHeight != null) Modifier.height(itemHeight) else Modifier).focusRestorer(),
                contentPadding = PaddingValues(horizontal = d.pad, vertical = d.rowPad),
                horizontalArrangement = Arrangement.spacedBy(d.gap),
                content = content,
            )
        }
    }
}

/** The standard row of film posters. */
@Composable
fun MovieRow(
    title: String,
    movies: List<Movie>,
    onOpen: (Movie) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    loading: Boolean = false,
    onFocusMovie: ((Movie) -> Unit)? = null,
    onLongPress: ((Movie) -> Unit)? = null,
    caption: ((Movie) -> String?)? = null,
    progress: ((Movie) -> Float?)? = null,
    seenIds: Set<Int> = emptySet(),
    savedIds: Set<Int> = emptySet(),
    ranked: Boolean = false,
    /** Wide backdrop cards instead of posters (Continue watching). */
    wide: Boolean = false,
    actions: (@Composable () -> Unit)? = null,
    itemModifier: (Int, Movie) -> Modifier = { _, _ -> Modifier },
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    /** An extra tile after the posters ("All series"). */
    trailing: (@Composable () -> Unit)? = null,
) {
    val d = LocalDimens.current
    ContentRow(title, modifier, subtitle, actions, state = listState, startRoom = if (ranked) d.rankW else 0.dp) {
        if (loading && movies.isEmpty()) {
            items(8) { CardPlaceholder(if (wide) d.wideW else d.posterW, if (wide) d.wideH else d.posterH, captions = !wide) }
        } else {
            itemsIndexed(movies, key = { _, m -> m.id }) { i, m ->
                val card: @Composable () -> Unit = {
                    if (wide) WideCard(
                        movie = m,
                        modifier = itemModifier(i, m),
                        onClick = { onOpen(m) },
                        onLongClick = onLongPress?.let { f -> { f(m) } },
                        onFocus = onFocusMovie,
                        caption = caption?.invoke(m),
                        progress = progress?.invoke(m),
                    ) else PosterCard(
                        movie = m,
                        modifier = itemModifier(i, m),
                        onClick = { onOpen(m) },
                        onLongClick = onLongPress?.let { f -> { f(m) } },
                        onFocus = onFocusMovie,
                        caption = caption?.invoke(m),
                        progress = progress?.invoke(m),
                        seen = m.id in seenIds,
                        saved = m.id in savedIds,
                    )
                }
                if (ranked) Ranked(i + 1) { card() } else card()
            }
            if (trailing != null) item(key = "trailing") { trailing() }
        }
    }
}

/** A loading card the same height as the real one, so nothing moves when the films arrive. */
@Composable
private fun CardPlaceholder(width: Dp, height: Dp, captions: Boolean) {
    Column(Modifier.width(width)) {
        Shimmer(Modifier.fillMaxWidth().height(height))
        if (captions) {
            Text(" ", style = androidx.compose.material3.MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = LocalDimens.current.captionGap))
            Text(" ", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
    }
}

/** A large chart numeral tucked behind the left edge of the poster. */
@Composable
private fun Ranked(rank: Int, card: @Composable () -> Unit) {
    val d = LocalDimens.current
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.width(d.rankW).height(d.posterH), contentAlignment = Alignment.BottomEnd) {
            Text(
                "$rank",
                modifier = Modifier.wrapContentSize(Alignment.BottomEnd, unbounded = true).padding(end = 2.dp),
                color = if (d.tv) C.Accent else C.Muted,
                style = if (d.tv) TextStyle(drawStyle = Stroke(with(LocalDensity.current) { 2.dp.toPx() })) else TextStyle.Default,
                fontFamily = Serif,
                fontWeight = FontWeight.ExtraBold,
                fontSize = if (rank >= 10) (d.rankW.value * 0.95f).sp else (d.rankW.value * 1.5f).sp,
                maxLines = 1,
                softWrap = false,
            )
        }
        card()
    }
}

/** A landscape card with the title on the picture and how far you've got. */
@Composable
private fun WideCard(
    movie: Movie,
    onClick: () -> Unit,
    modifier: Modifier,
    onLongClick: (() -> Unit)?,
    onFocus: ((Movie) -> Unit)?,
    caption: String?,
    progress: Float?,
) {
    val d = LocalDimens.current
    Focusable(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.width(d.wideW).height(d.wideH),
        onFocusChange = if (onFocus != null) { f -> if (f) onFocus(movie) } else null,
    ) {
        PosterImage(movie.backdrop?.replace("/w1280/", "/w780/") ?: movie.posterLarge ?: movie.poster, movie.title, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xF2000000))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
            Text(movie.title, color = C.Fg, style = androidx.compose.material3.MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (caption != null) Text(caption, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (progress != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(C.Accent))
        }
    }
}
