package app.filmy.data

import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/** What Browse lists, going by where a title can be watched in India. */
enum class Availability(val label: String) {
    OutOfCinemas("Out of cinemas"),
    OnOtt("On OTT"),
    Everything("Everything"),
}

/** Listed on a service in India: subscription, free, rented or bought. The listings come from JustWatch. */
private val ON_OTT = mapOf("watch_region" to "IN", "with_watch_monetization_types" to "flatrate|free|ads|rent|buy")

/** The Movie Database (themoviedb.org) client: same calls the web app makes, parsed into plain Kotlin objects. */
class Tmdb(private val settings: Settings) {
    private val base = "https://api.themoviedb.org/3"
    private val img = "https://image.tmdb.org/t/p/"
    private val memo = ConcurrentHashMap<String, Pair<Long, JSONObject>>()
    private val ttl = 10 * 60_000L
    private val CINEMA_RUN_DAYS = 120L

    private fun image(path: String?, size: String): String? = if (path.isNullOrEmpty()) null else "$img$size$path"

    private suspend fun request(path: String, params: Map<String, Any?> = emptyMap()): JSONObject {
        val key = settings.keys.value.tmdb
        if (key.isBlank()) throw ApiException("Add your free TMDB API key in Settings to load films.")
        val url = "$base$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> if (v != null && v.toString().isNotEmpty()) addQueryParameter(k, v.toString()) }
        }
        val cacheKey = url.build().toString()
        memo[cacheKey]?.let { (at, body) -> if (System.currentTimeMillis() - at < ttl) return body }
        val builder = Request.Builder().header("accept", "application/json")
        // v4 "read access tokens" are JWTs; v3 keys are short hex strings.
        if (key.startsWith("eyJ")) builder.header("Authorization", "Bearer $key") else url.addQueryParameter("api_key", key)
        val (code, body) = Http.json(builder.url(url.build()).build())
        if (code !in 200..299) {
            throw ApiException(
                body.optString("status_message").ifEmpty { "TMDB request failed ($code)" },
                code,
            )
        }
        memo[cacheKey] = System.currentTimeMillis() to body
        return body
    }

    private fun movie(m: JSONObject): Movie {
        val genreIds = m.optJSONArray("genre_ids")?.ints()
            ?: m.optJSONArray("genres").objects().map { it.optInt("id") }
        val release = m.optString("release_date", "")
        return Movie(
            id = m.optInt("id"),
            title = m.optString("title").ifEmpty { m.optString("name").ifEmpty { "Untitled" } },
            year = release.take(4),
            // Some descriptions carry an invisible marker that TVs draw as a box.
            overview = m.optString("overview", "").replace("\uFEFF", "").trim(),
            poster = image(m.optStringOrNull("poster_path"), "w342"),
            posterLarge = image(m.optStringOrNull("poster_path"), "w500"),
            backdrop = image(m.optStringOrNull("backdrop_path"), "w1280"),
            rating = m.optDouble("vote_average", 0.0),
            votes = m.optInt("vote_count", 0),
            language = m.optString("original_language", ""),
            genreIds = genreIds,
            popularity = m.optDouble("popularity", 0.0),
            releaseDate = release,
        )
    }

    private fun page(d: JSONObject) = MoviePage(
        results = d.optJSONArray("results").objects().map(::movie).distinctBy { it.id },
        page = d.optInt("page", 1),
        totalPages = minOf(d.optInt("total_pages", 1), 500),
        totalResults = d.optInt("total_results", 0),
    )

    suspend fun trending(page: Int = 1) = page(request("/trending/movie/week", mapOf("page" to page)))

    /**
     * Fewest votes a title needs to be listed in Browse. Regional-language titles get few votes, so they need
     * almost none, except when sorting by rating, where a single 10/10 vote would top the list.
     */
    private fun voteFloor(language: String, sortBy: String) = when {
        language.isEmpty() || language == "en" -> 100
        sortBy.startsWith("vote_average") -> 10
        else -> 1
    }

    suspend fun discover(
        genres: List<Int> = emptyList(),
        language: String = "",
        minRating: Double = 0.0,
        sortBy: String = "popularity.desc",
        page: Int = 1,
        availability: Availability = Availability.Everything,
    ): MoviePage {
        val today = LocalDate.now().toString()
        val found = page(
            request(
                "/discover/movie",
                mapOf(
                    "with_genres" to genres.joinToString("|"),
                    "with_original_language" to language,
                    "vote_average.gte" to if (minRating > 0) minRating else null,
                    "vote_count.gte" to voteFloor(language, sortBy),
                    "primary_release_date.lte" to today,
                    "sort_by" to sortBy,
                    "include_adult" to false,
                    "page" to page,
                ) + if (availability == Availability.OnOtt) ON_OTT else emptyMap(),
            ),
        )
        // TMDB can't ask for this itself, so the page is thinned here; only recent films need a lookup.
        return if (availability == Availability.OutOfCinemas) found.copy(results = onlyOutOfCinemas(found.results)) else found
    }

    private suspend fun onlyOutOfCinemas(films: List<Movie>): List<Movie> = coroutineScope {
        val sem = Semaphore(8)
        films.map { m -> async { sem.withPermit { m.takeIf { outOfCinemas(it) } } } }.mapNotNull { it.await() }
    }

    /** Released films matching any of TMDB's discover filters, most popular first. */
    suspend fun films(filters: Map<String, Any>, page: Int = 1): List<Movie> = page(
        request(
            "/discover/movie",
            mapOf("sort_by" to "popularity.desc", "include_adult" to false, "primary_release_date.lte" to LocalDate.now().toString(), "page" to page) + filters,
        ),
    ).results

    suspend fun search(query: String, page: Int = 1) =
        page(request("/search/movie", mapOf("query" to query, "page" to page, "include_adult" to false)))

    suspend fun recommendations(id: Int): List<Movie> {
        val rec = request("/movie/$id/recommendations").optJSONArray("results").objects()
        if (rec.isNotEmpty()) return rec.map(::movie).distinctBy { it.id }
        return request("/movie/$id/similar").optJSONArray("results").objects().map(::movie).distinctBy { it.id }
    }

    private fun indiaDate(releaseDates: JSONObject?): String? {
        val inr = releaseDates?.optJSONArray("results").objects().firstOrNull { it.optString("iso_3166_1") == "IN" }
        return inr?.optJSONArray("release_dates").objects()
            .filter { it.optInt("type") == 2 || it.optInt("type") == 3 }
            .map { it.optString("release_date").take(10) }
            .sorted()
            .firstOrNull()
    }

    suspend fun details(id: Int): MovieDetails {
        val d = request("/movie/$id", mapOf("append_to_response" to "credits,videos,recommendations,release_dates"))
        val crew = d.optJSONObject("credits")?.optJSONArray("crew").objects()
        val cast = d.optJSONObject("credits")?.optJSONArray("cast").objects()
        val videos = d.optJSONObject("videos")?.optJSONArray("results").objects().filter { it.optString("site") == "YouTube" }
        val trailer = videos.firstOrNull { it.optString("type") == "Trailer" && it.optBoolean("official") }
            ?: videos.firstOrNull { it.optString("type") == "Trailer" }
            ?: videos.firstOrNull()
        val us = d.optJSONObject("release_dates")?.optJSONArray("results").objects().firstOrNull { it.optString("iso_3166_1") == "US" }
        val certification = us?.optJSONArray("release_dates").objects().firstOrNull { it.optString("certification").isNotEmpty() }
            ?.optString("certification").orEmpty()
        val collection = d.optJSONObject("belongs_to_collection")?.let { CollectionRef(it.optInt("id"), it.optString("name")) }
        return MovieDetails(
            movie = movie(d),
            genres = d.optJSONArray("genres").objects().map { Genre(it.optInt("id"), genreName(it.optInt("id")).takeIf { n -> n != "Other" } ?: it.optString("name")) },
            tagline = d.optString("tagline", ""),
            runtime = d.optInt("runtime", 0),
            status = d.optString("status", ""),
            budget = d.optLong("budget", 0),
            revenue = d.optLong("revenue", 0),
            imdbId = d.optStringOrNull("imdb_id"),
            collection = collection,
            releaseDateIN = indiaDate(d.optJSONObject("release_dates")),
            originalTitle = d.optString("original_title", ""),
            productionCompanies = d.optJSONArray("production_companies").objects().map { it.optString("name") },
            certification = certification,
            spokenLanguages = d.optJSONArray("spoken_languages").objects().map { it.optString("english_name") },
            directors = crew.filter { it.optString("job") == "Director" }
                .map { PersonRef(it.optInt("id"), it.optString("name"), image(it.optStringOrNull("profile_path"), "w185"), "Director") },
            writers = crew.filter { it.optString("department") == "Writing" }.map { it.optString("name") }.distinct().take(4),
            cast = cast.distinctBy { it.optInt("id") }.take(18).map { PersonRef(it.optInt("id"), it.optString("name"), image(it.optStringOrNull("profile_path"), "w185"), it.optString("character")) },
            trailerKey = trailer?.optString("key"),
            recommendations = d.optJSONObject("recommendations")?.optJSONArray("results").objects().map(::movie).distinctBy { it.id },
        )
    }

    suspend fun person(id: Int): PersonDetails {
        val p = request("/person/$id", mapOf("append_to_response" to "movie_credits,tv_credits"))
        val credits = p.optJSONObject("movie_credits")
        val shows = p.optJSONObject("tv_credits")
        fun dedupe(list: List<Movie>): List<Movie> {
            val seen = LinkedHashMap<Int, Movie>()
            list.forEach { m ->
                val prev = seen[m.id]
                if (prev == null || (m.character != null && prev.character == null)) seen[m.id] = m
            }
            return seen.values.toList()
        }
        val acting = dedupe(credits?.optJSONArray("cast").objects().map { movie(it).copy(character = it.optString("character").ifEmpty { null }) })
        val directing = dedupe(credits?.optJSONArray("crew").objects().filter { it.optString("job") == "Director" }.map(::movie))
        val parts = shows?.optJSONArray("cast").objects()
        val episodes = parts.groupBy { it.optInt("id") }.mapValues { (_, l) -> l.sumOf { it.optInt("episode_count") } }
        val actingSeries = dedupe(parts.map { series(it).copy(character = it.optString("character").ifEmpty { null }, episodes = episodes[it.optInt("id")] ?: 0) })
        val directingSeries = dedupe(shows?.optJSONArray("crew").objects().filter { it.optString("job") == "Director" || it.optString("job") == "Series Director" }.map(::series))
        return PersonDetails(
            id = p.optInt("id"),
            name = p.optString("name"),
            photo = image(p.optStringOrNull("profile_path"), "h632"),
            bio = p.optString("biography", ""),
            birthday = p.optStringOrNull("birthday"),
            deathday = p.optStringOrNull("deathday"),
            place = p.optStringOrNull("place_of_birth"),
            knownFor = p.optStringOrNull("known_for_department"),
            gender = p.optInt("gender"),
            acting = acting,
            directing = directing,
            actingSeries = actingSeries,
            directingSeries = directingSeries,
        )
    }

    suspend fun collection(id: Int): CollectionInfo {
        val c = request("/collection/$id")
        val parts = c.optJSONArray("parts").objects().map(::movie).distinctBy { it.id }
            .sortedBy { it.releaseDate.ifEmpty { "9999" } }
        return CollectionInfo(
            id = c.optInt("id"),
            name = c.optString("name"),
            overview = c.optString("overview", ""),
            poster = image(c.optStringOrNull("poster_path"), "w500"),
            backdrop = image(c.optStringOrNull("backdrop_path"), "w1280"),
            parts = parts,
        )
    }

    suspend fun searchCollections(query: String): List<CollectionSummary> =
        request("/search/collection", mapOf("query" to query)).optJSONArray("results").objects().distinctBy { it.optInt("id") }.map {
            CollectionSummary(it.optInt("id"), it.optString("name"), image(it.optStringOrNull("poster_path"), "w342"), image(it.optStringOrNull("backdrop_path"), "w780"))
        }

    suspend fun searchPeople(query: String): List<PersonHit> =
        request("/search/person", mapOf("query" to query, "include_adult" to false)).optJSONArray("results").objects().distinctBy { it.optInt("id") }.map {
            PersonHit(it.optInt("id"), it.optString("name"), image(it.optStringOrNull("profile_path"), "w185"), it.optStringOrNull("known_for_department"), it.optDouble("popularity", 0.0))
        }

    /** Films coming to cinemas in India over the next ~4 months, with India-specific dates. */
    suspend fun upcoming(language: String = "", page: Int = 1): MoviePage {
        val today = LocalDate.now()
        val d = request(
            "/discover/movie",
            mapOf(
                "region" to "IN",
                "with_release_type" to "2|3",
                "release_date.gte" to today.toString(),
                "release_date.lte" to today.plusDays(120).toString(),
                "with_original_language" to language,
                "sort_by" to "popularity.desc",
                "include_adult" to false,
                "page" to page,
            ),
        )
        val sem = Semaphore(6)
        val list = coroutineScope {
            d.optJSONArray("results").objects().map(::movie).map { m ->
                async {
                    sem.withPermit {
                        try {
                            m.copy(releaseDate = indiaDate(request("/movie/${m.id}/release_dates")) ?: m.releaseDate)
                        } catch (e: ApiException) {
                            m
                        }
                    }
                }
            }.map { it.await() }
        }
        return MoviePage(
            results = list.filter { it.releaseDate.isNotEmpty() && it.releaseDate >= today.toString() },
            page = d.optInt("page", 1),
            totalPages = minOf(d.optInt("total_pages", 1), 20),
            totalResults = d.optInt("total_results", 0),
        )
    }

    /**
     * Films people are watching right now that you can watch too: today's trending list, then this week's,
     * without anything unreleased or still only in cinemas (those have their own rows).
     */
    suspend fun trendingNow(): List<Movie> = coroutineScope {
        // One list failing shouldn't empty the home screen; only fail if they all do.
        var failure: ApiException? = null
        suspend fun list(load: suspend () -> List<Movie>) = try {
            load()
        } catch (e: ApiException) {
            failure = e
            emptyList()
        }
        val lists = listOf(
            async { list { page(request("/trending/movie/day")).results } },
            async { list { trending(1).results } },
            async { list { trending(2).results } },
        ).map { it.await() }
        if (lists.all { it.isEmpty() }) failure?.let { throw it }
        val today = LocalDate.now().toString()
        val released = lists.flatten().distinctBy { it.id }.filter { it.releaseDate.isNotEmpty() && it.releaseDate <= today }
        onlyOutOfCinemas(released)
    }

    /** Streaming, rentable or out on disc somewhere; or old enough that its cinema run is long over. */
    suspend fun outOfCinemas(m: Movie): Boolean {
        val today = LocalDate.now()
        if (m.releaseDate < today.minusDays(CINEMA_RUN_DAYS).toString()) return true
        return try {
            val d = request("/movie/${m.id}", mapOf("append_to_response" to "release_dates,watch/providers"))
            val india = d.optJSONObject("watch/providers")?.optJSONObject("results")?.optJSONObject("IN")
            val streaming = listOf("flatrate", "free", "ads", "rent", "buy").any { (india?.optJSONArray(it)?.length() ?: 0) > 0 }
            // Release types 4 and 5 are digital and disc.
            streaming || d.optJSONObject("release_dates")?.optJSONArray("results").objects()
                .filter { it.optString("iso_3166_1") == "IN" || it.optString("iso_3166_1") == "US" }
                .flatMap { it.optJSONArray("release_dates").objects() }
                .any { it.optInt("type") >= 4 && it.optInt("type") <= 5 && it.optString("release_date").take(10) <= today.toString() }
        } catch (e: ApiException) {
            false
        }
    }

    /** Films that opened in Indian cinemas in the last few weeks. */
    suspend fun inCinemas(): List<Movie> {
        val today = LocalDate.now()
        return page(
            request(
                "/discover/movie",
                mapOf(
                    "region" to "IN",
                    "with_release_type" to "2|3",
                    "release_date.gte" to today.minusDays(35).toString(),
                    "release_date.lte" to today.toString(),
                    // Leaves out re-releases of old films.
                    "primary_release_date.gte" to today.minusDays(150).toString(),
                    "sort_by" to "popularity.desc",
                    "include_adult" to false,
                ),
            ),
        ).results
    }

    // ---------- series (returned as Movie with a negative id) ----------

    private fun series(m: JSONObject): Movie {
        val first = m.optString("first_air_date", "")
        return movie(m).copy(id = -m.optInt("id"), year = first.take(4), releaseDate = first)
    }

    private fun seriesPage(d: JSONObject) = MoviePage(
        results = d.optJSONArray("results").objects().map(::series).distinctBy { it.id },
        page = d.optInt("page", 1),
        totalPages = minOf(d.optInt("total_pages", 1), 500),
        totalResults = d.optInt("total_results", 0),
    )

    suspend fun trendingSeries(): List<Movie> {
        val today = LocalDate.now().toString()
        return seriesPage(request("/trending/tv/week")).results.filter { it.releaseDate.isNotEmpty() && it.releaseDate <= today }
    }

    suspend fun discoverSeries(
        genres: List<Int> = emptyList(),
        language: String = "",
        minRating: Double = 0.0,
        sortBy: String = "popularity.desc",
        page: Int = 1,
        onOtt: Boolean = false,
    ): MoviePage = seriesPage(
        request(
            "/discover/tv",
            mapOf(
                "with_genres" to genres.joinToString("|"),
                "without_genres" to TV_NOISE_GENRES.filter { it !in genres }.joinToString(","),
                "with_original_language" to language,
                "vote_average.gte" to if (minRating > 0) minRating else null,
                "vote_count.gte" to voteFloor(language, sortBy),
                "first_air_date.lte" to LocalDate.now().toString(),
                "sort_by" to sortBy,
                "include_adult" to false,
                "page" to page,
            ) + if (onOtt) ON_OTT else emptyMap(),
        ),
    )

    suspend fun searchSeries(query: String): List<Movie> =
        seriesPage(request("/search/tv", mapOf("query" to query, "include_adult" to false))).results

    suspend fun seriesRecommendations(id: Int): List<Movie> {
        val tv = abs(id)
        val rec = seriesPage(request("/tv/$tv/recommendations")).results
        return rec.ifEmpty { seriesPage(request("/tv/$tv/similar")).results }
    }

    /** [id] may be the app's negative series id or TMDB's own. */
    suspend fun seriesDetails(id: Int): SeriesDetails {
        val d = request("/tv/${abs(id)}", mapOf("append_to_response" to "aggregate_credits,videos,recommendations,content_ratings"))
        val videos = d.optJSONObject("videos")?.optJSONArray("results").objects().filter { it.optString("site") == "YouTube" }
        val trailer = videos.firstOrNull { it.optString("type") == "Trailer" && it.optBoolean("official") }
            ?: videos.firstOrNull { it.optString("type") == "Trailer" }
            ?: videos.firstOrNull()
        val seasons = d.optJSONArray("seasons").objects().map {
            SeasonSummary(it.optInt("season_number"), it.optString("name"), it.optInt("episode_count"), it.optString("air_date", "").take(4))
        }.filter { it.episodes > 0 }.distinctBy { it.number }
        return SeriesDetails(
            show = series(d),
            genres = d.optJSONArray("genres").objects().map { Genre(it.optInt("id"), it.optString("name")) },
            tagline = d.optString("tagline", ""),
            status = d.optString("status", ""),
            // Specials (season 0) go last.
            seasons = seasons.sortedBy { if (it.number == 0) Int.MAX_VALUE else it.number },
            creators = d.optJSONArray("created_by").objects().map { it.optString("name") },
            networks = d.optJSONArray("networks").objects().map { it.optString("name") },
            originalTitle = d.optString("original_name", ""),
            cast = d.optJSONObject("aggregate_credits")?.optJSONArray("cast").objects().distinctBy { it.optInt("id") }.take(18).map {
                PersonRef(it.optInt("id"), it.optString("name"), image(it.optStringOrNull("profile_path"), "w185"), it.optJSONArray("roles").objects().firstOrNull()?.optString("character").orEmpty())
            },
            trailerKey = trailer?.optString("key"),
            recommendations = d.optJSONObject("recommendations")?.optJSONArray("results").objects().map(::series).distinctBy { it.id },
            episodeRuntime = d.optJSONArray("episode_run_time")?.ints()?.firstOrNull() ?: 0,
            certification = d.optJSONObject("content_ratings")?.optJSONArray("results").objects()
                .firstOrNull { it.optString("iso_3166_1") == "US" }?.optString("rating").orEmpty(),
        )
    }

    suspend fun season(id: Int, number: Int): List<Episode> =
        request("/tv/${abs(id)}/season/$number").optJSONArray("episodes").objects().map {
            Episode(
                season = number,
                number = it.optInt("episode_number"),
                name = it.optString("name"),
                overview = it.optString("overview", ""),
                still = image(it.optStringOrNull("still_path"), "w300"),
                airDate = it.optStringOrNull("air_date").orEmpty(),
                runtime = it.optInt("runtime", 0),
            )
        }.distinctBy { it.number }

    suspend fun imdb(imdbId: String?): ImdbInfo? {
        val key = settings.keys.value.omdb
        if (key.isBlank() || imdbId.isNullOrBlank()) return null
        return try {
            val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder().addQueryParameter("i", imdbId).addQueryParameter("apikey", key).build()
            val (code, d) = Http.json(Request.Builder().url(url).build())
            if (code !in 200..299 || d.optString("Response") == "False") return null
            fun v(k: String) = d.optString(k).takeIf { it.isNotEmpty() && it != "N/A" }
            val rt = d.optJSONArray("Ratings").objects().firstOrNull { it.optString("Source") == "Rotten Tomatoes" }?.optString("Value")
            ImdbInfo(v("imdbRating"), v("imdbVotes"), v("Rated"), v("Awards"), rt)
        } catch (e: Exception) {
            null
        }
    }
}
