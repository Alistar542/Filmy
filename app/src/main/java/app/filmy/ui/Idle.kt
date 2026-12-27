package app.filmy.ui

import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView

/** A film left paused, for the screensaver to show. */
class PausedFilm(val title: String, val art: String?, val position: Long = 0, val duration: Long = 0, val speed: Float = 1f)

/** What a player on screen tells [Idle] about itself. */
class Watched {
    /** Playing, or on the way to it: the screen stays on and no screensaver starts. */
    var playing by mutableStateOf(false)
    var ended = false
    var paused: PausedFilm? = null
    var stop: () -> Unit = {}
    var volume: (Float) -> Unit = {}
}

sealed interface SleepTimer {
    class At(val deadline: Long, val minutes: Int) : SleepTimer
    data object EndOfEpisode : SleepTimer
}

/** TV only: who is watching, when the remote was last touched, and what should happen about it. */
object Idle {
    /** A minute, in milliseconds. */
    private const val MINUTE = 60_000L
    /** After this long without anything going on, the TV is left to its own screensaver or sleep. */
    const val HANDOFF_MS = 20 * MINUTE
    /** Playing this long with no button pressed asks "Still watching?". */
    const val STILL_WATCHING_MS = 180 * MINUTE
    /** How long that question waits for an answer. */
    const val ANSWER_MS = 5 * MINUTE
    val SLEEP_MINUTES = listOf(30, 60, 90)

    fun minutes(n: Int) = n * MINUTE

    val players = mutableStateListOf<Watched>()
    val playing get() = players.any { it.playing }

    /** The last press of a button. */
    var lastKey = now()
        private set
    /** The start of the present stretch of nothing going on. */
    var idleSince = now()

    var saver by mutableStateOf(false)
    /** The sleep timer has run out: the screen is no longer held on. */
    var asleep by mutableStateOf(false)
    var sleepTimer by mutableStateOf<SleepTimer?>(null)
    /** "Still watching?" is up, until this time. */
    var askUntil by mutableStateOf<Long?>(null)
    /** How far the picture has faded as the sleep timer runs out, 0 to 1. */
    var fade by mutableStateOf(0f)

    fun now() = SystemClock.elapsedRealtime()

    fun setSleep(minutes: Int?) {
        sleepTimer = minutes?.let { SleepTimer.At(now() + minutes(it), it) }
    }

    /** Minutes left on a timed sleep, rounded up. */
    fun sleepLeft(): Int? = (sleepTimer as? SleepTimer.At)?.let { ((it.deadline - now() + MINUTE - 1) / MINUTE).toInt().coerceAtLeast(1) }

    /** Someone is there. */
    fun awake() {
        lastKey = now()
        idleSince = lastKey
        saver = false
        asleep = false
        askUntil = null
    }

    // The key whose press only woke the screen: its repeats and release are dropped too.
    private var swallowed: Int? = null
    private var swallowTouch = false

    /** True when the press was used up waking the screen or answering the question. */
    fun key(event: KeyEvent): Boolean {
        if (event.keyCode == swallowed) {
            if (event.action == KeyEvent.ACTION_UP) swallowed = null
            lastKey = now()
            idleSince = lastKey
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) {
            lastKey = now()
            idleSince = lastKey
            return false
        }
        val covering = saver || askUntil != null || fade > 0f
        // Picking the timer back up during the fade means it isn't wanted any more.
        if (fade > 0f) sleepTimer = null
        awake()
        fade = 0f
        // Play means play, and volume is not about what is on screen.
        val passes = event.keyCode in passThrough
        if (!covering || passes) return false
        swallowed = event.keyCode
        return true
    }

    private val passThrough = setOf(
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
    )

    fun touch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            swallowTouch = saver || askUntil != null || fade > 0f
            if (fade > 0f) sleepTimer = null
            fade = 0f
        }
        awake()
        return swallowTouch
    }
}

/**
 * A player saying what it is doing. On a TV [Idle] looks after the screen from this; a phone keeps it
 * on while [keepOn] (null: the player sees to that itself).
 */
@Composable
fun Watching(
    playing: Boolean,
    paused: PausedFilm?,
    stop: () -> Unit,
    volume: (Float) -> Unit = {},
    ended: Boolean = false,
    keepOn: Boolean? = true,
) {
    val tv = LocalIsTv.current
    val view = LocalView.current
    if (!tv) {
        if (keepOn != null) {
            DisposableEffect(keepOn) {
                view.keepScreenOn = keepOn
                onDispose { view.keepScreenOn = false }
            }
        }
        return
    }
    val me = remember { Watched() }
    DisposableEffect(me) {
        Idle.players.add(me)
        onDispose {
            Idle.players.remove(me)
            // "End of this episode" belongs to the episode that was on.
            if (Idle.sleepTimer == SleepTimer.EndOfEpisode) Idle.sleepTimer = null
        }
    }
    SideEffect {
        me.playing = playing
        me.ended = ended
        me.paused = paused
        me.stop = stop
        me.volume = volume
    }
}
