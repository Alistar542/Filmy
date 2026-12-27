package app.filmy.data

import app.filmy.player.ResolveEvent
import app.filmy.player.seconds
import android.content.Context
import app.filmy.player.Languages
import app.filmy.player.Subtitle
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** One entry of the sources file: where this person's own (or licensed) video files are. */
data class VideoSource(
    val name: String,
    val movie: String?,
    val episode: String?,
    /** Put into {server}, tried in order. Empty: the address is used without one. */
    val movieServers: List<String> = emptyList(),
    val episodeServers: List<String> = emptyList(),
    /** Where the video link is in a JSON answer: field names and list positions joined by dots. */
    val stream: String = "url",
)

/** One address that can be tried: a source, with one of its servers if it lists any. */
data class SourceChoice(val label: String, val url: String, val stream: String, val key: String)

/** Another copy of the same title that the source listed: a different language or picture size. */
data class VideoStream(
    val url: String,
    val server: String,
    /** Picture height; 0 when the stream adapts by itself or doesn't say. */
    val height: Int,
    /** Language codes of the sound in it. */
    val audio: List<String>,
)

/** A video file or stream that answered, ready for the player. */
data class DirectVideo(
    val url: String,
    val source: String,
    val mime: String?,
    val subtitles: List<Subtitle> = emptyList(),
    val streams: List<VideoStream> = emptyList(),
    /** Language codes the source says this one carries. */
    val audio: List<String> = emptyList(),
    /** The language the title was made in, if the source says. */
    val original: String? = null,
)

/** The stream to use out of several in one language: the sharpest up to 1080p, as TVs here show no more. */
fun List<VideoStream>.best(): List<VideoStream> =
    sortedBy { s -> val h = if (s.height == 0) 1080 else s.height; if (h <= 1080) 1080 - h else h }

/** [problem] explains why nothing was found, when a source misbehaved rather than simply not having it. */
data class SourceLookup(val video: DirectVideo? = null, val problem: String? = null)

/**
 * Video sources from a JSON file the person provides, by web address or by importing it:
 *
 *     { "sources": [ { "name": "My server",
 *                      "movie":   "https://host/movies/{tmdbId}.mp4",
 *                      "episode": "https://host/tv/{tmdbId}/s{season}e{episode}.mp4" } ] }
 *
 * A source may also have "servers" (or "movieServers" / "episodeServers") to fill {server} with, and
 * "stream", the place of the link in a JSON answer. android-native/sources.json explains every field.
 *
 * Addresses must lead to a video file or stream (or JSON pointing to one). Web pages and web players are
 * refused. Sources, and their servers, are tried in order; the first that answers is played.
 */
class Sources(context: Context, private val scope: CoroutineScope) {
    private val file = File(context.filesDir, "sources.json")
    private val prefs = context.getSharedPreferences("filmy.sources", Context.MODE_PRIVATE)
    private val assets = context.assets
    private val lan = Lan(context)

    /** What is wrong with the built-in file, if something is. */
    var builtInProblem: String? = null
        private set

    private val _custom = MutableStateFlow(false)

    /** True while a file loaded in Settings stands in for the built-in one. */
    val custom: StateFlow<Boolean> = _custom.asStateFlow()

    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<VideoSource>> = _list.asStateFlow()

    /** Where the file was fetched from; empty when it was imported (or there is none). */
    val address: String get() = prefs.getString("address", "").orEmpty()

    private val found = ConcurrentHashMap<String, Pair<Long, DirectVideo>>()
    private val ttl = 10 * 60_000L

    /** The file loaded in Settings if there is a good one, else the one built into the app. */
    private fun load(): List<VideoSource> {
        if (file.exists()) {
            try {
                return parse(file.readText()).also { _custom.value = true }
            } catch (_: Exception) {
            }
        }
        return builtIn()
    }

    private fun builtIn(): List<VideoSource> = try {
        parse(assets.open("sources.json").bufferedReader().use { it.readText() })
    } catch (e: ApiException) {
        builtInProblem = e.message
        emptyList()
    } catch (_: IOException) {
        emptyList() // built without one
    }

    // ---------- the file ----------

