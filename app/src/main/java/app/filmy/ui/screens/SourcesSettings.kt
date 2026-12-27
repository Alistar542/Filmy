package app.filmy.ui.screens

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.filmy.di
import app.filmy.ui.C
import app.filmy.ui.FButton
import app.filmy.ui.Icons
import app.filmy.ui.TextEntryDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SourcesSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by di.sources.list.collectAsState()
    val custom by di.sources.custom.collectAsState()
    var ask by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun attempt(block: suspend () -> Unit) {
        scope.launch {
            error = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't read that file."
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attempt {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(65 * 1024)
                var size = 0
                while (size < buffer.size) {
                    val n = input.read(buffer, size, buffer.size - size)
                    if (n < 0) break
                    size += n
                }
                buffer.copyOf(size)
            } ?: throw IllegalStateException("Couldn't open that file.")
            di.sources.use(bytes.decodeToString())
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your video sources", color = C.Fg, style = MaterialTheme.typography.titleLarge)
        Text(
            "A JSON file listing where your own video files, or a service you're licensed to use, can be found. Filmy tries them before looking for a free copy.",
            color = C.Muted, style = MaterialTheme.typography.bodySmall,
        )
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FButton("File address", { ask = true }, icon = Icons.OpenInNew)
            FButton("Import file", {
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, "This device has no file picker. Use File address instead.", Toast.LENGTH_LONG).show()
                }
            }, icon = Icons.Collections)
            if (custom && di.sources.address.isNotEmpty()) FButton("Reload", { attempt { di.sources.useAddress(di.sources.address) } }, icon = Icons.Refresh)
            if (custom) FButton("Remove", { error = null; di.sources.clear() }, icon = Icons.Delete)
        }
        Text(
            if (list.isEmpty()) "No sources set."
            else "Using: ${list.joinToString(", ") { it.name }}" + when {
                !custom -> " (built into the app)"
                di.sources.address.isEmpty() -> " (imported file)"
                else -> " · from ${di.sources.address}"
            },
            color = if (list.isEmpty()) C.Dim else C.Good, style = MaterialTheme.typography.bodySmall,
        )
        di.sources.builtInProblem?.takeIf { !custom }?.let {
            Text("The built-in sources.json has a mistake: $it", color = C.Danger, style = MaterialTheme.typography.bodySmall)
        }
        error?.let { Text(it, color = C.Danger, style = MaterialTheme.typography.bodySmall) }
    }

    if (ask) TextEntryDialog(
        "Address of your sources file",
        di.sources.address,
        hint = "http://192.168.1.10:8080/sources.json",
        onDone = { v -> if (v.isNotBlank()) attempt { di.sources.useAddress(v) } },
        onDismiss = { ask = false },
        confirmLabel = "Load",
    )
}
