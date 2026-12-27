package app.filmy.ui.screens

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.filmy.ui.C
import app.filmy.ui.FButton
import app.filmy.ui.IconBtn
import app.filmy.ui.Icons
import app.filmy.ui.Idle
import app.filmy.ui.SleepTimer
import app.filmy.ui.dim
import app.filmy.ui.LocalIsTv
import java.util.Date
import kotlin.math.abs
import kotlinx.coroutines.delay

// The controls every player shares. On a TV remote:
//   OK            pause (films) or open the controls (live TV)
//   Left / Right  pick a spot to skip to, holding to go faster; OK jumps there, Back stays put
//   Up / Down     open the controls, on the seek bar / on the buttons
//   Back          close the controls, then leave the player

/** How long the controls stay up after the last key press. */
private const val HIDE_AFTER_MS = 5_000L
private const val NEXT_COUNTDOWN_S = 10


/** What the controls need to know about, and can ask of, whatever is playing. Times are in milliseconds. */
class Transport(
    val position: Long,
    val duration: Long,
    val buffered: Long,
    val playing: Boolean,
    val buffering: Boolean,
    val ended: Boolean,
    val seekable: Boolean,
    val live: Boolean,
    /** How far a live stream is behind the broadcast. */
    val behindLive: Long = 0,
    val toggle: () -> Unit,
    val setPlaying: (Boolean) -> Unit,
    val seekTo: (Long) -> Unit,
    /** Playback speed, for working out when it ends. */
    val speed: Float = 1f,
)

/** Where a button sits on a TV. On a phone the buttons are simply in the order given. */
enum class Slot { Left, Centre, Right }

class PlayerButton(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    /** Dimmed, but still focusable: a button that vanished or lost focus would strand the remote. */
    val enabled: Boolean = true,
    val active: Boolean = false,
    /** Drawn at the right-hand end of the row, away from the playback buttons. */
    val option: Boolean = false,
    /** The play / pause button: bigger, and where the focus starts. */
    val main: Boolean = false,
    /** TV: left and right buttons carry their name; the centre ones are round icons. */
    val slot: Slot = Slot.Centre,
    /** TV: pressing it opens this above the button, instead of calling [onClick]. */
    val panel: (() -> PanelPage)? = null,
    /** TV: a left or right button shown as its icon alone. */
    val iconOnly: Boolean = false,
)

class UpNext(val label: String, val onPlay: () -> Unit)

private enum class Zone { Seek, Buttons }

private const val DETAILS = "Details"

/** Lets the owner of the player open the controls (a finished episode, a channel that failed). */
class ChromeState {
    var visible by mutableStateOf(false)
        private set
    internal var tick by mutableIntStateOf(0)
    internal var focusTick by mutableIntStateOf(0)
    internal var wantSeek = false
    /** The Details panel is up, so the picture sits beside it (see [besideDetails]). */
    var detailsOpen by mutableStateOf(false)
        internal set

    internal fun open(seek: Boolean = false) {
        wantSeek = seek
        visible = true
        tick++
        focusTick++
    }

    fun show() = open()
    fun hide() { visible = false }

    /** Keep the controls up: something was just done. */
    fun poke() { tick++ }
}