    /** Reads and checks a sources file; throws [ApiException] saying what is wrong with it. */
    fun parse(text: String): List<VideoSource> {
        if (text.length > MAX_FILE) throw ApiException("That file is too large to be a sources file.")
        val array = try {
            JSONObject(text).getJSONArray("sources")
        } catch (e: Exception) {
            throw ApiException("The file must be JSON with a \"sources\" list.")
        }
        if (array.length() == 0) throw ApiException("The file has no sources in it.")
        if (array.length() > MAX_SOURCES) throw ApiException("Keep it to $MAX_SOURCES sources or fewer.")
        return List(array.length()) { i ->
            val o = array.optJSONObject(i) ?: throw ApiException("Source ${i + 1} isn't an object.")
            val name = o.optString("name").trim().ifEmpty { throw ApiException("Source ${i + 1} needs a \"name\".") }
            val movie = o.optStringOrNull("movie")?.trim()
            val episode = o.optStringOrNull("episode")?.trim()
            if (movie == null && episode == null) throw ApiException("$name needs a \"movie\" or \"episode\" address.")
            val shared = servers(name, o, "servers")
            val movieServers = servers(name, o, "movieServers").ifEmpty { shared }
            val episodeServers = servers(name, o, "episodeServers").ifEmpty { shared }
            movie?.let { checkTemplate(name, it, forEpisode = false, movieServers) }
            episode?.let { checkTemplate(name, it, forEpisode = true, episodeServers) }
            val stream = o.optStringOrNull("stream")?.trim()?.ifEmpty { null } ?: "url"
            VideoSource(name, movie, episode, movieServers, episodeServers, stream)
        }
    }

