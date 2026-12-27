package app.filmy.data

import android.content.Context
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

data class Playlist(
    val id: String,
    val group: String,
    val title: String,
    /** Why it is here, in a few words. */
    val why: String,
    val films: List<Movie>,
    /** Held on to: rebuilds leave it alone until it is finished or let go. */
    val kept: Boolean = false,
    /** Next in line, to stand in for a film the person says they have already seen. */
    val spares: List<Movie> = emptyList(),
)

/** What a list of films doesn't say about one, needed to sort seen films into lists. */
data class FilmFacts(val runtime: Int, val cast: List<Pair<Int, String>>)

data class PlaylistState(
    val profile: String = "",
    /** Films not seen yet. The lists of seen ones are made on the spot by [watchAgain]. */
    val lists: List<Playlist> = emptyList(),
    val loading: Boolean = false,
    /** The last build could not get everything. */
    val failed: Boolean = false,
    /** The day or week the lists were made for; blank if they were made with gaps. */
    val stamp: String = "",
    /** How much watch history they were made from (counted up to 5). */
    val basis: Int = 0,
    /** How many times Refresh has been pressed since they last remade themselves, so each press differs. */
    val round: Int = 0,
    val builtAt: Long = 0,
    /** The same as [round], for the lists of seen films. */
    val againRound: Int = 0,
    val facts: Map<Int, FilmFacts> = emptyMap(),
)

/** One list that could be made; [load] finds its films. */
private class Recipe(
    val id: String,
    val group: String,
    val title: String,
    val why: String,
    val min: Int = 8,
    /** Take a different handful from the matches each time. */
    val shuffle: Boolean = true,
    val load: suspend () -> List<Movie>,
)

private const val FOR_YOU = "For you"
private const val MOOD = "In the mood for"
private const val THIS_WEEK = "This week"
private const val LANGUAGE = "Your languages"
private const val EXPLORE = "Explore"
private val GROUPS = listOf(FOR_YOU, MOOD, THIS_WEEK, LANGUAGE, EXPLORE)
private const val SIZE = 16
private const val SPARES = 8
/** How far down the results to go when most of the top ones have been seen. */
private const val DEEPEST_PAGE = 6
private val INDIAN = setOf("hi", "ml", "ta", "te", "kn", "bn", "mr")

/** Fewest seen films that make a list worth showing under Watch again. */
const val AGAIN_MIN = 6

/** Playlists made from what a profile watches. They remake themselves as often as Settings says, or on request. */
class Playlists(context: Context, private val tmdb: Tmdb, private val discovery: Discovery, private val settings: Settings, private val scope: CoroutineScope) {
    private val dir = context.filesDir
    private val _state = MutableStateFlow(PlaylistState())
    private var tried = "" to 0L
    /** Films swapped out while a build was running, which it must not bring back. */
    private val swapped = HashSet<Int>()
    val state = _state.asStateFlow()

    private fun file(profile: String) = File(dir, "playlists_$profile.json")
    private val factsFile = File(dir, "playlist_facts.json")

    private fun stampFor(days: Int): String = when (days) {
        1 -> LocalDate.now().toString()
        else -> LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
    }

    /** Show [profile]'s lists, making new ones if they are due or the history has grown enough to matter. */
    @Synchronized
    fun ensure(profile: String, library: LibraryState) {
        if (_state.value.profile != profile) _state.value = read(profile)
        val now = _state.value
        if (now.loading) return
        val days = settings.playlistDays.value
        val stamp = stampFor(days)
        val basis = minOf(watchedFilms(library).size, 5)
        val due = days != 0 && now.stamp != stamp
        // Removing history shouldn't throw the lists away, so only growth counts.
        if (now.lists.isNotEmpty() && !due && now.basis >= basis) return
        // A build with gaps, or none at all, waits a while before trying again.
        val attempt = "$profile $stamp $basis"
        if (tried.first == attempt && System.currentTimeMillis() - tried.second < 10 * 60_000L) return
        tried = attempt to System.currentTimeMillis()
        start(profile, library, stamp, if (due) 0 else now.round)
    }

