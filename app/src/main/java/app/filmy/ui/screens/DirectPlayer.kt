package app.filmy.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C as Media
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.filmy.data.ServerKey
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.filmy.player.LoadCard
import app.filmy.player.LoadLog
import app.filmy.data.ApiException
import app.filmy.data.DirectVideo
import app.filmy.data.SourceChoice
import app.filmy.data.VideoStream
import app.filmy.di
import app.filmy.player.Languages
import app.filmy.player.SheetRow
import app.filmy.player.SheetSection
import app.filmy.player.SideSheet
import app.filmy.ui.C
import app.filmy.ui.FButton
import app.filmy.ui.Icons
import app.filmy.ui.LocalIsTv
import app.filmy.ui.PausedFilm
import app.filmy.ui.Watching
import app.filmy.ui.autoFocus
import app.filmy.ui.nav
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Menu { Audio, Subtitles, Quality }

/** Plays a video file or stream from one of the person's sources, with resume and "seen at 90%". */
@OptIn(UnstableApi::class)
@Composable
fun DirectPlayer(
    title: String,
    label: String,
    /** Null when no address worked: the screen then says why and offers the list. */
    video: DirectVideo?,
    startAt: Int,
    onProgress: (Double, Double) -> Unit,
    onFinished: () -> Unit,
    nextLabel: String? = null,
    onNext: () -> Unit = {},
    /** Every address for this title, for picking one by hand. */
    choices: List<SourceChoice> = emptyList(),
    problem: String? = null,
    /** Offered on the error screen: give up on the sources file and use the built-in server player. */
    onBuiltIn: (() -> Unit)? = null,
    details: PlayerInfo? = null,
    /** What the lookup before this screen already did. */
    log: LoadLog = remember { LoadLog() },
) {
    val nav = nav()
    val context = LocalContext.current
    val view = LocalView.current
    val tv = LocalIsTv.current

    var error by remember { mutableStateOf(if (video == null) problem else null) }
    var current by remember { mutableStateOf(video) }
    var serversOpen by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var trying by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    var finished by remember { mutableStateOf(false) }
    var fit by remember { mutableStateOf(PictureFit.Fit) }
    var speed by remember { mutableStateOf(1f) }
    var menu by remember { mutableStateOf<Menu?>(null) }
    // What the viewer asked for, kept across changes of stream. Null: whatever is there.
    var audioWanted by remember { mutableStateOf(video?.original) }
    var heightWanted by remember { mutableStateOf<Int?>(null) }
    // A subtitle's label; null leaves it to the source.
    var subtitleWanted by remember { mutableStateOf<String?>(null) }
    var speedOpen by remember { mutableStateOf(false) }
    val chrome = remember { ChromeState() }
    // From choosing a video until its picture is ready: the status panel's lifetime.
    var opening by remember { mutableStateOf(true) }

    fun item(of: DirectVideo) = MediaItem.Builder()
        .setUri(of.url)
        .setMimeType(of.mime)
        .setSubtitleConfigurations(
            of.subtitles.map {
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(it.url))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(Languages.toIso3(it.language))
                    .setLabel(it.label)
                    .setId(it.id)
                    .setSelectionFlags(if (it.isDefault) Media.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            },
        )
        .build()

    val player = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ServerKey.dataSource(context)))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .build()
            .apply {
                video?.original?.let {
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setPreferredAudioLanguage(Languages.toIso3(it))
                        .build()
                }
                if (video != null) {
                    setMediaItem(item(video), startAt * 1000L)
                    prepare()
                }
                playWhenReady = true
            }
    }

    // Addresses that answered but wouldn't play, so moving on never goes round in circles.
    val failed = remember { mutableSetOf<String>() }

    /** The video broke off: carry on from the same place with the next address that answers. */
    fun fallBack(message: String) {
        val broken = current?.source
        if (broken == null) {
            error = message
            return
        }
        failed.add(broken)
        log.clear()
        log.wouldNotPlay(broken, message.substringAfter('(', "").substringBefore(')'))
        opening = true
        val from = choices.indexOfFirst { it.label == broken }
        val rest = (choices.drop(from + 1) + choices.take(from + 1)).filter { it.label !in failed }
        val at = player.currentPosition
        trying?.cancel()
        trying = scope.launch {
            for ((index, choice) in rest.withIndex()) {
                notice = "$broken stopped. Trying ${choice.label}\u2026"
                val next = try {
                    di.sources.open(choice, audioWanted, index + 1, rest.size, log::on)
                } catch (e: ApiException) {
                    null
                }
                if (next == null) {
                    failed.add(choice.label)
                    continue
                }
                current = next
                player.setMediaItem(item(next), at)
                player.prepare()
                notice = "Now playing from ${next.source}"
                delay(4_000)
                notice = null
                return@launch
            }
            notice = null
            error = message
        }
    }

    /** Change to an address the viewer picked, keeping the place. */
    fun switchTo(choice: SourceChoice) {
        failed.remove(choice.label)
        trying?.cancel()
        notice = "Trying ${choice.label}\u2026"
        log.clear()
        opening = true
        trying = scope.launch {
            try {
                val next = di.sources.open(choice, audioWanted, onEvent = log::on) ?: throw ApiException("${choice.label} doesn't have this one.")
                val at = if (player.mediaItemCount > 0) player.currentPosition else startAt * 1000L
                current = next
                error = null
                notice = null
                player.setMediaItem(item(next), at)
                player.prepare()
                player.playWhenReady = true
            } catch (e: ApiException) {
                opening = false
                notice = e.message
                delay(6_000)
                notice = null
            }
        }
    }

    /** Play another of the listed streams from the same place. */
    fun switchStream(stream: VideoStream, failure: String) {
        val from = current ?: return
        trying?.cancel()
        notice = "Changing\u2026"
        trying = scope.launch {
            val next = di.sources.openStream(from, stream)
            if (next == null) {
                notice = failure
                delay(6_000)
            } else {
                val at = if (player.mediaItemCount > 0) player.currentPosition else startAt * 1000L
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(Media.TRACK_TYPE_AUDIO)
                    .clearOverridesOfType(Media.TRACK_TYPE_VIDEO)
                    .build()
                current = next
                error = null
                player.setMediaItem(item(next), at)
                player.prepare()
            }
            notice = null
        }
    }

    fun persist() {
        val d = player.duration
        if (d <= 0) return // not known yet, or a live stream
        val t = player.currentPosition / 1000.0
        if (!finished && player.currentPosition >= d * 0.9) {
            finished = true
            onFinished()
        } else if (!finished && t > 30) {
            onProgress(t, d / 1000.0)
        }
    }

    // The video whose picture size and subtitles have been set, so that happens only once each.
    val prepared = remember { arrayOf<String?>(null) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                // Not while still asking: that is the old video catching up.
                if (state == Player.STATE_READY && trying?.isActive != true) opening = false
            }

            /** Puts the viewer's picture size and subtitles (else the source's) onto a newly opened video. */
            override fun onTracksChanged(now: Tracks) {
                tracks = now
                val video = current ?: return
                if (prepared[0] == video.url || now.groups.isEmpty()) return
                prepared[0] = video.url
                val params = player.trackSelectionParameters.buildUpon()
                heightWanted?.let { height -> variants(now)[height]?.let { params.setOverrideForType(it) } }
                if (Media.TRACK_TYPE_TEXT !in player.trackSelectionParameters.disabledTrackTypes) {
                    val label = subtitleWanted ?: video.subtitles.firstOrNull { it.isDefault }?.label
                    subtitleTracks(now).firstOrNull { it.name == label }?.let { params.setOverrideForType(it.override) }
                }
                player.trackSelectionParameters = params.build()
            }

            override fun onPlayerError(e: PlaybackException) {
                fallBack("${current?.source}: the video wouldn't play (${e.errorCodeName}).")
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
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { persist(); player.pause() }
    LaunchedEffect(player) {
        while (true) {
            delay(5_000)
            persist()
        }
    }

    // Near the end of an episode, bring up the way to the next one.
    LaunchedEffect(finished) { if (finished && nextLabel != null) chrome.show() }

    val transport = exoTransport(player)
    val going = error == null && transport.playing && (opening || player.playbackState != Player.STATE_IDLE)
    Watching(
        playing = going,
        paused = if (going || error != null || transport.ended || current == null) null
        else PausedFilm(title, details?.movie?.let { it.backdrop ?: it.posterLarge }, transport.position, transport.duration, speed),
        ended = transport.ended,
        stop = { player.pause() },
        volume = { player.volume = it },
    )
    val playingAudio = audioNow(tracks, current)
    val audioRows = audioChoices(tracks, current).map { choice ->
        SheetRow(choice.name, choice.selected, detail = choice.detail) {
            menu = null
            audioWanted = choice.code
            val params = player.trackSelectionParameters.buildUpon()
            choice.code?.let { params.setPreferredAudioLanguage(Languages.toIso3(it)) }
            choice.override?.let { params.setOverrideForType(it) }
            player.trackSelectionParameters = params.build()
            choice.stream?.let { switchStream(it, "${choice.name} audio didn't answer.") }
        }
    }
    val qualities = qualityChoices(tracks, current, playingAudio, heightWanted)
    val qualityLabel = qualities.firstOrNull { it.selected }?.name ?: "Auto"
    val qualityRows = qualities.map { choice ->
        SheetRow(choice.name, choice.selected) {
            menu = null
            heightWanted = choice.height
            audioWanted = playingAudio ?: audioWanted
            if (choice.stream != null) {
                switchStream(choice.stream, "${choice.name} didn't answer.")
            } else {
                val params = player.trackSelectionParameters.buildUpon().clearOverridesOfType(Media.TRACK_TYPE_VIDEO)
                choice.override?.let { params.setOverrideForType(it) }
                player.trackSelectionParameters = params.build()
            }
        }
    }
    val subtitles = subtitleTracks(tracks)
    val subtitlesOff = subtitles.none { it.selected }
    val subtitleRows = if (subtitles.isEmpty()) emptyList() else buildList {
        add(SheetRow("Off", subtitlesOff) {
            menu = null
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(Media.TRACK_TYPE_TEXT, true)
                .build()
        })
        subtitles.forEach { track ->
            add(SheetRow(track.name, track.selected) {
                menu = null
                subtitleWanted = track.name
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(Media.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(track.override)
                    .build()
            })
        }
    }

    val serverRows = choices.map { c -> SheetRow(c.label, c.label == current?.source) { serversOpen = false; switchTo(c) } }
    val startOver = { player.seekTo(0); player.play() }

    val buttons = buildList {
        if (!tv) add(PlayerButton(Icons.Replay, "Start over", startOver))
        add(PlayerButton(Icons.Replay10, "Back 10 seconds", { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) }))
        add(PlayerButton(if (transport.playing) Icons.Pause else Icons.Play, if (transport.playing) "Pause" else "Play", transport.toggle, main = true))
        add(PlayerButton(Icons.Forward10, "Forward 10 seconds", { player.seekTo(player.currentPosition + 10_000) }))
        if (nextLabel != null) add(PlayerButton(Icons.SkipNext, "Next episode", onNext, slot = Slot.Left))
        if (tv) {
            if (nextLabel == null) add(PlayerButton(Icons.Replay, "Start over", startOver, slot = Slot.Left, iconOnly = true))
            add(PlayerButton(Icons.Subtitles, "Audio & subtitles", {}, slot = Slot.Right, panel = {
                PanelPage(
                    listOf(
                        PanelColumn("Audio", audioRows.map { it.toPanelRow() }, "No other audio"),
                        PanelColumn("Subtitles", subtitleRows.map { it.toPanelRow() }, "No subtitles"),
                    ),
                )
            }))
            add(PlayerButton(Icons.More, "More", {}, slot = Slot.Right, panel = {
                panelPage(
                    "More",
                    buildList {
                        add(PanelRow("Quality", qualityLabel, page = { panelPage("Quality", qualityRows.map { it.toPanelRow() }, "Only one quality") }))
                        if (choices.size > 1) add(PanelRow("Server", current?.source, page = { panelPage("Server", serverRows.map { it.toPanelRow() }) }))
                        add(speedRow(speed) { speed = it; player.setPlaybackSpeed(it) })
                        add(fitRow(fit) { fit = it })
                        add(sleepRow(episodes = nextLabel != null))
                        if (nextLabel != null) add(PanelRow("Start over", onClick = startOver))
                    },
                )
            }))
        } else {
            if (choices.size > 1) add(PlayerButton(Icons.Server, "Server", { serversOpen = true }, option = true))
            add(PlayerButton(Icons.Audio, "Audio", { menu = Menu.Audio }, option = true))
            add(PlayerButton(Icons.Subtitles, "Subtitles", { menu = Menu.Subtitles }, active = !subtitlesOff, option = true))
            add(PlayerButton(Icons.Hd, "Quality: $qualityLabel", { menu = Menu.Quality }, active = heightWanted != null, option = true))
            add(PlayerButton(Icons.Speed, "Speed: ${speedLabel(speed)}", { speedOpen = true }, active = speed != 1f, option = true))
            add(PlayerButton(Icons.Aspect, "Picture: ${fit.label}", { fit = fit.next() }, option = true))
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
            enabled = error == null && !serversOpen && menu == null,
            holdOpen = menu != null || speedOpen || serversOpen || current == null,
            upNext = nextLabel?.let { UpNext(it, onNext) },
            details = details,
            status = if (tv && opening && error == null) {
                {
                    LoadCard(
                        log,
                        name = { it },
                        loading = current != null && transport.buffering,
                        height = player.videoSize.height,
                        buffered = player.totalBufferedDuration / 1000,
                        format = when (current?.mime) {
                            "application/x-mpegURL" -> "HLS"
                            "application/dash+xml" -> "DASH"
                            else -> "Video file"
                        },
                    )
                }
            } else null,
        )

        when (menu) {
            Menu.Audio -> SideSheet("Audio", listOf(SheetSection(null, audioRows, empty = "No other audio"))) { menu = null }
            Menu.Subtitles -> SideSheet("Subtitles", listOf(SheetSection(null, subtitleRows, empty = "No subtitles"))) { menu = null }
            Menu.Quality -> SideSheet("Quality", listOf(SheetSection(null, qualityRows, empty = "Only one quality"))) { menu = null }
            null -> {}
        }
        if (speedOpen) SpeedDialog(speed, { speed = it; player.setPlaybackSpeed(it) }) { speedOpen = false }

        error?.takeIf { !serversOpen }?.let { message ->
            Box(Modifier.fillMaxSize().background(Color(0xEE000000)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(32.dp)) {
                    Text("This video can't play", color = C.Fg, style = MaterialTheme.typography.headlineSmall)
                    Text(message, color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    notice?.let { Text(it, color = C.Fg, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (choices.isNotEmpty()) FButton("Choose server", { serversOpen = true }, icon = Icons.Server, primary = true, modifier = Modifier.autoFocus())
                        if (onBuiltIn != null) FButton("Use built-in server", onBuiltIn)
                        FButton("Back", { nav.back() }, modifier = if (choices.isEmpty()) Modifier.autoFocus() else Modifier)
                    }
                }
            }
        }

        if (error == null) notice?.let {
            Text(
                it,
                color = C.Fg,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 96.dp)
                    .background(C.Surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }

        if (serversOpen) SideSheet(
            "Server",
            listOf(
                SheetSection(
                    null,
                    serverRows,
                    empty = "Nothing else listed",
                ),
            ),
        ) { serversOpen = false }
    }
}
