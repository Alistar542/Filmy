package app.filmy.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.filmy.data.Episode
import app.filmy.data.EpisodeRef
import app.filmy.data.Movie
import app.filmy.data.SourceLookup
import app.filmy.data.tmdbId
import app.filmy.di
import app.filmy.player.LoadCard
import app.filmy.player.LoadLog
import app.filmy.player.MediaRequest
import app.filmy.player.ServerPlayer
import app.filmy.ui.C
import app.filmy.ui.ErrorState
import app.filmy.ui.FButton
import app.filmy.ui.Icons
import app.filmy.ui.LocalIsTv
import app.filmy.ui.PausedFilm
import app.filmy.ui.Watching
import app.filmy.ui.autoFocus
import app.filmy.ui.nav
import app.filmy.ui.rememberLoader
import kotlinx.coroutines.delay
import org.json.JSONObject

private const val ORIGIN = "https://appassets.androidplatform.net/"

private fun playerHtml(videoId: String, start: Int) = """
<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;top:0;left:0;width:100%;height:100%;border:0}</style></head>
<body><div id="p"></div>
<script>
var player;
function post(o){ try { Android.onEvent(JSON.stringify(o)); } catch(e) {} }
var tag = document.createElement('script'); tag.src = 'https://www.youtube.com/iframe_api'; document.head.appendChild(tag);
function onYouTubeIframeAPIReady(){
  player = new YT.Player('p', {
    videoId: '$videoId',
    playerVars: { autoplay: 1, start: $start, controls: 0, rel: 0, playsinline: 1, modestbranding: 1, fs: 0, iv_load_policy: 3, disablekb: 1, origin: location.origin },
    events: {
      onReady: function(){ post({e:'ready'}); player.playVideo(); },
      onStateChange: function(ev){ post({e:'state', s: ev.data}); },
      onError: function(ev){ post({e:'error', c: ev.data}); }
    }
  });
  setInterval(function(){ if (player && player.getCurrentTime) post({e:'time', t: player.getCurrentTime(), d: player.getDuration(), s: player.getPlayerState(), b: player.getVideoLoadedFraction()}); }, 500);
}
function cmd(c, v){
  if (!player || !player.getPlayerState) return;
  if (c === 'play') player.playVideo();
  else if (c === 'pause') player.pauseVideo();
  else if (c === 'toggle') { var s = player.getPlayerState(); if (s === 1 || s === 3) player.pauseVideo(); else player.playVideo(); }
  else if (c === 'rate') player.setPlaybackRate(v);
  else if (c === 'seek') player.seekTo(v, true);
  else if (c === 'volume') player.setVolume(v);
}
</script></body></html>
"""

