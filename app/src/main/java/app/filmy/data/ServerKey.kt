package app.filmy.data

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import app.filmy.Config
import app.filmy.di
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor

/**
 * The key your own server asks for when it has sign-in turned on. It goes only to the address it
 * was saved for, never to TMDB, YouTube, live TV or a sources file that points somewhere else.
 */
object ServerKey {
    /** Config's address if one was written there, else the server that the video sources play from. */
    fun serverAddress(sources: Sources): HttpUrl? {
        val written = Config.BASE_URL.toHttpUrlOrNull()
        if (written != null && written.host != "myserver") return written
        val play = sources.list.value.flatMap { listOfNotNull(it.movie, it.episode) }
            .firstOrNull { "/api/movie/play" in it || "/api/tv/play" in it } ?: return null
        return (play.substringBefore("/api/") + "/").toHttpUrlOrNull()
    }

    private fun origin(url: HttpUrl) = "${url.scheme}://${url.host}:${url.port}"

    /** Keeps [key] for the server in use now. An empty key removes it. */
    fun save(key: String) {
        // Only what a request header can carry.
        val clean = key.filter { it in '!'..'~' }
        di.settings.saveServerKey(clean, serverAddress(di.sources)?.let(::origin).orEmpty())
    }

    /** The Authorization value for a request to [url], or null if it isn't your server. */
    private fun authorization(url: HttpUrl): String? {
        val (key, server) = di.settings.serverKey.value
        return if (key.isNotEmpty() && origin(url) == server) "Bearer $key" else null
    }

    /** For OkHttp clients. */
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        val value = authorization(request.url)
        chain.proceed(if (value == null) request else request.newBuilder().header("Authorization", value).build())
    }

    /** For players: [upstream], with the key on requests to your server. */
    fun dataSource(context: Context, upstream: DataSource.Factory? = null): DataSource.Factory {
        val base = if (upstream == null) DefaultDataSource.Factory(context) else DefaultDataSource.Factory(context, upstream)
        return ResolvingDataSource.Factory(base) { spec ->
            val value = url(spec.uri)?.let(::authorization)
            if (value == null) spec else spec.withAdditionalHeaders(mapOf("Authorization" to value))
        }
    }

    private fun url(uri: Uri): HttpUrl? = uri.toString().toHttpUrlOrNull()
}
