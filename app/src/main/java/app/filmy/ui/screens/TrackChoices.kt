package app.filmy.ui.screens

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.filmy.data.DirectVideo
import app.filmy.data.VideoStream
import app.filmy.data.best
import app.filmy.player.Languages
import kotlin.math.abs
import kotlin.math.max

// What the Audio, Subtitles and Quality lists offer: the tracks inside the video that is playing,
// and the other streams the source listed for the same title.

/** One track inside the video. [language] is null when the file doesn't say. */
class TrackEntry(val name: String, val language: String?, val selected: Boolean, val override: TrackSelectionOverride)

private fun entries(groups: List<Tracks.Group>): List<TrackEntry> {
    var n = 0
    return groups.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
            n++
            val f = g.getTrackFormat(i)
            val language = f.language?.takeIf { it.isNotBlank() && it != "und" }
            val name = f.label ?: language?.let(Languages::name) ?: "Track $n"
            TrackEntry(name, language, g.isTrackSelected(i), TrackSelectionOverride(g.mediaTrackGroup, i))
        }
    }
}

fun audioTracks(tracks: Tracks) = entries(tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO })

/** Separate subtitle files stand in for the ones listed inside the playlist, which don't always load. */
fun subtitleTracks(tracks: Tracks): List<TrackEntry> {
    val groups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val separate = groups.filterNot { it.fromPlaylist() }
    // HLS video is assumed to carry closed captions unless it says otherwise: an unnamed, usually empty, track.
    return entries(separate.ifEmpty { groups }.filterNot { it.unnamedCaptions() })
}

@OptIn(UnstableApi::class)
private fun Tracks.Group.unnamedCaptions(): Boolean {
    val f = getTrackFormat(0)
    return f.sampleMimeType == MimeTypes.APPLICATION_CEA608 && f.label == null && f.language == null
}

/** The language being heard: what the file says, else what the source said of this stream. */
fun audioNow(tracks: Tracks, video: DirectVideo?): String? =
    audioTracks(tracks).firstOrNull { it.selected }?.language ?: video?.audio?.firstOrNull()

class AudioChoice(
    val name: String,
    val code: String?,
    val selected: Boolean,
    val detail: String?,
    /** A track of this video, or else... */
    val override: TrackSelectionOverride? = null,
    /** ...another stream to change to. */
    val stream: VideoStream? = null,
)

fun audioChoices(tracks: Tracks, video: DirectVideo?): List<AudioChoice> {
    fun note(code: String?) = if (code != null && video?.original?.let { Languages.same(it, code) } == true) "Original" else null
    val inside = audioTracks(tracks)
    // A lone track that doesn't name its language goes by what the source said.
    val said = video?.audio?.singleOrNull()
    val list = inside.map { t ->
        val code = t.language ?: said.takeIf { inside.size == 1 }
        // Named the same way as the other streams' languages, not as each file spells it.
        val name = code?.let(Languages::name) ?: t.name
        AudioChoice(name, code, t.selected, note(code), override = t.override)
    }.toMutableList()
    val others = video?.streams.orEmpty().flatMap { s -> s.audio.map { it to s } }
    for ((code, streams) in others.groupBy({ it.first }, { it.second })) {
        if (list.any { it.code != null && Languages.same(it.code, code) }) continue
        list += AudioChoice(Languages.name(code), code, false, note(code), stream = streams.best().first())
    }
    // Nothing to change to: a single unnamed track isn't a choice.
    return list.sortedBy { if (it.detail != null) 0 else 1 }
}

class QualityChoice(
    val name: String,
    /** Null for Auto. */
    val height: Int?,
    val selected: Boolean,
    val override: TrackSelectionOverride? = null,
    val stream: VideoStream? = null,
)

private val SIZES = listOf(2160, 1440, 1080, 720, 480, 360, 240)

/** The usual name for a picture, going by its width too, so a wide 1920x800 film is still 1080p. */
private fun size(width: Int, height: Int): Int {
    val h = max(height, width * 9 / 16)
    return SIZES.minBy { abs(it - h) }
}

private fun sizeName(height: Int) = if (height == 2160) "4K" else "${height}p"

/** The picture sizes inside this video, each with the track that has it. */
@OptIn(UnstableApi::class)
fun variants(tracks: Tracks): Map<Int, TrackSelectionOverride> {
    val found = mutableMapOf<Int, Pair<Int, TrackSelectionOverride>>()
    tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.forEach { g ->
        for (i in 0 until g.length) {
            val f = g.getTrackFormat(i)
            if (!g.isTrackSupported(i) || f.height <= 0) continue
            val at = size(f.width, f.height)
            if (at !in found || f.bitrate > found.getValue(at).first) found[at] = f.bitrate to TrackSelectionOverride(g.mediaTrackGroup, i)
        }
    }
    return found.mapValues { it.value.second }
}

/** [wanted] is the size the viewer picked, null for Auto; [language] is the one being heard. */
fun qualityChoices(tracks: Tracks, video: DirectVideo?, language: String?, wanted: Int?): List<QualityChoice> {
    val inside = variants(tracks)
    val adapts = inside.size > 1
    val playing = video?.streams?.firstOrNull { it.url == video.url }
    // What a video of one size is: the source's name for it, else the file's own.
    val fixed = if (adapts) null else playing?.height?.takeIf { it > 0 } ?: inside.keys.firstOrNull()
    // Only streams with the sound being heard, so a change of quality keeps the language.
    val others = video?.streams.orEmpty()
        .filter { s -> s.url != video?.url && (language == null || s.audio.any { Languages.same(it, language) }) }
        .sortedBy { if (it.server == playing?.server) 0 else 1 }
    val sizes = (others.map { it.height }.filter { it > 0 } + (if (adapts) inside.keys else listOfNotNull(fixed)))
        .distinct().sortedDescending()
    val list = sizes.map { h ->
        val own = (adapts && h in inside) || h == fixed
        QualityChoice(
            sizeName(h), h,
            selected = if (adapts) wanted == h else h == fixed,
            override = if (adapts) inside[h] else null,
            stream = if (own) null else others.first { it.height == h },
        )
    }
    val auto = when {
        adapts -> QualityChoice("Auto", null, selected = wanted == null || list.none { it.selected })
        playing != null && playing.height == 0 -> QualityChoice("Auto", null, selected = true)
        else -> others.firstOrNull { it.height == 0 }?.let { QualityChoice("Auto", null, false, stream = it) }
    }
    return listOfNotNull(auto) + list
}