@Composable
fun PlayerScreen(id: Int, trailerKey: String?, free: Boolean = false) {
    val nav = nav()
    val isTrailer = !trailerKey.isNullOrBlank()
    val fromStart = remember(id) { FromStart.take(id) }
    // A negative id is a series; only its trailer plays through here.
    val details = rememberLoader(id) { if (id < 0) di.tmdb.seriesDetails(id).playerInfo() else di.tmdb.details(id).playerInfo() }
    // YouTube plays trailers, and the free copy when that was asked for. Otherwise a film comes from the
    // person's own sources if they have it, else from the server.
    val log = remember(id, free) { LoadLog() }
    val own = rememberLoader(id, free) { if (isTrailer || free || id < 0) SourceLookup() else di.sources.movie(id, log::on) }
    val direct = own.value?.video
    // The free copy also stands in when none of the person's sources has the film.
    val missing = id > 0 && own.value?.let { it.video == null && it.problem == null } == true
    val videoId = if (isTrailer) trailerKey else if (free || missing) di.free.known(id)?.videoId else null
    // Set when the sources file failed and the viewer chose the built-in server instead.
    var builtIn by remember { mutableStateOf(false) }
    val problem = own.value?.problem?.takeIf { !builtIn }

    when {
        own.loading -> PlayerWaiting(log)
        (direct != null || problem != null) && (details.value != null || details.error != null) -> {
            val movie = details.value?.movie ?: Movie(id, "Film")
            val saved = remember { di.library.progressFor(movie.id) }
            DirectPlayer(
                title = movie.title,
                label = details.value?.line.orEmpty(),
                details = details.value,
                video = direct,
                startAt = remember { if (fromStart) 0 else resumeAt(saved?.t ?: 0.0, saved?.d ?: 0.0) },
                onProgress = { t, d -> di.library.setProgress(movie, t, d) },
                onFinished = { di.library.markWatched(movie); di.library.dropProgress(movie.id) },
                choices = remember { di.sources.movieChoices(id) },
                problem = problem,
                onBuiltIn = { builtIn = true },
                log = log,
            )
        }
        direct != null || problem != null -> PlayerWaiting(log)
        videoId == null && !isTrailer && !free && id > 0 -> {
            // Waits for the title, which the history needs.
            if (details.value == null && details.error == null) {
                PlayerWaiting()
            } else {
                val movie = details.value?.movie ?: Movie(id, "Film")
                val saved = remember { di.library.progressFor(movie.id) }
                ServerPlayer(
                    request = MediaRequest.Film(movie.id),
                    title = movie.title,
                    label = details.value?.line.orEmpty(),
                    details = details.value,
                    startAt = remember { if (fromStart) 0 else resumeAt(saved?.t ?: 0.0, saved?.d ?: 0.0) },
                    onProgress = { t, d -> di.library.setProgress(movie, t, d) },
                    onFinished = { di.library.markWatched(movie); di.library.dropProgress(movie.id) },
                )
            }
        }
        videoId == null -> ErrorState("There's no copy of this film to play.", null, action = { FButton("Back", { nav.back() }, modifier = Modifier.autoFocus()) })
        details.value == null && details.error == null -> PlayerWaiting()
        else -> {
            val movie = details.value?.movie ?: Movie(id, "Film")
            val saved = remember { if (isTrailer) null else di.library.progressFor(movie.id) }
            PlayerContent(
                title = movie.title,
                label = listOfNotNull(if (isTrailer) "Trailer" else null, details.value?.line?.ifEmpty { null }).joinToString("  \u00b7  "),
                details = details.value,
                videoId = videoId,
                startAt = remember { if (fromStart) 0 else resumeAt(saved?.t ?: 0.0, saved?.d ?: 0.0) },
                track = !isTrailer,
                onProgress = { t, d -> di.library.setProgress(movie, t, d, free = true) },
                onFinished = { di.library.markWatched(movie); di.library.dropProgress(movie.id) },
            )
        }
    }
}

/** A player screen before its player exists: the same spinner and, on a TV, the same status card. */
@Composable
private fun PlayerWaiting(log: LoadLog? = null) {
    // Still finding the film: not the moment for a screensaver.
    Watching(playing = true, paused = null, stop = {}, keepOn = null)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CircularProgressIndicator(color = C.Accent, strokeWidth = 3.dp, modifier = Modifier.align(Alignment.Center).size(48.dp))
        if (log != null && LocalIsTv.current) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = 32.dp)) {
                LoadCard(log, name = { it }, loading = false, height = 0, buffered = 0)
            }
        }
    }
}

