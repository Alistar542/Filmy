package app.filmy.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.filmy.BuildConfig
import app.filmy.data.PROFILE_COLORS
import app.filmy.data.ServerKey
import app.filmy.di
import app.filmy.ui.navOnTop
import app.filmy.ui.C
import app.filmy.ui.FButton
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import app.filmy.ui.LocalDimens
import app.filmy.ui.TextEntryDialog
import kotlinx.coroutines.launch

private val SECTIONS = listOf("Profile", "Appearance", "Playlists", "API keys", "Video sources", "About")

/** Settings on a TV: the sections listed on the left, one card each on the right. */
@Composable
fun SettingsTv() {
    val d = LocalDimens.current
    val scope = rememberCoroutineScope()
    val cards = rememberLazyListState()
    var section by remember { mutableIntStateOf(0) }

    Row(Modifier.fillMaxSize().padding(start = d.pad, end = d.pad), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
        Column(Modifier.width(190.dp).padding(top = 28.dp).focusGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Settings", color = C.Fg, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 14.dp, bottom = 8.dp))
            SECTIONS.forEachIndexed { i, name ->
                Focusable(
                    onClick = { section = i; scope.launch { cards.animateScrollToItem(i) } },
                    onFocusChange = { if (it) { section = i; scope.launch { cards.animateScrollToItem(i) } } },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    ring = false,
                    focusScale = 1.03f,
                ) { focused ->
                    Box(Modifier.fillMaxWidth().background(if (focused) C.Focus else if (section == i) C.Container else Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(name, color = if (focused) C.Bg else if (section == i) C.Fg else C.Muted, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        LazyColumn(
            state = cards,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(top = 28.dp, bottom = 320.dp, start = 8.dp, end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { SettingsCard({ section = 0 }) { ProfileSettings() } }
            item { SettingsCard({ section = 1 }) { AppearanceSettings() } }
            item { SettingsCard({ section = 2 }) { PlaylistSettings() } }
            item { SettingsCard({ section = 3 }) { KeySettings() } }
            item { SettingsCard({ section = 4 }) { SourcesSettings() } }
            // Nothing to press here, so the card itself takes the cursor.
            item {
                Focusable(onClick = {}, onFocusChange = { if (it) section = 5 }, shape = RoundedCornerShape(18.dp), focusScale = 1f, modifier = Modifier.fillMaxWidth()) {
                    SettingsCard({}) { AboutSettings() }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(onFocus: () -> Unit, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .onFocusChanged { if (it.hasFocus) onFocus() }
            .background(C.Surface, RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun ProfileSettings() {
    val profiles by di.library.profiles.collectAsState()
    val active = profiles.firstOrNull { it.id == di.library.activeId.collectAsState().value } ?: return
    val (watched, saved) = di.library.statsFor(active.id)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Avatar(active.name, active.color, 52.dp)
        Column(Modifier.weight(1f)) {
            Text(active.name, color = C.Fg, style = MaterialTheme.typography.titleLarge)
            Text("$watched seen · $saved saved", color = C.Muted, style = MaterialTheme.typography.bodySmall)
        }
        FButton("Switch profile", { di.library.switchProfile() }, icon = Icons.Person)
    }
    Column {
        Text("Profile colour", color = C.Fg, style = MaterialTheme.typography.titleMedium)
        Text("Colours the whole app for this profile.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        PROFILE_COLORS.forEach { c ->
            Focusable(
                onClick = { di.library.updateProfile(active.id, active.name, c) },
                shape = CircleShape,
                modifier = Modifier.size(36.dp),
                focusScale = 1.15f,
            ) {
                Box(Modifier.fillMaxSize().background(Color(c)), contentAlignment = Alignment.Center) {
                    if (c == active.color) Icon(Icons.Check, "Chosen", tint = C.Bg, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettings() {
    val profiles by di.library.profiles.collectAsState()
    val active = profiles.firstOrNull { it.id == di.library.activeId.collectAsState().value } ?: return
    val own = active.id in di.settings.profileNav.collectAsState().value
    val top = navOnTop()
    fun choose(value: Boolean) = if (own) di.settings.setProfileNav(active.id, value) else di.settings.setNavTop(value)
    Column {
        Text("Navigation", color = C.Fg, style = MaterialTheme.typography.titleLarge)
        Text(
            if (own) "Where the menu sits for ${active.name}. Other profiles are not changed."
            else "Where the menu sits for every profile that has not chosen its own.",
            color = C.Muted, style = MaterialTheme.typography.bodySmall,
        )
    }
    Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Apply to", color = C.Fg, style = MaterialTheme.typography.titleMedium)
        // Taking a choice of one's own starts from what is on screen, so nothing moves until a side is picked.
        FButton("Just ${active.name}", { di.settings.setProfileNav(active.id, top) }, icon = Icons.Check.takeIf { own }, primary = own)
        FButton("Everyone", { di.settings.setProfileNav(active.id, null) }, icon = Icons.Check.takeIf { !own }, primary = !own)
    }
    Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        NavChoice("Side", false, !top) { choose(false) }
        NavChoice("Top", true, top) { choose(true) }
    }
    ScreensaverChoice()
}

@Composable
private fun ScreensaverChoice() {
    val wait by di.settings.screensaverMinutes.collectAsState()
    Column {
        Text("Screensaver", color = C.Fg, style = MaterialTheme.typography.titleLarge)
        Text("Starts when nothing is playing, or a film is left paused. For every profile.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(0, 2, 5, 10).forEach { m ->
            FButton(if (m == 0) "Off" else "$m min", { di.settings.setScreensaverMinutes(m) }, icon = Icons.Check.takeIf { wait == m }, primary = wait == m)
        }
    }
}

/** How often playlists remake themselves. Used on phones too. */
@Composable
internal fun PlaylistSettings() {
    val days by di.settings.playlistDays.collectAsState()
    Column {
        Text("Playlists", color = C.Fg, style = MaterialTheme.typography.titleLarge)
        Text("How often they refresh by themselves, for every profile. Kept playlists never change.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(1 to "Daily", 7 to "Weekly", 0 to "Off").forEach { (value, label) ->
            FButton(label, { di.settings.setPlaylistDays(value) }, icon = Icons.Check.takeIf { days == value }, primary = days == value)
        }
    }
}

/** A choice of menu position, with a small drawing of the screen it gives. */
@Composable
private fun NavChoice(label: String, top: Boolean, chosen: Boolean, onClick: () -> Unit) {
    Focusable(onClick = onClick, modifier = Modifier.width(180.dp), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().background(C.Surface2).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().height(92.dp).background(C.Bg, RoundedCornerShape(8.dp))) {
                @Composable
                fun block(x: Int, y: Int, w: Int, h: Int, color: Color = C.Surface3) =
                    Box(Modifier.offset(x.dp, y.dp).size(w.dp, h.dp).background(color, RoundedCornerShape(3.dp)))
                if (top) {
                    block(36, 8, 86, 7, C.Accent)
                    block(10, 23, 76, 29)
                    repeat(4) { block(10 + it * 36, 58, 30, 28) }
                } else {
                    block(8, 26, 7, 40, C.Accent)
                    block(26, 12, 76, 34)
                    repeat(4) { block(26 + it * 34, 54, 28, 30) }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = C.Fg, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Box(Modifier.size(18.dp)) { if (chosen) Icon(Icons.Check, "Chosen", tint = C.Accent, modifier = Modifier.fillMaxSize()) }
            }
        }
    }
}

@Composable
private fun KeySettings() {
    val keys by di.settings.keys.collectAsState()
    val serverKey by di.settings.serverKey.collectAsState()
    var edit by remember { mutableStateOf<String?>(null) }
    val mask = { s: String -> if (s.isBlank()) "Not set" else "••••" + s.takeLast(4) }

    Text("API keys", color = C.Fg, style = MaterialTheme.typography.titleLarge)
    Text("A built-in key is used until you set your own.", color = C.Muted, style = MaterialTheme.typography.bodySmall)
    KeyRow("TMDB", "Films, posters and search", mask(keys.tmdb)) { edit = "tmdb" }
    KeyRow("YouTube", "Free official full movies", mask(keys.youtube)) { edit = "youtube" }
    KeyRow("OMDb", "IMDb and Rotten Tomatoes ratings", mask(keys.omdb)) { edit = "omdb" }
    KeyRow("Server", "Only if your server asks for sign-in", mask(serverKey.first)) { edit = "server" }

    edit?.let { which ->
        val (title, current) = when (which) {
            "server" -> "Your server's API key" to serverKey.first
            "tmdb" -> "TMDB API key or read token" to keys.tmdb
            "youtube" -> "YouTube Data API key" to keys.youtube
            else -> "OMDb API key" to keys.omdb
        }
        TextEntryDialog(title, current, hint = "Paste your key", secret = which == "server", onDone = { v ->
            when (which) {
                "tmdb" -> di.settings.save(v, keys.omdb, keys.youtube)
                "youtube" -> di.settings.save(keys.tmdb, keys.omdb, v)
                "server" -> ServerKey.save(v)
                else -> di.settings.save(keys.tmdb, v, keys.youtube)
            }
        }, onDismiss = { edit = null })
    }
}

@Composable
private fun KeyRow(name: String, what: String, value: String, onClick: () -> Unit) {
    Focusable(onClick = onClick, modifier = Modifier.fillMaxWidth(), focusScale = 1.02f) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) C.Focus else C.Surface2).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(name, color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(80.dp))
            Text(what, color = if (focused) C.Bg else C.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(value, color = if (focused) C.Bg else C.Dim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AboutSettings() {
    Text("About", color = C.Fg, style = MaterialTheme.typography.titleLarge)
    Text("Filmy ${BuildConfig.VERSION_NAME} · native app", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
    Text("This product uses the TMDB API but is not endorsed or certified by TMDB. Where-to-watch information is from JustWatch. Free films are official uploads by their rights holders, played through YouTube. Your sources play only what you point them at.", color = C.Dim, style = MaterialTheme.typography.bodySmall)
}
