package app.filmy.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filmy.player.SheetRow
import app.filmy.ui.C
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import kotlinx.coroutines.delay

// The panel that opens above "Audio & subtitles" and "More" on a TV.

class PanelRow(
    val title: String,
    /** What is set now, shown on the right. */
    val value: String? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    /** Picking it leaves the panel open (a switch such as a favourite). */
    val keepOpen: Boolean = false,
    /** A row that opens a list of its own. */
    val page: (() -> PanelPage)? = null,
    val onClick: () -> Unit = {},
)

class PanelColumn(val header: String, val rows: List<PanelRow>, val empty: String = "Nothing to choose from")

class PanelPage(val columns: List<PanelColumn>)

fun panelPage(header: String, rows: List<PanelRow>, empty: String = "Nothing to choose from") =
    PanelPage(listOf(PanelColumn(header, rows, empty)))

fun SheetRow.toPanelRow() = PanelRow(title, value = detail, selected = selected, onClick = onClick)

/**
 * [path] is the titles of the rows opened so far. The page is worked out afresh from [root] every time, so
 * what it shows stays true. The focus can't leave the panel; Back is dealt with by the player controls.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvPanel(
    root: () -> PanelPage,
    path: List<String>,
    onOpen: (String) -> Unit,
    /** A choice was made; [keepOpen] as on the row. */
    onPicked: (keepOpen: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var page = root()
    var depth = 0
    for (title in path) {
        val next = page.columns.flatMap { it.rows }.firstOrNull { it.title == title }?.page ?: break
        page = next()
        depth++
    }
    // Which row had the focus on each page, so Back lands where you came from.
    val visited = remember { mutableMapOf<Int, String>() }
    val target = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }

    val rows = page.columns.flatMap { it.rows }
    val wanted = rows.firstOrNull { it.title == visited[depth] } ?: rows.firstOrNull { it.selected } ?: rows.firstOrNull()

    LaunchedEffect(depth) {
        focused = false
        for (attempt in 1..15) {
            delay(40)
            try {
                target.requestFocus()
            } catch (_: Exception) {
            }
            delay(10)
            if (focused) break
        }
    }

    val wide = page.columns.size > 1
    Row(
        modifier
            .width(if (wide) 540.dp else 300.dp)
            .background(C.Surface.copy(alpha = 0.97f), RoundedCornerShape(14.dp))
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .padding(horizontal = 9.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        page.columns.forEach { column ->
            Column(Modifier.weight(1f)) {
                Text(
                    (if (depth > 0) "‹  " else "") + column.header.uppercase(),
                    color = C.Accent, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                // Padded inside the scrolling area, or the focus ring is cut off.
                Column(
                    Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (column.rows.isEmpty()) Text(column.empty, color = C.Dim, style = MaterialTheme.typography.bodyMedium)
                    column.rows.forEach { row ->
                        Entry(row, if (row === wanted) Modifier.focusRequester(target) else Modifier, onFocus = {
                            focused = true
                            visited[depth] = row.title
                        }) {
                            if (row.page != null) {
                                onOpen(row.title)
                            } else if (row.enabled) {
                                row.onClick()
                                onPicked(row.keepOpen)
                            }
                        }
                    }
                    // Something must hold the focus when there is nothing to choose.
                    if (rows.isEmpty() && column === page.columns.first()) {
                        Entry(PanelRow("Close"), Modifier.focusRequester(target), { focused = true }) { onPicked(false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Entry(row: PanelRow, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    Focusable(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().alpha(if (row.enabled) 1f else 0.4f),
        shape = RoundedCornerShape(8.dp),
        focusScale = 1f,
        onFocusChange = { if (it) onFocus() },
    ) { on ->
        Row(
            Modifier.fillMaxWidth().background(if (on) C.Focus else C.Fg.copy(alpha = 0.08f)).padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                row.title, color = if (on) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            val value = listOfNotNull(row.value, if (row.page != null) "›" else null).joinToString("  ")
            if (value.isNotEmpty()) Text(value, color = if (on) C.Bg.copy(alpha = 0.75f) else C.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            if (row.selected) Icon(Icons.Check, "Selected", tint = if (on) C.Bg else C.Accent, modifier = Modifier.size(18.dp))
        }
    }
}
