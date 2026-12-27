package app.filmy.ui

import android.text.format.DateFormat
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.filmy.di
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

private const val SLIDE_MS = 20_000L
private const val FADE_STEPS = 50

private class Slide(val art: String, val title: String, val line: String)

/** TV only, drawn over everything: the screensaver, the sleep timer's fade and "Still watching?". */
@Composable
fun ScreensaverHost() {
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val wait by di.settings.screensaverMinutes.collectAsState()

    // Coming back to the app (from the TV's own screensaver, say) starts the clock again.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { Idle.awake() }

    LaunchedEffect(wait) {
        var focused = true
        while (true) {
            val now = Idle.now()
            // A dialog or the on-screen keyboard is its own window, and its key presses don't reach us.
            val hasWindow = view.hasWindowFocus()
            if (hasWindow && !focused) Idle.awake()
            focused = hasWindow
            val playing = Idle.playing
            if (playing) {
                Idle.idleSince = now
                Idle.saver = false
                Idle.asleep = false
            }
            val timer = Idle.sleepTimer
            val due = when (timer) {
                is SleepTimer.At -> now >= timer.deadline
                SleepTimer.EndOfEpisode -> Idle.players.any { it.ended }
                null -> false
            }
            val ask = Idle.askUntil
            when {
                due -> {
                    if (playing) fadeAndStop() else Idle.sleepTimer = null
                    // The press that called the fade off also cleared the timer.
                    if (Idle.fade > 0f || !playing) {
                        Idle.sleepTimer = null
                        Idle.askUntil = null
                        Idle.saver = true
                        Idle.asleep = true
                        Idle.fade = 0f
                    }
                }
                ask != null && !playing -> Idle.askUntil = null
                ask != null && now >= ask -> {
                    Idle.players.forEach { it.stop() }
                    Idle.askUntil = null
                    Idle.idleSince = now - Idle.minutes(wait)
                    Idle.saver = wait > 0
                }
                ask == null && playing && now - Idle.lastKey >= Idle.STILL_WATCHING_MS -> Idle.askUntil = now + Idle.ANSWER_MS
                !Idle.saver && !playing && wait > 0 && hasWindow && now - Idle.idleSince >= Idle.minutes(wait) &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> Idle.saver = true
            }
            // Held on while something plays, and while our screensaver has its turn.
            view.keepScreenOn = !Idle.asleep && (Idle.playing || (wait > 0 && hasWindow && now - Idle.idleSince < Idle.HANDOFF_MS))
            delay(1000)
        }
    }

    if (Idle.saver) Saver()
    Idle.askUntil?.let { StillWatching() }
    if (Idle.fade > 0f) Box(Modifier.fillMaxSize().alpha(Idle.fade).background(Color.Black))
}

/** Dims the picture and turns the sound down over a few seconds, then pauses. Any press calls it off. */
private suspend fun fadeAndStop() {
    for (step in 1..FADE_STEPS) {
        Idle.fade = step / FADE_STEPS.toFloat()
        Idle.players.forEach { it.volume(1f - Idle.fade) }
        delay(200)
        if (Idle.fade == 0f) break
    }
    if (Idle.fade > 0f) Idle.players.forEach { it.stop() }
    Idle.players.forEach { it.volume(1f) }
}

@Composable
private fun StillWatching() {
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.background(C.Surface, RoundedCornerShape(24.dp)).padding(horizontal = 44.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Still watching?", color = C.Fg, style = MaterialTheme.typography.headlineSmall)
            Text("Press any button to carry on.", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Films to show while nothing is on: the profile's own first, else what is popular. */
@Composable
private fun slides(): List<Slide> {
    val library by di.library.state.collectAsState()
    val own = remember(library) {
        val from = library.continueWatching.map { it.movie to "Continue watching" } +
            library.watchlist.map { it.movie to "On your list" } +
            library.history.take(12).map { it.movie to "You watched" }
        from.distinctBy { it.first.id }.mapNotNull { (m, why) ->
            m.backdrop?.let { Slide(it, m.title, listOf(why, m.year).filter(String::isNotEmpty).joinToString("  ·  ")) }
        }.shuffled()
    }
    var popular by remember { mutableStateOf(emptyList<Slide>()) }
    LaunchedEffect(own.size < 4) {
        if (own.size >= 4 || popular.isNotEmpty()) return@LaunchedEffect
        popular = try {
            di.tmdb.trending().results.mapNotNull { m -> m.backdrop?.let { Slide(it, m.title, "Popular this week") } }
        } catch (_: Exception) {
            emptyList()
        }
    }
    return own + popular
}

@Composable
private fun Saver() {
    val context = LocalContext.current
    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            time = System.currentTimeMillis()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(SLIDE_MS)
            turn++
        }
    }
    val clock = DateFormat.getTimeFormat(context)
    val paused = Idle.players.firstNotNullOfOrNull { it.paused }
    val all = slides()
    val slide = if (paused == null && all.isNotEmpty()) all[turn % all.size] else null

    // The words move to another corner with each turn, so nothing bright stays in one place.
    val atTop = turn % 4 >= 2
    val atEnd = turn % 2 == 1

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(paused?.art ?: slide?.art, animationSpec = tween(2000), label = "art") { art ->
            if (art != null) {
                // A slow drift in, for as long as the picture is up.
                val zoom = remember { Animatable(1.02f) }
                LaunchedEffect(Unit) { zoom.animateTo(1.14f, tween(2 * SLIDE_MS.toInt(), easing = LinearEasing)) }
                AsyncImage(
                    art, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = zoom.value; scaleY = zoom.value }.alpha(if (paused != null) 0.28f else 0.6f),
                )
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x99000000), 0.4f to Color.Transparent, 1f to Color(0xCC000000))))
        Box(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp)) {
            Text(
                clock.format(java.util.Date(time)),
                color = Color(0xCCFFFFFF), style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.align(if (atTop) { if (atEnd) Alignment.BottomStart else Alignment.BottomEnd } else { if (atEnd) Alignment.TopStart else Alignment.TopEnd }),
            )
            Column(
                Modifier.align(if (atTop) { if (atEnd) Alignment.TopEnd else Alignment.TopStart } else { if (atEnd) Alignment.BottomEnd else Alignment.BottomStart }).widthIn(max = 460.dp),
                horizontalAlignment = if (atEnd) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (paused != null) {
                    Text("Paused", color = Color(0x99FFFFFF), style = MaterialTheme.typography.titleSmall)
                    Text(paused.title, color = Color(0xD9FFFFFF), style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val left = paused.duration - paused.position
                    if (paused.duration > 0 && left > 60_000) {
                        val ends = clock.format(java.util.Date(time + (left / paused.speed).toLong()))
                        Text("${(left / 60_000)} min left  ·  ends about $ends if you resume now", color = Color(0x99FFFFFF), style = MaterialTheme.typography.bodyMedium)
                        Box(Modifier.padding(top = 4.dp).width(320.dp).height(4.dp).background(Color(0x33FFFFFF), RoundedCornerShape(2.dp))) {
                            Box(Modifier.fillMaxWidth((paused.position.toFloat() / paused.duration).coerceIn(0f, 1f)).fillMaxHeight().background(Color(0xB3FFFFFF), RoundedCornerShape(2.dp)))
                        }
                    }
                } else if (slide != null) {
                    Text(slide.title, color = Color(0xE6FFFFFF), style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(slide.line, color = Color(0x99FFFFFF), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