/** One episode of a series, from a free official upload or a linked copy. */
@Composable
fun EpisodePlayerScreen(showId: Int, ref: EpisodeRef, free: Boolean = false) {
    val nav = nav()
    val fromStart = remember(showId, ref) { FromStart.take(showId) }
    val log = remember(showId, ref) { LoadLog() }
    val loader = rememberLoader(showId, ref) {
        val series = di.tmdb.seriesDetails(showId)
        val show = series.show
        val episode = di.tmdb.season(showId, ref.season).firstOrNull { it.number == ref.episode }
        EpisodeToPlay(series.playerInfo(episode), show, episode, nextAiredEpisode(showId, ref), di.sources.episode(show.tmdbId, ref, log::on))
    }
    val value = loader.value
    if (value == null) {
        if (loader.error != null) ErrorState(loader.error?.message ?: "Couldn't load this episode.", loader.reload)
        else PlayerWaiting(log)
        return
    }
    val (info, show, episode, next, own) = value
    val line = listOf(ref.label, episode?.name.orEmpty(), info.line).filter { it.isNotEmpty() }.joinToString("  \u00b7  ")
    val videoId = remember {
        // As for a film: asked for, or nothing of the person's own has it.
        if (free || (own.video == null && own.problem == null)) di.free.knownEpisode(show, ref)?.videoId else null
    }
    val direct = own.video
    var builtIn by remember { mutableStateOf(false) }
    val problem = own.problem?.takeIf { !builtIn }
    if (!free && (direct != null || problem != null)) {
        val saved = remember { di.library.state.value.series[show.id]?.positions?.get(ref.key) }
        DirectPlayer(
            title = show.title,
            label = line,
            details = info,
            video = direct,
            startAt = remember { if (fromStart) 0 else resumeAt(saved?.first ?: 0.0, saved?.second ?: 0.0) },
            onProgress = { t, d -> di.library.setEpisodeProgress(show, ref, t, d) },
            onFinished = { di.library.markEpisodeWatched(show, ref, next) },
            nextLabel = next?.let { "Next episode · ${it.label}" },
            onNext = { next?.let { NextEpisode.request = show.id to it; nav.back() } },
            choices = remember { di.sources.episodeChoices(show.tmdbId, ref) },
            problem = problem,
            onBuiltIn = { builtIn = true },
            log = log,
        )
        return
    }
    if (!free && videoId == null) {
        val at = remember { di.library.state.value.series[show.id]?.positions?.get(ref.key) }
        ServerPlayer(
            request = MediaRequest.Show(show.tmdbId, ref.season, ref.episode),
            title = show.title,
            label = line,
            details = info,
            startAt = remember { if (fromStart) 0 else resumeAt(at?.first ?: 0.0, at?.second ?: 0.0) },
            onProgress = { t, d -> di.library.setEpisodeProgress(show, ref, t, d) },
            onFinished = { di.library.markEpisodeWatched(show, ref, next) },
            nextLabel = next?.let { "Next episode · ${it.label}" },
            onNext = { next?.let { NextEpisode.request = show.id to it; nav.back() } },
        )
        return
    }
    if (videoId == null) {
        ErrorState("There's no free copy of this episode to play.", null, action = { FButton("Back", { nav.back() }, modifier = Modifier.autoFocus()) })
        return
    }
    val saved = remember { di.library.state.value.series[show.id]?.positions?.get(ref.key) }
    PlayerContent(
        title = show.title,
        label = line,
            details = info,
        videoId = videoId,
        startAt = remember { if (fromStart) 0 else resumeAt(saved?.first ?: 0.0, saved?.second ?: 0.0) },
        track = true,
        onProgress = { t, d -> di.library.setEpisodeProgress(show, ref, t, d, free = true) },
        onFinished = { di.library.markEpisodeWatched(show, ref, next) },
        nextLabel = next?.let { "Next episode · ${it.label}" },
        onNext = { next?.let { NextEpisode.request = show.id to it; nav.back() } },
    )
}

/** One anime episode from the server. The app keeps no anime history; the server is told the progress. */
@Composable
fun AnimePlayerScreen(anilistId: Int, episode: Int, malId: Int?) {
    ServerPlayer(
        request = MediaRequest.Anime(anilistId, episode, malId),
        title = "Anime",
        label = "Episode $episode",
        startAt = 0,
        onProgress = { _, _ -> },
        onFinished = {},
    )
}

private data class EpisodeToPlay(val info: PlayerInfo, val show: Movie, val episode: Episode?, val next: EpisodeRef?, val own: SourceLookup)

/** Set by "Start over": the next player to open for this film or series begins at the beginning. The saved
 * place is only replaced once it plays. */
object FromStart {
    var id: Int? = null
    fun take(of: Int): Boolean = (id == of).also { id = null }
}

