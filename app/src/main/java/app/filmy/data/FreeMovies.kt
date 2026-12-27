package app.filmy.data

import android.content.Context
import java.io.File
import java.net.URI
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

sealed interface FreeResult {
    data class Found(val video: FreeVideo) : FreeResult
    data object None : FreeResult
    data object NoKey : FreeResult
}

/**
 * Finds full movies that their rights holders publish for free on YouTube so they can be played inside Filmy.
 * Only official uploads are accepted automatically:
 *  - YouTube flags the video as "licensed content" (uploaded by the content partner who owns it),
 *  - its length matches the film's runtime and its title matches the film,
 *  - embedding is allowed.
 * People can also attach a link themselves.
 */
class FreeMovies(context: Context, private val settings: Settings, private val scope: CoroutineScope) {
    private val file = File(context.filesDir, "free_movies.json")
    private val day = 86_400_000L
    private val foundTtl = 30 * day
    private val noneTtl = 7 * day

    private val _entries = MutableStateFlow(load(file).mapKeys { it.key.toIntOrNull() ?: 0 })
    /** Everything we know, by TMDB id. Observe to refresh badges when a lookup finishes. */
    val entries: StateFlow<Map<Int, FreeVideo>> = _entries.asStateFlow()

    private fun load(file: File): Map<String, FreeVideo> = try {
        val o = JSONObject(file.readText())
        o.keys().asSequence().associate { k ->
            val v = o.getJSONObject(k)
            k to FreeVideo(
                videoId = v.optStringOrNull("videoId"),
                title = v.optString("title"),
                channel = v.optString("channel"),
                producer = v.optBoolean("producer"),
                minutes = v.optInt("minutes"),
                via = v.optString("via", "search"),
                checkedAt = v.optLong("checkedAt"),
            )
        }
    } catch (e: Exception) {
        emptyMap()
    }

    private fun persist() {
        val o = JSONObject()
        _entries.value.forEach { (id, v) -> o.put(id.toString(), toJson(v)) }
        scope.launch(Dispatchers.IO) { try { file.writeText(o.toString()) } catch (_: Exception) {} }
    }

    private fun toJson(v: FreeVideo) = JSONObject().put("videoId", v.videoId ?: JSONObject.NULL).put("title", v.title)
        .put("channel", v.channel).put("producer", v.producer).put("minutes", v.minutes).put("via", v.via).put("checkedAt", v.checkedAt)

    private fun save(id: Int, v: FreeVideo?) {
        _entries.update { if (v == null) it - id else it + (id to v.copy(checkedAt = System.currentTimeMillis())) }
        persist()
    }

    /** A usable cached answer, or null when we should look again. */
    fun cached(id: Int): FreeVideo? {
        val e = _entries.value[id] ?: return null
        if (e.via == "manual") return e
        val ttl = if (e.found) foundTtl else noneTtl
        return if (System.currentTimeMillis() - e.checkedAt < ttl) e else null
    }

    fun known(id: Int): FreeVideo? = cached(id)?.takeIf { it.found }

    // ---------- text matching ----------

    private fun norm(s: String?): String =
        Normalizer.normalize((s ?: "").lowercase(), Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f]"), "")
            .replace("&", " and ")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    private val companyNoise = Regex("\\b(the|studios?|films?|pictures?|productions?|production|entertainment|media|movies?|pvt|private|ltd|limited|llp|inc|co|company|official|channel|india|tv)\\b")
    private fun companyCore(s: String) = norm(s).replace(companyNoise, " ").replace(Regex("\\s+"), " ").trim()
    private val notAFilm = Regex("\\b(trailer|teaser|review|reaction|explained|explanation|scene|scenes|climax|song|songs|jukebox|making|interview|promo|recap|spoof|shorts)\\b")

    private fun isoMinutes(iso: String?): Double {
        val m = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?").find(iso ?: "") ?: return 0.0
        fun g(i: Int) = m.groupValues[i].toDoubleOrNull() ?: 0.0
        return g(1) * 1440 + g(2) * 60 + g(3) + g(4) / 60
    }

