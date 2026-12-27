package app.filmy.data

val GENRES = listOf(
    Genre(28, "Action"), Genre(12, "Adventure"), Genre(16, "Animation"), Genre(35, "Comedy"),
    Genre(80, "Crime"), Genre(99, "Documentary"), Genre(18, "Drama"), Genre(10751, "Family"),
    Genre(14, "Fantasy"), Genre(36, "History"), Genre(27, "Horror"), Genre(10402, "Music"),
    Genre(9648, "Mystery"), Genre(10749, "Romance"), Genre(878, "Sci-Fi"), Genre(53, "Thriller"),
    Genre(10752, "War"), Genre(37, "Western"),
)

/** TMDB's genre list for series differs from the film one. */
val TV_GENRES = listOf(
    Genre(10759, "Action & Adventure"), Genre(16, "Animation"), Genre(35, "Comedy"), Genre(80, "Crime"),
    Genre(99, "Documentary"), Genre(18, "Drama"), Genre(10751, "Family"), Genre(10762, "Kids"),
    Genre(9648, "Mystery"), Genre(10763, "News"), Genre(10764, "Reality"), Genre(10765, "Sci-Fi & Fantasy"),
    Genre(10766, "Soap"), Genre(10767, "Talk"), Genre(10768, "War & Politics"), Genre(37, "Western"),
)

/** Daily soaps, talk, news and reality shows swamp "popular series"; leave them out unless asked for. */
val TV_NOISE_GENRES = listOf(10763, 10764, 10766, 10767)

/** Series genres that have a different number for films, so taste carries over between the two. */
private val TV_TO_MOVIE = mapOf(10759 to listOf(28, 12), 10765 to listOf(878, 14), 10768 to listOf(10752))
fun asMovieGenres(id: Int): List<Int> = TV_TO_MOVIE[id] ?: listOf(id)
fun asTvGenre(id: Int): Int? = TV_TO_MOVIE.entries.firstOrNull { id in it.value }?.key ?: id.takeIf { g -> TV_GENRES.any { it.id == g } }

private val genreMap = (GENRES + TV_GENRES).associate { it.id to it.name }
fun genreName(id: Int): String = genreMap[id] ?: "Other"

data class Language(val code: String, val name: String)

val LANGUAGES = listOf(
    Language("en", "English"), Language("hi", "Hindi"), Language("ml", "Malayalam"),
    Language("ta", "Tamil"), Language("te", "Telugu"), Language("kn", "Kannada"),
    Language("bn", "Bengali"), Language("mr", "Marathi"), Language("ko", "Korean"),
    Language("ja", "Japanese"), Language("zh", "Chinese"), Language("fr", "French"),
    Language("es", "Spanish"), Language("de", "German"), Language("it", "Italian"),
    Language("pt", "Portuguese"), Language("tr", "Turkish"),
)

fun languageName(code: String): String {
    if (code.isBlank()) return "—"
    LANGUAGES.firstOrNull { it.code == code }?.let { return it.name }
    return try {
        java.util.Locale(code).getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { code.uppercase() }
    } catch (e: Exception) {
        code.uppercase()
    }
}

data class SortOption(val value: String, val label: String)

val SORTS = listOf(
    SortOption("popularity.desc", "Most popular"),
    SortOption("vote_average.desc", "Highest rated"),
    SortOption("primary_release_date.desc", "Newest"),
    SortOption("revenue.desc", "Box office"),
)

val TV_SORTS = listOf(
    SortOption("popularity.desc", "Most popular"),
    SortOption("vote_average.desc", "Highest rated"),
    SortOption("first_air_date.desc", "Newest"),
)

data class Mood(val label: String, val genres: List<Int>)

val MOODS = listOf(
    Mood("Edge of my seat", listOf(53, 9648)),
    Mood("A good cry", listOf(18, 10749)),
    Mood("Mind-bending", listOf(878, 9648)),
    Mood("A big laugh", listOf(35)),
    Mood("Pure adrenaline", listOf(28, 12)),
    Mood("Getting scared", listOf(27)),
    Mood("Animated wonder", listOf(16, 14)),
    Mood("A true story", listOf(36, 99)),
)

data class Franchise(val query: String, val group: String, val must: String? = null)

/** Well-known franchises, looked up on TMDB by name. Anything TMDB lacks as a collection is skipped. */
val FEATURED_FRANCHISES = listOf(
    Franchise("Baahubali", "Indian"), Franchise("K.G.F", "Indian"), Franchise("Pushpa", "Indian"),
    Franchise("Drishyam", "Indian"), Franchise("Dhoom", "Indian"), Franchise("Munna Bhai", "Indian"),
    Franchise("Golmaal", "Indian"), Franchise("Singham", "Indian"), Franchise("Krrish", "Indian"),
    Franchise("Hera Pheri", "Indian"), Franchise("Housefull", "Indian"), Franchise("Tiger", "Indian", "tiger"),
    Franchise("Stree", "Indian"), Franchise("Lucifer", "Indian"),
    Franchise("The Lord of the Rings", "Hollywood"), Franchise("Harry Potter", "Hollywood"),
    Franchise("Star Wars", "Hollywood"), Franchise("The Dark Knight", "Hollywood"),
    Franchise("The Matrix", "Hollywood"), Franchise("Dune", "Hollywood"), Franchise("John Wick", "Hollywood"),
    Franchise("Mission: Impossible", "Hollywood"), Franchise("The Godfather", "Hollywood"),
    Franchise("Back to the Future", "Hollywood"), Franchise("Jurassic Park", "Hollywood"),
    Franchise("Indiana Jones", "Hollywood"), Franchise("Pirates of the Caribbean", "Hollywood"),
    Franchise("The Avengers", "Hollywood"), Franchise("Fast & Furious", "Hollywood"),
    Franchise("The Hunger Games", "Hollywood"), Franchise("The Bourne", "Hollywood"),
    Franchise("Mad Max", "Hollywood"), Franchise("Alien", "Hollywood"), Franchise("The Terminator", "Hollywood"),
    Franchise("Spider-Verse", "Animation"), Franchise("Toy Story", "Animation"),
    Franchise("How to Train Your Dragon", "Animation"), Franchise("Kung Fu Panda", "Animation"),
    Franchise("Shrek", "Animation"), Franchise("Despicable Me", "Animation"), Franchise("Frozen", "Animation"),
    Franchise("Inside Out", "Animation"),
)

val PROFILE_COLORS = listOf(0xFFFF5A1F, 0xFFFFC94A, 0xFF3DE0FF, 0xFF7AFFC1, 0xFFB18CFF, 0xFFFF7AA8, 0xFFC3FF3D, 0xFFEFE3CB)
