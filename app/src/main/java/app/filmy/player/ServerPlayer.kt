package app.filmy.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C as Media
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import app.filmy.data.ServerKey
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import app.filmy.di
import app.filmy.ui.C
import app.filmy.ui.ErrorState
import app.filmy.ui.FButton
import app.filmy.ui.Icons
import app.filmy.ui.LocalIsTv
import app.filmy.ui.PausedFilm
import app.filmy.ui.Watching
import app.filmy.ui.screens.sleepRow
import app.filmy.ui.screens.PanelColumn
import app.filmy.ui.screens.PanelPage
import app.filmy.ui.screens.PanelRow
import app.filmy.ui.screens.PictureFit
import app.filmy.ui.screens.Slot
import app.filmy.ui.screens.fitRow
import app.filmy.ui.screens.panelPage
import app.filmy.ui.screens.speedRow
import app.filmy.ui.screens.toPanelRow
import app.filmy.ui.nav
import app.filmy.ui.screens.ChromeState
import app.filmy.ui.screens.PlayerButton
import app.filmy.ui.screens.PlayerChrome
import app.filmy.ui.screens.besideDetails
import app.filmy.ui.screens.PlayerInfo
import app.filmy.ui.screens.UpNext
import app.filmy.ui.screens.VideoPicture
import app.filmy.ui.screens.exoTransport
import app.filmy.ui.screens.fromPlaylist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PROGRESS_EVERY_MS = 15_000L

enum class Quality(val label: String, val width: Int, val height: Int, val bitrate: Int) {
    Auto("Auto", Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE),
    P1080("1080p", 1920, 1080, 12_000_000),
    P720("720p", 1280, 720, 6_000_000),
    P480("480p", 854, 480, 3_000_000),
}

private enum class Sheet { Audio, Subtitles, Servers, Quality }

/**
 * Plays one thing from the server: finds a provider that answers, and lets the viewer change audio,
 * subtitles, provider and quality. [onProgress] and [onFinished] keep the app's own history.
 */
