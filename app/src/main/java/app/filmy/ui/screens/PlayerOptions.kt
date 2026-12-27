package app.filmy.ui.screens

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.filmy.ui.Idle
import app.filmy.ui.PickerDialog
import app.filmy.ui.SleepTimer
import java.util.Locale
import kotlin.math.min

/** How the picture fills the screen; many channels are broadcast with black bars built in. */
enum class PictureFit(val label: String) {
    Fit("Original"),
    Zoom("Zoomed"),
    Stretch("Stretched");

    fun next() = entries[(ordinal + 1) % entries.size]

    /**
     * How far to scale a picture that has been laid over the whole screen (or, for [Fit], fitted to it).
     * [picture] and [screen] are width over height.
     */
    fun scale(picture: Float, screen: Float): Pair<Float, Float> {
        // How much of the screen the picture covers when all of it is shown.
        val w = min(1f, picture / screen)
        val h = min(1f, screen / picture)
        // A frame shaped like the screen often has black bars inside it, which fitting can't
        // tell apart from the film. So it is enlarged by enough to push a wide film's bars off.
        val screenShaped = min(w, h) > 0.95f
        return when (this) {
            Fit -> 1f to 1f
            Zoom -> {
                val by = if (screenShaped) BARS else 1f / min(w, h)
                by * w to by * h
            }
            Stretch -> 1f to if (screenShaped) BARS else 1f
        }
    }

    private companion object {
        const val BARS = 1.35f // 2.39:1, the widest common film
    }
}

/**
 * The video, sized as [fit] says. Subtitles stay where they are on the screen. [create] builds the
 * view and gives it its player.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPicture(player: Player, fit: PictureFit, modifier: Modifier, create: (Context) -> PlayerView) {
    var video by remember(player) { mutableStateOf(player.videoSize) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) { video = videoSize }
        }
        player.addListener(listener)
        video = player.videoSize
        onDispose { player.removeListener(listener) }
    }
    BoxWithConstraints(modifier) {
        val screen = maxWidth.value / maxHeight.value
        val picture = if (video.width > 0 && video.height > 0) video.width * video.pixelWidthHeightRatio / video.height else screen
        val (x, y) = fit.scale(picture, screen)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = create,
            update = {
                // Not the ZOOM mode: it only enlarges a frame that differs in shape from the screen.
                it.resizeMode = if (fit == PictureFit.Fit) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_FILL
                it.videoSurfaceView?.apply { scaleX = x; scaleY = y }
            },
            onRelease = { it.player = null },
        )
    }
}

/**
 * A subtitle track listed inside the playlist, rather than loaded from its own file. Some servers list
 * plain .vtt files there, which don't load, so these give way to the separate files when there are any.
 */
@OptIn(UnstableApi::class)
fun Tracks.Group.fromPlaylist() = getTrackFormat(0).containerMimeType == MimeTypes.APPLICATION_M3U8

/** The audio languages, or the subtitles, the video carries. [type] is one of the C.TRACK_TYPE_ values. */
@Composable
fun TracksDialog(player: Player, type: Int, onDismiss: () -> Unit) {
    val subtitles = type == C.TRACK_TYPE_TEXT
    val (list, selected) = remember(player, type) {
        val tracks = if (subtitles) subtitleTracks(player.currentTracks) else audioTracks(player.currentTracks)
        val rows = tracks.map { it.name to (it as TrackEntry?) }.toMutableList()
        val on: TrackEntry? = tracks.firstOrNull { it.selected }
        if (subtitles && rows.isNotEmpty()) rows.add(0, "Off" to null)
        rows to setOf(on)
    }
    val what = if (subtitles) "Subtitles" else "Audio"
    PickerDialog(
        title = if (list.isEmpty()) "No other ${what.lowercase()}" else what,
        options = list,
        selected = selected,
        multi = false,
        onPick = { track ->
            val params = player.trackSelectionParameters.buildUpon()
            params.setTrackTypeDisabled(type, track == null)
            if (track != null) params.setOverrideForType(track.override)
            player.trackSelectionParameters = params.build()
        },
        onDismiss = onDismiss,
    )
}

val PLAYBACK_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

fun speedLabel(speed: Float) = if (speed == 1f) "Normal" else "${speed.toString().removeSuffix(".0")}×"

@Composable
fun SpeedDialog(speed: Float, onPick: (Float) -> Unit, onDismiss: () -> Unit) {
    PickerDialog(
        title = "Playback speed",
        options = PLAYBACK_SPEEDS.map { speedLabel(it) to it },
        selected = setOf(speed),
        multi = false,
        onPick = onPick,
        onDismiss = onDismiss,
    )
}

/** "Speed" in the TV's More panel. */
fun speedRow(speed: Float, onPick: (Float) -> Unit) = PanelRow("Speed", speedLabel(speed), page = {
    panelPage("Speed", PLAYBACK_SPEEDS.map { s -> PanelRow(speedLabel(s), selected = s == speed, onClick = { onPick(s) }) })
})

/** "Picture size" in the TV's More panel. */
fun fitRow(fit: PictureFit, onPick: (PictureFit) -> Unit) = PanelRow("Picture size", fit.label, page = {
    panelPage("Picture size", PictureFit.entries.map { f -> PanelRow(f.label, selected = f == fit, onClick = { onPick(f) }) })
})

/** "Sleep timer" in the TV's More panel. [episodes] adds stopping at the end of this one. */
fun sleepRow(episodes: Boolean = false): PanelRow {
    val timer = Idle.sleepTimer
    val value = when (timer) {
        is SleepTimer.At -> "${Idle.sleepLeft()} min left"
        SleepTimer.EndOfEpisode -> "After this"
        null -> "Off"
    }
    return PanelRow("Sleep timer", value, page = {
        panelPage(
            "Sleep timer",
            buildList {
                add(PanelRow("Off", selected = timer == null, onClick = { Idle.setSleep(null) }))
                Idle.SLEEP_MINUTES.forEach { m ->
                    add(PanelRow("$m minutes", selected = (timer as? SleepTimer.At)?.minutes == m, onClick = { Idle.setSleep(m) }))
                }
                if (episodes) add(PanelRow("End of this episode", selected = timer == SleepTimer.EndOfEpisode, onClick = { Idle.sleepTimer = SleepTimer.EndOfEpisode }))
            },
        )
    })
}

/** "Audio" or "Subtitles" in the TV's More panel, from what the video carries. */
@OptIn(UnstableApi::class)
fun trackRow(player: Player, type: Int): PanelRow {
    val subtitles = type == C.TRACK_TYPE_TEXT
    val title = if (subtitles) "Subtitles" else "Audio"
    val tracks = if (subtitles) subtitleTracks(player.currentTracks) else audioTracks(player.currentTracks)
    val on = tracks.firstOrNull { it.selected }
    fun pick(override: TrackSelectionOverride?) {
        val params = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, override == null)
        if (override != null) params.setOverrideForType(override)
        player.trackSelectionParameters = params.build()
    }
    return PanelRow(title, on?.name ?: if (subtitles) "Off" else null, page = {
        val rows = tracks.map { t -> PanelRow(t.name, selected = t.selected, onClick = { pick(t.override) }) }
        val off = if (subtitles && rows.isNotEmpty()) listOf(PanelRow("Off", selected = on == null, onClick = { pick(null) })) else emptyList()
        panelPage(title, off + rows, if (subtitles) "No subtitles" else "No other audio")
    })
}
