package app.filmy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

@Composable
fun DialogFrame(onDismiss: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val corner = RoundedCornerShape(if (LocalIsTv.current) 24.dp else 14.dp)
    // A dialog opened by holding OK appears while the key is still down. Its repeats and release belong to
    // that hold, not to whatever the dialog focuses, so ignore OK until it is pressed afresh.
    var freshOk by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
            Column(
                modifier
                    .onPreviewKeyEvent { ev ->
                        if (ev.key != Key.DirectionCenter && ev.key != Key.Enter && ev.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                        if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) freshOk = true
                        !freshOk
                    }
                    .widthIn(min = 280.dp, max = 460.dp)
                    .background(C.Surface, corner)
                    .border(1.dp, C.Surface3, corner)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) { content() }
        }
    }
}

class SheetAction(val label: String, val icon: ImageVector? = null, val primary: Boolean = false, val onClick: () -> Unit)

/** A short list of things to do with something (a film, a profile…). */
@Composable
fun ActionSheet(title: String, actions: List<SheetAction>, onDismiss: () -> Unit, subtitle: String? = null) {
    DialogFrame(onDismiss, Modifier.padding(horizontal = 20.dp).width(360.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = C.Fg, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = C.Muted, style = MaterialTheme.typography.bodyMedium)
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.forEachIndexed { i, a ->
                SheetRow(a, { onDismiss(); a.onClick() }, Modifier.fillMaxWidth().autoFocus(i == 0))
            }
        }
    }
}

/** One choice in an [ActionSheet]: a pill as wide as the sheet, filled in the profile's colour when selected. */
@Composable
private fun SheetRow(action: SheetAction, onClick: () -> Unit, modifier: Modifier) {
    val tv = LocalIsTv.current
    Focusable(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(50), focusScale = 1.02f, ring = tv) { focused ->
        // A phone has no focus to show, so there the main choice carries the colour.
        val filled = focused || (!tv && action.primary)
        val fg = if (filled) C.Bg else C.Fg
        Row(
            Modifier.fillMaxWidth()
                .background(if (filled) C.Accent else if (tv) C.Fg.copy(alpha = 0.12f) else C.Surface3)
                .padding(horizontal = 18.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (action.icon != null) Icon(action.icon, null, tint = fg, modifier = Modifier.size(20.dp))
            Text(action.label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    DialogFrame(onDismiss) {
        Text(title, color = C.Fg, style = MaterialTheme.typography.headlineSmall)
        Text(text, color = C.Muted, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FButton("Cancel", onDismiss, modifier = Modifier.autoFocus())
            FButton(confirm, { onDismiss(); onConfirm() }, primary = true)
        }
    }
}

/** Pick one (or several) of a list of options. */
@Composable
fun <T> PickerDialog(
    title: String,
    options: List<Pair<String, T>>,
    selected: Set<T>,
    multi: Boolean,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
    onClear: (() -> Unit)? = null,
) {
    DialogFrame(onDismiss) {
        Text(title, color = C.Fg, style = MaterialTheme.typography.headlineSmall)
        val listState = rememberLazyListState()
        val requesters = remember(options.size) { List(options.size) { FocusRequester() } }
        val firstSelected = options.indexOfFirst { it.second in selected }.coerceAtLeast(0)
        LaunchedEffect(Unit) {
            listState.scrollToItem(firstSelected)
            delay(120)
            try {
                requesters.getOrNull(firstSelected)?.requestFocus()
            } catch (_: Exception) {
            }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(options) { i, (label, value) ->
                val on = value in selected
                Focusable(
                    onClick = { onPick(value); if (!multi) onDismiss() },
                    modifier = Modifier.fillMaxWidth().focusRequester(requesters[i]),
                    ring = false,
                    focusScale = 1.02f,
                ) { focused ->
                    Row(
                        Modifier.fillMaxWidth().background(if (focused) C.Focus else C.Surface2).padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(label, color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (on) Icon(Icons.Check, null, tint = if (focused) C.Bg else C.Accent, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (multi) FButton("Done", onDismiss, primary = true)
            if (onClear != null) FButton("Clear", { onClear() })
            if (!multi && onClear == null) FButton("Cancel", onDismiss)
        }
    }
}

/** Asks for a line of text. On a TV this opens the TV's own keyboard (which usually also takes voice input). */
@Composable
fun TextEntryDialog(
    title: String,
    initial: String,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
    hint: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
    confirmLabel: String = "Save",
) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(200)
        try {
            requester.requestFocus()
            keyboard?.show()
        } catch (_: Exception) {
        }
    }
    DialogFrame(onDismiss) {
        Text(title, color = C.Fg, style = MaterialTheme.typography.headlineSmall)
        BasicTextField(
            value = value,
            onValueChange = { value = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = C.Fg),
            cursorBrush = SolidColor(C.Accent),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboardType, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone(value.text.trim()); onDismiss() }),
            modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth()
                        .background(C.Surface2, RoundedCornerShape(8.dp))
                        .border(2.dp, if (focused) C.Accent else C.Surface3, RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    if (value.text.isEmpty() && hint.isNotEmpty()) Text(hint, color = C.Dim, style = MaterialTheme.typography.bodyLarge)
                    inner()
                }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FButton("Cancel", onDismiss)
            FButton(confirmLabel, { onDone(value.text.trim()); onDismiss() }, primary = true)
        }
    }
}
