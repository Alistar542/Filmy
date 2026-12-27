package app.filmy.data

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private const val TAG = "Sync"

/**
 * Keeps the server's copy of profiles, watchlists, history and resume points up to date with this device.
 *
 * What was last sent is remembered, and each pass sends only what differs, so the first pass uploads
 * everything already here and one that fails is finished by a later one. The device stays in charge:
 * apart from profiles added elsewhere, nothing is read back from the server.
 */
class Sync(context: Context, private val library: Library, private val sources: Sources, scope: CoroutineScope) {
    private val file = File(context.filesDir, "sync.json")
    private val lan = Lan(context)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val client by lazy { Http.client.newBuilder().callTimeout(30, TimeUnit.SECONDS).build() }

    init {
        library.onChange = { wake.trySend(Unit) }
        scope.launch(Dispatchers.IO) {
            wake.trySend(Unit)
            for (signal in wake) {
                delay(3_000) // Lets the files being saved land, and gathers changes made together.
                try {
                    pass()
                } catch (e: Exception) {
                    Log.w(TAG, "sync failed: ${e.message}")
                    scope.launch {
                        delay(60_000)
                        wake.trySend(Unit)
                    }
                }
            }
        }
    }

    // ---------- where the server is ----------

    private fun configured(): HttpUrl? = ServerKey.serverAddress(sources)

    private class Refused(val code: Int, message: String) : Exception(message)

    private suspend fun call(method: String, path: String, profile: Int? = null, body: JSONObject? = null): JSONObject {
        val base = configured() ?: throw IOException("no server address")
        var url = lan.current(base).newBuilder().encodedPath("/api/me/").build().resolve(path)!!
        fun request(to: HttpUrl) = Request.Builder().url(to).cacheControl(CacheControl.FORCE_NETWORK)
            .apply { if (profile != null) header("X-Profile-Id", "$profile") }
            .method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
            .build()
        val response = try {
            client.newCall(request(url)).execute()
        } catch (e: IOException) {
            url = lan.moved(base, url) ?: throw e
            client.newCall(request(url)).execute()
        }
        response.use {
            val json = try {
                JSONObject(it.body?.string().orEmpty())
            } catch (_: Exception) {
                JSONObject()
            }
            if (!it.isSuccessful) throw Refused(it.code, json.optStringOrNull("error") ?: "HTTP ${it.code}")
            return json
        }
    }

    // ---------- what has been sent ----------

    private fun load(): JSONObject = try {
        JSONObject(file.readText())
    } catch (_: Exception) {
        JSONObject()
    }

    private fun save(state: JSONObject) {
        val tmp = File(file.parentFile, "sync.json.tmp")
        tmp.writeText(state.toString())
        if (!tmp.renameTo(file)) file.writeText(state.toString())
    }

    private fun JSONObject.child(key: String): JSONObject = optJSONObject(key) ?: JSONObject().also { put(key, it) }

    // ---------- a pass ----------

    private suspend fun pass() {
        if (configured() == null) return
        val state = load()
        val mapped = state.child("profiles")
        syncProfiles(state, mapped)
        for (profile in library.profiles.value) {
            val server = mapped.optJSONObject(profile.id)?.optInt("id") ?: continue
            try {
                syncLibrary(state, profile.id, server)
            } catch (e: Refused) {
                if (e.message != "No such profile") throw e
                // Removed on the server, or the server started afresh: make it again next time.
                mapped.remove(profile.id)
                state.child("sent").remove(profile.id)
                save(state)
                wake.trySend(Unit)
            }
        }
    }

    private suspend fun syncProfiles(state: JSONObject, mapped: JSONObject) {
        val remote = call("GET", "profiles").optJSONArray("profiles").objects()
        // A profile removed here keeps its entry, so that it isn't brought back from the server.
        val taken = mapped.keys().asSequence().map { mapped.getJSONObject(it).getInt("id") }.toMutableSet()
        for (profile in library.profiles.value) {
            val known = mapped.optJSONObject(profile.id)
            if (known == null) {
                val same = remote.firstOrNull { it.optString("name").equals(profile.name.take(40), true) && it.getInt("id") !in taken }
                val server = same?.getInt("id") ?: create(profile, remote)
                if (same != null) call("PATCH", "profiles/$server", body = JSONObject().put("color", profile.color))
                taken.add(server)
                mapped.put(profile.id, JSONObject().put("id", server).put("name", profile.name).put("color", profile.color))
                save(state)
            } else if (known.optString("name") != profile.name || known.optLong("color") != profile.color) {
                try {
                    call("PATCH", "profiles/${known.getInt("id")}", body = JSONObject().put("name", profile.name.take(40)).put("color", profile.color))
                    mapped.put(profile.id, known.put("name", profile.name).put("color", profile.color))
                    save(state)
                } catch (e: Refused) {
                    Log.w(TAG, "profile ${profile.name}: ${e.message}")
                }
            }
        }
        // Profiles made elsewhere. The server's own default one (1) is left there.
        for (other in remote) {
            val server = other.getInt("id")
            if (server == 1 || server in taken) continue
            val name = other.optString("name")
            val color = if (other.isNull("color")) PROFILE_COLORS[server % PROFILE_COLORS.size] else other.getLong("color")
            val local = library.createProfile(name, color)
            mapped.put(local, JSONObject().put("id", server).put("name", name).put("color", color))
            save(state)
        }
    }