    private fun servers(name: String, o: JSONObject, field: String): List<String> {
        if (!o.has(field)) return emptyList()
        val array = o.optJSONArray(field) ?: throw ApiException("$name: \"$field\" must be a list, like [\"one\", \"two\"].")
        if (array.length() > MAX_SERVERS) throw ApiException("$name: keep \"$field\" to $MAX_SERVERS or fewer.")
        return List(array.length()) { array.optString(it).trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun checkTemplate(name: String, template: String, forEpisode: Boolean, servers: List<String>) {
        val used = Regex("\\{([^}]*)\\}").findAll(template).map { it.groupValues[1] }.toSet()
        val allowed = if (forEpisode) setOf("tmdbId", "season", "season2", "episode", "episode2", "server") else setOf("tmdbId", "server")
        (used - allowed).firstOrNull()?.let { throw ApiException("$name: {$it} isn't a placeholder Filmy knows.") }
        if ("tmdbId" !in used) throw ApiException("$name: every address needs {tmdbId}.")
        if (forEpisode && (used.none { it.startsWith("season") } || used.none { it.startsWith("episode") })) {
            throw ApiException("$name: an episode address needs {season} and {episode}.")
        }
        if (servers.isNotEmpty() && "server" !in used) throw ApiException("$name lists servers, so its addresses need {server}.")
        val address = if (servers.isEmpty()) withoutServer(template) else template.replace("{server}", "x")
        if ("{server}" in address) throw ApiException("$name: list some servers, or take {server} out of the address.")
        val url = fill(address, 1, EpisodeRef(1, 1)).toHttpUrlOrNull() ?: throw ApiException("$name: that isn't a web address.")
        if (!safe(url)) throw ApiException("$name: use https. Plain http is allowed only for a server on your home network.")
    }

    /** https anywhere; http only to this device or the home network. */
    private fun safe(url: HttpUrl): Boolean {
        if (url.isHttps) return true
        val host = url.host
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan")) return true
        val ip = host.split(".").mapNotNull { it.toIntOrNull() }
        if (ip.size != 4 || host.count { it == '.' } != 3) return false
        return ip[0] == 10 || ip[0] == 127 || (ip[0] == 192 && ip[1] == 168) || (ip[0] == 172 && ip[1] in 16..31)
    }

    /** With no servers listed, "something={server}" is dropped from the query. */
    private fun withoutServer(template: String) =
        template.replace(Regex("(?<=[?&])[^=&?/]+=\\{server\\}(&|$)"), "").trimEnd('?', '&')

    private fun fill(template: String, id: Int, ref: EpisodeRef?): String {
        var s = template.replace("{tmdbId}", id.toString())
        if (ref != null) {
            s = s.replace("{season2}", "%02d".format(ref.season)).replace("{season}", ref.season.toString())
                .replace("{episode2}", "%02d".format(ref.episode)).replace("{episode}", ref.episode.toString())
        }
        return s
    }

    /** Checks [text] and starts using it. [from] is its web address, if it has one. */
    fun use(text: String, from: String = "") {
        val parsed = parse(text)
        file.writeText(text)
        prefs.edit().putString("address", from).apply()
        found.clear()
        _custom.value = true
        _list.value = parsed
    }

    suspend fun useAddress(address: String) {
        val url = address.trim().toHttpUrlOrNull() ?: throw ApiException("That isn't a web address. Start it with https://")
        if (!safe(url)) throw ApiException("Use https. Plain http is allowed only for a server on your home network.")
        val text = withContext(Dispatchers.IO) {
            Http.call(Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK).build()).use { res ->
                if (!res.isSuccessful) throw ApiException("The sources file address answered ${res.code}.")
                // Never read more than a sources file could be.
                val source = res.body?.source() ?: throw ApiException("The address sent nothing.")
                source.request(MAX_FILE + 1L)
                source.buffer.readUtf8(minOf(source.buffer.size, MAX_FILE + 1L))
            }
        }
        use(text, url.toString())
    }

    /** Picks up changes to a file kept on the web; the last good copy stays if that fails. */
    fun refresh() {
        val from = address.ifEmpty { return }
        scope.launch {
            try {
                useAddress(from)
            } catch (_: Exception) {
            }
        }
    }

    fun clear() {
        file.delete()
        prefs.edit().remove("address").apply()
        found.clear()
        _custom.value = false
        _list.value = builtIn()
    }

    /** What to call the server when telling the viewer about it. */
    val serverName: String get() = _list.value.map { it.name }.distinct().singleOrNull() ?: "your video server"

    /**
     * True if any server the sources point at picks up, looking for a home one that has moved.
     * Null when there are no sources to ask.
     */
    suspend fun answering(): Boolean? = coroutineScope {
        val addresses = (movieChoices(1) + episodeChoices(1, EpisodeRef(1, 1)))
            .mapNotNull { it.url.toHttpUrlOrNull() }
            .distinctBy { it.host to it.port }
        if (addresses.isEmpty()) return@coroutineScope null
        addresses.map { configured ->
            async {
                val url = lan.current(configured)
                lan.listening(url) || lan.moved(configured, url) != null
            }
        }.awaitAll().any { it }
    }

    // ---------- finding a video ----------

    private fun movieKey(id: Int) = "m:$id"
    private fun episodeKey(id: Int, ref: EpisodeRef) = "e:$id:${ref.key}"

    private fun cached(key: String): DirectVideo? = found[key]?.takeIf { System.currentTimeMillis() - it.first < ttl }?.second

    fun knownMovie(id: Int): DirectVideo? = cached(movieKey(id))
    fun knownEpisode(showId: Int, ref: EpisodeRef): DirectVideo? = cached(episodeKey(showId, ref))

    /** Every address there is for a film, in the order they are tried. */
    fun movieChoices(id: Int): List<SourceChoice> =
        choices(movieKey(id), { it.movie }, { it.movieServers }) { fill(it, id, null) }

    /** [showId] is TMDB's own id for the series (not the app's negative one). */
    fun episodeChoices(showId: Int, ref: EpisodeRef): List<SourceChoice> =
        choices(episodeKey(showId, ref), { it.episode }, { it.episodeServers }) { fill(it, showId, ref) }

    private fun choices(
        key: String,
        template: (VideoSource) -> String?,
        servers: (VideoSource) -> List<String>,
        fill: (String) -> String,
    ): List<SourceChoice> = _list.value.flatMap { source ->
        val address = template(source) ?: return@flatMap emptyList<SourceChoice>()
        if (servers(source).isEmpty()) {
            listOf(SourceChoice(source.name, fill(withoutServer(address)), source.stream, key))
        } else {
            servers(source).map { server ->
                val encoded = URLEncoder.encode(server, "UTF-8").replace("+", "%20")
                SourceChoice("${source.name} · $server", fill(address.replace("{server}", encoded)), source.stream, key)
            }
        }
    }

    suspend fun movie(id: Int, onEvent: (ResolveEvent) -> Unit = {}): SourceLookup = lookup(movieKey(id), movieChoices(id), onEvent)

    suspend fun episode(showId: Int, ref: EpisodeRef, onEvent: (ResolveEvent) -> Unit = {}): SourceLookup =
        lookup(episodeKey(showId, ref), episodeChoices(showId, ref), onEvent)

    private suspend fun lookup(key: String, choices: List<SourceChoice>, onEvent: (ResolveEvent) -> Unit): SourceLookup {
        cached(key)?.let {
            onEvent(ResolveEvent.Answered(it.source, null, it.subtitles.size))
            return SourceLookup(it)
        }
        var problem: String? = null
        if (choices.isNotEmpty()) onEvent(ResolveEvent.Found(choices.size, null))
        for ((index, choice) in choices.withIndex()) {
            try {
                return SourceLookup(open(choice, number = index + 1, total = choices.size, onEvent = onEvent) ?: continue)
            } catch (e: ApiException) {
                problem = e.message
            }
        }
        return SourceLookup(problem = problem)
    }

    /** One of [from]'s other streams, or null if it doesn't answer. */
    suspend fun openStream(from: DirectVideo, stream: VideoStream): DirectVideo? {
        val url = stream.url.toHttpUrlOrNull() ?: return null
        val opened = try {
            probe(from.source, url, stream = null)
        } catch (e: ApiException) {
            null
        } catch (e: IOException) {
            null
        }
        return opened?.let { from.copy(url = it.url, mime = it.mime, audio = stream.audio) }
    }

    /**
     * Tries one address. Null when it doesn't have the title; [ApiException] when it misbehaves.
     * The sound is in [audio] if the source has it, else in the language the title was made in.
     */
    suspend fun open(
        choice: SourceChoice,
        audio: String? = null,
        number: Int = 1,
        total: Int = 1,
        onEvent: (ResolveEvent) -> Unit = {},
    ): DirectVideo? {
        onEvent(ResolveEvent.Asking(choice.label, number, total))
        val from = System.currentTimeMillis()
        fun failed(reason: String) {
            val took = System.currentTimeMillis() - from
            val slow = took >= 6_000
            onEvent(ResolveEvent.NoAnswer(choice.label, if (slow) "timeout after ${seconds(took)}" else reason, slow))
        }
        val video = try {
            fetch(choice, audio)
        } catch (e: ApiException) {
            failed(e.message.orEmpty().removePrefix(choice.label).trim().trimEnd('.'))
            throw e
        }
        if (video == null) failed("doesn't have this title")
        else onEvent(ResolveEvent.Answered(choice.label, System.currentTimeMillis() - from, video.subtitles.size))
        return video
    }

    private suspend fun fetch(choice: SourceChoice, audio: String?): DirectVideo? {
        val configured = choice.url.toHttpUrlOrNull() ?: return null
        var url = lan.current(configured)
        // A home server that doesn't pick up may have been given a new address.
        if (!lan.reachable(url)) {
            url = lan.moved(configured, url) ?: throw ApiException("${choice.label} didn't answer.")
        }
        val video = try {
            ask(choice, url)
        } catch (e: ApiException) {
            // Or another device now has its old one.
            ask(choice, lan.moved(configured, url) ?: throw e)
        }
        if (video == null) return null
        val picked = inLanguage(video, audio ?: video.original)
        found[choice.key] = System.currentTimeMillis() to picked
        return picked
    }

    /** [video] as it is if it has [language] (or nothing says), else a listed stream that does. */
    private suspend fun inLanguage(video: DirectVideo, language: String?): DirectVideo {
        if (language == null || video.audio.isEmpty() || video.audio.any { Languages.same(it, language) }) return video
        val wanted = video.streams.filter { s -> s.audio.any { Languages.same(it, language) } }.best()
        for (stream in wanted.take(3)) return openStream(video, stream) ?: continue
        return video
    }

    private suspend fun ask(choice: SourceChoice, url: HttpUrl): DirectVideo? = try {
        probe(choice.label, url, choice.stream)
    } catch (e: IOException) {
        throw ApiException("${choice.label} didn't answer.")
    }

    /** Asks for the first byte only, to see what is there. Null when the source doesn't have it. */
    private suspend fun probe(name: String, url: HttpUrl, stream: String?, firstByte: Boolean = true): DirectVideo? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK)
        if (firstByte) request.header("Range", "bytes=0-0")
        val response = try {
            Http.call(request.build())
        } catch (e: ApiException) {
            throw ApiException("$name didn't answer.")
        }
        response.use { res ->
            if (res.code == 404) return@withContext null
            if (!res.isSuccessful) throw ApiException("$name answered ${res.code}.")
            val final = res.request.url
            if (!safe(final)) throw ApiException("$name redirected to an unprotected http address.")
            val type = res.header("Content-Type").orEmpty().substringBefore(";").trim().lowercase()
            val path = final.encodedPath.lowercase()
            when {
                type.endsWith("mpegurl") || (path.endsWith(".m3u8") && type != "text/html") ->
                    DirectVideo(final.toString(), name, "application/x-mpegURL")
                type.startsWith("video/") || type == "application/octet-stream" -> DirectVideo(final.toString(), name, null)
                type == "application/dash+xml" -> DirectVideo(final.toString(), name, "application/dash+xml")
                // [stream] is null once a link has been followed: JSON may only point onwards once.
                type == "application/json" && stream != null -> {
                    // The server cut its JSON short to the one byte asked for: ask again for all of it.
                    if (res.code == 206) return@withContext probe(name, url, stream, firstByte = false)
                    val answer = res.peekBody(MAX_ANSWER).string()
                    val link = linkAt(answer, stream)
                        ?: throw ApiException("$name sent JSON with no video link at \"$stream\".")
                    val next = final.resolve(link)?.takeIf(::safe) ?: throw ApiException("$name sent a video link Filmy won't open.")
                    val streams = streamsIn(answer, final)
                    probe(name, next, stream = null)?.copy(
                        subtitles = subtitlesIn(answer, final),
                        streams = streams,
                        audio = audioIn(objectOf(answer)),
                        original = objectOf(answer)?.optStringOrNull("originalLanguage"),
                    )
                }
                type == "text/html" -> throw ApiException("$name sent a web page, not a video file.")
                else -> throw ApiException("$name didn't send a video.")
            }
        }
    }

    private fun objectOf(json: String): JSONObject? = try {
        JSONObject(json)
    } catch (e: Exception) {
        null
    }

    private fun audioIn(o: JSONObject?): List<String> =
        o?.optJSONArray("audioTracks").objects().mapNotNull { it.optStringOrNull("id") }

    /** The other streams a JSON answer lists, as "sources": [{m3u8, server, quality, audioTracks: [{id}]}]. */
    private fun streamsIn(json: String, base: HttpUrl): List<VideoStream> =
        objectOf(json)?.optJSONArray("sources").objects().mapNotNull { o ->
            val url = o.optStringOrNull("m3u8")?.let(base::resolve)?.takeIf(::safe) ?: return@mapNotNull null
            val quality = o.optStringOrNull("quality").orEmpty()
            val height = if (quality.equals("4K", true)) 2160 else quality.removeSuffix("p").toIntOrNull() ?: 0
            VideoStream(url.toString(), o.optStringOrNull("server").orEmpty(), height, audioIn(o))
        }

    /** The subtitle files a JSON answer lists beside its video link, as "subtitles": [{url, language, label}]. */
    private fun subtitlesIn(json: String, base: HttpUrl): List<Subtitle> {
        val list = try {
            JSONObject(json).optJSONArray("subtitles")
        } catch (e: Exception) {
            null
        }
        return list.objects().mapIndexedNotNull { i, o ->
            val url = o.optStringOrNull("url")?.let(base::resolve)?.takeIf(::safe) ?: return@mapIndexedNotNull null
            val language = o.optStringOrNull("language") ?: "und"
            val label = o.optStringOrNull("label") ?: Languages.name(language)
            Subtitle(o.optStringOrNull("id") ?: "sub-$i", language, label, url.toString(), o.optBoolean("default"))
        }
    }

    /** The text at a dotted [path] such as "data.files.0.link", or null. */
    private fun linkAt(json: String, path: String): String? {
        var node: Any? = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        for (step in path.split('.')) {
            val at = node
            node = when (at) {
                is JSONObject -> at.opt(step)
                is JSONArray -> step.toIntOrNull()?.let { at.opt(it) }
                else -> null
            }
        }
        return (node as? String)?.takeIf { it.isNotBlank() }
    }

    private companion object {
        const val MAX_FILE = 64 * 1024
        const val MAX_SOURCES = 20
        const val MAX_SERVERS = 20
        const val MAX_ANSWER = 512L * 1024
    }
}