    private data class Judgement(val ok: Boolean, val producer: Boolean = false, val minutes: Int = 0)

    private fun judge(d: MovieDetails, v: JSONObject): Judgement {
        val snippet = v.optJSONObject("snippet") ?: return Judgement(false)
        val title = norm(snippet.optString("title"))
        val want = norm(d.movie.title)
        val original = norm(d.originalTitle)
        if (!(title.contains(want) || (original.isNotEmpty() && title.contains(original)))) return Judgement(false)
        if (notAFilm.containsMatchIn(title)) return Judgement(false)
        val content = v.optJSONObject("contentDetails")
        if (content == null || !content.optBoolean("licensedContent")) return Judgement(false)
        v.optJSONObject("status")?.let { if (!it.optBoolean("embeddable", true) || it.optString("privacyStatus") != "public") return Judgement(false) }
        val mins = isoMinutes(content.optString("duration"))
        if (d.runtime > 0) {
            if (abs(mins - d.runtime) > max(12.0, d.runtime * 0.15)) return Judgement(false)
        } else if (mins < 60) return Judgement(false)
        val channel = companyCore(snippet.optString("channelTitle"))
        val producer = d.productionCompanies.any { c ->
            val core = companyCore(c)
            core.length >= 4 && channel.length >= 4 && (channel.contains(core) || core.contains(channel))
        }
        return Judgement(true, producer, mins.roundToInt())
    }

    // ---------- lookup ----------

    private val inflight = HashMap<Int, Deferred<FreeResult>>()

    /** Known or found free upload; [FreeResult.NoKey] when we can't look. Throws [ApiException] on a failed lookup. */
    suspend fun find(d: MovieDetails, force: Boolean = false): FreeResult {
        val id = d.movie.id
        // A film that isn't out yet can't have an official free copy, whatever an upload's title says.
        val release = d.releaseDateIN ?: d.movie.releaseDate
        if (release > java.time.LocalDate.now().toString() && _entries.value[id]?.via != "manual") {
            if (id in _entries.value) save(id, null)
            return FreeResult.None
        }
        if (!force) cached(id)?.let { return if (it.found) FreeResult.Found(it) else FreeResult.None }
        val key = settings.keys.value.youtube
        if (key.isBlank()) return FreeResult.NoKey
        val job = synchronized(inflight) {
            inflight.getOrPut(id) {
                scope.async {
                    try {
                        search(d, key)
                    } finally {
                        synchronized(inflight) { inflight.remove(id) }
                    }
                }
            }
        }
        return job.await()
    }

    private suspend fun search(d: MovieDetails, key: String): FreeResult {
        val id = d.movie.id
        val q = "${d.movie.title} ${d.movie.year} full movie"
        val sUrl = "https://www.googleapis.com/youtube/v3/search".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet").addQueryParameter("type", "video").addQueryParameter("maxResults", "10")
            .addQueryParameter("videoEmbeddable", "true").addQueryParameter("videoDuration", "long")
            .addQueryParameter("q", q).addQueryParameter("key", key).build()
        val (sCode, sd) = Http.json(Request.Builder().url(sUrl).build())
        if (sCode !in 200..299) throw ApiException(sd.optJSONObject("error")?.optString("message") ?: "YouTube search failed ($sCode)", sCode)
        val ids = sd.optJSONArray("items").objects().mapNotNull { it.optJSONObject("id")?.optStringOrNull("videoId") }
        if (ids.isEmpty()) {
            save(id, FreeVideo(via = "search"))
            return FreeResult.None
        }
        val vUrl = "https://www.googleapis.com/youtube/v3/videos".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet,contentDetails,status").addQueryParameter("id", ids.joinToString(","))
            .addQueryParameter("key", key).build()
        val (vCode, vd) = Http.json(Request.Builder().url(vUrl).build())
        if (vCode !in 200..299) throw ApiException(vd.optJSONObject("error")?.optString("message") ?: "YouTube lookup failed ($vCode)", vCode)
        val accepted = vd.optJSONArray("items").objects()
            .map { it to judge(d, it) }
            .filter { it.second.ok }
            .sortedByDescending { it.second.producer }
        if (accepted.isEmpty()) {
            save(id, FreeVideo(via = "search"))
            return FreeResult.None
        }
        val (v, j) = accepted.first()
        val sn = v.getJSONObject("snippet")
        val entry = FreeVideo(v.optString("id"), sn.optString("title"), sn.optString("channelTitle"), j.producer, j.minutes, "search")
        save(id, entry)
        return FreeResult.Found(entry)
    }

