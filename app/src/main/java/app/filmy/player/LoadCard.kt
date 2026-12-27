package app.filmy.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.filmy.ui.C
import app.filmy.ui.Icons
import java.util.Locale
import kotlinx.coroutines.delay

internal fun seconds(millis: Long): String = String.format(Locale.US, "%.1fs", millis / 1000.0)

/** The steps so far in getting something to play; only the latest setback is kept, so the card stays small. */
class LoadLog {
    class Setback(val server: String, val headline: String, val reason: String)

    var found by mutableStateOf<ResolveEvent.Found?>(null)
        private set
    var setback by mutableStateOf<Setback?>(null)
        private set
    var asking by mutableStateOf<ResolveEvent.Asking?>(null)
        private set
    var answered by mutableStateOf<ResolveEvent.Answered?>(null)
        private set

    fun clear() {
        found = null
        setback = null
        asking = null
        answered = null
    }

    fun on(event: ResolveEvent) {
        when (event) {
            ResolveEvent.Looking -> clear()
            is ResolveEvent.Found -> { found = event; asking = null; answered = null }
            is ResolveEvent.Asking -> { asking = event; answered = null }
            is ResolveEvent.NoAnswer -> setback = Setback(event.server, if (event.slow) "That one was too slow" else "That one didn't answer", event.reason)
            is ResolveEvent.Answered -> answered = event
        }
    }

    /** A stream was found but the player couldn't play it. */
    fun wouldNotPlay(server: String, code: String) {
        setback = Setback(server, "That one wouldn't play", code)
    }
}

private enum class Mark(val icon: ImageVector) { Done(Icons.Check), Retry(Icons.Refresh), Now(Icons.Play) }

@Composable
private fun Step(mark: Mark, headline: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val tint = when (mark) {
            Mark.Done -> Color(0xFF97C459)
            Mark.Retry -> Color(0xFFEF9F27)
            Mark.Now -> C.Accent
        }
        Icon(mark.icon, null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(15.dp))
        Column {
            val text = MaterialTheme.typography.bodyMedium
            Text(headline, color = if (mark == Mark.Now) C.Fg else C.Muted, style = text.copy(fontSize = 14.sp, lineHeight = 18.sp))
            Text(detail, color = C.Muted.copy(alpha = 0.75f), style = text.copy(fontSize = 12.sp, lineHeight = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The bottom-right status card. [loading] means a stream was found and the video is filling its buffer;
 * [height] is 0 until the picture's size is known, [buffered] is in seconds.
 */
@Composable
fun LoadCard(log: LoadLog, name: (String) -> String, loading: Boolean, height: Int, buffered: Long, format: String = "HLS") {
    val asking = log.asking
    val answered = log.answered
    var waited by remember { mutableLongStateOf(0) }
    LaunchedEffect(asking) {
        waited = 0
        while (true) {
            delay(1_000)
            waited++
        }
    }

    val title = when {
        loading && answered != null -> "Almost ready"
        log.setback != null -> "Trying another source"
        else -> "Getting it ready"
    }
    val progress = when {
        loading && answered != null -> 0.85f
        asking != null -> 0.3f + 0.4f * (asking.number - 1) / asking.total.coerceAtLeast(1)
        else -> 0.15f
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.width(300.dp).background(C.Surface.copy(alpha = 0.94f), shape).border(1.dp, C.Fg.copy(alpha = 0.1f), shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = C.Fg, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp))
        val found = log.found
        if (found != null) {
            val count = "${found.count} ${if (found.count == 1) "source" else "sources"}"
            Step(Mark.Done, "Found places to watch", found.millis?.let { "$count \u00b7 ${seconds(it)}" } ?: "$count in your list")
        }
        log.setback?.let { Step(Mark.Retry, it.headline, "${name(it.server)} \u00b7 ${it.reason}") }
        when {
            answered != null -> {
                val subs = "${answered.subtitles} ${if (answered.subtitles == 1) "subtitle" else "subtitles"}"
                Step(Mark.Done, "Connected", "${name(answered.server)} \u00b7 ${answered.millis?.let(::seconds) ?: "checked earlier"} \u00b7 $subs")
                val size = if (height > 0) "${height}p \u00b7 " else ""
                Step(Mark.Now, "Loading the video\u2026", "$size$format \u00b7 ${buffered}s buffered")
            }
            asking != null -> Step(
                Mark.Now,
                if (asking.total > 1) "Connecting to source ${asking.number} of ${asking.total}\u2026" else "Connecting\u2026",
                "${name(asking.server)} \u00b7 waiting ${waited}s",
            )
            else -> Step(Mark.Now, "Looking for places to watch\u2026", "asking your server")
        }
        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(C.Fg.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(C.Accent))
        }
    }
}
