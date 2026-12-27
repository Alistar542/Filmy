package app.filmy.ui.screens

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.filmy.data.Movie
import app.filmy.di
import app.filmy.ui.C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val SIZE = 6
private const val EVERY_MS = 8_000
private const val CHECK_MS = 20_000L

class BannerFilm(val movie: Movie, val reason: String)

/**
 * The films Home's banner turns through: only ones your video source answers for. Last visit's set is shown
 * straight away while a new mix is checked, and the new one takes over at the next turn, never mid-view.
 */
class Banner {
    private val prefs = di.getSharedPreferences("filmy.banner", Context.MODE_PRIVATE)
    var films by mutableStateOf(saved())
        private set
    var index by mutableIntStateOf(0)
        private set
    /** Bumped by any key press, which starts the current film's time again. */
    var pokes by mutableIntStateOf(0)
    /** False while there is nothing to show yet and it is still worth waiting for something. */
    var settled by mutableStateOf(films.isNotEmpty())
        private set
    private var waiting: List<BannerFilm>? = null
    private var started = false
    /** The film you left off, which takes the first place while there is one (TV only). */
    var lead by mutableStateOf<BannerFilm?>(null)
        private set

    /** What the banner turns through. */
    val slides: List<BannerFilm>
        get() = lead?.let { l -> listOf(l) + films.filter { it.movie.id != l.movie.id }.take(SIZE - 1) } ?: films

    fun lead(film: BannerFilm?) {
        if (film?.movie?.id != lead?.movie?.id) index = 0
        lead = film
    }

    fun next() {
        val new = waiting
        if (new != null) {
            val on = slides.getOrNull(index)?.movie?.id
            films = new.filter { it.movie.id != on } + new.filter { it.movie.id == on }
            waiting = null
            // The first of the new set, not the film you left off again.
            index = if (lead != null && slides.size > 1) 1 else 0
        } else if (slides.isNotEmpty()) {
            index = (index + 1) % slides.size
        }
    }

    /** [candidates] are released films in any order; checked once per visit to the app. */
    fun fill(scope: CoroutineScope, candidates: List<BannerFilm>) {
        if (started) return
        if (candidates.isEmpty()) {
            settled = true
            return
        }
        started = true
        val before = films.map { it.movie.id }.toSet()
        val order = candidates.distinctBy { it.movie.id }.shuffled().sortedBy { it.movie.id in before }.take(30)
        val found = mutableListOf<BannerFilm>()
        val first = films.isEmpty()
        scope.launch {
            launch {
                delay(10_000)
                settled = true
            }
            val turns = Semaphore(3)
            val checks = order.map { film ->
                launch {
                    turns.withPermit {
                        if (found.size >= SIZE || !playable(film)) return@withPermit
                        if (found.size < SIZE) found += film
                        // With nothing on screen, fill it as films come in.
                        if (first) {
                            films = found.toList()
                            settled = true
                        }
                    }
                }
            }
            checks.forEach { it.join() }
            settled = true
            if (found.isNotEmpty()) {
                if (!first) waiting = found.toList()
                save(found)
            }
        }
    }

    private suspend fun playable(film: BannerFilm): Boolean = try {
        // With no source set up there is nothing to ask: the release check is all there is.
        di.sources.movieChoices(film.movie.id).isEmpty() ||
            withTimeoutOrNull(CHECK_MS) { di.sources.movie(film.movie.id).video } != null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun save(list: List<BannerFilm>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("movie", it.movie.toJson()).put("reason", it.reason)) }
        prefs.edit().putString("films", arr.toString()).apply()
    }

    private fun saved(): List<BannerFilm> = try {
        val arr = JSONArray(prefs.getString("films", "[]"))
        List(arr.length()) { i -> arr.getJSONObject(i).let { BannerFilm(Movie.fromJson(it.getJSONObject("movie")), it.getString("reason")) } }
    } catch (e: Exception) {
        emptyList()
    }
}

/** Turns the banner while [active]. */
@Composable
fun BannerTimer(banner: Banner, active: Boolean) {
    LaunchedEffect(active, banner.index, banner.pokes, banner.slides.size > 1) {
        if (!active || banner.slides.size < 2) return@LaunchedEffect
        delay(EVERY_MS.toLong())
        banner.next()
    }
}

/** One dot per film; the current one is long and fills as its time runs. */
@Composable
fun BannerDots(banner: Banner, modifier: Modifier = Modifier) {
    val count = banner.slides.size
    if (count < 2) return
    val filled = remember { Animatable(0f) }
    LaunchedEffect(banner.index, banner.pokes, count) {
        filled.snapTo(0f)
        filled.animateTo(1f, tween(EVERY_MS, easing = LinearEasing))
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val on = i == banner.index
            Box(Modifier.width(if (on) 26.dp else 6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.Fg.copy(alpha = 0.3f))) {
                if (on) Box(Modifier.fillMaxWidth(filled.value).fillMaxHeight().background(C.Accent))
            }
        }
    }
}
