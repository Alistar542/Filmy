package app.filmy.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Brush
import app.filmy.ui.LocalIsTv
import app.filmy.ui.ProfileTint
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.filmy.di
import app.filmy.data.PROFILE_COLORS
import app.filmy.data.Profile
import app.filmy.ui.C
import app.filmy.ui.ConfirmDialog
import app.filmy.ui.DialogFrame
import app.filmy.ui.FButton
import app.filmy.ui.Focusable
import app.filmy.ui.Icons
import app.filmy.ui.Serif
import app.filmy.ui.TextEntryDialog
import app.filmy.ui.autoFocus

@Composable
fun Avatar(name: String, color: Long, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(Color(color), CircleShape), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = C.Bg, fontFamily = Serif, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.46f).sp)
    }
}

/** "Who's watching?": pick a profile, or add / edit / delete them. */
@Composable
fun ProfilesScreen() {
    val profiles by di.library.profiles.collectAsState()
    var manage by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Profile?>(null) }
    var creating by remember { mutableStateOf(profiles.isEmpty()) }
    val lastId = di.library.lastProfileId
    // The row's circles appear a moment after the button below, which would take the focus until then.
    var profileFocused by remember { mutableStateOf(false) }

    val tv = LocalIsTv.current
    DisposableEffect(Unit) { onDispose { ProfileTint.preview = null } }
    // On a TV the screen takes the colour of whoever the cursor is on, glowing up from the bottom.
    val glow = if (tv) Modifier.background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to C.Accent.copy(alpha = 0.3f))) else Modifier
    Box(Modifier.fillMaxSize().background(C.Bg).then(glow), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
            Text(if (manage) "Manage profiles" else "Who's watching?", color = C.Fg, style = MaterialTheme.typography.displayMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(26.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 32.dp, vertical = 12.dp)) {
                items(profiles, key = { it.id }) { p ->
                    val (watched, saved) = di.library.statsFor(p.id)
                    Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Focusable(
                            onClick = { if (manage) editing = p else di.library.select(p.id) },
                            shape = CircleShape,
                            modifier = Modifier.size(96.dp).then(if (p.id == lastId || (lastId == null && p == profiles.first())) Modifier.autoFocus() else Modifier),
                            focusScale = 1.12f,
                            onFocusChange = { if (it) { ProfileTint.preview = p.color; profileFocused = true } },
                        ) {
                            Avatar(p.name, p.color, 96.dp)
                            if (manage) Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Edit, "Edit", tint = C.Fg, modifier = Modifier.size(32.dp))
                            }
                        }
                        Text(p.name, color = C.Fg, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = if (tv) 16.dp else 10.dp), maxLines = 1)
                        Text("$watched seen · $saved saved", color = C.Dim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }
                item {
                    Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Focusable(onClick = { creating = true }, shape = CircleShape, modifier = Modifier.size(96.dp), focusScale = 1.12f) { focused ->
                            Box(Modifier.fillMaxSize().background(if (focused) C.Focus else C.Surface2), contentAlignment = Alignment.Center) {
                                Icon(Icons.Add, "Add profile", tint = if (focused) C.Bg else C.Fg, modifier = Modifier.size(40.dp))
                            }
                        }
                        Text("Add profile", color = C.Muted, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = if (tv) 16.dp else 10.dp))
                    }
                }
            }
            if (profiles.isNotEmpty()) FButton(if (manage) "Done" else "Manage profiles", { manage = !manage }, icon = if (manage) Icons.Check else Icons.Edit, modifier = Modifier.focusProperties { canFocus = profileFocused })
        }
    }

    if (creating) ProfileEditor(
        initial = null,
        onSave = { name, color -> val id = di.library.createProfile(name, color); creating = false; if (profiles.isEmpty()) di.library.select(id) },
        onDelete = null,
        onDismiss = { creating = false },
    )
    editing?.let { p ->
        ProfileEditor(
            initial = p,
            onSave = { name, color -> di.library.updateProfile(p.id, name, color); editing = null },
            onDelete = { di.settings.setProfileNav(p.id, null); di.library.removeProfile(p.id); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ProfileEditor(initial: Profile?, onSave: (String, Long) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var color by remember { mutableStateOf(initial?.color ?: PROFILE_COLORS[(di.library.profiles.value.size) % PROFILE_COLORS.size]) }
    var askName by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val saveReq = remember { androidx.compose.ui.focus.FocusRequester() }

    DialogFrame(onDismiss) {
        Text(if (initial == null) "New profile" else "Edit profile", color = C.Fg, style = MaterialTheme.typography.headlineSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Avatar(name.ifBlank { "?" }, color, 64.dp)
            FButton(name.ifBlank { "Enter a name" }, { askName = true }, icon = Icons.Edit, modifier = Modifier.autoFocus())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PROFILE_COLORS.forEach { c ->
                Focusable(onClick = { color = c }, shape = CircleShape, modifier = Modifier.size(30.dp), focusScale = 1.2f) {
                    Box(Modifier.fillMaxSize().background(Color(c)), contentAlignment = Alignment.Center) {
                        if (c == color) Icon(Icons.Check, null, tint = C.Bg, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().focusProperties { enter = { saveReq } }.focusGroup()) {
            FButton("Save", { onSave(name.ifBlank { "Me" }, color) }, primary = true, enabled = name.isNotBlank(), modifier = Modifier.focusRequester(saveReq))
            FButton("Cancel", onDismiss)
            if (onDelete != null && di.library.profiles.value.size > 1) FButton("Delete", { confirmDelete = true }, icon = Icons.Delete)
        }
    }
    if (askName) TextEntryDialog("Profile name", name, onDone = { name = it.take(20) }, onDismiss = { askName = false }, hint = "Name", confirmLabel = "OK")
    if (confirmDelete) ConfirmDialog(
        "Delete ${initial?.name}?",
        "Their watchlist, history and resume points on this device will be removed.",
        "Delete",
        onConfirm = { onDelete?.invoke() },
        onDismiss = { confirmDelete = false },
    )
}