    /** The Refresh button: new films now, whatever the age of the lists. */
    @Synchronized
    fun refresh(profile: String, library: LibraryState) {
        if (_state.value.profile != profile) _state.value = read(profile)
        val now = _state.value
        if (now.loading) return
        start(profile, library, stampFor(settings.playlistDays.value), now.round + 1)
    }

    /** Refresh on the Watch again tab. Those lists are made from what is on the device, so this is instant. */
    @Synchronized
    fun refreshAgain() {
        _state.update { it.copy(againRound = it.againRound + 1) }
        write(_state.value)
    }

    private fun start(profile: String, library: LibraryState, stamp: String, round: Int) {
        val before = _state.value
        swapped.clear()
        _state.value = before.copy(loading = true, failed = false)
        val watched = watchedFilms(library)
        val held = before.lists.filter { it.kept }.flatMap { it.films }.mapTo(HashSet()) { it.id }
        val previous = before.lists.associate { l -> l.id to l.films.mapTo(HashSet()) { it.id } }
        scope.launch(Dispatchers.IO) {
            val failed = HashSet<String>()
            val made = try {
                build(profile, round, watched, library.watchedIds, held, previous, failed) { soFar ->
                    // With nothing to show yet, show each group as it arrives.
                    if (before.lists.isEmpty()) synchronized(this@Playlists) {
                        if (_state.value.profile == profile) _state.update { it.copy(lists = soFar) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed.add("all")
                emptyList()
            }
            finish(profile, stamp, round, minOf(watched.size, 5), made, failed, library.watchedIds)
            learnFacts(profile, seenFilms(library).map { it.movie })
        }
    }

    @Synchronized
    private fun finish(profile: String, stamp: String, round: Int, basis: Int, made: List<Playlist>, failed: Set<String>, watchedIds: Set<Int>) {
        val now = _state.value
        if (now.profile != profile) return
        if (made.isEmpty()) {
            _state.value = now.copy(loading = false, failed = true)
            return
        }
        val kept = now.lists.filter { it.kept && it.films.any { m -> m.id !in watchedIds } }
        val ids = kept.mapTo(HashSet()) { it.id }
        val fresh = made.filter { it.id !in ids }.map { l ->
            l.copy(films = l.films.filter { it.id !in swapped }, spares = l.spares.filter { it.id !in swapped })
        }
        // A list that could not be loaded this time stays as it was rather than disappearing.
        val carried = now.lists.filter { l -> l.id in failed && l.id !in ids && fresh.none { it.id == l.id } }
        val lists = (kept + fresh + carried).sortedBy { GROUPS.indexOf(it.group) }
        _state.value = now.copy(
            lists = lists, loading = false, failed = failed.isNotEmpty(),
            // Built with gaps: leave the stamp blank so a later visit tries again.
            stamp = if (failed.isEmpty()) stamp else "", basis = basis, round = round, builtAt = System.currentTimeMillis(),
        )
        write(_state.value)
    }

    @Synchronized
    fun toggleKeep(id: String) {
        _state.update { s -> s.copy(lists = s.lists.map { if (it.id == id) it.copy(kept = !it.kept) else it }) }
        write(_state.value)
    }

    /** [movie] has been seen before: put the next one in its place in [listId]. Kept lists stay as they are. */
    @Synchronized
    fun swapOut(listId: String, movie: Int, watchedIds: Set<Int>) {
        swapped.add(movie)
        _state.update { s ->
            val shown = s.lists.flatMap { it.films }.mapTo(HashSet()) { it.id }
            s.copy(lists = s.lists.map { l ->
                val at = l.films.indexOfFirst { it.id == movie }
                if (l.id != listId || l.kept || at < 0) return@map l
                val next = l.spares.firstOrNull { it.id !in shown && it.id !in watchedIds && it.id !in swapped }
                val films = l.films.toMutableList()
                if (next != null) films[at] = next else films.removeAt(at)
                l.copy(films = films, spares = l.spares.filter { it.id != next?.id && it.id != movie })
            }.filter { it.films.isNotEmpty() })
        }
        write(_state.value)
    }

    // ---------- storage ----------

    private fun read(profile: String): PlaylistState {
        val facts = readFacts()
        return try {
            val o = JSONObject(file(profile).readText())
            PlaylistState(
                profile,
                o.optJSONArray("lists").objects().map { l ->
                    Playlist(
                        l.optString("id"), l.optString("group"), l.optString("title"), l.optString("why"),
                        l.optJSONArray("films").objects().map(Movie::fromJson), l.optBoolean("kept"),
                        l.optJSONArray("spares").objects().map(Movie::fromJson),
                    )
                }.filter { it.films.isNotEmpty() },
                // Blank for files from before there were stamps, so they are remade.
                stamp = o.optString("stamp"),
                basis = o.optInt("basis"),
                round = o.optInt("round"),
                builtAt = o.optLong("builtAt"),
                againRound = o.optInt("againRound"),
                facts = facts,
            )
        } catch (_: Exception) {
            PlaylistState(profile, facts = facts)
        }
    }

    private fun write(s: PlaylistState) {
        val lists = JSONArray(s.lists.map { l ->
            JSONObject().put("id", l.id).put("group", l.group).put("title", l.title).put("why", l.why).put("kept", l.kept)
                .put("films", JSONArray(l.films.map { it.toJson() })).put("spares", JSONArray(l.spares.map { it.toJson() }))
        })
        save(
            file(s.profile),
            JSONObject().put("stamp", s.stamp).put("basis", s.basis).put("round", s.round).put("builtAt", s.builtAt)
                .put("againRound", s.againRound).put("lists", lists).toString(),
        )
    }

    private fun save(target: File, text: String) {
        try {
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) tmp.delete()
        } catch (_: Exception) {
        }
    }

    private fun readFacts(): Map<Int, FilmFacts> = try {
        val o = JSONObject(factsFile.readText())
        o.keys().asSequence().associate { k ->
            val v = o.getJSONObject(k)
            k.toInt() to FilmFacts(v.optInt("runtime"), v.optJSONArray("cast").objects().map { it.optInt("id") to it.optString("name") })
        }
    } catch (_: Exception) {
        emptyMap()
    }

    /** Look up running time and cast for seen films not looked up before, a batch at a time. */
    private suspend fun learnFacts(profile: String, seen: List<Movie>) = coroutineScope {
        val known = readFacts()
        val gate = Semaphore(4)
        val found = seen.filter { it.id !in known }.take(60).map { m ->
            async {
                gate.withPermit {
                    try {
                        val d = tmdb.details(m.id)
                        m.id to FilmFacts(d.runtime, d.cast.take(4).map { it.id to it.name })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                }
            }
        }.mapNotNull { it.await() }
        if (found.isEmpty()) return@coroutineScope
        val all = known + found
        val o = JSONObject()
        all.forEach { (id, f) ->
            o.put(id.toString(), JSONObject().put("runtime", f.runtime).put("cast", JSONArray(f.cast.map { JSONObject().put("id", it.first).put("name", it.second) })))
        }
        save(factsFile, o.toString())
        _state.update { if (it.profile == profile) it.copy(facts = all) else it }
    }

    // ---------- building ----------

    /** Films marked seen or mostly played, most recent first. One merely started says little. */
    private fun watchedFilms(s: LibraryState): List<Movie> =
        (s.plays.filter { it.fraction >= 0.6f }.map { it.at to it.movie } + s.history.map { it.at to it.movie })
            .sortedByDescending { it.first }.map { it.second }
            .filter { !it.isSeries }.distinctBy { it.id }

    private suspend fun build(
        profile: String,
        round: Int,
        watched: List<Movie>,
        seen: Set<Int>,
        held: Set<Int>,
        previous: Map<String, Set<Int>>,
        failed: MutableSet<String>,
        progress: (List<Playlist>) -> Unit,
    ): List<Playlist> = coroutineScope {
        val week = stampFor(7)
        val skip = seen + watched.map { it.id }
        val recipes = recipes(week, round, watched, skip) { failed.add("all") }
        val today = LocalDate.now().toString()
        val gate = Semaphore(4)
        // A film goes in one list only, earlier lists first.
        val used = HashSet(held)
        val out = ArrayList<Playlist>()
        for (group in recipes.groupBy { it.group }.values) {
            val found = group.map { r ->
                async {
                    gate.withPermit {
                        try {
                            r.load().distinctBy { it.id }.filter { it.id !in skip && it.poster != null && it.releaseDate.isNotEmpty() && it.releaseDate <= today }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            synchronized(failed) { failed.add(r.id) }
                            emptyList()
                        }
                    }
                }
            }.map { it.await() }
            group.zip(found).forEach { (r, films) ->
                val free = films.filter { it.id !in used }
                val order = if (!r.shuffle) free else {
                    val before = previous[r.id].orEmpty()
                    // Films not on show last time come first, so a refresh is seen to do something.
                    free.shuffled(Random("$week$round$profile${r.id}".hashCode())).sortedBy { it.id in before }
                }
                val picked = ArrayList<Movie>()
                for (m in order) {
                    if (picked.size == SIZE + SPARES) break
                    if (tmdb.outOfCinemas(m)) picked.add(m)
                }
                if (picked.size < r.min) return@forEach
                val shown = picked.take(SIZE)
                used.addAll(shown.map { it.id })
                out.add(Playlist(r.id, r.group, r.title, r.why, shown, spares = picked.drop(SIZE)))
            }
            progress(out.toList())
        }
        out
    }

    /** Fewest votes worth listing, by language: regional films get far fewer. */
    private fun floor(language: String) = when (language) {
        "en" -> 800
        "hi" -> 60
        in INDIAN -> 15
        else -> 150
    }

    /** Films matching [params], reading further down the results until there are enough not in [skip]. */
    private suspend fun films(skip: Set<Int>, vararg params: Pair<String, Any>, pages: Int = 2): List<Movie> {
        val map = params.toMap()
        val out = ArrayList<Movie>()
        var page = 1
        while (page <= DEEPEST_PAGE) {
            val more = tmdb.films(map, page)
            out.addAll(more)
            if (more.size < 20 || (page >= pages && out.count { it.id !in skip } >= SIZE + SPARES)) break
            page++
        }
        return out
    }

    private suspend fun recipes(week: String, round: Int, watched: List<Movie>, skip: Set<Int>, failed: () -> Unit): List<Recipe> {
        val taste = discovery.taste(watched)
        val languages = taste.topLanguages
        val main = languages.firstOrNull() ?: "ml"
        val mix = (languages + listOf("ml", "hi", "ta", "en")).distinct().take(3)
        val genres = taste.topGenres
        val turn = (LocalDate.parse(week).toEpochDay() / 7).toInt() + round
        val out = ArrayList<Recipe>()

        /** The same search in each of the person's languages, so English doesn't crowd the rest out. */
        suspend fun inMix(vararg params: Pair<String, Any>): List<Movie> =
            mix.flatMap { l -> films(skip, "with_original_language" to l, "vote_count.gte" to floor(l), *params, pages = 1) }

        // ----- for you -----
        watched.take(2).forEach { seed -> out.add(because(seed, skip)) }
        if (watched.isNotEmpty()) {
            genres.take(2).forEachIndexed { i, g ->
                val l = if (i == 0) main else languages.getOrElse(1) { main }
                out.add(Recipe("mix-$l-$g", FOR_YOU, "${languageName(l)} ${genrePlural(g)}", "Much of what you watch") {
                    films(skip, "with_original_language" to l, "with_genres" to g, "vote_count.gte" to floor(l), "vote_average.gte" to 6)
                })
            }
            out.addAll(people(watched, skip, failed))
        } else {
            listOf("ml", "hi", "ta", "en").forEach { l ->
                out.add(Recipe("popular-$l", FOR_YOU, "Popular ${languageName(l)} films", "Watch a few and these become yours") {
                    films(skip, "with_original_language" to l, "vote_count.gte" to floor(l), "primary_release_date.gte" to "2012-01-01")
                })
            }
        }

        // ----- moods -----
        listOf(
            Triple(35, "Feel-good comedies", "Something light"),
            Triple(53, "Edge of your seat", "Tension all the way"),
            Triple(9648, "Twists and mysteries", "Work it out before they do"),
            Triple(10751, "Family night", "For everyone on the sofa"),
            Triple(10749, "Love stories", "For a soft evening"),
        ).forEach { (g, title, why) ->
            out.add(Recipe("mood-$g", MOOD, title, why) { inMix("with_genres" to g, "vote_average.gte" to 6) })
        }
        out.add(Recipe("true-stories", MOOD, "Based on true stories", "It really happened") {
            inMix("with_keywords" to 9672)
        })

        // ----- this week -----
        season(LocalDate.now(), skip)?.let { out.add(it) }
        out.add(Recipe("new", THIS_WEEK, "New this year", "Out in the last twelve months") {
            mix.flatMap { l ->
                films(skip, "with_original_language" to l, "primary_release_date.gte" to LocalDate.now().minusYears(1).toString(), "vote_count.gte" to 5, pages = 1)
            }
        })
        out.add(Recipe("short", THIS_WEEK, "Done in 100 minutes", "Short films for a weeknight") {
            inMix("with_runtime.gte" to 70, "with_runtime.lte" to 100, "vote_average.gte" to 6.5)
        })
        out.add(Recipe("long", THIS_WEEK, "Long ones for the weekend", "Two and a half hours and more") {
            inMix("with_runtime.gte" to 160, "vote_average.gte" to 6.5)
        })

        // ----- languages -----
        mix.forEach { l ->
            out.add(Recipe("best-$l", LANGUAGE, "Best of ${languageName(l)}", "The highest rated") {
                films(skip, "with_original_language" to l, "sort_by" to "vote_average.desc", "vote_count.gte" to floor(l) * 2)
            })
        }
        val decade = listOf(1990, 2000, 2010)[turn % 3]
        out.add(Recipe("decade-$main-$decade", LANGUAGE, "${if (decade == 1990) "90s" else "${decade}s"} ${languageName(main)} films", "A look back") {
            films(skip, "with_original_language" to main, "vote_count.gte" to floor(main), "vote_average.gte" to 6, "primary_release_date.gte" to "$decade-01-01", "primary_release_date.lte" to "${decade + 9}-12-31")
        })

        // ----- explore -----
        val abroad = listOf(Triple("ko", 80, "Korean crime"), Triple("ja", 16, "Japanese animation"), Triple("fr", 35, "French comedies"), Triple("es", 53, "Spanish thrillers"))
            .filter { it.first !in languages.take(2) }
        listOf(abroad[turn % abroad.size], abroad[(turn + 1) % abroad.size]).distinct().forEach { (l, g, title) ->
            out.add(Recipe("explore-$l", EXPLORE, title, "Outside your usual") {
                films(skip, "with_original_language" to l, "with_genres" to g, "vote_count.gte" to 200, "vote_average.gte" to 6.3)
            })
        }
        out.add(Recipe("books", EXPLORE, "From page to screen", "Made from books") {
            inMix("with_keywords" to 818, "vote_average.gte" to 6.5)
        })
        val other = languages.drop(1).firstOrNull { it != "en" } ?: listOf("ta", "ml", "hi").first { it != main }
        out.add(Recipe("gems-$other", EXPLORE, "${languageName(other)} films you may have missed", "Well rated, not widely seen") {
            films(skip, "with_original_language" to other, "vote_average.gte" to 7.0, "vote_count.gte" to 10, "vote_count.lte" to 200)
        })
        return out
    }

    private fun because(seed: Movie, skip: Set<Int>) = Recipe("because-${seed.id}", FOR_YOU, "Because you watched ${seed.title}", "Like a film you saw recently", shuffle = false) {
        // TMDB's recommendations alone drift (old English noirs for a Malayalam thriller), so keep close ones
        // and top up with the same language and genres.
        val close = tmdb.recommendations(seed.id).filter { m ->
            when (seed.language) {
                in INDIAN -> m.language in INDIAN
                "en" -> m.year >= "1990" && m.genreIds.any { it in seed.genreIds }
                else -> m.language == seed.language
            }
        }
        val more = if (close.count { it.id !in skip } >= SIZE || seed.genreIds.isEmpty()) emptyList()
        else films(skip, "with_original_language" to seed.language, "with_genres" to seed.genreIds.take(2).joinToString(","), "vote_count.gte" to floor(seed.language), pages = 1)
        close + more
    }

    /** A director and an actor who keep turning up in what you watch. */
    private suspend fun people(watched: List<Movie>, skip: Set<Int>, failed: () -> Unit): List<Recipe> = coroutineScope {
        val recent = watched.take(8).map { m ->
            async {
                try {
                    tmdb.details(m.id)
                } catch (e: ApiException) {
                    failed()
                    null
                }
            }
        }.mapNotNull { it.await() }
        val out = ArrayList<Recipe>()
        val directors = recent.flatMap { d -> d.directors.map { it to d.movie.title } }.groupBy { it.first.id }
        // Nobody twice yet: the director of the latest film will do.
        directors.values.maxByOrNull { it.size }?.let { hits ->
            val p = hits.first().first
            val why = if (hits.size > 1) "In ${hits.size} films you watched" else "Made ${hits.first().second}"
            out.add(Recipe("director-${p.id}", FOR_YOU, "Directed by ${p.name}", why, min = 6, shuffle = false) {
                tmdb.person(p.id).directing.sortedByDescending { it.releaseDate }
            })
        }
        recent.flatMap { it.cast.take(4) }.groupBy { it.id }.values.filter { it.size > 1 }.maxByOrNull { it.size }?.let { hits ->
            val p = hits.first()
            out.add(Recipe("actor-${p.id}", FOR_YOU, "More with ${p.name}", "In ${hits.size} films you watched") {
                films(skip, "with_cast" to p.id, "vote_count.gte" to 5)
            })
        }
        out
    }

    private fun season(day: LocalDate, skip: Set<Int>): Recipe? {
        val md = day.monthValue * 100 + day.dayOfMonth
        fun make(id: String, title: String, vararg params: Pair<String, Any>) =
            Recipe("season-$id", THIS_WEEK, title, "For the time of year") { films(skip, *params) }
        return when (md) {
            in 1215..1231 -> make("christmas", "Christmas films", "with_keywords" to 207317, "vote_count.gte" to 500)
            // Onam, Diwali and the rest move about, so these windows are generous.
            in 815..915 -> make("onam", "Onam family watch", "with_original_language" to "ml", "with_genres" to "35|10751", "vote_count.gte" to 15)
            in 1024..1031 -> make("halloween", "Halloween frights", "with_genres" to 27, "vote_count.gte" to 1500)
            in 1015..1115 -> make("diwali", "Diwali family films", "with_original_language" to "hi", "with_genres" to 10751, "vote_count.gte" to 30)
            in 207..214 -> make("valentine", "Love stories for Valentine's", "with_genres" to 10749, "vote_average.gte" to 7.0, "vote_count.gte" to 1000)
            else -> null
        }
    }

    private fun genrePlural(id: Int) = when (id) {
        35 -> "comedies"
        53 -> "thrillers"
        18 -> "dramas"
        9648 -> "mysteries"
        10749 -> "romances"
        12 -> "adventures"
        27 -> "horror"
        878 -> "sci-fi"
        16 -> "animation"
        else -> "${genreName(id).lowercase()} films"
    }
}

// ---------- watch again ----------

/** A film that has been seen, and when; null if that was before Filmy knew. */
data class SeenFilm(val movie: Movie, val at: Long?)

/** Everything finished or marked seen, one entry each, series left out. */
fun seenFilms(s: LibraryState): List<SeenFilm> =
    (s.plays.filter { it.fraction >= 0.6f }.map { SeenFilm(it.movie, it.at) } +
        s.history.map { SeenFilm(it.movie, it.at) })
        .sortedByDescending { it.at }
        .plus(s.seenBefore.map { SeenFilm(it.movie, null) })
        .filter { !it.movie.isSeries }.distinctBy { it.movie.id }

/** Lists made only of films already seen. Needs nothing from the network. */
fun watchAgain(library: LibraryState, made: PlaylistState): List<Playlist> {
    val seen = seenFilms(library)
    if (seen.size < AGAIN_MIN) return emptyList()
    val films = seen.map { it.movie }
    val out = ArrayList<Playlist>()
    fun add(id: String, group: String, title: String, why: String, list: List<Movie>, min: Int = AGAIN_MIN, shuffle: Boolean = true) {
        if (list.size < min) return
        val order = if (shuffle) list.shuffled(Random("${made.stamp}${made.againRound}${made.profile}$id".hashCode())) else list
        out.add(Playlist("again-$id", group, title, why, order.take(SIZE)))
    }

    val favourites = "Favourites"
    add("top", favourites, "Top rated you've seen", "The best of them", films.filter { it.rating >= 7 }.sortedByDescending { it.rating }, shuffle = false)
    val yearAgo = System.currentTimeMillis() - 365L * 86_400_000L
    add("old", favourites, "Not watched in a year", "Long enough ago", seen.filter { it.at == null || it.at < yearAgo }.map { it.movie })
    add("comedy", favourites, "Comfort comedies", "Ones that worked before", films.filter { 35 in it.genreIds })

    films.groupBy { it.language }.filterKeys { it.isNotEmpty() }.entries.sortedByDescending { it.value.size }.forEach { (l, list) ->
        add("lang-$l", "By language", "${languageName(l)} films you've seen", "Worth another evening", list)
    }

    val kind = "By kind"
    add("thriller", kind, "Thrillers, once more", "You know the ending", films.filter { 53 in it.genreIds })
    add("family", kind, "Family favourites", "For everyone on the sofa", films.filter { 10751 in it.genreIds })
    add("short", kind, "Short rewatches", "100 minutes or less", films.filter { (made.facts[it.id]?.runtime ?: 0) in 1..100 })
    films.filter { it.year.length == 4 }.groupBy { it.year.take(3) }.entries.sortedByDescending { it.value.size }.take(3).forEach { (d, list) ->
        add("decade-$d", kind, if (d == "199") "From the 90s" else "From the ${d}0s", "A look back", list)
    }

    films.flatMap { m -> made.facts[m.id]?.cast.orEmpty().map { it to m } }.groupBy { it.first.first }
        .values.sortedByDescending { it.size }.take(4).forEach { hits ->
            val (id, name) = hits.first().first
            add("actor-$id", "By people", "$name, again", "In ${hits.size} films you've seen", hits.map { it.second }, min = 4)
        }
    return out
}
