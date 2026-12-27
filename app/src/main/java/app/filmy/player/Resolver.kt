package app.filmy.player

import android.content.Context
import app.filmy.data.ServerKey
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.filmy.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

private val Context.providerStore by preferencesDataStore("providers")

private const val TAG = "Resolver"

val USER_AGENT = "Filmy/${BuildConfig.VERSION_NAME} (Android TV)"

/** A stream, and the provider that answered for it. [listed] is every source seen while getting it. */
class Resolved(val server: String, val stream: Resolution, val listed: List<Source>)

/** What [Resolver.resolve] is doing, for the player to show. */
sealed interface ResolveEvent {
    object Looking : ResolveEvent
    /** [millis] is null when the list was already known and nothing had to be asked. */
    data class Found(val count: Int, val millis: Long?) : ResolveEvent
    data class Asking(val server: String, val number: Int, val total: Int) : ResolveEvent
    data class NoAnswer(val server: String, val reason: String, val slow: Boolean) : ResolveEvent
    data class Answered(val server: String, val millis: Long?, val subtitles: Int) : ResolveEvent
}

class DiscoveryFailed(type: MediaType) : Exception("The ${type.label} provider list couldn't be discovered from your server.")
class NoServerAnswered(type: MediaType) : Exception("None of the ${type.label} providers returned a stream.")

/** Gets streams from the server, trying providers one at a time. */
class Resolver(context: Context) {
    private val app = context.applicationContext
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .addInterceptor(ServerKey.interceptor)
        .build()

    // Without a `server` the backend tries every provider before answering, which takes longer.
    private val discoveryClient = client.newBuilder()
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun key(type: MediaType) = stringPreferencesKey("providers.${type.key}")

    private suspend fun remembered(type: MediaType): List<String> =
        app.providerStore.data.first()[key(type)]?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private suspend fun remember(type: MediaType, ids: List<String>) {
        app.providerStore.edit { it[key(type)] = ids.joinToString("\n") }
    }

    /** The providers that can be picked by hand, whether or not any has answered yet. */
    suspend fun known(type: MediaType): List<String> = type.configured.ifEmpty { remembered(type) }

    /**
     * The first provider that returns a playlist, in this order: [preferred], then the list from Config
     * (or, if that is empty, the remembered one). [skip] leaves out providers that already failed to play.
     * [rediscover] asks the server for its provider list again if the remembered one has all failed.
     */
    suspend fun resolve(
        request: MediaRequest,
        audio: String,
        preferred: String? = null,
        skip: Set<String> = emptySet(),
        rediscover: Boolean = false,
        onEvent: (ResolveEvent) -> Unit = {},
    ): Resolved {
        val type = request.type
        var listed = emptyList<Source>()
        var ids = type.configured.ifEmpty { remembered(type) }
        var discovered = false
        if (ids.isEmpty()) {
            onEvent(ResolveEvent.Looking)
            val from = System.currentTimeMillis()
            listed = discover(request, audio) ?: throw DiscoveryFailed(type)
            ids = listed.map { it.id }
            discovered = true
            onEvent(ResolveEvent.Found(ids.size, System.currentTimeMillis() - from))
        } else {
            onEvent(ResolveEvent.Found(ids.size, null))
        }
        val tried = skip.toMutableSet()

        suspend fun walk(order: List<String>): Resolved? {
            for (id in order) {
                if (!tried.add(id)) continue
                val total = (skip + order).size
                onEvent(ResolveEvent.Asking(id, tried.size, total))
                val from = System.currentTimeMillis()
                var reason = "no stream"
                var slow = false
                val stream = one(request, audio, id) { why, timedOut -> reason = why; slow = timedOut }
                val took = System.currentTimeMillis() - from
                if (stream == null) {
                    onEvent(ResolveEvent.NoAnswer(id, if (slow) "timeout after ${seconds(took)}" else reason, slow))
                    continue
                }
                onEvent(ResolveEvent.Answered(id, took, stream.subtitles.size))
                return Resolved(id, stream, listed + stream.sources)
            }
            return null
        }

        walk(listOfNotNull(preferred) + ids)?.let { return it }
        if (rediscover && !discovered && type.configured.isEmpty()) {
            // The server's providers may have changed since they were remembered.
            discover(request, audio)?.let { fresh ->
                listed = fresh
                walk(fresh.map { it.id })?.let { return it }
            }
        }
        throw NoServerAnswered(type)
    }

    /** Ask one provider. Null (and a log line) if it doesn't come back with a playlist. */
    suspend fun one(request: MediaRequest, audio: String, server: String, onFail: (String, Boolean) -> Unit = { _, _ -> }): Resolution? =
        fetch(client, Api.play(request, audio, server), "provider $server", onFail)?.takeIf { it.url.isNotEmpty() }

    /** The one request without `server`: its `sources` are the provider list, which is remembered. */
    private suspend fun discover(request: MediaRequest, audio: String): List<Source>? {
        val sources = fetch(discoveryClient, Api.play(request, audio, null), "discovery")?.sources
        if (sources.isNullOrEmpty()) return null
        remember(request.type, sources.map { it.id })
        return sources
    }

    private suspend fun fetch(
        using: OkHttpClient,
        url: HttpUrl,
        what: String,
        onFail: (String, Boolean) -> Unit = { _, _ -> },
    ): Resolution? = try {
        get(using, url) { onFail("HTTP $it", false) }?.takeIf { it.optBoolean("success", true) }?.let(Api::parse)
            .also { if (it == null) Log.w(TAG, "$what: no usable answer") }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A timeout, a dropped connection, nonsense instead of JSON: move on to the next provider.
        Log.w(TAG, "$what failed: ${e.javaClass.simpleName}: ${e.message}")
        // Both a socket timeout and OkHttp's whole-call timeout are InterruptedIOExceptions.
        onFail(e.javaClass.simpleName, e is java.io.InterruptedIOException)
        null
    }

    /** The body of a 200 answer, else null. 504 and other server errors are just "try the next one". */
    private suspend fun get(using: OkHttpClient, url: HttpUrl, onStatus: (Int) -> Unit = {}): JSONObject? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        send(using, request).use { res ->
            if (res.code != 200) {
                Log.w(TAG, "HTTP ${res.code} from ${url.encodedPath}")
                onStatus(res.code)
                null
            } else {
                JSONObject(res.body?.string().orEmpty())
            }
        }
    }

    private suspend fun send(using: OkHttpClient, request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = using.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    /** Intro and outro from the skip-times route, in that order. Either may be null. */
    suspend fun skipTimes(malId: Int, episode: Int, durationSeconds: Long): Pair<Window?, Window?> {
        val none: Pair<Window?, Window?> = null to null
        return try {
            val o = get(client, Api.skipTimes(malId, episode, durationSeconds))
            if (o == null || !o.optBoolean("found")) return none
            val results = o.optJSONArray("results") ?: return none
            var intro: Window? = null
            var outro: Window? = null
            for (i in 0 until results.length()) {
                val r = results.getJSONObject(i)
                val interval = r.optJSONObject("interval") ?: continue
                val window = Window((interval.optDouble("startTime") * 1000).toLong(), (interval.optDouble("endTime") * 1000).toLong())
                if (window.end <= window.start) continue
                when (r.optString("skipType")) {
                    "op" -> intro = window
                    "ed" -> outro = window
                }
            }
            intro to outro
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "skip times failed: ${e.message}")
            none
        }
    }
}
