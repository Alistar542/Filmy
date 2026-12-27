package app.filmy.data

import android.content.Context
import java.io.File
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

data class TasteProfile(val genres: Map<Int, Double>, val languages: Map<String, Double>) {
    val topGenres: List<Int> get() = genres.entries.sortedByDescending { it.value }.map { it.key }
    val topLanguages: List<String> get() = languages.entries.sortedByDescending { it.value }.map { it.key }
}

data class PersonMatch(val id: Int, val name: String, val photo: String?, val knownFor: String?, val films: List<Movie>)

data class SearchOutcome(
    val results: List<Movie>,
    val totalPages: Int,
    val totalResults: Int,
    /** The title we think was meant, when the typed one looked like a typo. */
    val corrected: String? = null,
    /** Text to use when loading further pages. */
    val searchAs: String = "",
    val person: PersonMatch? = null,
)

/** Titles seen so far this session, for instant typo-tolerant suggestions. */
object TitleIndex {
    private val seen = LinkedHashMap<Int, Movie>()

    @Synchronized
    fun remember(list: List<Movie>) {
        list.forEach { seen[it.id] = it }
        while (seen.size > 3000) seen.remove(seen.keys.first())
    }

    @Synchronized
    fun all(): List<Movie> = seen.values.toList()
}

/** Recommendations, typo-tolerant search, "surprise me" and franchises, built on top of [Tmdb]. */
class Discovery(private val context: Context, private val tmdb: Tmdb) {

    // ---------- taste & recommendations ----------

    fun taste(history: List<Movie>): TasteProfile {
        val genres = HashMap<Int, Double>()
        val languages = HashMap<String, Double>()
        history.forEachIndexed { i, h ->
            val w = 1.0 / (1 + i * 0.2) // recent watches matter more
            h.genreIds.flatMap(::asMovieGenres).forEach { genres[it] = (genres[it] ?: 0.0) + w }
            if (h.language.isNotEmpty()) languages[h.language] = (languages[h.language] ?: 0.0) + w
        }
        return TasteProfile(genres, languages)
    }