    // ---------- series episodes ----------
    // Looked up only when you press Play on an episode (a YouTube search costs a lot of the daily quota).

    private val episodeFile = File(context.filesDir, "free_episodes.json")
    private val episodes: MutableMap<String, FreeVideo> = load(episodeFile).toMutableMap()

    private fun episodeKey(show: Movie, ref: EpisodeRef) = "${show.tmdbId}:${ref.key}"

    private fun saveEpisode(key: String, v: FreeVideo) {
        synchronized(episodes) {
            episodes[key] = v.copy(checkedAt = System.currentTimeMillis())
            val o = JSONObject()
            episodes.forEach { (k, e) -> o.put(k, toJson(e)) }
            try { episodeFile.writeText(o.toString()) } catch (_: Exception) {}
        }
    }

    private fun cachedEpisode(key: String): FreeVideo? {
        val e = synchronized(episodes) { episodes[key] } ?: return null
        if (e.via == "manual") return e
        return if (System.currentTimeMillis() - e.checkedAt < (if (e.found) foundTtl else noneTtl)) e else null
    }

    fun knownEpisode(show: Movie, ref: EpisodeRef): FreeVideo? = cachedEpisode(episodeKey(show, ref))?.takeIf { it.found }

    /** Like [find], for one episode: an official upload naming the series and this episode number. */
    suspend fun findEpisode(show: Movie, episode: Episode, runtime: Int): FreeResult {
        val key = episodeKey(show, episode.ref)
        cachedEpisode(key)?.let { return if (it.found) FreeResult.Found(it) else FreeResult.None }
        val apiKey = settings.keys.value.youtube
        if (apiKey.isBlank()) return FreeResult.NoKey
        val season = if (episode.season > 1) " season ${episode.season}" else ""
        val sUrl = "https://www.googleapis.com/youtube/v3/search".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet").addQueryParameter("type", "video").addQueryParameter("maxResults", "15")
            .addQueryParameter("videoEmbeddable", "true")
            .addQueryParameter("q", "${show.title}$season episode ${episode.number}").addQueryParameter("key", apiKey).build()
        val (sCode, sd) = Http.json(Request.Builder().url(sUrl).build())
        if (sCode !in 200..299) throw ApiException(sd.optJSONObject("error")?.optString("message") ?: "YouTube search failed ($sCode)", sCode)
        val ids = sd.optJSONArray("items").objects().mapNotNull { it.optJSONObject("id")?.optStringOrNull("videoId") }
        var accepted: Pair<JSONObject, Int>? = null
        if (ids.isNotEmpty()) {
            val vUrl = "https://www.googleapis.com/youtube/v3/videos".toHttpUrl().newBuilder()
                .addQueryParameter("part", "snippet,contentDetails,status").addQueryParameter("id", ids.joinToString(","))
                .addQueryParameter("key", apiKey).build()
            val (vCode, vd) = Http.json(Request.Builder().url(vUrl).build())
            if (vCode !in 200..299) throw ApiException(vd.optJSONObject("error")?.optString("message") ?: "YouTube lookup failed ($vCode)", vCode)
            accepted = vd.optJSONArray("items").objects().firstNotNullOfOrNull { v ->
                judgeEpisode(show, episode, runtime, v)?.let { v to it }
            }
        }
        val (v, minutes) = accepted ?: run {
            saveEpisode(key, FreeVideo(via = "search"))
            return FreeResult.None
        }
        val sn = v.getJSONObject("snippet")
        val entry = FreeVideo(v.optString("id"), sn.optString("title"), sn.optString("channelTitle"), minutes = minutes)
        saveEpisode(key, entry)
        return FreeResult.Found(entry)
    }

