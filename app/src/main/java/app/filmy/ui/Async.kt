package app.filmy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Failed(val error: Throwable) : Load<Nothing>
}

val <T> Load<T>.value: T? get() = (this as? Load.Ok<T>)?.value
val <T> Load<T>.isLoading: Boolean get() = this is Load.Loading

class Loader<T>(val state: Load<T>, val reload: () -> Unit) {
    val value: T? get() = state.value
    val loading get() = state is Load.Loading
    val error: Throwable? get() = (state as? Load.Failed)?.error
}

/** Runs [block] when the keys change (and again on [Loader.reload]), exposing Loading / Ok / Failed. */
@Composable
fun <T> rememberLoader(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    var attempt by remember { mutableIntStateOf(0) }
    val state: State<Load<T>> = produceState<Load<T>>(Load.Loading, *keys, attempt) {
        value = Load.Loading
        value = try {
            Load.Ok(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Failed(e)
        }
    }
    return Loader(state.value) { attempt++ }
}
