package app.filmy.ui.screens

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.filmy.data.Channel
import app.filmy.data.LiveStream
import app.filmy.data.LiveTvSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class Tuning { Idle, Loading, Playing, Failed }

private const val START_TIMEOUT_MS = 12_000L
private const val STALL_TIMEOUT_MS = 15_000L

/**
 * One ExoPlayer for the whole Live TV screen (preview and full screen). When an address fails or stalls,
 * the channel's other addresses are tried in turn.
 */
@OptIn(UnstableApi::class)
class LiveEngine(context: Context, private val scope: CoroutineScope) {
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .build()

    var channel by mutableStateOf<Channel?>(null)
        private set
    var state by mutableStateOf(Tuning.Idle)
        private set
    var attempt by mutableStateOf(1)
        private set

    /** The channel has shown a picture since it was tuned, so later waits are only buffering. */
    var started by mutableStateOf(false)
        private set

    /** Channels that didn't play this session, so the list can say so. */
    val dead = mutableStateListOf<String>()

    private val handler = Handler(Looper.getMainLooper())
    private val queue = mutableListOf<Pair<LiveStream, String?>>()
    private var index = 0
    private var mirrorsAdded = false
    private var search: Job? = null
    private val timeout = Runnable { next() }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    handler.removeCallbacks(timeout)
                    state = Tuning.Playing
                    started = true
                    channel?.let { dead.remove(it.id) }
                }
                Player.STATE_BUFFERING -> if (state == Tuning.Playing) {
                    state = Tuning.Loading
                    watch(STALL_TIMEOUT_MS)
                }
                Player.STATE_ENDED -> next()
                else -> {}
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                player.seekToDefaultPosition()
                player.prepare()
            } else next()
        }
    }

    init {
        player.addListener(listener)
    }

    fun tune(to: Channel, force: Boolean = false) {
        if (!force && to.id == channel?.id && state != Tuning.Idle && state != Tuning.Failed) return
        stop()
        channel = to
        queue.clear()
        queue += candidates(to.stream)
        index = 0
        mirrorsAdded = false
        start()
    }

    fun stop() {
        search?.cancel()
        handler.removeCallbacks(timeout)
        state = Tuning.Idle
        started = false
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        stop()
        player.removeListener(listener)
        player.release()
    }

    // Addresses that don't say what they are get tried as HLS first, then as a plain stream.
    private fun candidates(s: LiveStream): List<Pair<LiveStream, String?>> {
        val path = Uri.parse(s.url).path.orEmpty().lowercase()
        return when {
            path.endsWith(".m3u8") -> listOf(s to MimeTypes.APPLICATION_M3U8)
            path.endsWith(".mpd") -> listOf(s to MimeTypes.APPLICATION_MPD)
            path.endsWith(".mp4") || path.endsWith(".ts") -> listOf(s to null)
            else -> listOf(s to MimeTypes.APPLICATION_M3U8, s to null)
        }
    }

    private fun watch(ms: Long) {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, ms)
    }

    private fun start() {
        val (stream, mime) = queue[index]
        state = Tuning.Loading
        attempt = index + 1
        watch(START_TIMEOUT_MS)
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(stream.userAgent ?: "Filmy/2.0 (Android)")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(10_000)
        stream.referrer?.let { http.setDefaultRequestProperties(mapOf("Referer" to it)) }
        val item = MediaItem.Builder().setUri(stream.url).setMimeType(mime).build()
        player.setMediaSource(DefaultMediaSourceFactory(http).createMediaSource(item))
        player.prepare()
        player.playWhenReady = true
    }

    private fun next() {
        val current = channel ?: return
        handler.removeCallbacks(timeout)
        if (search?.isActive == true) return
        state = Tuning.Loading
        started = false
        player.stop()
        search = scope.launch {
            if (!mirrorsAdded) {
                mirrorsAdded = true
                attempt = index + 2
                try {
                    LiveTvSource.mirrors(current).forEach { queue += candidates(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // No mirror list: report the failure below.
                }
            }
            index++
            if (index < queue.size) start() else {
                state = Tuning.Failed
                if (current.id !in dead) dead += current.id
            }
        }
    }
}
