package app.filmy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.filmy.di
import app.filmy.data.Movie

/** What you can do to a film without opening it (long-press on a poster, or the ⋯ action). */
@Composable
fun MovieMenu(movie: Movie, onDismiss: () -> Unit, extra: List<SheetAction> = emptyList(), onSeen: (Movie) -> Unit = { di.library.markWatched(it) }) {
    val lib by di.library.state.collectAsState()
    val navigator = nav()
    val seen = movie.id in lib.watchedIds
    val saved = movie.id in lib.savedIds
    val actions = buildList {
        add(SheetAction("Details", Icons.Info, primary = true) { navigator.movie(movie.id) })
        addAll(extra)
        add(
            if (saved) SheetAction("Remove from watchlist", Icons.BookmarkBorder) { di.library.toggleWatchlist(movie) }
            else SheetAction("Save to watchlist", Icons.Bookmark) { di.library.toggleWatchlist(movie) },
        )
        add(
            if (seen) SheetAction("Not seen after all", Icons.Close) { di.library.removeWatched(movie.id) }
            else SheetAction("I've seen it", Icons.Check) { onSeen(movie) },
        )
    }
    ActionSheet(movie.title, actions, onDismiss, subtitle = listOf(movie.year, languageOf(movie)).filter { it.isNotEmpty() }.joinToString(" · "))
}

private fun languageOf(m: Movie) = if (m.language.isEmpty()) "" else app.filmy.data.languageName(m.language)