    /** The video's length in minutes if it is this episode, else null. */
    private fun judgeEpisode(show: Movie, episode: Episode, runtime: Int, v: JSONObject): Int? {
        val title = norm(v.optJSONObject("snippet")?.optString("title"))
        val name = norm(show.title)
        if (name.isEmpty() || !" $title ".contains(" $name ") || notAFilm.containsMatchIn(title.replace(name, " "))) return null
        val n = episode.number
        val s = episode.season
        // "episode 3", "ep 03", "e3", "s02e03"
        if (!Regex("\\b(?:episode|ep|e|s0*${s}e)\\s*0*$n\\b").containsMatchIn(title)) return null
        val named = Regex("\\b(?:season\\s*|s)0*(\\d{1,2})(?=\\b|e\\d)").find(title)?.groupValues?.get(1)?.toIntOrNull()
        if (named != null && named != s) return null
        if (named == null && s > 1) return null
        val content = v.optJSONObject("contentDetails") ?: return null
        if (!content.optBoolean("licensedContent")) return null
        v.optJSONObject("status")?.let { if (!it.optBoolean("embeddable", true) || it.optString("privacyStatus") != "public") return null }
        val mins = isoMinutes(content.optString("duration"))
        val want = if (episode.runtime > 0) episode.runtime else runtime
        if (want > 0) {
            if (abs(mins - want) > max(8.0, want * 0.3)) return null
        } else if (mins < 10) return null
        return mins.roundToInt()
    }

    suspend fun attachEpisodeLink(show: Movie, ref: EpisodeRef, input: String): FreeVideo =
        verifyLink(input).also { saveEpisode(episodeKey(show, ref), it) }

    fun dismissEpisode(show: Movie, ref: EpisodeRef) = saveEpisode(episodeKey(show, ref), FreeVideo(via = "manual"))

    // ---------- manual links ----------

    fun youtubeId(input: String): String? {
        val s = input.trim()
        if (Regex("^[\\w-]{11}$").matches(s)) return s
        return try {
            val u = URI(if (s.startsWith("http")) s else "https://$s")
            val host = u.host?.removePrefix("www.").orEmpty()
            val query = u.query.orEmpty().split("&").associate { it.substringBefore("=") to it.substringAfter("=", "") }
            when {
                host == "youtu.be" -> u.path.removePrefix("/").take(11).takeIf { it.length == 11 }
                host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com") ->
                    query["v"]?.take(11)?.takeIf { it.length == 11 }
                        ?: Regex("/(embed|shorts|live|v)/([\\w-]{11})").find(u.path.orEmpty())?.groupValues?.get(2)
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Checks the video exists and allows embedding (public oEmbed endpoint, no key), then remembers it. */
    suspend fun attachLink(movieId: Int, input: String): FreeVideo = verifyLink(input).also { save(movieId, it) }

    private suspend fun verifyLink(input: String): FreeVideo {
        val videoId = youtubeId(input) ?: throw ApiException("That doesn't look like a YouTube link.")
        val url = "https://www.youtube.com/oembed".toHttpUrl().newBuilder()
            .addQueryParameter("format", "json")
            .addQueryParameter("url", "https://www.youtube.com/watch?v=$videoId").build()
        Http.call(Request.Builder().url(url).build()).use { res ->
            if (res.code == 401 || res.code == 403) throw ApiException("The owner of this video doesn't allow it to play on other sites.")
            if (!res.isSuccessful) throw ApiException("Couldn't find that YouTube video. Check the link.")
            val d = JSONObject(res.body?.string().orEmpty())
            return FreeVideo(videoId, d.optString("title"), d.optString("author_name"), via = "manual")
        }
    }

    /** "That's not right": remember there is no free upload for this film on this device. */
    fun dismiss(id: Int) = save(id, FreeVideo(via = "manual"))
    fun forget(id: Int) = save(id, null)
}