/** Resume a few seconds early; start over if it was nearly finished. */
private fun resumeAt(t: Double, d: Double): Int = if (d > 0 && t / d < 0.95) (t - 5).toInt().coerceAtLeast(0) else 0

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PlayerContent(
    title: String,
    label: String,
    videoId: String,
    startAt: Int,
    track: Boolean,
    onProgress: (Double, Double) -> Unit,
    onFinished: () -> Unit,
    nextLabel: String? = null,
    onNext: () -> Unit = {},
    details: PlayerInfo? = null,
) {
    val nav = nav()
    val context = LocalContext.current
    val view = LocalView.current
    val tv = LocalIsTv.current

    var webView by remember { mutableStateOf<WebView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var time by remember { mutableDoubleStateOf(startAt.toDouble()) }
    var duration by remember { mutableDoubleStateOf(0.0) }
    var errorCode by remember { mutableIntStateOf(0) }
    var ytMode by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var lastSave by remember { mutableDoubleStateOf(0.0) }
    var loaded by remember { mutableDoubleStateOf(0.0) }
    var speed by remember { mutableStateOf(1f) }
    var speedOpen by remember { mutableStateOf(false) }
    val chrome = remember { ChromeState() }
    // Bumped when the web view's process dies, to build a new one.
    var generation by remember { mutableIntStateOf(0) }

    fun js(code: String) { webView?.evaluateJavascript(code, null) }
    fun seek(sec: Double) {
        // The length isn't known until the video has loaded, and skipping back before then asks for a time below zero.
        time = if (duration > 0) sec.coerceIn(0.0, duration) else sec.coerceAtLeast(0.0)
        ended = false
        js("cmd('seek', $time)")
    }

    fun persist(force: Boolean = false) {
        if (!track || duration <= 0) return
        if (!finished && time / duration >= 0.9) {
            finished = true
            onFinished()
        } else if (!finished && time > 30 && (force || time - lastSave >= 10)) {
            lastSave = time
            onProgress(time, duration)
        }
    }

    // Messages from the YouTube player come in on a background thread.
    val bridge = remember {
        object {
            val handler = Handler(Looper.getMainLooper())

            @JavascriptInterface
            fun onEvent(json: String) {
                handler.post {
                    try {
                        val o = JSONObject(json)
                        when (o.optString("e")) {
                            "state" -> {
                                val s = o.optInt("s")
                                playing = s == 1
                                buffering = s == 3 || s == -1
                                if (s == 0) ended = true
                                if (s == 1) { errorCode = 0; ended = false }
                            }
                            "time" -> {
                                time = o.optDouble("t", time)
                                val d = o.optDouble("d", 0.0)
                                if (d > 0) duration = d
                                loaded = o.optDouble("b", loaded)
                                val s = o.optInt("s", -2)
                                playing = s == 1
                                buffering = s == 3 || s == -1
                                persist()
                            }
                            "error" -> errorCode = o.optInt("c", -1)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    // Full screen, screen on, landscape on a phone.
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            persist(force = true)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { webView?.onPause(); persist(force = true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { webView?.onResume() }

    LaunchedEffect(ytMode) { if (ytMode) { delay(60); webView?.requestFocus() } }
    LaunchedEffect(finished) { if (finished && nextLabel != null) chrome.show() }

    fun leaveYouTube() {
        ytMode = false
        webView?.isFocusable = false
        webView?.isFocusableInTouchMode = false
    }

    val transport = Transport(
        position = (time * 1000).toLong(),
        duration = (duration * 1000).toLong(),
        buffered = (duration * loaded * 1000).toLong(),
        playing = playing,
        buffering = buffering && errorCode == 0,
        ended = ended,
        seekable = duration > 0,
        live = false,
        toggle = { js("cmd('toggle')") },
        setPlaying = { js(if (it) "cmd('play')" else "cmd('pause')") },
        seekTo = { seek(it / 1000.0) },
        speed = speed,
    )
    val going = errorCode == 0 && !ended && (playing || buffering)
    Watching(
        playing = going,
        paused = if (going || errorCode != 0 || ended) null
        else PausedFilm(title, details?.movie?.let { it.backdrop ?: it.posterLarge }, transport.position, transport.duration, speed),
        ended = ended,
        stop = { js("cmd('pause')") },
        volume = { js("cmd('volume', ${(it * 100).toInt()})") },
    )
    val startOver = { seek(0.0); js("cmd('play')") }
    fun skipAd() {
        ytMode = true
        webView?.isFocusable = true
        webView?.isFocusableInTouchMode = true
        Toast.makeText(context, "Use the remote on the video. Back returns to Filmy's controls.", Toast.LENGTH_LONG).show()
    }
    val buttons = buildList {
        if (!tv) add(PlayerButton(Icons.Replay, "Start over", startOver))
        add(PlayerButton(Icons.Replay10, "Back 10 seconds", { seek(time - 10) }))
        add(PlayerButton(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause" else "Play", transport.toggle, main = true))
        add(PlayerButton(Icons.Forward10, "Forward 10 seconds", { seek(time + 10) }))
        if (nextLabel != null) add(PlayerButton(Icons.SkipNext, "Next episode", onNext, slot = Slot.Left))
        if (tv) {
            if (nextLabel == null) add(PlayerButton(Icons.Replay, "Start over", startOver, slot = Slot.Left, iconOnly = true))
            add(PlayerButton(Icons.More, "More", {}, slot = Slot.Right, panel = {
                panelPage(
                    "More",
                    buildList {
                        add(speedRow(speed) { speed = it; js("cmd('rate', $it)") })
                        add(PanelRow("Skip ad", onClick = ::skipAd))
                        add(sleepRow(episodes = nextLabel != null))
                        if (nextLabel != null) add(PanelRow("Start over", onClick = startOver))
                    },
                )
            }))
        } else {
            add(PlayerButton(Icons.Speed, "Speed: ${speedLabel(speed)}", { speedOpen = true }, active = speed != 1f, option = true))
            add(PlayerButton(Icons.OpenInNew, "Skip ad", ::skipAd, option = true))
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        androidx.compose.runtime.key(generation) { AndroidView(
            modifier = Modifier.besideDetails(chrome.detailsOpen, tv),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(android.graphics.Color.BLACK)
                    isFocusable = false
                    isFocusableInTouchMode = false
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        cacheMode = WebSettings.LOAD_DEFAULT
                        userAgentString = userAgentString.replace("; wv", "")
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(dead: WebView, detail: RenderProcessGoneDetail): Boolean {
                            webView = null
                            ytMode = false
                            buffering = true
                            // Twice is enough; after that say it can't play rather than loop.
                            if (generation < 2) generation++ else errorCode = -1
                            return true
                        }
                    }
                    webChromeClient = WebChromeClient()
                    addJavascriptInterface(bridge, "Android")
                    loadDataWithBaseURL(ORIGIN, playerHtml(videoId, if (generation > 0) time.toInt() else startAt), "text/html", "utf-8", null)
                    webView = this
                }
            },
            // Destroyed only once it is out of the window.
            onRelease = { it.stopLoading(); (it.parent as? ViewGroup)?.removeView(it); it.destroy(); if (webView === it) webView = null },
        ) }

        PlayerChrome(
            transport = transport,
            title = title,
            subtitle = label,
            buttons = buttons,
            onExit = { if (ytMode) leaveYouTube() else nav.back() },
            state = chrome,
            enabled = !ytMode && errorCode == 0,
            holdOpen = speedOpen,
            upNext = nextLabel?.let { UpNext(it, onNext) },
            details = details,
        )
        if (speedOpen) SpeedDialog(speed, { speed = it; js("cmd('rate', $it)") }) { speedOpen = false }

        if (ytMode) Text(
            "YouTube controls · Back returns to Filmy",
            color = C.Fg, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.TopCenter).padding(12.dp).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 6.dp),
        )

        if (errorCode != 0) Box(Modifier.fillMaxSize().background(Color(0xEE000000)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(32.dp)) {
                Text("This video can't play inside Filmy", color = C.Fg, style = MaterialTheme.typography.headlineSmall)
                Text(
                    when (errorCode) {
                        101, 150, 153 -> "Its owner only allows it to be watched on YouTube."
                        100 -> "This video has been removed or made private."
                        else -> "YouTube couldn't play it (error $errorCode)."
                    },
                    color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FButton("Open in YouTube", {
                        // The web address first: YouTube's TV app crashes on the short "vnd.youtube:" form.
                        val intents = listOf(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId")),
                            Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$videoId")),
                        )
                        val ok = intents.any { i -> try { context.startActivity(i); true } catch (e: Exception) { false } }
                        if (!ok) Toast.makeText(context, "Open youtube.com/watch?v=$videoId on another device.", Toast.LENGTH_LONG).show()
                    }, icon = Icons.OpenInNew, primary = true, modifier = Modifier.autoFocus())
                    FButton("Back", { nav.back() })
                }
            }
        }
    }
}