    /** Two profiles here may share a name, which the server doesn't allow. */
    private suspend fun create(profile: Profile, remote: List<JSONObject>): Int {
        val used = remote.map { it.optString("name").lowercase() }.toSet()
        val base = profile.name.take(36)
        var name = base
        var n = 2
        while (name.lowercase() in used) name = "$base ${n++}"
        return call("POST", "profiles", body = JSONObject().put("name", name).put("color", profile.color))
            .getJSONObject("profile").getInt("id")
    }

    /** One film or series as the server should have it. [progress] is by "season:episode", in the order to send. */
    private class Title(val kind: String, val id: Int, val status: String, val progress: LinkedHashMap<String, Pair<Double, Double>>, val at: Long)

    private fun titles(s: LibraryState): Map<String, Title> {
        // A finished film or episode: the app keeps no running time for it, so it is sent as 1 of 1.
        val done = 1.0 to 1.0
        val seen = (s.history + s.seenBefore).associateBy { it.movie.id }
        val saved = s.watchlist.associateBy { it.movie.id }
        val films = s.progress.filter { it.d > 0 }.associateBy { it.movie.id }
        val played = s.series.filterValues { it.watched.isNotEmpty() || it.positions.isNotEmpty() }
        val history = s.history.map { it.movie.id }.toSet()
        return (seen.keys + saved.keys + films.keys + played.keys).associate { id ->
            val kind = if (id < 0) "tv" else "movie"
            val progress = LinkedHashMap<String, Pair<Double, Double>>()
            val series = played[id]
            if (series != null) {
                series.watched.mapNotNull { EpisodeRef.parse(it) }.sortedWith(compareBy({ it.season }, { it.episode }))
                    .forEach { progress[it.key] = done }
                // The current episode goes last, which makes it the one the server offers to resume.
                series.positions.entries.sortedBy { it.key == series.current?.key }.forEach { (key, p) ->
                    if (p.second > 0) progress[key] = p
                }
            } else if (kind == "movie") {
                val film = films[id]
                if (film != null) progress["1:1"] = film.t to film.d else if (id in history) progress["1:1"] = done
            }
            val status = when {
                id in seen -> "completed"
                progress.isNotEmpty() -> "watching"
                else -> "planned"
            }
            val at = maxOf(seen[id]?.at ?: 0, saved[id]?.at ?: 0, films[id]?.at ?: 0, series?.at ?: 0)
            "$kind:${kotlin.math.abs(id)}" to Title(kind, kotlin.math.abs(id), status, progress, at)
        }
    }

    private suspend fun syncLibrary(state: JSONObject, local: String, server: Int) {
        val wanted = titles(library.stateOf(local))
        val sent = state.child("sent").child(local)

        // Oldest first, so the server ends up with the same title on top.
        for ((key, title) in wanted.entries.sortedBy { it.value.at }) {
            val record = sent.optJSONObject(key) ?: JSONObject()
            val episodes = record.child("progress")
            var moved = false
            try {
                for ((ref, p) in title.progress) {
                    val value = "${p.first.toLong()}/${p.second.toLong()}"
                    if (episodes.optString(ref) == value) continue
                    val (season, episode) = ref.split(":").map { it.toInt() }
                    val body = JSONObject().put("kind", title.kind).put("id", title.id).put("season", season)
                        .put("episode", episode).put("position", p.first).put("duration", p.second)
                    call("PUT", "progress", server, body)
                    episodes.put(ref, value)
                    sent.put(key, record)
                    save(state)
                    moved = true
                }
                // Saving progress can change the status on the server, so it is set again afterwards.
                if (moved || record.optString("status") != title.status) {
                    record.remove("status")
                    call("PUT", "library", server, JSONObject().put("kind", title.kind).put("id", title.id).put("status", title.status))
                    record.put("status", title.status)
                    sent.put(key, record)
                    save(state)
                }
            } catch (e: Refused) {
                if (e.message == "No such profile") throw e
                // Such as a title the server can't look up just now. The rest still go.
                Log.w(TAG, "$key: ${e.message}")
            }
        }

        // Taken off this device. Not when a file failed to read, which would look the same.
        if (!library.readable(local)) return
        for (key in sent.keys().asSequence().toList()) {
            if (key in wanted) continue
            val (kind, id) = key.split(":")
            call("DELETE", "library?kind=$kind&id=$id", server)
            sent.remove(key)
            save(state)
        }
    }
}
