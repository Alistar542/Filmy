package app.filmy.data

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class LibraryState(
    val history: List<LibraryEntry> = emptyList(),
    val watchlist: List<LibraryEntry> = emptyList(),
    val progress: List<ProgressEntry> = emptyList(),
    /** Episode-by-episode progress, keyed by the series' (negative) id. */
    val series: Map<Int, SeriesProgress> = emptyMap(),
    /** What has been played here, newest first, one per title. Unlike [history] (seen), it includes unfinished ones. */
    val plays: List<ProgressEntry> = emptyList(),
    /**
     * "I'd seen it before": hidden and ticked like [history], but kept out of it, so it neither fills the
     * Seen list with today's date nor steers what is suggested.
     */
    val seenBefore: List<LibraryEntry> = emptyList(),
) {
    val watchedIds: Set<Int> by lazy { (history + seenBefore).mapTo(HashSet()) { it.movie.id } }
    val savedIds: Set<Int> by lazy { watchlist.mapTo(HashSet()) { it.movie.id } }

    /**
     * Films started in the in-app player and not finished, and series with an episode waiting
     * (part-watched, or the one after the last you finished). Something marked seen is left out until
     * it is played again.
     */
    val continueWatching: List<ProgressEntry>
        get() {
            val films = progress.filter { it.t >= 60 && it.fraction < 0.9f }
            val shows = series.values.mapNotNull { s ->
                val ref = s.current ?: return@mapNotNull null
                val (t, d) = s.positions[ref.key] ?: (0.0 to 0.0)
                ProgressEntry(t, d, s.at, s.show, ref, s.free)
            }
            val seenAt = HashMap<Int, Long>()
            (history + seenBefore).forEach { seenAt.merge(it.movie.id, it.at, ::maxOf) }
            return (films + shows).filter { it.at > (seenAt[it.movie.id] ?: Long.MIN_VALUE) }.sortedByDescending { it.at }
        }
}