@OptIn(UnstableApi::class)
@Composable
fun ServerPlayer(
    request: MediaRequest,
    title: String,
    label: String,
    startAt: Int,
    onProgress: (Double, Double) -> Unit,
    onFinished: () -> Unit,
    nextLabel: String? = null,
    onNext: () -> Unit = {},
    details: PlayerInfo? = null,
) {
    val nav = nav()
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val resolver = di.resolver
    val tv = LocalIsTv.current

    val selector = remember { DefaultTrackSelector(context) }
    val player = remember {
        val http = DefaultHttpDataSource.Factory().setUserAgent(USER_AGENT).setAllowCrossProtocolRedirects(true)
        ExoPlayer.Builder(context)
            .setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ServerKey.dataSource(context, http)))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .build()
            .apply { playWhenReady = true }
    }
    val chrome = remember { ChromeState() }
    val log = remember { LoadLog() }
    // From asking for a stream until its picture is ready: the status panel's lifetime.
    var opening by remember { mutableStateOf(true) }

    var current by remember { mutableStateOf<Resolved?>(null) }
    var sources by remember { mutableStateOf(emptyList<Source>()) }
    // Provider ids from Config or memory, so there is something to pick even if none has answered.
    var known by remember { mutableStateOf(emptyList<String>()) }
    var audio by remember { mutableStateOf("en") }
    var subtitle by remember { mutableStateOf<Subtitle?>(null) }
    // Until the viewer picks (Off included), the stream's own default applies.
    var subtitlePicked by remember { mutableStateOf(false) }
    var wantedSubtitle by remember { mutableStateOf<Subtitle?>(null) }
    var quality by remember { mutableStateOf(Quality.Auto) }
    var fit by remember { mutableStateOf(PictureFit.Fit) }
    var speed by remember { mutableStateOf(1f) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }
    var intro by remember { mutableStateOf<Window?>(null) }
    var outro by remember { mutableStateOf<Window?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Providers that answered but then wouldn't play.
    val broken = remember { mutableSetOf<String>() }
    // Where to carry on from when the stream is swapped.
    val resumeAt = remember { longArrayOf(startAt * 1000L) }
    val started = remember { booleanArrayOf(false) }

    fun position(): Long {
        if (player.mediaItemCount > 0) resumeAt[0] = player.currentPosition
        return resumeAt[0]
    }

    fun persist() {
        val duration = player.duration
        if (duration <= 0 || duration == Media.TIME_UNSET) return
        val at = position()
        if (at <= 0) return
        val t = at / 1000.0
        val d = duration / 1000.0
        if (finished) return
        if (at >= duration * 0.9) {
            finished = true
            onFinished()
        } else if (t > 30) {
            onProgress(t, d)
        }
    }

    fun applyTracks() {
        selector.parameters = selector.buildUponParameters()
            .setPreferredAudioLanguage(Languages.toIso3(audio))
            .clearOverridesOfType(Media.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(Media.TRACK_TYPE_TEXT, subtitle == null)
            .setPreferredTextLanguage(subtitle?.let { Languages.toIso3(it.language) })
            .setMaxVideoSize(quality.width, quality.height)
            .setMaxVideoBitrate(quality.bitrate)
            .build()
    }

    /** Subtitles are loaded alongside the video, and two may share a language, so pick the exact one by name. */
    fun selectSideLoaded(tracks: Tracks) {
        val wanted = subtitle ?: return
        val group = tracks.groups.firstOrNull { g ->
            g.type == Media.TRACK_TYPE_TEXT && !g.fromPlaylist() && g.getTrackFormat(0).label == wanted.label
        } ?: return
        if (group.isSelected) return
        selector.parameters = selector.buildUponParameters()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
            .build()
    }

    fun load(resolved: Resolved) {
        val stream = resolved.stream
        val from = position()
        current = resolved
        sources = (resolved.listed + sources).distinctBy { it.id }
        intro = stream.intro
        outro = stream.outro
        subtitle = if (!subtitlePicked) {
            stream.subtitles.firstOrNull { it.isDefault }
        } else {
            // The same subtitles on the new stream, else any in that language.
            wantedSubtitle?.let { wanted ->
                val inLanguage = stream.subtitles.filter { Languages.same(it.language, wanted.language) }
                inLanguage.firstOrNull { it.label == wanted.label } ?: inLanguage.firstOrNull()
            }
        }
        val item = MediaItem.Builder().setUri(stream.url).setMimeType(MimeTypes.APPLICATION_M3U8)
        // The server lists subtitles as separate files for everything it plays; the playlist has none.
        item.setSubtitleConfigurations(
            stream.subtitles.map {
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(it.url))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(Languages.toIso3(it.language))
                    .setLabel(it.label)
                    .setId(it.id)
                    .build()
            },
        )
        applyTracks()
        opening = true
        player.setMediaItem(item.build(), from)
        player.prepare()
    }

    /** Walk the providers; a failure here fills the screen with a way to try again. */
    fun resolve(preferred: String? = null, rediscover: Boolean = false) {
        job?.cancel()
        failure = null
        busy = true
        opening = true
        job = scope.launch {
            try {
                load(resolver.resolve(request, audio, preferred, broken, rediscover, log::on))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                player.stop()
                opening = false
                failure = e.message ?: "Couldn't get a stream."
                known = resolver.known(request.type) // discovery may only just have filled it in
            }
            busy = false
        }
    }

    /** Change to another provider the viewer picked. If it doesn't answer, what is playing carries on. */
    fun switchServer(source: Source) {
        job?.cancel()
        busy = true
        opening = true
        notice = null
        log.clear()
        log.on(ResolveEvent.Asking(source.id, 1, 1))
        job = scope.launch {
            val from = System.currentTimeMillis()
            val stream = resolver.one(request, audio, source.id)
            if (stream == null) {
                opening = false
                notice = if (player.playbackState == Player.STATE_IDLE) "${source.name} didn't answer. Try another server."
                else "${source.name} didn't answer. Still playing from the last server."
            } else {
                broken.remove(source.id)
                log.on(ResolveEvent.Answered(source.id, System.currentTimeMillis() - from, stream.subtitles.size))
                player.playWhenReady = true
                load(Resolved(source.id, stream, stream.sources))
            }
            busy = false
        }
    }

    fun chooseAudio(track: AudioTrack) {
        if (Languages.same(track.lang, audio)) return
        val before = audio
        audio = track.id
        applyTracks()
        if (request.type != MediaType.Anime) return
        // Anime has one playlist per language, so ask for the new one and carry on from the same place.
        job?.cancel()
        busy = true
        opening = true
        notice = null
        log.clear()
        job = scope.launch {
            try {
                load(resolver.resolve(request, audio, current?.server, broken, onEvent = log::on))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                audio = before
                applyTracks()
                opening = false
                notice = "No server has ${track.name} audio right now."
            }
            busy = false
        }
    }

    fun chooseSubtitle(choice: Subtitle?) {
        subtitle = choice
        subtitlePicked = true
        wantedSubtitle = choice
        applyTracks()
        selectSideLoaded(player.currentTracks)
    }

    /** From the error screen to the bare player, with the provider list open. */
    fun chooseByHand() {
        failure = null
        notice = null
        sheet = Sheet.Servers
        chrome.show()
    }

    LaunchedEffect(Unit) {
        known = resolver.known(request.type)
        resolve()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && !started[0]) {
                    started[0] = true
                    chrome.show() // the focus lands on play / pause
                }
                // Not while still asking: that is the old stream catching up.
                if (state == Player.STATE_READY && !busy) opening = false
                if (state == Player.STATE_ENDED) persist()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) persist()
            }

            override fun onTracksChanged(tracks: Tracks) = selectSideLoaded(tracks)

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                // This provider's stream is bad: go on to the next one.
                val server = current?.server ?: return
                android.util.Log.w("ServerPlayer", "provider $server wouldn't play: ${error.errorCodeName}")
                broken += server
                log.clear()
                log.wouldNotPlay(server, error.errorCodeName)
                resolve()
            }
        }
        player.addListener(listener)
        val activity = context as? Activity
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            persist()
            player.removeListener(listener)
            player.release()
            bars?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // The remote's play/pause, fast-forward and rewind, straight from the activity.
    DisposableEffect(player) {
        val handler: (KeyEvent) -> Boolean = handler@{ event ->
            if (failure != null) return@handler false
            if (event.action == KeyEvent.ACTION_DOWN) {
                val step = if (event.repeatCount > 20) 60_000L else if (event.repeatCount > 6) 30_000L else 10_000L
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (event.repeatCount == 0) {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                        player.playWhenReady = !player.playWhenReady
                    }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekTo(player.currentPosition + step)
                    KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekTo((player.currentPosition - step).coerceAtLeast(0))
                }
                if (sheet == null) chrome.show()
            }
            true
        }
        MediaKeys.handler = handler
        onDispose { if (MediaKeys.handler === handler) MediaKeys.handler = null }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() } // the pause reports progress
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { persist() }
    LaunchedEffect(player) {
        while (true) {
            delay(PROGRESS_EVERY_MS)
            if (player.isPlaying) persist()
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(6_000)
            notice = null
        }
    }
    LaunchedEffect(finished) { if (finished && nextLabel != null) chrome.show() }

    val transport = exoTransport(player)

    val going = failure == null && (busy || (transport.playing && player.playbackState != Player.STATE_IDLE))
    Watching(
        playing = going,
        paused = if (going || failure != null || transport.ended || current == null) null
        else PausedFilm(title, details?.movie?.let { it.backdrop ?: it.posterLarge }, transport.position, transport.duration, speed),
        ended = transport.ended,
        stop = { player.pause() },
        volume = { player.volume = it },
    )

    // Anime with a MAL id has its own skip-times route, which needs the length of the episode.
    val seconds = transport.duration / 1000
    LaunchedEffect(seconds > 0, current) {
        val anime = request as? MediaRequest.Anime ?: return@LaunchedEffect
        val malId = anime.malId ?: return@LaunchedEffect
        if (seconds <= 0) return@LaunchedEffect
        val (op, ed) = resolver.skipTimes(malId, anime.episode, seconds)
        if (op != null) intro = op
        if (ed != null) outro = ed
    }
    val inIntro = intro?.contains(transport.position) == true
    val inOutro = outro?.contains(transport.position) == true
    // Offer the skip button once as each window starts.
    LaunchedEffect(inIntro, inOutro) { if ((inIntro || inOutro) && sheet == null) chrome.show() }

    // Every known provider in order, under the server's own name for it once it has told us one.
    val listing = known.map { id -> sources.firstOrNull { it.id == id } ?: Source(id, id, null) } +
        sources.filter { it.id !in known }

    fun audioRows(): List<SheetRow> {
        val audioTracks = current?.stream?.audioTracks.orEmpty()
        val playing = audioTracks.firstOrNull { Languages.same(it.lang, audio) } ?: audioTracks.firstOrNull { it.isDefault }
        return audioTracks.map { t -> SheetRow(t.name, t == playing) { chooseAudio(t); sheet = null } }
    }

    fun subtitleRows(): List<SheetRow> {
        val subs = current?.stream?.subtitles.orEmpty()
        return if (subs.isEmpty()) emptyList()
        else listOf(SheetRow("Off", subtitle == null) { chooseSubtitle(null); sheet = null }) +
            subs.map { s -> SheetRow(s.label, s.id == subtitle?.id) { chooseSubtitle(s); sheet = null } }
    }

    fun serverRows() = listing.map { s -> SheetRow(s.name, s.id == current?.server, detail = s.quality) { sheet = null; switchServer(s) } }

    fun qualityRows() = Quality.entries.map { q -> SheetRow(q.label, q == quality) { quality = q; applyTracks(); sheet = null } }

    val skip = if (intro != null || outro != null) {
        PlayerButton(
            Icons.Forward,
            if (inOutro) "Skip outro" else "Skip intro",
            { (if (inIntro) intro else if (inOutro) outro else null)?.let { player.seekTo(it.end) } },
            enabled = inIntro || inOutro,
            active = inIntro || inOutro,
            slot = Slot.Left,
        )
    } else null
    val startOver = { player.seekTo(0); player.play() }

    val buttons = buildList {
        add(PlayerButton(Icons.Replay10, "Back 10 seconds", { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) }))
        add(PlayerButton(if (transport.playing) Icons.Pause else Icons.Play, if (transport.playing) "Pause" else "Play", transport.toggle, main = true))
        add(PlayerButton(Icons.Forward10, "Forward 10 seconds", { player.seekTo(player.currentPosition + 10_000) }))
        // Stays in the row (dimmed) outside its window, so the other buttons never move under the focus.
        if (skip != null) add(skip)
        if (nextLabel != null) add(PlayerButton(Icons.SkipNext, "Next episode", onNext, slot = Slot.Left))
        if (tv) {
            val shortcuts = skip != null || nextLabel != null
            if (!shortcuts) add(PlayerButton(Icons.Replay, "Start over", startOver, slot = Slot.Left, iconOnly = true))
            add(PlayerButton(Icons.Subtitles, "Audio & subtitles", {}, slot = Slot.Right, panel = {
                PanelPage(
                    listOf(
                        PanelColumn("Audio", audioRows().map { it.toPanelRow() }, "No other audio"),
                        PanelColumn("Subtitles", subtitleRows().map { it.toPanelRow() }, "No subtitles"),
                    ),
                )
            }))
            add(PlayerButton(Icons.More, "More", {}, slot = Slot.Right, panel = {
                panelPage(
                    "More",
                    buildList {
                        add(PanelRow("Quality", quality.label, page = { panelPage("Quality", qualityRows().map { it.toPanelRow() }) }))
                        if (listing.size > 1) add(
                            PanelRow("Server", listing.firstOrNull { it.id == current?.server }?.name, page = {
                                panelPage("Server", serverRows().map { it.toPanelRow() })
                            }),
                        )
                        add(speedRow(speed) { speed = it; player.setPlaybackSpeed(it) })
                        add(fitRow(fit) { fit = it })
                        add(sleepRow(episodes = nextLabel != null))
                        if (shortcuts) add(PanelRow("Start over", onClick = startOver))
                    },
                )
            }))
        } else {
            add(PlayerButton(Icons.Audio, "Audio", { sheet = Sheet.Audio }, option = true))
            add(PlayerButton(Icons.Subtitles, "Subtitles", { sheet = Sheet.Subtitles }, active = subtitle != null, option = true))
            add(PlayerButton(Icons.Server, "Server", { sheet = Sheet.Servers }, option = true))
            add(PlayerButton(Icons.Hd, "Quality: ${quality.label}", { sheet = Sheet.Quality }, active = quality != Quality.Auto, option = true))
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Fitted beside the Details card: a zoomed picture would spill out from its corner.
        val small = chrome.detailsOpen
        VideoPicture(player, if (small) PictureFit.Fit else fit, Modifier.besideDetails(small, tv)) { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = false
                // Keeps subtitles off the very edge of the screen, which many TVs cut off.
                subtitleView?.setPadding(0, 0, 0, (24 * resources.displayMetrics.density).toInt())
                // The controls drawn over it take the remote.
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
        }

        PlayerChrome(
            transport = transport,
            title = title,
            subtitle = label,
            buttons = buttons,
            onExit = { nav.back() },
            state = chrome,
            enabled = failure == null && sheet == null,
            waiting = busy,
            status = if (tv && opening && failure == null) {
                {
                    LoadCard(
                        log,
                        name = { id -> listing.firstOrNull { it.id == id }?.name ?: id },
                        loading = !busy,
                        height = player.videoSize.height,
                        buffered = player.totalBufferedDuration / 1000,
                    )
                }
            } else null,
            // With nothing playing, the controls (and the Server button) stay up.
            holdOpen = sheet != null || player.playbackState == Player.STATE_IDLE,
            upNext = nextLabel?.let { UpNext(it, onNext) },
            details = details,
        )

        notice?.let {
            Text(
                it,
                color = C.Fg,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 96.dp)
                    .background(C.Surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }

        when (sheet) {
            Sheet.Audio -> SideSheet("Audio", listOf(SheetSection(null, audioRows(), empty = "No other audio"))) { sheet = null }
            Sheet.Subtitles -> SideSheet("Subtitles", listOf(SheetSection(null, subtitleRows(), empty = "No subtitles"))) { sheet = null }
            Sheet.Servers -> SideSheet("Server", listOf(SheetSection(null, serverRows(), empty = "Your server listed no alternatives"))) { sheet = null }
            Sheet.Quality -> SideSheet("Quality", listOf(SheetSection(null, qualityRows()))) { sheet = null }
            null -> {}
        }

        failure?.let { message ->
            var backDown by remember { mutableStateOf(false) }
            Box(
                Modifier.fillMaxSize().background(C.Bg).onPreviewKeyEvent { ev ->
                    // Taken here, or the first Back only moves focus off the button.
                    if (ev.key != Key.Back) return@onPreviewKeyEvent false
                    if (ev.type == KeyEventType.KeyDown) {
                        backDown = true
                    } else if (backDown) {
                        nav.back()
                    }
                    true
                },
            ) {
                ErrorState(
                    message,
                    { broken.clear(); resolve(rediscover = true) },
                    action = {
                        FButton("Choose server", ::chooseByHand, icon = Icons.Server)
                        FButton("Back", { nav.back() })
                    },
                )
            }
        }
    }
}
