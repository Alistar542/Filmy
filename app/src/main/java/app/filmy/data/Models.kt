package app.filmy.data

import org.json.JSONArray
import org.json.JSONObject

data class Movie(
    val id: Int,
    val title: String,
    val year: String = "",
    val overview: String = "",
    val poster: String? = null,
    val posterLarge: String? = null,
    val backdrop: String? = null,
    val rating: Double = 0.0,
    val votes: Int = 0,
    val language: String = "",
    val genreIds: List<Int> = emptyList(),
    val popularity: Double = 0.0,
    val releaseDate: String = "",
    /** Titles this was suggested because of (recommendations only). */
    val because: List<String> = emptyList(),
    /** Role played (person filmographies only). */
    val character: String? = null,
    /** How many episodes of a series they were in (person filmographies only). */
    val episodes: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("year", year); put("overview", overview)
        put("poster", poster ?: JSONObject.NULL); put("posterLarge", posterLarge ?: JSONObject.NULL)
        put("backdrop", backdrop ?: JSONObject.NULL)
        put("rating", rating); put("votes", votes); put("language", language)
        put("genreIds", JSONArray(genreIds)); put("popularity", popularity)
        put("releaseDate", releaseDate)
    }

    companion object {
        fun fromJson(o: JSONObject): Movie = Movie(
            id = o.optInt("id"),
            title = o.optString("title", "Untitled"),
            year = o.optString("year", ""),
            overview = o.optString("overview", ""),
            poster = o.optStringOrNull("poster"),
            posterLarge = o.optStringOrNull("posterLarge"),
            backdrop = o.optStringOrNull("backdrop"),
            rating = o.optDouble("rating", 0.0),
            votes = o.optInt("votes", 0),
            language = o.optString("language", ""),
            genreIds = o.optJSONArray("genreIds").ints(),
            popularity = o.optDouble("popularity", 0.0),
            releaseDate = o.optString("releaseDate", ""),
        )
    }
}

fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).takeIf { it.isNotEmpty() && it != "null" }

fun JSONArray?.ints(): List<Int> = if (this == null) emptyList() else List(length()) { optInt(it) }
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else List(length()) { getJSONObject(it) }

data class Genre(val id: Int, val name: String)

data class PersonRef(val id: Int, val name: String, val photo: String?, val role: String = "")

data class CollectionRef(val id: Int, val name: String)

data class MovieDetails(
    val movie: Movie,
    val genres: List<Genre>,
    val tagline: String,
    val runtime: Int,
    val status: String,
    val budget: Long,
    val revenue: Long,
    val imdbId: String?,
    val collection: CollectionRef?,
    val releaseDateIN: String?,
    val originalTitle: String,
    val productionCompanies: List<String>,
    val certification: String,
    val spokenLanguages: List<String>,
    val directors: List<PersonRef>,
    val writers: List<String>,
    val cast: List<PersonRef>,
    val trailerKey: String?,
    val recommendations: List<Movie>,
)

data class PersonDetails(
    val id: Int,
    val name: String,
    val photo: String?,
    val bio: String,
    val birthday: String?,
    val deathday: String?,
    val place: String?,
    val knownFor: String?,
    /** TMDB: 1 woman, 2 man, anything else unsaid. */
    val gender: Int,
    val acting: List<Movie>,
    val directing: List<Movie>,
    val actingSeries: List<Movie> = emptyList(),
    val directingSeries: List<Movie> = emptyList(),
)

data class CollectionInfo(
    val id: Int,
    val name: String,
    val overview: String,
    val poster: String?,
    val backdrop: String?,
    val parts: List<Movie>,
)

data class CollectionSummary(val id: Int, val name: String, val poster: String?, val backdrop: String?, val group: String = "")

data class MoviePage(val results: List<Movie>, val page: Int, val totalPages: Int, val totalResults: Int)

data class PersonHit(val id: Int, val name: String, val photo: String?, val knownFor: String?, val popularity: Double)

data class ImdbInfo(val rating: String?, val votes: String?, val rated: String?, val awards: String?, val rottenTomatoes: String?)

data class FreeVideo(
    val videoId: String? = null,
    val title: String = "",
    val channel: String = "",
    val producer: Boolean = false,
    val minutes: Int = 0,
    /** search | manual | curated */
    val via: String = "search",
    val checkedAt: Long = System.currentTimeMillis(),
) {
    val found get() = videoId != null
}

data class Profile(val id: String, val name: String, val color: Long, val createdAt: Long = System.currentTimeMillis())

data class ProgressEntry(val t: Double, val d: Double, val at: Long, val movie: Movie, val episode: EpisodeRef? = null,
    /** Last watched as the free YouTube copy, not from a source or server. */
    val free: Boolean = false,
) {
    val fraction get() = if (d > 0) (t / d).toFloat() else 0f
    val minutesLeft get() = maxOf(1, ((d - t) / 60).toInt())
}

data class LibraryEntry(val movie: Movie, val at: Long)
