package app.filmy.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.filmy.di
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tells the viewer, on opening the app, that the video server doesn't answer. The card closes by
 * itself and never takes the remote's focus.
 */
object ServerNotice {
    enum class Card { Down, Looking, Connected }

    var card by mutableStateOf<Card?>(null)
        private set

    private val again = Channel<Unit>(Channel.CONFLATED)

    fun dismiss() {
        card = null
    }

    fun tryAgain() {
        card = Card.Looking
        again.trySend(Unit)
    }

    /** One visit to the app: run when it comes on screen, cancelled when it leaves. */
    suspend fun watch() {
        card = null
        if (di.sources.answering() != false) return
        // A TV just woken may not have its Wi-Fi back yet.
        delay(4_000)
        if (di.sources.answering() != false) return
        card = Card.Down
        // Keep looking quietly until it is back.
        while (true) {
            withTimeoutOrNull(15_000) { again.receive() }
            val up = di.sources.answering()
            if (up != false) {
                card = if (up == true) Card.Connected else null
                return
            }
            if (card == Card.Looking) card = Card.Down
        }
    }
}

private const val DOWN_MS = 10_000
private const val CONNECTED_MS = 3_000L

@Composable
fun ServerNoticeCard(modifier: Modifier = Modifier) {
    val card = ServerNotice.card ?: return
    val tv = LocalIsTv.current
    val name = di.sources.serverName
    val left = remember(card) { Animatable(1f) }
    LaunchedEffect(card) {
        if (card == ServerNotice.Card.Down) left.animateTo(0f, tween(DOWN_MS, easing = LinearEasing))
    }
    // Timed apart from the bar, which finishes at once on a device with animations turned off.
    LaunchedEffect(card) {
        when (card) {
            ServerNotice.Card.Down -> delay(DOWN_MS.toLong())
            ServerNotice.Card.Connected -> delay(CONNECTED_MS)
            ServerNotice.Card.Looking -> return@LaunchedEffect
        }
        ServerNotice.dismiss()
    }
    val shape = RoundedCornerShape(18.dp)
    val connected = card == ServerNotice.Card.Connected
    Column(
        modifier
            .then(if (connected) Modifier else if (tv) Modifier.width(372.dp) else Modifier.fillMaxWidth())
            .shadow(14.dp, shape)
            .clip(shape)
            .background(C.Surface2)
            .border(1.dp, C.Fg.copy(alpha = 0.08f), shape)
            // A tap on the card mustn't reach what is under it.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = if (connected) Alignment.CenterVertically else Alignment.Top) {
                val tint = when (card) {
                    ServerNotice.Card.Down -> C.Danger
                    ServerNotice.Card.Looking -> C.Accent
                    ServerNotice.Card.Connected -> C.Good
                }
                Box(Modifier.size(36.dp).background(tint.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                    if (card == ServerNotice.Card.Looking) CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.5.dp)
                    else Icon(if (connected) Icons.Check else Icons.ServerOff, null, tint = tint, modifier = Modifier.size(20.dp))
                }
                if (connected) {
                    Text("Connected to $name", color = C.Fg, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 4.dp))
                } else Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val looking = card == ServerNotice.Card.Looking
                    Text(if (looking) "Looking for $name…" else "Can’t reach $name", color = C.Fg, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (looking) "This can take a few seconds."
                        else "Films and episodes won’t play until it’s back. Check that the computer is on and on the same Wi-Fi.",
                        color = C.Muted, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (!connected) Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tv) {
                    // Not a button: the remote's Back does it, so the focus stays where it was.
                    Text("Press Back to", color = C.Muted, style = MaterialTheme.typography.bodySmall)
                    Text("Dismiss", color = C.Fg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.background(C.Fg.copy(alpha = 0.12f), CircleShape).padding(horizontal = 14.dp, vertical = 6.dp))
                } else {
                    FButton("Dismiss", ServerNotice::dismiss)
                    FButton("Try again", ServerNotice::tryAgain, primary = true, enabled = card == ServerNotice.Card.Down)
                }
            }
        }
        if (card == ServerNotice.Card.Down) Box(Modifier.fillMaxWidth(left.value).height(3.dp).background(C.Accent))
    }
}
