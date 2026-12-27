package app.filmy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController

object Routes {
    const val Home = "home"
    const val Browse = "browse"
    const val Search = "search"
    const val MyList = "mylist"
    const val Franchises = "franchises"
    const val Upcoming = "upcoming"
    const val Surprise = "surprise"
    const val Playlists = "playlists"
    const val Playlist = "playlist/{key}"
    const val LiveTv = "livetv"
    const val Settings = "settings"
    const val More = "more"
    const val Movie = "movie/{id}"
    const val Person = "person/{id}"
    const val Collection = "collection/{id}"
    const val Watch = "watch/{id}?trailer={trailer}&free={free}"
    const val Anime = "anime/{anilistId}/{episode}?mal={mal}"
    const val FilmWeb = "movie/{id}/web"
    const val Series = "series/{id}"
    const val Episode = "episode/{id}/{season}/{number}?free={free}"

    val topLevel = setOf(Home, Browse, Search, MyList, Franchises, Upcoming, Surprise, Playlists, Settings, More, LiveTv)
}

/** Live TV going full screen: the shell hides its navigation rail. */
object LiveUi {
    var fullscreen by mutableStateOf(false)

    /**
     * A full-screen channel is on its way out. The picture takes the focus with it, and until the screen
     * underneath has put it back, the rail must not catch it: that flashed the rail open.
     */
    var closing by mutableStateOf(false)

    /** Set by Home to open Live TV straight into a channel. */
    var request: LiveRequest? = null
}

/**
 * Play [channelId] full screen (or, with none, open the channel list over the first of [channelIds]).
 * Up / Down step through [channelIds]; an empty list means every channel. Back returns to where you were.
 */
class LiveRequest(val channelId: String?, val channelIds: List<String>)

/** The sections inside Browse on a TV. */
enum class BrowseTab(val label: String) {
    Films("All films"), Series("Series"), Upcoming("Coming soon"), Franchises("Franchises"), Playlists("Playlists"), Surprise("Surprise me");

    companion object {
        var current by mutableStateOf(Films)
        /** A link asked for a particular tab, so Browse should open there rather than where it was left. */
        var pending = false

        fun open(tab: BrowseTab) {
            current = tab
            pending = true
        }
    }
}

/** Pre-set filters handed to Browse by "mood" shortcuts. */
object BrowsePreset {
    var genres: List<Int> = emptyList()
    var title: String? = null
    var pending = false

    fun set(genres: List<Int>, title: String?) {
        this.genres = genres
        this.title = title
        pending = true
    }
}

/** Set when we leave a list for a detail page, so the list can put focus back where it was when you return. */
object FocusReturn {
    var pending = false
}

class Navigator(val controller: NavHostController) {
    /** Opens a film, or a series (negative id). */
    fun movie(id: Int) {
        FocusReturn.pending = true
        controller.navigate(if (id < 0) "series/$id" else "movie/$id") { launchSingleTop = true }
    }
    fun playEpisode(id: Int, ref: app.filmy.data.EpisodeRef) {
        FocusReturn.pending = true
        controller.navigate("episode/$id/${ref.season}/${ref.episode}") { launchSingleTop = true }
    }
    fun person(id: Int) { FocusReturn.pending = true; controller.navigate("person/$id") { launchSingleTop = true } }
    fun collection(id: Int) { FocusReturn.pending = true; controller.navigate("collection/$id") { launchSingleTop = true } }
    fun playlist(key: String) { FocusReturn.pending = true; controller.navigate("playlist/$key") { launchSingleTop = true } }
    /** The film's page on TMDB, shown inside the app. */
    fun filmWeb(id: Int) { FocusReturn.pending = true; controller.navigate("movie/$id/web") { launchSingleTop = true } }
    fun play(id: Int) { FocusReturn.pending = true; controller.navigate("watch/$id?trailer=") { launchSingleTop = true } }
    fun trailer(id: Int, key: String) { FocusReturn.pending = true; controller.navigate("watch/$id?trailer=$key") { launchSingleTop = true } }
    /** The official free YouTube copy of a film or of an episode. */
    fun playFree(id: Int) { FocusReturn.pending = true; controller.navigate("watch/$id?trailer=&free=true") { launchSingleTop = true } }
    fun playFreeEpisode(id: Int, ref: app.filmy.data.EpisodeRef) {
        FocusReturn.pending = true
        controller.navigate("episode/$id/${ref.season}/${ref.episode}?free=true") { launchSingleTop = true }
    }
    /** An anime episode from the server. Nothing in the app links here yet: it has no AniList ids. */
    fun playAnime(anilistId: Int, episode: Int, malId: Int? = null) {
        FocusReturn.pending = true
        controller.navigate("anime/$anilistId/$episode?mal=${malId ?: 0}") { launchSingleTop = true }
    }
    /** A quick double press must not pop Home itself, which would leave an empty screen. */
    fun back() {
        if (controller.previousBackStackEntry != null) controller.popBackStack()
    }

    fun watchChannel(id: String, list: List<String>) = openLive(LiveRequest(id, list))
    fun browseChannels() = openLive(LiveRequest(null, emptyList()))

    private fun openLive(request: LiveRequest) {
        FocusReturn.pending = true
        LiveUi.request = request
        LiveUi.fullscreen = true
        controller.navigate(Routes.LiveTv) { launchSingleTop = true }
    }

    fun topLevel(route: String) {
        FocusReturn.pending = false
        controller.navigate(route) {
            popUpTo(Routes.Home) { saveState = true }
            launchSingleTop = true
            restoreState = route != Routes.Browse || !(BrowsePreset.pending || BrowseTab.pending)
        }
        BrowseTab.pending = false
    }

    fun browse(genres: List<Int>, title: String?) {
        BrowsePreset.set(genres, title)
        BrowseTab.open(BrowseTab.Films)
        topLevel(Routes.Browse)
    }
}

val LocalNavigator = compositionLocalOf<Navigator> { error("No navigator") }

@Composable
fun nav(): Navigator = LocalNavigator.current
