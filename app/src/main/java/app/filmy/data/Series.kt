package app.filmy.data

import kotlin.math.abs

/*
 * TV series share the Movie class so that posters, rows, the watchlist and "seen" work for them unchanged.
 * A series has a NEGATIVE id (-TMDB id): TMDB numbers films and series separately, so the two would otherwise clash.
 */
val Movie.isSeries get() = id < 0
val Movie.tmdbId get() = abs(id)

data class EpisodeRef(val season: Int, val episode: Int) {
    val key get() = "$season:$episode"
    val label get() = "S$season E$episode"

    companion object {
        fun parse(key: String): EpisodeRef? {
            val p = key.split(":").mapNotNull { it.toIntOrNull() }
            return if (p.size == 2) EpisodeRef(p[0], p[1]) else null
        }
    }
}

data class SeasonSummary(val number: Int, val name: String, val episodes: Int, val year: String)

data class Episode(
    val season: Int,
    val number: Int,
    val name: String,
    val overview: String,
    val still: String?,
    val airDate: String,
    val runtime: Int,
) {
    val ref get() = EpisodeRef(season, number)
}

data class SeriesDetails(
    /** The series as a Movie (negative id). */
    val show: Movie,
    val genres: List<Genre>,
    val tagline: String,
    val status: String,
    val seasons: List<SeasonSummary>,
    val creators: List<String>,
    val networks: List<String>,
    val originalTitle: String,
    val cast: List<PersonRef>,
    val trailerKey: String?,
    val recommendations: List<Movie>,
    val episodeRuntime: Int,
    val certification: String = "",
)

/** Where you are in one series. Positions are kept per episode, as seconds watched and total seconds. */
data class SeriesProgress(
    val show: Movie,
    val watched: Set<String> = emptySet(),
    val positions: Map<String, Pair<Double, Double>> = emptyMap(),
    /** The episode to offer next: the one you're part-way through, or the one after the last you finished. */
    val current: EpisodeRef? = null,
    val at: Long = 0,
    /** The last episode played was the free YouTube copy. */
    val free: Boolean = false,
)
