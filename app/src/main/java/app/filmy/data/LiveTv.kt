package app.filmy.data

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray

/** One address a channel can be played from. Some only answer to a particular User-Agent or Referer. */
data class LiveStream(val url: String, val userAgent: String? = null, val referrer: String? = null)

data class Channel(
    val id: String,
    val tvgId: String,
    val name: String,
    val logo: String?,
    val groups: List<String>,
    val quality: String,
    val geoBlocked: Boolean,
    val partTime: Boolean,
    val stream: LiveStream,
    val languages: List<String> = emptyList(),
)

/**
 * Live channels for India from the community-run iptv-org lists (no key needed). Filmy only links to these
 * streams: many are unofficial, and any of them can go offline.
 */
object LiveTvSource {
    private const val PLAYLIST = "https://iptv-org.github.io/iptv/countries/in.m3u"
    private const val FEEDS = "https://iptv-org.github.io/api/feeds.json"
    private const val STREAMS = "https://iptv-org.github.io/api/streams.json"

    private val languageNames = mapOf(
        "hin" to "Hindi", "eng" to "English", "tam" to "Tamil", "tel" to "Telugu", "mal" to "Malayalam", "ben" to "Bengali",
        "kan" to "Kannada", "pan" to "Punjabi", "mar" to "Marathi", "guj" to "Gujarati", "ori" to "Odia", "ory" to "Odia",
        "bho" to "Bhojpuri", "asm" to "Assamese", "urd" to "Urdu", "kok" to "Konkani", "gom" to "Konkani", "nep" to "Nepali",
    )

    private val lock = Mutex()
    @Volatile private var channels: List<Channel>? = null
    private var mirrors: Map<String, List<Pair<String, LiveStream>>>? = null

    private val playlistLock = Mutex()
    private var playlist: List<Channel>? = null

    /**
     * The channel list without languages: a small download, for showing something quickly. Gives the full
     * list instead once [channels] has it.
     */
    suspend fun playlist(): List<Channel> = channels ?: playlistLock.withLock {
        playlist ?: withContext(Dispatchers.IO) {
            val text = Http.call(Request.Builder().url(PLAYLIST).build()).use { res ->
                if (!res.isSuccessful) throw ApiException("The channel list didn't load (${res.code}).", res.code)
                res.body?.string().orEmpty()
            }
            val list = parsePlaylist(text)
            if (list.isEmpty()) throw ApiException("The channel list came back empty.")
            list
        }.also { playlist = it }
    }

    /** The channel list with languages, sorted by name. Loaded once per run of the app. */
    suspend fun channels(): List<Channel> = lock.withLock {
        channels ?: withContext(Dispatchers.IO) {
            val list = playlist()
            // Languages are a bonus: the list still works if they can't be fetched.
            val languages = try {
                languages()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap()
            }
            list.map { it.copy(languages = languages[it.tvgId] ?: languages[it.tvgId.substringBefore('@')] ?: emptyList()) }
        }.also { channels = it }
    }

    /** Other known addresses for a channel, to try when its main one fails. */
    suspend fun mirrors(channel: Channel): List<LiveStream> {
        val id = channel.tvgId.substringBefore('@')
        if (id.isEmpty()) return emptyList()
        val feed = channel.tvgId.substringAfter('@', "")
        val all = lock.withLock { mirrors ?: withContext(Dispatchers.IO) { allStreams() }.also { mirrors = it } }
        return all[id].orEmpty()
            .sortedByDescending { it.first == feed }
            .map { it.second }
            .filter { it.url != channel.stream.url }
            .distinctBy { it.url }
    }

    internal fun parsePlaylist(text: String): List<Channel> {
        val out = mutableListOf<Channel>()
        val ids = mutableSetOf<String>()
        var info: String? = null
        var userAgent: String? = null
        var referrer: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF") -> {
                    info = line
                    userAgent = null
                    referrer = null
                }
                line.startsWith("#EXTVLCOPT:http-user-agent=") -> userAgent = line.substringAfter('=')
                line.startsWith("#EXTVLCOPT:http-referrer=") -> referrer = line.substringAfter('=')
                line.isNotEmpty() && !line.startsWith("#") -> {
                    val meta = info ?: continue
                    info = null
                    fun attr(name: String) = Regex("$name=\"([^\"]*)\"").find(meta)?.groupValues?.get(1).orEmpty()
                    // The title follows the first comma after the last quoted attribute.
                    val comma = meta.indexOf(',', meta.lastIndexOf('"').coerceAtLeast(0))
                    val title = meta.substring(comma + 1)
                    val name = title.replace(Regex("\\s*\\[[^]]*]"), "").replace(Regex("\\s*\\(\\d+[pi]\\)", RegexOption.IGNORE_CASE), "").trim()
                    val tvgId = attr("tvg-id")
                    val base = tvgId.ifEmpty { name }
                    var id = base
                    var n = 2
                    while (!ids.add(id)) id = "$base-${n++}"
                    out += Channel(
                        id = id,
                        tvgId = tvgId,
                        name = name,
                        logo = attr("tvg-logo").ifEmpty { null },
                        groups = attr("group-title").split(';').filter { it.isNotEmpty() && it != "Undefined" }.distinct().ifEmpty { listOf("Other") },
                        quality = Regex("\\((\\d+[pi])\\)", RegexOption.IGNORE_CASE).find(title)?.groupValues?.get(1).orEmpty(),
                        geoBlocked = title.contains("[geo-blocked]", ignoreCase = true),
                        partTime = title.contains("[not 24/7]", ignoreCase = true),
                        stream = LiveStream(line, userAgent, referrer),
                    )
                }
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    // The API files are several megabytes, so they are read as a stream, keeping only Indian channels.
    private suspend fun <T> readArray(url: String, block: (JsonReader) -> T): T =
        Http.call(Request.Builder().url(url).build()).use { res ->
            val body = res.body
            if (!res.isSuccessful || body == null) throw ApiException("Couldn't load channel details (${res.code}).", res.code)
            JsonReader(body.charStream()).use(block)
        }