    /**
     * Personal picks from watch history: recommendations for the 5 most recent watches, scored by how often a film
     * was recommended, how well it matches the taste profile, and its rating. `variety` (0–1) shuffles a little.
     */
    suspend fun personalized(seen: List<Movie>, limit: Int = 24, variety: Double = 0.0): List<Movie> = coroutineScope {
        val history = seen.filter { !it.isSeries }
        if (history.isEmpty()) return@coroutineScope emptyList()
        val recent = history.take(5)
        val watched = history.mapTo(HashSet()) { it.id }
        val profile = taste(history)
        val maxGenre = max(1.0, profile.genres.values.maxOrNull() ?: 1.0)
        val maxLang = max(1.0, profile.languages.values.maxOrNull() ?: 1.0)

        val lists = recent.map { h -> async { try { tmdb.recommendations(h.id) } catch (e: ApiException) { emptyList() } } }.map { it.await() }
        class Entry(val movie: Movie, var score: Double, val because: MutableList<String>)
        val scores = LinkedHashMap<Int, Entry>()
        lists.forEachIndexed { li, list ->
            list.take(20).forEachIndexed { rank, m ->
                if (m.id in watched) return@forEachIndexed
                val e = scores.getOrPut(m.id) { Entry(m, 0.0, mutableListOf()) }
                e.score += (1.0 / (1 + li * 0.3)) * (1 - rank / 25.0)
                if (recent[li].title !in e.because) e.because.add(recent[li].title)
            }
        }
        scores.values.map { e ->
            val m = e.movie
            val genreFit = m.genreIds.sumOf { profile.genres[it] ?: 0.0 } / maxGenre / max(1, m.genreIds.size)
            val langFit = (profile.languages[m.language] ?: 0.0) / maxLang
            val quality = max(0.0, (m.rating - 5.5) / 4)
            val base = e.score + genreFit * 0.8 + langFit * 0.4 + quality * 0.6
            val jitter = if (variety > 0) 1 + (Math.random() - 0.5) * 2 * variety else 1.0
            m.copy(because = e.because) to base * jitter
        }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /**
     * Series to suggest. With series you've watched or saved ([seeds], most recent first) these are what TMDB
     * recommends for them; the list is then filled from the genres and languages you watch, and what's trending.
     * [skip] holds ids not to suggest.
     */
    suspend fun seriesPicks(seeds: List<Movie>, history: List<Movie>, skip: Set<Int>, limit: Int = 24): List<Movie> = coroutineScope {
        val recent = seeds.distinctBy { it.id }.take(4)
        val fromSeeds = recent.map { s ->
            async { try { tmdb.seriesRecommendations(s.id).take(12).map { it.copy(because = listOf(s.title)) } } catch (e: ApiException) { emptyList() } }
        }
        val taste = taste(history)
        val genres = taste.topGenres.mapNotNull(::asTvGenre).distinct().take(2)
        val languages = (taste.topLanguages.take(2) + listOf("hi", "ml", "en")).distinct().take(3)
        val byTaste = languages.map { l ->
            async { try { tmdb.discoverSeries(language = l, minRating = 7.0).results.take(10) } catch (e: ApiException) { emptyList() } }
        }
        val byGenre = async { try { if (genres.isEmpty()) emptyList() else tmdb.discoverSeries(genres = genres, minRating = 7.0).results } catch (e: ApiException) { emptyList() } }
        val trending = async { tmdb.trendingSeries().filter { s -> s.genreIds.none { it in TV_NOISE_GENRES } } }

        // Take turns between the sources so one language or seed doesn't fill the row.
        val lists = fromSeeds.map { it.await() } + byTaste.map { it.await() } + listOf(byGenre.await(), trending.await())
        val mixed = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        mixed.distinctBy { it.id }.filter { it.id !in skip && it.poster != null }.take(limit)
    }

    // ---------- search that forgives typos ----------

    private val good = 0.8 // a result this close means the user typed it right
    private val correct = 0.8 // a candidate this close is offered as "did you mean"
    private val keep = 0.68 // candidates this close are shown alongside the correction

    private suspend fun plainSearch(query: String, page: Int): MoviePage {
        val r = tmdb.search(query, page)
        TitleIndex.remember(r.results)
        return r
    }

    suspend fun search(query: String, page: Int = 1, exact: Boolean = false): SearchOutcome {
        val primary = plainSearch(query, page)
        val base = SearchOutcome(primary.results, primary.totalPages, primary.totalResults, searchAs = query)
        if (exact || page > 1 || Fuzzy.normalize(query).length < 3) return base

        val quality = primary.results.take(10).maxOfOrNull { Fuzzy.titleScore(query, it.title) } ?: 0.0
        if (quality >= good) return base

        // Look wider for the title that was probably meant.
        val loose = coroutineScope {
            Fuzzy.looserQueries(query).map { q -> async { try { plainSearch(q, 1).results } catch (e: ApiException) { emptyList() } } }.map { it.await() }
        }
        val pool = (primary.results + loose.flatten() + TitleIndex.all()).distinctBy { it.id }
        val ranked = Fuzzy.rank(query, pool, keep) { it.title }
        val best = ranked.firstOrNull()

        if (best != null && best.second >= correct && best.second > quality + 0.05 && Fuzzy.normalize(best.first.title) != Fuzzy.normalize(query)) {
            val close = ranked.map { it.first }
            val rest = primary.results.filter { m -> close.none { it.id == m.id } }
            // Fill in with a proper search for the corrected title, so related titles show too.
            val more = try { plainSearch(best.first.title, 1) } catch (e: ApiException) { MoviePage(emptyList(), 1, 1, 0) }
            val results = (close + more.results + rest).distinctBy { it.id }
            return SearchOutcome(results, more.totalPages, max(results.size, more.totalResults), best.first.title, best.first.title)
        }

        // Not a film title we recognise: maybe a person.
        val person = findPerson(query)
        if (person != null) return base.copy(person = person)
        return base
    }

    private suspend fun findPerson(query: String): PersonMatch? {
        val tries = listOf(query) + Fuzzy.looserQueries(query).filter { it.length >= 4 }
        for (q in tries) {
            val people = try { tmdb.searchPeople(q) } catch (e: ApiException) { emptyList() }
            val hit = Fuzzy.rank(query, people, 0.78) { it.name }.firstOrNull()?.first ?: continue
            val p = try { tmdb.person(hit.id) } catch (e: ApiException) { return null }
            val films = (p.acting + p.directing).distinctBy { it.id }.filter { it.year.isNotEmpty() }
                .sortedWith(compareByDescending<Movie> { it.votes >= 50 }.thenByDescending { it.rating }).take(18)
            return PersonMatch(hit.id, p.name, p.photo, p.knownFor, films)
        }
        return null
    }

    // ---------- surprise me ----------

    /** Unseen films matching the filters, from the first page plus a random deeper page, best fits first. */
    suspend fun surprisePool(genres: List<Int> = emptyList(), language: String = "", history: List<Movie>, watched: Set<Int>): List<Movie> {
        val first = tmdb.discover(genres = genres, language = language, minRating = 6.0, sortBy = "popularity.desc", page = 1)
        var results = first.results
        if (first.totalPages > 1) {
            val p = 2 + (Math.random() * minOf(4, first.totalPages - 1)).toInt()
            val more = try { tmdb.discover(genres = genres, language = language, minRating = 6.0, page = p).results } catch (e: ApiException) { emptyList() }
            results = results + more
        }
        val taste = taste(history)
        val max = max(1.0, taste.genres.values.maxOrNull() ?: 1.0)
        return results.distinctBy { it.id }
            .filter { it.id !in watched && it.rating > 0 }
            .map { m ->
                val fit = m.genreIds.sumOf { (taste.genres[it] ?: 0.0) / max } / max(1, m.genreIds.size)
                m to (m.rating / 10) * 0.6 + fit * 0.4
            }
            .sortedByDescending { it.second }.map { it.first }
    }

    /** Weighted random from the best 20 not yet shown: good films are likelier, but not certain. */
    fun pickFrom(pool: List<Movie>, exclude: Set<Int> = emptySet()): Movie? {
        val c = pool.filter { it.id !in exclude }.take(20)
        if (c.isEmpty()) return null
        val weights = c.indices.map { c.size - it }
        var r = Math.random() * weights.sum()
        for (i in c.indices) {
            r -= weights[i]
            if (r <= 0) return c[i]
        }
        return c[0]
    }

    // ---------- franchises ----------

    private val franchiseFile = File(context.filesDir, "franchises.json")
    private var featuredMemo: List<CollectionSummary>? = null

    /** The curated list resolved to real TMDB collections; cached for a week. */
    suspend fun featuredFranchises(): List<CollectionSummary> {
        featuredMemo?.let { return it }
        try {
            val o = JSONObject(franchiseFile.readText())
            if (System.currentTimeMillis() - o.optLong("at") < 7 * 86_400_000L) {
                val list = o.optJSONArray("items").objects().map {
                    CollectionSummary(it.optInt("id"), it.optString("name"), it.optStringOrNull("poster"), it.optStringOrNull("backdrop"), it.optString("group"))
                }
                if (list.isNotEmpty()) return list.also { featuredMemo = it }
            }
        } catch (_: Exception) {
        }
        val sem = Semaphore(6)
        val found = coroutineScope {
            FEATURED_FRANCHISES.map { f ->
                async {
                    sem.withPermit {
                        try {
                            val want = Fuzzy.normalize(f.must ?: f.query)
                            tmdb.searchCollections(f.query).firstOrNull { Fuzzy.normalize(it.name).contains(want) }?.copy(group = f.group)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                    }
                }
            }.map { it.await() }
        }
        val list = found.filterNotNull().distinctBy { it.id }
        if (list.isNotEmpty()) {
            featuredMemo = list
            try {
                franchiseFile.writeText(
                    JSONObject().put("at", System.currentTimeMillis()).put(
                        "items",
                        JSONArray(list.map { JSONObject().put("id", it.id).put("name", it.name).put("poster", it.poster ?: JSONObject.NULL).put("backdrop", it.backdrop ?: JSONObject.NULL).put("group", it.group) }),
                    ).toString(),
                )
            } catch (_: Exception) {
            }
        }
        return list
    }
}
