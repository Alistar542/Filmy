package app.filmy.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import app.filmy.ui.C
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import kotlinx.coroutines.delay

class SheetRow(val title: String, val selected: Boolean, val detail: String? = null, val onClick: () -> Unit)

class SheetSection(val header: String?, val rows: List<SheetRow>, val empty: String = "Nothing to choose from")

/**
 * A list down the right-hand side, over the video. The focus stays inside it until Back.
 * It is drawn in the player's own window (not a dialog) so the activity still gets the remote's media keys.
 */
@Composable
fun SideSheet(title: String, sections: List<SheetSection>, onClose: () -> Unit) {
    val count = sections.sumOf { it.rows.size }
    val start = remember { sections.flatMap { it.rows }.indexOfFirst { it.selected }.coerceAtLeast(0) }
    val first = remember { FocusRequester() }
    var focused by remember { mutableIntStateOf(-1) }
    var backDown by remember { mutableStateOf(false) }

    // A sheet with no rows still needs something to hold the focus, so the Close row is always there.
    LaunchedEffect(Unit) {
        for (attempt in 1..15) {
            delay(50)
            try {
                first.requestFocus()
            } catch (_: Exception) {
            }
            delay(10)
            if (focused >= 0) break
        }
    }
    BackHandler(onBack = onClose)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .onPreviewKeyEvent { ev ->
                val down = ev.type == KeyEventType.KeyDown
                when (ev.key) {
                    // Taken here, or the first Back only moves focus off the row.
                    Key.Back -> {
                        if (down) {
                            if (ev.nativeKeyEvent.repeatCount == 0) backDown = true
                        } else if (backDown) {
                            backDown = false
                            onClose()
                        }
                        true
                    }
                    Key.DirectionLeft, Key.DirectionRight -> true
                    Key.DirectionUp -> focused <= 0
                    Key.DirectionDown -> focused >= count // the Close row is the last one
                    else -> false
                }
            },
    ) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .width(340.dp)
                .fillMaxHeight()
                .background(C.Surface)
                .focusGroup()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, color = C.Fg, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            var index = 0
            sections.forEach { section ->
                if (section.header != null) {
                    Text(section.header, color = C.Accent, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 12.dp, top = 10.dp))
                }
                if (section.rows.isEmpty()) {
                    Text(section.empty, color = C.Dim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp))
                }
                section.rows.forEach { row ->
                    val at = index++
                    Entry(row, if (at == start) Modifier.focusRequester(first) else Modifier) { focused = at }
                }
            }
            Entry(SheetRow("Close", selected = false, onClick = onClose), if (count == 0) Modifier.focusRequester(first) else Modifier) { focused = count }
        }
    }
}

@Composable
private fun Entry(row: SheetRow, modifier: Modifier, onFocus: () -> Unit) {
    Focusable(
        onClick = row.onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        ring = false,
        focusScale = 1.02f,
        onFocusChange = { if (it) onFocus() },
    ) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) C.Focus else C.Surface3).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.title, color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (row.detail != null) Text(row.detail, color = if (focused) C.Bg.copy(alpha = 0.7f) else C.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            if (row.selected) Icon(Icons.Check, "Selected", tint = if (focused) C.Bg else C.Accent, modifier = Modifier.size(20.dp))
        }
    }
}