    private fun JsonReader.stringOrNull(): String? = if (peek() == JsonToken.NULL) {
        nextNull()
        null
    } else nextString()

    /** Language names by "channel@feed", and by channel for its main feed. */
    private suspend fun languages(): Map<String, List<String>> = readArray(FEEDS) { json ->
        val out = HashMap<String, List<String>>()
        json.beginArray()
        while (json.hasNext()) {
            var channel = ""
            var feed = ""
            var main = false
            val codes = JSONArray()
            json.beginObject()
            while (json.hasNext()) when (json.nextName()) {
                "channel" -> channel = json.stringOrNull().orEmpty()
                "id" -> feed = json.stringOrNull().orEmpty()
                "is_main" -> main = json.nextBoolean()
                "languages" -> {
                    json.beginArray()
                    while (json.hasNext()) codes.put(json.nextString())
                    json.endArray()
                }
                else -> json.skipValue()
            }
            json.endObject()
            if (!channel.endsWith(".in")) continue
            val names = (0 until codes.length()).map { codes.getString(it) }.filter { it != "und" }
                .map { languageNames[it] ?: Locale(it).getDisplayLanguage(Locale.ENGLISH).ifEmpty { it.uppercase() } }
                .distinct()
            out["$channel@$feed"] = names
            if (main) out[channel] = names
        }
        json.endArray()
        out
    }

    private suspend fun allStreams(): Map<String, List<Pair<String, LiveStream>>> = readArray(STREAMS) { json ->
        val out = HashMap<String, MutableList<Pair<String, LiveStream>>>()
        json.beginArray()
        while (json.hasNext()) {
            var channel = ""
            var feed = ""
            var url = ""
            var userAgent: String? = null
            var referrer: String? = null
            json.beginObject()
            while (json.hasNext()) when (json.nextName()) {
                "channel" -> channel = json.stringOrNull().orEmpty()
                "feed" -> feed = json.stringOrNull().orEmpty()
                "url" -> url = json.stringOrNull().orEmpty()
                "user_agent" -> userAgent = json.stringOrNull()
                "referrer" -> referrer = json.stringOrNull()
                else -> json.skipValue()
            }
            json.endObject()
            if (channel.endsWith(".in") && url.isNotEmpty()) out.getOrPut(channel) { mutableListOf() } += feed to LiveStream(url, userAgent, referrer)
        }
        json.endArray()
        out
    }
}

/** Each profile's favourite and recently watched channels, and where they were last browsing. */
class LiveTvStore(context: Context, private val profile: String) {
    private val prefs = context.getSharedPreferences("filmy.livetv", Context.MODE_PRIVATE)

    private fun read(key: String): List<String> = prefs.getString("$profile.$key", null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
    private fun write(key: String, value: List<String>) = prefs.edit().putString("$profile.$key", value.joinToString("\n")).apply()

    private val _favourites = MutableStateFlow(read("favourites"))
    val favourites: StateFlow<List<String>> = _favourites

    private val _recent = MutableStateFlow(read("recent"))
    val recent: StateFlow<List<String>> = _recent

    var group: String?
        get() = prefs.getString("$profile.group", null)
        set(value) = prefs.edit().putString("$profile.group", value).apply()

    /** True if the channel is now a favourite. */
    fun toggleFavourite(id: String): Boolean {
        val on = id !in _favourites.value
        _favourites.value = if (on) listOf(id) + _favourites.value else _favourites.value - id
        write("favourites", _favourites.value)
        return on
    }

    fun watched(id: String) {
        _recent.value = (listOf(id) + (_recent.value - id)).take(20)
        write("recent", _recent.value)
    }
}
