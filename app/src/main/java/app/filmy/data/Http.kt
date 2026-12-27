package app.filmy.data

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ApiException(message: String, val code: Int = 0) : Exception(message)

object Http {
    lateinit var client: OkHttpClient
        private set

    fun init(cacheDir: File) {
        client = OkHttpClient.Builder()
            .cache(Cache(File(cacheDir, "http"), 50L * 1024 * 1024))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(ServerKey.interceptor)
            .build()
    }

    suspend fun call(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(ApiException("No connection. Check your internet and try again."))
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    /** GET a URL and parse the JSON body; `body` is null for non-JSON errors. */
    suspend fun json(request: Request): Pair<Int, JSONObject> = withContext(Dispatchers.IO) {
        // Read and parse off the main thread: the body is still arriving when the call returns.
        call(request).use { res ->
            val text = try {
                res.body?.string().orEmpty()
            } catch (e: IOException) {
                throw ApiException("The connection dropped. Try again.")
            }
            val obj = try {
                JSONObject(text)
            } catch (e: Exception) {
                JSONObject()
            }
            res.code to obj
        }
    }
}
