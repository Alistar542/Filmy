package app.filmy.data

import android.content.Context
import android.net.ConnectivityManager
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.Request

/**
 * Follows a home server whose address changes. When a source on a private IPv4 address stops answering,
 * the Wi-Fi network is searched for a device on the same port that replies like the same JSON API, and
 * that address is used (and remembered) from then on.
 */
class Lan(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val prefs = context.getSharedPreferences("filmy.lan", Context.MODE_PRIVATE)
    private val searching = Mutex()
    private val searched = HashMap<String, Long>() // key -> when nothing was found

    /** [url] at the address its server was last found at. */
    fun current(url: HttpUrl): HttpUrl {
        val host = prefs.getString(key(url), null) ?: return url
        return url.newBuilder().host(host).build()
    }

    /**
     * Where to go instead of [url], after it failed: the same request at the server's new address.
     * Null when the server is still where it was, isn't a home one, or can't be found.
     * [configured] is the address as written in the sources file.
     */
    suspend fun moved(configured: HttpUrl, url: HttpUrl): HttpUrl? {
        if (!isHome(configured.host)) return null
        return searching.withLock {
            // Another request may have found it while this one waited.
            val latest = current(configured)
            if (latest.host != url.host) return@withLock url.newBuilder().host(latest.host).build()
            if (open(url.host, url.port, CHECK_MS) && answers(url)) return@withLock null
            val key = key(configured)
            if (System.currentTimeMillis() - (searched[key] ?: 0L) < RETRY_AFTER) return@withLock null
            val host = search(url)
            if (host == null) {
                searched[key] = System.currentTimeMillis()
                null
            } else {
                prefs.edit().putString(key, host).apply()
                url.newBuilder().host(host).build()
            }
        }
    }

    /** True if something accepts connections there. Quick, unlike waiting for a request to time out. */
    suspend fun reachable(url: HttpUrl): Boolean = !isHome(url.host) || open(url.host, url.port, CHECK_MS)

    /** [reachable], but asked of any address, not only a home one. */
    suspend fun listening(url: HttpUrl): Boolean = open(url.host, url.port, CHECK_MS)

    private fun key(url: HttpUrl) = "${url.host}:${url.port}"

    private fun isHome(host: String): Boolean {
        val ip = host.split(".").mapNotNull { it.toIntOrNull() }
        if (ip.size != 4 || host.count { it == '.' } != 3) return false
        return ip[0] == 10 || (ip[0] == 192 && ip[1] == 168) || (ip[0] == 172 && ip[1] in 16..31)
    }

    private suspend fun open(host: String, port: Int, timeout: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeout) }
            true
        } catch (_: IOException) {
            false
        }
    }

    /**
     * Whether this looks like the API: asked without its parameters, the same path replies with JSON.
     * Routers and other web servers on the same port answer with a page or "not found".
     */
    private suspend fun answers(url: HttpUrl): Boolean = withContext(Dispatchers.IO) {
        val client = Http.client.newBuilder().callTimeout(8, TimeUnit.SECONDS).followRedirects(false).build()
        try {
            val bare = url.newBuilder().query(null).build()
            client.newCall(Request.Builder().url(bare).cacheControl(CacheControl.FORCE_NETWORK).build()).execute().use { res ->
                res.code != 404 && res.header("Content-Type").orEmpty().startsWith("application/json")
            }
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun search(url: HttpUrl): String? {
        val hosts = neighbours()
        val gate = Semaphore(64)
        val listening = coroutineScope {
            hosts.map { host -> async { gate.withPermit { host.takeIf { open(it, url.port, SCAN_MS) } } } }.awaitAll()
        }.filterNotNull()
        return listening.firstOrNull { answers(url.newBuilder().host(it).build()) }
    }

    /** The other addresses on this device's network, at most the 1022 around its own. */
    private fun neighbours(): List<String> {
        val link = connectivity.getLinkProperties(connectivity.activeNetwork ?: return emptyList()) ?: return emptyList()
        val own = link.linkAddresses.firstOrNull { it.address is Inet4Address && it.address.isSiteLocalAddress } ?: return emptyList()
        val address = own.address.address.fold(0) { all, byte -> (all shl 8) or (byte.toInt() and 0xff) }
        val prefix = own.prefixLength.coerceIn(22, 30)
        val size = 1 shl (32 - prefix)
        val first = address and (size - 1).inv()
        return (1 until size - 1).map { first + it }.filter { it != address }
            .map { "${it ushr 24 and 0xff}.${it ushr 16 and 0xff}.${it ushr 8 and 0xff}.${it and 0xff}" }
    }

    private companion object {
        const val CHECK_MS = 2000
        const val SCAN_MS = 600
        const val RETRY_AFTER = 60_000L
    }
}
