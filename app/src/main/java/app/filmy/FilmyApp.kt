package app.filmy

import android.app.Application
import app.filmy.data.Discovery
import app.filmy.data.FreeMovies
import app.filmy.data.Http
import app.filmy.data.Library
import app.filmy.data.Playlists
import app.filmy.data.Settings
import app.filmy.data.Sources
import app.filmy.data.Sync
import app.filmy.data.Tmdb
import app.filmy.player.Resolver
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class FilmyApp : Application(), ImageLoaderFactory {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: Settings
        private set
    lateinit var tmdb: Tmdb
        private set
    lateinit var library: Library
        private set
    lateinit var free: FreeMovies
        private set
    lateinit var discovery: Discovery
        private set
    lateinit var playlists: Playlists
        private set
    lateinit var sources: Sources
        private set
    lateinit var resolver: Resolver
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        Http.init(cacheDir)
        settings = Settings(this)
        tmdb = Tmdb(settings)
        library = Library(this, appScope)
        free = FreeMovies(this, settings, appScope)
        discovery = Discovery(this, tmdb)
        playlists = Playlists(this, tmdb, discovery, settings, appScope)
        sources = Sources(this, appScope)
        sources.refresh()
        resolver = Resolver(this)
        Sync(this, library, sources, appScope)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        // Wikimedia, which hosts some channel logos, refuses the library's default User-Agent.
        .okHttpClient {
            Http.client.newBuilder()
                .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Filmy/2.0 (Android)").build()) }
                .build()
        }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.2).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(150L * 1024 * 1024).build() }
        .crossfade(true)
        .build()

    companion object {
        lateinit var instance: FilmyApp
            private set
    }
}

val di: FilmyApp get() = FilmyApp.instance