@Composable
fun PlayerChrome(
    transport: Transport,
    title: String,
    subtitle: String,
    buttons: List<PlayerButton>,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    state: ChromeState = remember { ChromeState() },
    /** False hands the remote to something else on screen (an error message, a channel list). */
    enabled: Boolean = true,
    /** A dialog is open over the player, so the controls mustn't time out underneath it. */
    holdOpen: Boolean = false,
    pauseOnOk: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    /** Shown while the controls are hidden. */
    banner: (@Composable () -> Unit)? = null,
    upNext: UpNext? = null,
    /** CH + / - and the next / previous keys. Without it they skip. */
    onChannel: ((Int) -> Unit)? = null,
    /** A film or episode: adds the Details button and its panel. */
    details: PlayerInfo? = null,
    /** Something is being fetched before the player itself starts buffering: same spinner. */
    waiting: Boolean = false,
    /** What is going on, shown bottom right, above the controls when they are up. */
    status: (@Composable () -> Unit)? = null,
) {
    val tv = LocalIsTv.current
    val root = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val seekFocus = remember { FocusRequester() }
    var zone by remember { mutableStateOf(Zone.Buttons) }
    var hasFocus by remember { mutableStateOf(false) }
    // Whether the focus is on the seek bar or a button.
    var inControls by remember { mutableStateOf(false) }
    var button by remember { mutableIntStateOf(-1) }
    var okDown by remember { mutableStateOf(false) }
    var backDown by remember { mutableStateOf(false) }
    // The spot picked on the seek bar; the player isn't asked until OK (or, by touch, the taps stop).
    var scrub by remember { mutableStateOf<Long?>(null) }
    var taps by remember { mutableIntStateOf(0) }
    var nextCancelled by remember { mutableStateOf(false) }
    // TV: the button whose panel is open, and the rows opened inside it.
    var panelOf by remember { mutableStateOf<String?>(null) }
    var panelPath by remember { mutableStateOf(listOf<String>()) }
    var panelClosed by remember { mutableIntStateOf(0) }
    val opener = remember { FocusRequester() }
    var openerLabel by remember { mutableStateOf<String?>(null) }
    val detailsOpen = state.detailsOpen
    // The panel has just closed, so the focus goes back to its button.
    var backToDetails by remember { mutableStateOf(false) }

    val current by rememberUpdatedState(transport)
    // The sleep timer set to this episode's end: no moving on to the next one, then or afterwards.
    val lastOne = Idle.sleepTimer == SleepTimer.EndOfEpisode
    LaunchedEffect(transport.ended, lastOne) { if (transport.ended && lastOne) nextCancelled = true }
    val nextShowing = upNext != null && transport.ended && !nextCancelled && !lastOne
    val shown = state.visible && enabled && !nextShowing && !detailsOpen

    fun tryFocus(to: FocusRequester): Boolean = try {
        to.requestFocus()
        true
    } catch (_: Exception) {
        false
    }

    fun closePanel() {
        panelOf = null
        panelClosed++
        state.poke()
    }

    fun openDetails() {
        scrub = null
        panelOf = null
        openerLabel = DETAILS
        state.detailsOpen = true
        state.hide()
    }

    fun closeDetails() {
        state.detailsOpen = false
        backToDetails = true
        state.show()
    }

    // The shortcuts share the left of a TV's row with the playback buttons' room: with two there already, this one is only its icon.
    val compact = tv && buttons.count { it.slot == Slot.Left && !it.iconOnly } >= 2
    val all = if (details == null) buttons else buttons + PlayerButton(
        Icons.Info, DETAILS, ::openDetails, option = true, slot = Slot.Left, iconOnly = compact,
    )

    // The film can end or fail behind the panel; what follows needs the screen.
    LaunchedEffect(nextShowing, enabled) { if (nextShowing || !enabled) state.detailsOpen = false }

    fun commit() {
        scrub?.let { current.seekTo(it) }
        scrub = null
    }

    fun skip(ms: Long) {
        if (!current.seekable || current.duration <= 0) return
        scrub = ((scrub ?: current.position) + ms).coerceIn(0, current.duration)
        state.poke()
    }

    LaunchedEffect(taps) {
        if (taps > 0) {
            delay(500)
            commit()
        }
    }
    // Controls gone without an OK: forget the picked spot.
    LaunchedEffect(shown) {
        if (!shown) {
            scrub = null
            panelOf = null
        }
    }
    // Back on the button that opened the panel.
    LaunchedEffect(panelClosed) {
        if (panelClosed == 0) return@LaunchedEffect
        delay(50)
        if (shown) tryFocus(opener)
    }
    LaunchedEffect(transport.ended) { if (!transport.ended) nextCancelled = false }
    LaunchedEffect(state.visible, state.tick, transport.playing, holdOpen, scrub, panelOf) {
        // A picked spot that is never confirmed times out too, even while paused.
        if (state.visible && (transport.playing || scrub != null) && !holdOpen && panelOf == null) {
            delay(HIDE_AFTER_MS)
            state.hide()
        }
    }
    // Put the focus where it belongs whenever the controls open or close.
    LaunchedEffect(shown, state.focusTick, enabled, nextShowing) {
        // An open panel keeps the focus.
        if (!enabled || nextShowing || detailsOpen || (shown && panelOf != null)) return@LaunchedEffect
        if (!shown) {
            tryFocus(root)
            return@LaunchedEffect
        }
        val target = if (backToDetails) opener else if (state.wantSeek) seekFocus else playFocus
        val fallback = if (backToDetails) opener else playFocus
        // The controls may take a few frames to appear (longer on a slow TV), so keep asking until they have it.
        for (attempt in 1..15) {
            delay(50)
            // The wanted item may not exist (a stream you can't seek): settle for play / pause.
            tryFocus(if (attempt > 5) fallback else target)
            delay(10)
            // Not on the first success: as the controls reappear, focus can jump back to the last button used.
            if (inControls && attempt >= 5) break
        }
        backToDetails = false
    }
    // If whatever had the focus disappeared, take it back so the remote keeps working.
    LaunchedEffect(hasFocus, enabled, nextShowing) {
        if (!hasFocus && enabled && !nextShowing && !detailsOpen && panelOf == null) {
            delay(250)
            tryFocus(if (state.visible) playFocus else root)
        }
    }

    fun back() {
        when {
            state.detailsOpen -> closeDetails()
            nextShowing -> nextCancelled = true
            shown && panelOf != null -> if (panelPath.isEmpty()) closePanel() else panelPath = panelPath.dropLast(1)
            shown -> state.hide()
            else -> onExit()
        }
    }
    // For the back gesture and the on-screen button's path; a remote's Back key is taken in onKey.
    BackHandler { back() }

    fun onKey(ev: KeyEvent): Boolean {
        // Left alone, Compose spends the first Back on moving focus off the focused button, which
        // leaves the controls up (for good, while paused). So take the key before it gets there.
        if (ev.key == Key.Back && (shown || nextShowing || detailsOpen)) {
            if (ev.type == KeyEventType.KeyDown) {
                if (ev.nativeKeyEvent.repeatCount == 0) backDown = true
            } else if (backDown) {
                backDown = false
                back()
            }
            return true
        }
        // In the Details panel the arrows and OK are its own; the playback keys still work the film.
        if (state.detailsOpen) {
            val press = ev.type == KeyEventType.KeyDown
            val first = press && ev.nativeKeyEvent.repeatCount == 0
            when (ev.key) {
                Key.MediaPlayPause -> if (first) current.toggle()
                Key.MediaPlay -> if (first) current.setPlaying(true)
                Key.MediaPause -> if (first) current.setPlaying(false)
                Key.MediaFastForward -> if (press) { skip(10_000); taps++ }
                Key.MediaRewind -> if (press) { skip(-10_000); taps++ }
                else -> return false
            }
            return true
        }
        if (!enabled || nextShowing) return false
        val down = ev.type == KeyEventType.KeyDown
        val repeat = ev.nativeKeyEvent.repeatCount
        val step = if (repeat > 20) 60_000L else if (repeat > 6) 30_000L else 10_000L
        val ok = ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter || ev.key == Key.Spacebar

        // The remote's own playback buttons work whether or not the controls are up.
        when (ev.key) {
            Key.MediaPlayPause -> { if (down && repeat == 0) { current.toggle(); state.show() }; return true }
            Key.MediaPlay -> { if (down) { current.setPlaying(true); state.show() }; return true }
            Key.MediaPause -> { if (down) { current.setPlaying(false); state.show() }; return true }
            Key.MediaFastForward -> { if (down) { if (!state.visible) state.open(seek = true); skip(step) }; return true }
            Key.MediaRewind -> { if (down) { if (!state.visible) state.open(seek = true); skip(-step) }; return true }
            Key.ChannelUp, Key.MediaNext -> {
                if (down) { if (onChannel != null) onChannel(1) else { if (!state.visible) state.open(seek = true); skip(30_000) } }
                return true
            }
            Key.ChannelDown, Key.MediaPrevious -> {
                if (down) { if (onChannel != null) onChannel(-1) else { if (!state.visible) state.open(seek = true); skip(-30_000) } }
                return true
            }
        }

        // In the panel the arrows and OK are its own.
        if (shown && panelOf != null) return false

        if (!state.visible) {
            when {
                // Acting on release means the same press can't also click the button that appears.
                ok -> {
                    if (down) {
                        if (repeat == 0) okDown = true
                    } else if (okDown) {
                        okDown = false
                        if (pauseOnOk) current.toggle()
                        state.show()
                    }
                }
                ev.key == Key.DirectionLeft || ev.key == Key.DirectionRight -> if (down) {
                    if (current.seekable) {
                        zone = Zone.Seek
                        state.open(seek = true)
                        skip(if (ev.key == Key.DirectionLeft) -step else step)
                    } else state.show()
                }
                // Up goes straight to the seek bar; on a stream you can't seek, to the buttons.
                ev.key == Key.DirectionUp -> if (down) {
                    zone = if (current.seekable) Zone.Seek else Zone.Buttons
                    state.open(seek = current.seekable)
                }
                ev.key == Key.DirectionDown -> if (down) { zone = Zone.Buttons; state.show() }
                else -> return false
            }
            return true
        }

        if (down) state.poke()
        // Never leave an arrow press with nothing to move from.
        val arrow = ev.key == Key.DirectionUp || ev.key == Key.DirectionDown || ev.key == Key.DirectionLeft || ev.key == Key.DirectionRight
        if (arrow && !inControls) {
            if (down) tryFocus(playFocus)
            return true
        }
        when (ev.key) {
            Key.DirectionUp -> {
                if (down) {
                    scrub = null
                    if (zone == Zone.Buttons && current.seekable) tryFocus(seekFocus)
                }
                return true
            }
            Key.DirectionDown -> {
                if (down) {
                    scrub = null
                    if (zone == Zone.Seek) tryFocus(playFocus)
                }
                return true
            }
            Key.DirectionLeft, Key.DirectionRight -> {
                val left = ev.key == Key.DirectionLeft
                if (zone == Zone.Seek) {
                    if (down) skip(if (left) -step else step)
                    return true
                }
                // Stop at the ends of the button row instead of jumping somewhere else.
                return zone == Zone.Buttons && button == (if (left) 0 else all.lastIndex)
            }
        }
        if (ok && (zone == Zone.Seek || scrub != null)) {
            if (down && repeat == 0) okDown = true
            else if (!down && okDown) {
                okDown = false
                if (scrub != null) {
                    commit()
                    current.setPlaying(true)
                    state.hide()
                } else current.toggle()
            }
            return true
        }
        return false
    }

    Box(
        modifier
            .fillMaxSize()
            .onFocusChanged { hasFocus = it.hasFocus }
            .onPreviewKeyEvent(::onKey)
            .focusRequester(root)
            .focusable(),
    ) {
        // Touch: tap for the controls, double tap a side to skip, swipe up or down to change channel.
        Box(
            Modifier.fillMaxSize()
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onTap = { if (state.visible) state.hide() else state.show() },
                        onDoubleTap = { at ->
                            if (current.seekable) {
                                state.show()
                                skip(if (at.x < size.width / 2) -10_000 else 10_000)
                                taps++
                            }
                        },
                    )
                }
                .then(
                    if (onChannel == null) Modifier else Modifier.pointerInput(onChannel) {
                        var moved = 0f
                        detectVerticalDragGestures(
                            onDragStart = { moved = 0f },
                            onDragEnd = { if (abs(moved) > 60.dp.toPx()) onChannel(if (moved < 0) 1 else -1) },
                        ) { _, by -> moved += by }
                    },
                ),
        )

        if ((transport.buffering || waiting) && enabled && !detailsOpen) CircularProgressIndicator(
            color = C.Accent, strokeWidth = 3.dp, modifier = Modifier.align(Alignment.Center).size(48.dp),
        )

        if (!shown && !nextShowing && !detailsOpen && enabled && banner != null) Box(Modifier.align(Alignment.BottomStart)) { banner() }

        AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(if (tv) 150.dp else 130.dp).background(Brush.verticalGradient(0f to Color(0xE6000000), 1f to Color.Transparent)))
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (tv) 260.dp else 210.dp)
                        .background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color(0xCC000000), 1f to Color(0xF2000000))),
                )
                Row(
                    Modifier.padding(horizontal = if (tv) 40.dp else 20.dp, vertical = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (!tv) IconBtn(Icons.Back, "Back", onExit, size = 40.dp)
                    leading?.invoke()
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, color = C.Fg, style = if (tv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(subtitle, color = C.Muted, style = if (tv) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        AnimatedVisibility(
            shown,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 },
        ) {
            Column(Modifier.fillMaxWidth().onFocusChanged { inControls = it.hasFocus }.padding(bottom = if (tv) 20.dp else 12.dp)) {
                Column(Modifier.padding(horizontal = if (tv) 40.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SeekBar(
                        transport = transport,
                        target = scrub,
                        modifier = Modifier.focusRequester(seekFocus),
                        onFocus = { zone = Zone.Seek },
                        onDrag = { scrub = it; state.poke() },
                        onDragEnd = ::commit,
                    )
                    val press: (PlayerButton) -> Unit = { b ->
                        scrub = null
                        state.poke()
                        if (tv && b.panel != null) {
                            openerLabel = b.label
                            panelPath = emptyList()
                            panelOf = b.label
                        } else b.onClick()
                    }
                    if (tv) {
                        // In the order they appear, so the ends of the row are known.
                        val ordered = all.sortedBy { it.slot }
                        Box(Modifier.fillMaxWidth().height(58.dp).onFocusChanged { if (it.hasFocus) zone = Zone.Buttons }) {
                            Slot.entries.forEach { slot ->
                                Row(
                                    Modifier.align(
                                        when (slot) {
                                            Slot.Left -> Alignment.CenterStart
                                            Slot.Centre -> Alignment.Center
                                            Slot.Right -> Alignment.CenterEnd
                                        },
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(
                                        if (slot != Slot.Centre) 11.dp else if (ordered.count { it.slot == Slot.Centre } > 3) 12.dp else 18.dp,
                                    ),
                                ) {
                                    ordered.forEachIndexed { i, b ->
                                        if (b.slot != slot) return@forEachIndexed
                                        val own = when {
                                            b.main -> Modifier.focusRequester(playFocus)
                                            b.label == openerLabel -> Modifier.focusRequester(opener)
                                            else -> Modifier
                                        }
                                        if (slot == Slot.Centre) {
                                            IconBtn(
                                                b.icon, b.label, { press(b) },
                                                modifier = own.dim(if (b.enabled) 1f else 0.35f),
                                                size = if (b.main) 56.dp else 44.dp,
                                                onFocusChange = { if (it) button = i },
                                            )
                                        } else if (b.iconOnly) {
                                            IconBtn(b.icon, b.label, { press(b) }, modifier = own.dim(if (b.enabled) 1f else 0.35f), size = 40.dp, onFocusChange = { if (it) button = i })
                                        } else {
                                            FButton(
                                                b.label, { press(b) },
                                                modifier = own.dim(if (b.enabled) 1f else 0.35f),
                                                icon = b.icon,
                                                onFocusChange = { if (it) button = i },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else Row(
                        Modifier.fillMaxWidth().onFocusChanged { if (it.hasFocus) zone = Zone.Buttons },
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val firstOption = all.indexOfFirst { it.option }
                        all.forEachIndexed { i, b ->
                            if (i == firstOption) Spacer(Modifier.weight(1f))
                            ControlButton(
                                b,
                                modifier = if (b.main) Modifier.focusRequester(playFocus) else Modifier,
                                onFocus = { button = i },
                                onClick = { press(b) },
                            )
                        }
                    }
                }
            }
        }

        // A menu opened from the buttons takes the same corner.
        if (status != null && enabled && !detailsOpen && !nextShowing && panelOf == null) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = if (shown) 156.dp else 32.dp)) { status() }
        }

        val panelRoot = if (tv && shown) buttons.firstOrNull { it.label == panelOf }?.panel else null
        if (panelRoot != null) TvPanel(
            root = panelRoot,
            path = panelPath,
            onOpen = { panelPath = panelPath + it },
            onPicked = { keepOpen ->
                state.poke()
                if (panelPath.isNotEmpty()) panelPath = panelPath.dropLast(1) else if (!keepOpen) closePanel()
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = 118.dp),
        )

        if (detailsOpen && details != null) DetailsFlyout(details, transport, scrub, ::closeDetails)

        if (nextShowing && upNext != null) {
            var left by remember { mutableIntStateOf(NEXT_COUNTDOWN_S) }
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                delay(100)
                tryFocus(focus)
                while (left > 0) {
                    delay(1000)
                    left--
                }
                upNext.onPlay()
            }
            Column(
                Modifier.align(Alignment.BottomEnd).padding(40.dp).background(C.Surface.copy(alpha = 0.95f), RoundedCornerShape(12.dp)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("UP NEXT IN $left", color = C.Accent, style = MaterialTheme.typography.labelMedium)
                Text(upNext.label, color = C.Fg, style = MaterialTheme.typography.titleMedium, modifier = Modifier.widthIn(max = 320.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FButton("Play now", upNext.onPlay, icon = Icons.Play, primary = true, modifier = Modifier.focusRequester(focus))
                    FButton("Cancel", { nextCancelled = true })
                }
            }
        }
    }
}

@Composable
private fun ControlButton(button: PlayerButton, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    val size = if (button.main) 52.dp else 40.dp
    Column(Modifier.width(size), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.height(52.dp), contentAlignment = Alignment.Center) {
            IconBtn(
                button.icon,
                button.label,
                onClick,
                modifier = modifier.dim(if (button.enabled) 1f else 0.35f),
                size = size,
                active = button.active,
                onFocusChange = { if (it) onFocus() },
            )
        }
        Spacer(Modifier.height(17.dp))
    }
}

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = s % 3600 / 60
    val x = s % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, x) else String.format("%d:%02d", m, x)
}

@Composable
private fun SeekBar(
    transport: Transport,
    target: Long?,
    modifier: Modifier,
    onFocus: () -> Unit,
    onDrag: (Long) -> Unit,
    onDragEnd: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val tv = LocalIsTv.current
    val context = LocalContext.current
    val tint = if (focused || tv) C.Accent else C.Fg
    val t by rememberUpdatedState(transport)
    val duration = transport.duration
    val position = target ?: transport.position
    fun fraction(ms: Long) = if (duration > 0 && transport.seekable) (ms.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val atLive = transport.live && target == null && transport.behindLive < 15_000
    val played = if (!transport.seekable && transport.live) 1f else if (atLive) 1f else fraction(position)

    val behind = if (atLive || !transport.seekable) "LIVE" else "-" + clock(if (target != null) duration - position else transport.behindLive)
    if (tv) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (transport.live) {
            Box(Modifier.size(8.dp).background(if (atLive || !transport.seekable) C.Danger else C.Dim, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(behind, color = C.Fg, style = MaterialTheme.typography.labelLarge)
        } else {
            Text(clock(position), color = C.Fg, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.weight(1f))
            if (duration > 0) {
                val left = duration - position
                val ends = DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() + (left / transport.speed).toLong()))
                Text("-" + clock(left), color = C.Fg, style = MaterialTheme.typography.labelLarge)
                Text("  \u00b7  ends at $ends", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (!transport.live && !tv) Text(clock(position), color = C.Fg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(58.dp))
        BoxWithConstraints(
            modifier.weight(1f).height(34.dp)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                }
                .focusable(transport.seekable)
                .pointerInput(Unit) {
                    detectTapGestures { at ->
                        if (t.seekable) { onDrag((t.duration * (at.x / size.width)).toLong().coerceIn(0, t.duration)); onDragEnd() }
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(onDragEnd = { onDragEnd() }) { change, _ ->
                        if (t.seekable) onDrag((t.duration * (change.position.x / size.width)).toLong().coerceIn(0, t.duration))
                    }
                },
        ) {
            val thick = if (focused) 8.dp else 4.dp
            val round = RoundedCornerShape(50)
            Box(Modifier.align(Alignment.CenterStart).fillMaxWidth().height(thick).background(Color(0x40FFFFFF), round))
            Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(fraction(transport.buffered)).height(thick).background(Color(0x55FFFFFF), round))
            Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(played).height(thick).background(tint, round))
            if (transport.seekable) {
                val knob = if (focused) 18.dp else 10.dp
                Box(Modifier.align(Alignment.CenterStart).offset(x = (maxWidth - knob) * played).size(knob).background(tint, CircleShape))
            }
            // Where you'll land, above the knob.
            if (target != null || (focused && !transport.live)) {
                val label = if (transport.live) "-" + clock(duration - position) else clock(position)
                Text(
                    label,
                    color = C.Bg,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    modifier = Modifier.offset(x = (maxWidth - 56.dp) * played, y = (-20).dp).background(C.Fg, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (tv) Unit
        else if (transport.live) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).background(if (atLive || !transport.seekable) C.Danger else C.Dim, CircleShape))
            Text(
                behind,
                color = C.Fg, style = MaterialTheme.typography.labelLarge,
            )
        } else Text(
            if (duration > 0) "-" + clock(duration - position) else "--:--",
            color = C.Muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(66.dp),
        )
    }
}

/** The state of an ExoPlayer as the controls want it, refreshed twice a second. */
@Composable
fun exoTransport(player: Player): Transport {
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) { tick++ }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(500)
            tick++
        }
    }
    tick.let { } // read it, so a change redraws the controls

    val duration = player.duration.coerceAtLeast(0)
    val live = player.isCurrentMediaItemLive
    val timeline = player.currentTimeline
    val behind = if (live && !timeline.isEmpty) {
        val window = timeline.getWindow(player.currentMediaItemIndex, androidx.media3.common.Timeline.Window())
        (window.defaultPositionMs - player.currentPosition).coerceAtLeast(0)
    } else 0
    val ended = player.playbackState == Player.STATE_ENDED
    fun setPlaying(on: Boolean) {
        if (on && player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (on) player.play() else player.pause()
    }
    return Transport(
        position = player.currentPosition.coerceAtLeast(0),
        duration = duration,
        buffered = player.bufferedPosition,
        playing = player.playWhenReady && !ended,
        buffering = player.playbackState == Player.STATE_BUFFERING,
        ended = ended,
        // A live stream that only keeps a few seconds isn't worth offering to rewind.
        seekable = player.isCurrentMediaItemSeekable && duration > if (live) 30_000 else 0,
        live = live,
        behindLive = behind,
        toggle = { setPlaying(!player.playWhenReady || player.playbackState == Player.STATE_ENDED) },
        setPlaying = ::setPlaying,
        seekTo = { player.seekTo(it) },
        speed = player.playbackParameters.speed,
    )
}
