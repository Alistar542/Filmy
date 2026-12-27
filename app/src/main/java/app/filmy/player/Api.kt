package app.filmy.player

import app.filmy.Config
import app.filmy.data.objects
import app.filmy.data.optStringOrNull
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/** The kinds of thing the server plays. Each has its own list of providers. */
enum class MediaType(val key: String, val label: String) {
    Anime("anime", "anime"),
    Movie("movie", "movie"),
    Tv("tv", "TV");

    /** The list from Config, which is empty unless the owner filled it in. */
    val configured: List<String>
        get() = when (this) {
            Anime -> Config.animeProviders
            Movie -> Config.movieProviders
            Tv -> Config.tvProviders
        }
}

/** One thing to play. */
sealed class MediaRequest(val type: MediaType) {
    /** [malId] is only needed to look up skip times; without it the times in the stream's answer are used. */
    data class Anime(val anilistId: Int, val episode: Int, val malId: Int? = null) : MediaRequest(MediaType.Anime)
    data class Film(val tmdbId: Int) : MediaRequest(MediaType.Movie)
    data class Show(val tmdbId: Int, val season: Int, val episode: Int) : MediaRequest(MediaType.Tv)
}

data class AudioTrack(val id: String, val name: String, val lang: String, val isDefault: Boolean)

data class Subtitle(val id: String, val language: String, val label: String, val url: String, val isDefault: Boolean)

/** [id] goes in the `server` query parameter; [name] is what the viewer reads. */
data class Source(val id: String, val name: String, val quality: String?)

/** An intro or outro, in milliseconds. */
data class Window(val start: Long, val end: Long) {
    operator fun contains(ms: Long) = ms in start until end
}

data class Resolution(
    /** Absolute address of the playlist. Empty only in a discovery answer that carried none. */
    val url: String,
    val audioTracks: List<AudioTrack>,
    val subtitles: List<Subtitle>,
    val sources: List<Source>,
    val intro: Window?,
    val outro: Window?,
)

object Api {
    private fun base() = Config.BASE_URL.toHttpUrl().newBuilder()

    /** The server answers with paths relative to its own address. */
    fun absolute(url: String): String = when {
        url.startsWith("http://") || url.startsWith("https://") -> url
        else -> Config.BASE_URL.trimEnd('/') + "/" + url.trimStart('/')
    }

    /** The resolve route. A null [server] asks the server to try every provider; only discovery does that. */
    fun play(request: MediaRequest, audio: String, server: String?): HttpUrl {
        val url = base().addPathSegments("api/${request.type.key}/play")
        when (request) {
            is MediaRequest.Anime -> url.addQueryParameter("anilistId", "${request.anilistId}").addQueryParameter("episode", "${request.episode}")
            is MediaRequest.Film -> url.addQueryParameter("tmdb_id", "${request.tmdbId}")
            is MediaRequest.Show -> url.addQueryParameter("tmdb_id", "${request.tmdbId}")
                .addQueryParameter("season", "${request.season}").addQueryParameter("episode", "${request.episode}")
        }
        url.addQueryParameter("audio", audio)
        if (server != null) url.addQueryParameter("server", server)
        return url.build()
    }

    fun skipTimes(malId: Int, episode: Int, durationSeconds: Long): HttpUrl = base()
        .addPathSegments("api/anime/skip-times")
        .addQueryParameter("malId", "$malId")
        .addQueryParameter("episode", "$episode")
        .addQueryParameter("duration", "$durationSeconds")
        .build()

    fun parse(o: JSONObject): Resolution = Resolution(
        url = o.optStringOrNull("m3u8")?.let(::absolute).orEmpty(),
        audioTracks = o.optJSONArray("audioTracks").objects().mapNotNull {
            val id = it.optStringOrNull("id") ?: return@mapNotNull null
            val lang = it.optStringOrNull("lang") ?: id
            AudioTrack(id, it.optStringOrNull("name") ?: Languages.name(lang), lang, it.optBoolean("default"))
        },
        subtitles = o.optJSONArray("subtitles").objects().mapIndexedNotNull { i, it ->
            val url = it.optStringOrNull("url") ?: return@mapIndexedNotNull null
            val language = it.optStringOrNull("language") ?: "und"
            Subtitle(it.optStringOrNull("id") ?: "sub-$i", language, it.optStringOrNull("label") ?: Languages.name(language), absolute(url), it.optBoolean("default"))
        },
        sources = o.optJSONArray("sources").objects().mapNotNull {
            val id = it.optStringOrNull("id") ?: return@mapNotNull null
            Source(id, it.optStringOrNull("server") ?: id, it.optStringOrNull("quality"))
        }.distinctBy { it.id },
        intro = window(o.optJSONObject("intro")),
        outro = window(o.optJSONObject("outro")),
    )

    private fun window(o: JSONObject?): Window? {
        if (o == null) return null
        val start = (o.optDouble("start", -1.0) * 1000).toLong()
        val end = (o.optDouble("end", -1.0) * 1000).toLong()
        return if (start >= 0 && end > start) Window(start, end) else null
    }
}

/** The JSON names languages with two letters, the HLS playlists with three. */
object Languages {
    // Java knows the "terminology" three-letter codes; playlists may use these "bibliographic" ones instead.
    private val bibliographic = mapOf(
        "alb" to "sqi", "arm" to "hye", "baq" to "eus", "bur" to "mya", "chi" to "zho", "cze" to "ces", "dut" to "nld",
        "fre" to "fra", "geo" to "kat", "ger" to "deu", "gre" to "ell", "ice" to "isl", "mac" to "mkd", "mao" to "mri",
        "may" to "msa", "per" to "fas", "rum" to "ron", "slo" to "slk", "tib" to "bod", "wel" to "cym",
    )

    /** "de" -> "deu", "ja" -> "jpn", "ger" -> "deu". Anything unknown comes back unchanged. */
    fun toIso3(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        if (c.length != 2) return bibliographic[c] ?: c
        return try {
            Locale(c).isO3Language.ifEmpty { c }
        } catch (_: java.util.MissingResourceException) {
            c
        }
    }

    fun same(a: String, b: String) = toIso3(a) == toIso3(b)

    fun name(code: String): String = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
}
