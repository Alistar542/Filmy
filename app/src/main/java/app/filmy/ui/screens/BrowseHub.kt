package app.filmy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import app.filmy.di
import app.filmy.ui.navOnTop
import app.filmy.ui.C
import app.filmy.ui.Focusable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filmy.ui.BrowseTab
import app.filmy.ui.Chip
import app.filmy.ui.Icons
import app.filmy.ui.LocalDimens
import app.filmy.ui.LocalIsTv

/**
 * On a TV, Coming soon, Franchises and Surprise me live here as tabs, to keep the side rail short. A phone
 * reaches them from "More", so it gets the plain film grid.
 */
@Composable
fun BrowseHub() {
    // A phone only switches between films and series here.
    val tabs = if (LocalIsTv.current) BrowseTab.entries.toList() else listOf(BrowseTab.Films, BrowseTab.Series)
    val current = if (BrowseTab.current in tabs) BrowseTab.current else BrowseTab.Films
    val top = LocalIsTv.current && navOnTop()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = LocalDimens.current.pad, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            tabs.forEach { tab ->
                val icon = when (tab) {
                    BrowseTab.Films -> Icons.Grid
                    BrowseTab.Series -> Icons.Tv
                    BrowseTab.Upcoming -> Icons.Calendar
                    BrowseTab.Franchises -> Icons.Collections
                    BrowseTab.Playlists -> Icons.Playlist
                    BrowseTab.Surprise -> Icons.Shuffle
                }
                // Switches on OK, not on focus, so moving up to this row never changes the page by itself.
                if (top) SubTab(tab.label, current == tab) { BrowseTab.current = tab }
                else Chip(tab.label, { BrowseTab.current = tab }, selected = current == tab, icon = icon)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (current) {
                BrowseTab.Films -> BrowseScreen()
                BrowseTab.Series -> BrowseScreen(series = true)
                BrowseTab.Upcoming -> UpcomingScreen()
                BrowseTab.Franchises -> FranchisesScreen()
                BrowseTab.Playlists -> PlaylistsScreen()
                BrowseTab.Surprise -> SurpriseScreen()
            }
        }
    }
}

/** Under the top bar these are underlined words, so they don't read as a second menu bar. */
@Composable
private fun SubTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Focusable(onClick = onClick, shape = RoundedCornerShape(50), ring = false, focusScale = 1.05f) { focused ->
        Column(
            Modifier.width(IntrinsicSize.Max).background(if (focused) C.Focus else Color.Transparent).padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(label, color = if (focused) C.Bg else if (selected) C.Fg else C.Muted, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected && !focused) C.Accent else Color.Transparent))
        }
    }
}