/**
 * Profiles on this device and each profile's library (watchlist, history, resume points).
 * Stored as JSON files in the app's private storage, in the same shape the web app exports.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Library(context: Context, private val scope: CoroutineScope) {
    private val dir: File = context.filesDir
    private val io = Dispatchers.IO.limitedParallelism(1)

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()

    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    private var lastId: String? = null

    /** Called whenever something is saved. */
    var onChange: () -> Unit = {}

    /** A profile's library, whether or not it is the one in use. */
    fun stateOf(id: String): LibraryState = if (id == _activeId.value) _state.value else loadLibrary(id)

    /** False if a saved file is there but can't be read, when [stateOf] would show less than there is. */
    fun readable(id: String): Boolean = listOf(libraryFile(id), progressFile(id), seriesFile(id)).all { file ->
        !file.exists() || runCatching { JSONObject(file.readText()) }.isSuccess
    }

    init {
        loadProfiles()
        // One profile: go straight in. More than one: ask who's watching.
        if (_profiles.value.size == 1) select(_profiles.value[0].id)
    }

    val active: Profile? get() = _profiles.value.firstOrNull { it.id == _activeId.value }
    val lastProfileId: String? get() = lastId

    // ---------- profiles ----------

    private fun profilesFile() = File(dir, "profiles.json")
    private fun libraryFile(id: String) = File(dir, "library_$id.json")
    private fun progressFile(id: String) = File(dir, "progress_$id.json")
    private fun seriesFile(id: String) = File(dir, "series_$id.json")
    private fun playsFile(id: String) = File(dir, "plays_$id.json")

    private fun loadProfiles() {
        try {
            val o = JSONObject(profilesFile().readText())
            _profiles.value = o.optJSONArray("profiles").objects().map {
                Profile(it.optString("id"), it.optString("name"), it.optLong("color", PROFILE_COLORS[0]), it.optLong("createdAt"))
            }
            lastId = o.optStringOrNull("lastId")
        } catch (e: Exception) {
            _profiles.value = emptyList()
        }
    }

    private fun saveProfiles() {
        val o = JSONObject().put("lastId", lastId ?: JSONObject.NULL).put(
            "profiles",
            JSONArray(_profiles.value.map { JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("createdAt", it.createdAt) }),
        )
        write(profilesFile(), o.toString())
    }

    private fun write(file: File, text: String) {
        scope.launch(io) {
            try {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) {
                    file.writeText(text)
                    tmp.delete()
                }
            } catch (_: Exception) {
            }
            onChange()
        }
    }

    fun select(id: String) {
        if (_profiles.value.none { it.id == id }) return
        lastId = id
        _activeId.value = id
        _state.value = loadLibrary(id)
        saveProfiles()
    }

    /** Back to the "Who's watching?" screen. */
    fun switchProfile() {
        _activeId.value = null
        _state.value = LibraryState()
    }

    fun createProfile(name: String, color: Long): String {
        val id = UUID.randomUUID().toString().take(8)
        _profiles.update { it + Profile(id, name.trim().ifEmpty { "Me" }, color) }
        saveProfiles()
        return id
    }

    fun updateProfile(id: String, name: String, color: Long) {
        _profiles.update { list -> list.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, color = color) else it } }
        saveProfiles()
    }

    fun removeProfile(id: String) {
        _profiles.update { list -> list.filter { it.id != id } }
        libraryFile(id).delete()
        progressFile(id).delete()
        seriesFile(id).delete()
        playsFile(id).delete()
        File(dir, "playlists_$id.json").delete()
        if (lastId == id) lastId = null
        if (_activeId.value == id) switchProfile()
        saveProfiles()
    }

    fun statsFor(id: String): Pair<Int, Int> {
        val s = if (id == _activeId.value) _state.value else loadLibrary(id)
        return s.history.size to s.watchlist.size
    }

    // ---------- library ----------

    private fun loadLibrary(id: String): LibraryState {
        fun entries(arr: JSONArray?, field: String) = arr.objects().mapNotNull {
            try {
                LibraryEntry(Movie.fromJson(it), it.optLong(field))
            } catch (e: Exception) {
                null
            }
        }.distinctBy { it.movie.id }
        var history = emptyList<LibraryEntry>()
        var watchlist = emptyList<LibraryEntry>()
        var seenBefore = emptyList<LibraryEntry>()
        try {
            val o = JSONObject(libraryFile(id).readText())
            history = entries(o.optJSONArray("history"), "watchedAt")
            watchlist = entries(o.optJSONArray("watchlist"), "addedAt")
            seenBefore = entries(o.optJSONArray("seenBefore"), "addedAt")
        } catch (_: Exception) {
        }
        var progress = emptyList<ProgressEntry>()
        try {
            val o = JSONObject(progressFile(id).readText())
            progress = o.keys().asSequence().mapNotNull { k ->
                val v = o.optJSONObject(k) ?: return@mapNotNull null
                val m = v.optJSONObject("movie") ?: return@mapNotNull null
                ProgressEntry(v.optDouble("t"), v.optDouble("d"), v.optLong("at"), Movie.fromJson(m), free = v.optBoolean("free"))
            }.toList()
        } catch (_: Exception) {
        }
        val series = loadSeries(id)
        return LibraryState(history, watchlist, progress, series, loadPlays(id) ?: earlierPlays(progress, series), seenBefore)
    }

    private fun loadSeries(profile: String): Map<Int, SeriesProgress> = try {
        val o = JSONObject(seriesFile(profile).readText())
        o.keys().asSequence().mapNotNull { k ->
            val v = o.optJSONObject(k) ?: return@mapNotNull null
            val show = Movie.fromJson(v.optJSONObject("show") ?: return@mapNotNull null)
            val watched = v.optJSONArray("watched")
            val positions = v.optJSONObject("positions")
            show.id to SeriesProgress(
                show = show,
                watched = if (watched == null) emptySet() else List(watched.length()) { watched.optString(it) }.toSet(),
                positions = positions?.keys()?.asSequence()?.associate { e ->
                    val p = positions.getJSONArray(e)
                    e to (p.optDouble(0) to p.optDouble(1))
                }.orEmpty(),
                current = EpisodeRef.parse(v.optString("current")),
                at = v.optLong("at"),
                free = v.optBoolean("free"),
            )
        }.toMap()
    } catch (_: Exception) {
        emptyMap()
    }

    private fun loadPlays(profile: String): List<ProgressEntry>? = try {
        JSONArray(playsFile(profile).readText()).objects().mapNotNull { v ->
            val m = v.optJSONObject("movie") ?: return@mapNotNull null
            ProgressEntry(v.optDouble("t"), v.optDouble("d"), v.optLong("at"), Movie.fromJson(m), EpisodeRef.parse(v.optString("episode")))
        }
    } catch (_: Exception) {
        null
    }

    /** For a profile with no play log yet: what the resume points and episode progress still remember. */
    private fun earlierPlays(progress: List<ProgressEntry>, series: Map<Int, SeriesProgress>): List<ProgressEntry> {
        val shows = series.values.mapNotNull { s ->
            val started = s.current?.takeIf { it.key in s.positions }
            val ref = started ?: s.watched.lastOrNull()?.let { EpisodeRef.parse(it) } ?: return@mapNotNull null
            val (t, d) = s.positions[ref.key] ?: (0.0 to 0.0)
            ProgressEntry(t, d, s.at, s.show, ref)
        }
        return (progress.filter { it.t >= 60 } + shows).sortedByDescending { it.at }
    }

    private fun persistPlays() {
        val id = _activeId.value ?: return
        val arr = JSONArray(_state.value.plays.map {
            JSONObject().put("t", it.t).put("d", it.d).put("at", it.at).put("episode", it.episode?.key ?: "").put("movie", it.movie.toJson())
        })
        write(playsFile(id), arr.toString())
    }

    private fun logPlay(m: Movie, t: Double, d: Double, episode: EpisodeRef? = null) {
        val entry = ProgressEntry(t, d, System.currentTimeMillis(), m, episode)
        _state.update { s -> s.copy(plays = (listOf(entry) + s.plays.filter { it.movie.id != m.id }).take(200)) }
        persistPlays()
    }

    fun removePlay(id: Int) {
        _state.update { s -> s.copy(plays = s.plays.filter { it.movie.id != id }) }
        persistPlays()
    }

    fun clearPlays() {
        _state.update { it.copy(plays = emptyList()) }
        persistPlays()
    }

    private fun persistSeries() {
        val id = _activeId.value ?: return
        val o = JSONObject()
        _state.value.series.forEach { (show, s) ->
            val positions = JSONObject()
            s.positions.forEach { (k, v) -> positions.put(k, JSONArray().put(v.first).put(v.second)) }
            o.put(
                show.toString(),
                JSONObject().put("show", s.show.toJson()).put("watched", JSONArray(s.watched.toList()))
                    .put("positions", positions).put("current", s.current?.key ?: "").put("at", s.at).put("free", s.free),
            )
        }
        write(seriesFile(id), o.toString())
    }

    private fun changeSeries(show: Movie, fn: (SeriesProgress) -> SeriesProgress) {
        _state.update { s ->
            val before = s.series[show.id] ?: SeriesProgress(show)
            s.copy(series = s.series + (show.id to fn(before).copy(show = show)))
        }
        persistSeries()
    }

    fun setEpisodeProgress(show: Movie, ref: EpisodeRef, t: Double, d: Double, free: Boolean = false) {
        changeSeries(show) {
            it.copy(positions = it.positions + (ref.key to (t to d)), current = ref, at = System.currentTimeMillis(), free = free)
        }
        if (t >= 60) logPlay(show, t, d, ref)
    }

    /** [next] is the episode after this one, if there is one, so Continue watching can offer it. */
    fun markEpisodeWatched(show: Movie, ref: EpisodeRef, next: EpisodeRef?) = changeSeries(show) {
        val watched = it.watched + ref.key
        // Watching an episode again carries on to the one after it, though that one has been seen too.
        val again = ref.key in it.watched
        it.copy(
            watched = watched,
            positions = it.positions - ref.key,
            current = next?.takeIf { n -> again || n.key !in watched },
            at = System.currentTimeMillis(),
        )
    }

    fun unmarkEpisode(show: Movie, ref: EpisodeRef) = changeSeries(show) { it.copy(watched = it.watched - ref.key) }

    private fun persistLibrary() {
        val id = _activeId.value ?: return
        val s = _state.value
        fun arr(list: List<LibraryEntry>, field: String) =
            JSONArray(list.map { it.movie.toJson().put(field, it.at).put("source", "tmdb") })
        val o = JSONObject().put("app", "filmy").put("version", 1).put("updatedAt", System.currentTimeMillis())
            .put("profile", JSONObject().put("name", active?.name ?: ""))
            .put("history", arr(s.history, "watchedAt")).put("watchlist", arr(s.watchlist, "addedAt")).put("reminders", JSONArray())
            .put("seenBefore", arr(s.seenBefore, "addedAt"))
        write(libraryFile(id), o.toString())
    }

    private fun persistProgress() {
        val id = _activeId.value ?: return
        val o = JSONObject()
        _state.value.progress.forEach {
            o.put("tmdb:${it.movie.id}", JSONObject().put("t", it.t).put("d", it.d).put("at", it.at).put("free", it.free).put("movie", it.movie.toJson()))
        }
        write(progressFile(id), o.toString())
    }

    private fun change(fn: (LibraryState) -> LibraryState) {
        _state.update(fn)
        persistLibrary()
    }

    fun markWatched(m: Movie) = change { s ->
        s.copy(
            history = listOf(LibraryEntry(m, System.currentTimeMillis())) + s.history.filter { it.movie.id != m.id },
            watchlist = s.watchlist.filter { it.movie.id != m.id }, // watched -> off the "to watch" list
        )
    }

    /** Seen some time ago, elsewhere. See [LibraryState.seenBefore]. */
    fun markSeenBefore(m: Movie) = change { s ->
        if (m.id in s.watchedIds) s
        else s.copy(seenBefore = listOf(LibraryEntry(m, System.currentTimeMillis())) + s.seenBefore, watchlist = s.watchlist.filter { it.movie.id != m.id })
    }

    fun removeWatched(id: Int) = change { s -> s.copy(history = s.history.filter { it.movie.id != id }, seenBefore = s.seenBefore.filter { it.movie.id != id }) }
    fun clearHistory() = change { it.copy(history = emptyList(), seenBefore = emptyList()) }
    fun clearWatchlist() = change { it.copy(watchlist = emptyList()) }

    fun toggleWatchlist(m: Movie) = change { s ->
        if (s.watchlist.any { it.movie.id == m.id }) s.copy(watchlist = s.watchlist.filter { it.movie.id != m.id })
        else s.copy(watchlist = listOf(LibraryEntry(m, System.currentTimeMillis())) + s.watchlist)
    }

    // ---------- playback position ----------

    fun progressFor(id: Int): ProgressEntry? = _state.value.progress.firstOrNull { it.movie.id == id }

    fun setProgress(m: Movie, t: Double, d: Double, free: Boolean = false) {
        _state.update { s ->
            s.copy(progress = listOf(ProgressEntry(t, d, System.currentTimeMillis(), m, free = free)) + s.progress.filter { it.movie.id != m.id })
        }
        persistProgress()
        if (t >= 60) logPlay(m, t, d)
    }

    fun dropProgress(id: Int) {
        // A series: stop offering it, but remember which episodes were watched.
        _state.value.series[id]?.let { s -> changeSeries(s.show) { it.copy(current = null) }; return }
        _state.update { s -> s.copy(progress = s.progress.filter { it.movie.id != id }) }
        persistProgress()
    }
}
