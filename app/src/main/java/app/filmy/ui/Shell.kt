package app.filmy.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.filmy.data.EpisodeRef
import app.filmy.di
import app.filmy.ui.screens.AnimePlayerScreen
import app.filmy.ui.screens.Avatar
import app.filmy.ui.screens.BrowseHub
import app.filmy.ui.screens.CollectionScreen
import app.filmy.ui.screens.PlaylistScreen
import app.filmy.ui.screens.PlaylistsScreen
import app.filmy.ui.screens.DetailsScreen
import app.filmy.ui.screens.EpisodePlayerScreen
import app.filmy.ui.screens.SeriesScreen
import app.filmy.ui.screens.FranchisesScreen
import app.filmy.ui.screens.HomeScreen
import app.filmy.ui.screens.LiveTvScreen
import app.filmy.ui.screens.MoreScreen
import app.filmy.ui.screens.MyListScreen
import app.filmy.ui.screens.PersonScreen
import app.filmy.ui.screens.PlayerScreen
import app.filmy.ui.screens.ProfilesScreen
import app.filmy.ui.screens.SearchScreen
import app.filmy.ui.screens.SettingsScreen
import app.filmy.ui.screens.StartFocus
import app.filmy.ui.screens.SurpriseScreen
import app.filmy.ui.screens.UpcomingScreen
import kotlinx.coroutines.delay

@Composable
fun FilmyRoot() {
    val activeId by di.library.activeId.collectAsState()
    val activity = LocalContext.current as? Activity
    var askExit by remember { mutableStateOf(false) }
    // Declared ahead of the screens, so it only gets the Back that none of them wanted: the one
    // that would leave the app.
    BackHandler { askExit = true }
    // Asked each time the app comes on screen; the card itself waits for a profile to be picked.
    LaunchedEffect(activity) {
        (activity as? ComponentActivity)?.lifecycle?.repeatOnLifecycle(Lifecycle.State.STARTED) { ServerNotice.watch() }
    }
    // Playlists that fell due while the app was away are remade as it comes back on screen.
    LaunchedEffect(activity, activeId) {
        val profile = activeId ?: return@LaunchedEffect
        (activity as? ComponentActivity)?.lifecycle?.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (di.settings.hasTmdb) di.playlists.ensure(profile, di.library.state.value)
        }
    }
    // "Who's watching?" has a focused button on a TV, which would otherwise swallow the first Back.
    val onBack = if (LocalIsTv.current && activeId == null) Modifier.backKey() else Modifier
    Box(Modifier.fillMaxSize().background(C.Bg).then(onBack)) {
        if (activeId == null) ProfilesScreen() else key(activeId) { Shell() }
        if (LocalIsTv.current) ScreensaverHost()
    }
    if (askExit) ConfirmDialog(
        "Exit Filmy?",
        "Are you sure you want to close the app?",
        "Exit",
        onConfirm = { activity?.finish() },
        onDismiss = { askExit = false },
    )
}

/** Takes the remote's Back before the focus system, which would spend it moving the focus off the screen. */
@Composable
private fun Modifier.backKey(enabled: Boolean = true): Modifier {
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var backDown by remember { mutableStateOf(false) }
    return onPreviewKeyEvent { ev ->
        if (ev.key != Key.Back || !enabled || back == null) return@onPreviewKeyEvent false
        if (ev.type == KeyEventType.KeyDown) {
            if (ev.nativeKeyEvent.repeatCount == 0) backDown = true
        } else if (backDown) {
            backDown = false
            back.onBackPressed()
        }
        true
    }
}

/**
 * Arrow presses so far. Code that keeps putting the focus somewhere after a screen change compares it, and
 * gives up once you have started moving: from then on the focus is where you want it.
 */
object Arrows {
    var presses = 0
        private set

    private val keys = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

    fun saw(key: Key, type: KeyEventType) {
        if (type == KeyEventType.KeyDown && key in keys) presses++
    }
}

private class RailItem(val route: String, val label: String, val icon: ImageVector)

private val railItems = listOf(
    RailItem(Routes.Search, "Search", Icons.Search),
    RailItem(Routes.Home, "Home", Icons.Home),
    RailItem(Routes.Browse, "Browse", Icons.Grid),
    RailItem(Routes.LiveTv, "Live TV", Icons.Tv),
    RailItem(Routes.MyList, "My list", Icons.Bookmark),
)
private val settingsItem = RailItem(Routes.Settings, "Settings", Icons.Settings)

@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun Shell() {
    val controller = rememberNavController()
    val navigator = remember(controller) { Navigator(controller) }
    val entry by controller.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tv = LocalIsTv.current
    // A full-screen channel takes over the whole TV, rail included.
    val topLevel = route in Routes.topLevel && !(route == Routes.LiveTv && LiveUi.fullscreen)
    val player = route?.startsWith("watch") == true || route?.startsWith("episode") == true || route?.startsWith("anime") == true
    remember { StartFocus.home = true }
    // A player reports its own trouble, so the card makes way for it.
    val noticeAllowed = !player && !(route == Routes.LiveTv && LiveUi.fullscreen)
    LaunchedEffect(player) { if (player) ServerNotice.dismiss() }

    CompositionLocalProvider(LocalNavigator provides navigator) {
        if (tv) {
            val requesters = remember { (railItems + settingsItem).associate { it.route to FocusRequester() } }
            LaunchedEffect(LiveUi.closing) {
                if (!LiveUi.closing) return@LaunchedEffect
                delay(1000)
                LiveUi.closing = false
            }
            // Android gives the focus to the rail, which opens it, when the screen that had it goes away
            // (Back to Home, say). Unless the rail is how we got here, hand the focus to the screen.
            val content = remember { FocusRequester() }
            var railFocused by remember { mutableStateOf(false) }
            var picked by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(route, topLevel) {
                val byRail = picked == route
                picked = null
                if (byRail || !topLevel) return@LaunchedEffect
                val before = Arrows.presses
                // The new screen may take a moment to have anything to focus.
                for (attempt in 1..8) {
                    delay(250)
                    // You went to the menu yourself: leave the focus there.
                    if (Arrows.presses != before) break
                    if (!railFocused) continue
                    try { content.requestFocus() } catch (_: Exception) {}
                }
            }
            // Back goes back (to Home, then asks about leaving) and never opens the rail; Left does that.
            val onBack = Modifier.backKey(enabled = topLevel)
            val top = navOnTop()
            // Home's banner runs on under the top bar; every other screen starts below it.
            val inset = when {
                !topLevel -> Modifier
                !top -> Modifier.padding(start = LocalDimens.current.railWidth)
                route == Routes.Home -> Modifier
                else -> Modifier.padding(top = TOP_BAR_INSET)
            }
            // While the card says the server is gone, the first Back only closes it.
            var noticeBack by remember { mutableStateOf(false) }
            val closeNotice = Modifier.onPreviewKeyEvent { ev ->
                if (ev.key != Key.Back) return@onPreviewKeyEvent false
                if (ev.type == KeyEventType.KeyDown) {
                    if (ev.nativeKeyEvent.repeatCount == 0) {
                        noticeBack = noticeAllowed && ServerNotice.card != null && ServerNotice.card != ServerNotice.Card.Connected
                    }
                    noticeBack
                } else {
                    val mine = noticeBack
                    noticeBack = false
                    if (mine) ServerNotice.dismiss()
                    mine
                }
            }
            val countArrows = Modifier.onPreviewKeyEvent { Arrows.saw(it.key, it.type); false }
            Box(Modifier.fillMaxSize().then(countArrows).then(closeNotice).then(onBack)) {
                // focusRestorer: coming back from the rail lands on the card you left, not a random neighbour.
                AppNavHost(controller, Modifier.fillMaxSize().then(inset).focusRequester(content).focusRestorer().focusGroup())
                if (topLevel && top) TvTopBar(route, requesters, content, { railFocused = it }, { picked = it }, Modifier.align(Alignment.TopCenter))
                if (topLevel && !top) TvRail(route, requesters, { railFocused = it }, { picked = it }, Modifier.align(Alignment.CenterStart))
                if (noticeAllowed) ServerNoticeCard(Modifier.align(Alignment.BottomEnd).padding(24.dp))
            }
        } else {
            Column(Modifier.fillMaxSize().then(if (player) Modifier else Modifier.safeDrawingPadding())) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AppNavHost(controller, Modifier.fillMaxSize())
                    if (noticeAllowed) ServerNoticeCard(Modifier.align(Alignment.BottomCenter).padding(12.dp))
                }
                if (topLevel) PhoneBar(route)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AppNavHost(controller: androidx.navigation.NavHostController, modifier: Modifier) {
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides rowBringIntoViewSpec(24.dp, 72.dp)) {
    NavHost(
        navController = controller,
        startDestination = Routes.Home,
        modifier = modifier,
        enterTransition = { fadeIn(tween(200)) },
        exitTransition = { fadeOut(tween(120)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { fadeOut(tween(120)) },
    ) {
        composable(Routes.Home) { HomeScreen() }
        composable(Routes.Browse) { BrowseHub() }
        composable(Routes.Search) { SearchScreen() }
        composable(Routes.MyList) { MyListScreen() }
        composable(Routes.Franchises) { FranchisesScreen() }
        composable(Routes.Upcoming) { UpcomingScreen() }
        composable(Routes.Surprise) { SurpriseScreen() }
        composable(Routes.Playlists) { PlaylistsScreen() }
        composable(Routes.Playlist, listOf(navArgument("key") { type = NavType.StringType })) { PlaylistScreen(it.arguments!!.getString("key").orEmpty()) }
        composable(Routes.LiveTv) { LiveTvScreen() }
        composable(Routes.Settings) { SettingsScreen() }
        composable(Routes.More) { MoreScreen() }
        composable(Routes.Movie, listOf(navArgument("id") { type = NavType.IntType })) { DetailsScreen(it.arguments!!.getInt("id")) }
        composable(Routes.FilmWeb, listOf(navArgument("id") { type = NavType.IntType })) {
            WebPage("https://www.themoviedb.org/movie/${it.arguments!!.getInt("id")}", Modifier.fillMaxSize())
        }
        composable(Routes.Series,listOf(navArgument("id") { type = NavType.IntType })) { SeriesScreen(it.arguments!!.getInt("id")) }
        composable(
            Routes.Episode,
            listOf(
                navArgument("id") { type = NavType.IntType }, navArgument("season") { type = NavType.IntType }, navArgument("number") { type = NavType.IntType },
                navArgument("free") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { EpisodePlayerScreen(it.arguments!!.getInt("id"), EpisodeRef(it.arguments!!.getInt("season"), it.arguments!!.getInt("number")), it.arguments!!.getBoolean("free")) }
        composable(Routes.Person, listOf(navArgument("id") { type = NavType.IntType })) { PersonScreen(it.arguments!!.getInt("id")) }
        composable(Routes.Collection, listOf(navArgument("id") { type = NavType.IntType })) { CollectionScreen(it.arguments!!.getInt("id")) }
        composable(
            Routes.Watch,
            listOf(
                navArgument("id") { type = NavType.IntType },
                navArgument("trailer") { type = NavType.StringType; defaultValue = "" },
                navArgument("free") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { PlayerScreen(it.arguments!!.getInt("id"), it.arguments!!.getString("trailer"), it.arguments!!.getBoolean("free")) }
        composable(
            Routes.Anime,
            listOf(
                navArgument("anilistId") { type = NavType.IntType },
                navArgument("episode") { type = NavType.IntType },
                navArgument("mal") { type = NavType.IntType; defaultValue = 0 },
            ),
        ) { AnimePlayerScreen(it.arguments!!.getInt("anilistId"), it.arguments!!.getInt("episode"), it.arguments!!.getInt("mal").takeIf { id -> id > 0 }) }
    }
    }
}

// ---------------------------------------------------------------------------------------------
// TV: a slim rail on the left that opens up when you move onto it
// ---------------------------------------------------------------------------------------------

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TvRail(route: String?, requesters: Map<String, FocusRequester>, onFocused: (Boolean) -> Unit, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (expanded) 236.dp else 72.dp, tween(180), label = "railWidth")
    val navigator = nav()
    val profiles by di.library.profiles.collectAsState()
    val active = profiles.firstOrNull { it.id == di.library.activeId.value }
    val selected = requesters[route] ?: requesters.getValue(Routes.Home)

    Column(
        modifier
            .fillMaxHeight()
            .width(width)
            .background(if (expanded) Brush.horizontalGradient(0f to C.Bg, 0.9f to C.Bg.copy(alpha = 0.98f), 1f to Color.Transparent) else Brush.horizontalGradient(listOf(C.Bg, C.Bg)))
            .onFocusChanged { expanded = it.hasFocus; onFocused(it.hasFocus) }
            .focusProperties { enter = { selected } }
            .focusGroup()
            .padding(vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Who's watching
        Focusable(shape = RoundedCornerShape(50), onClick = { di.library.switchProfile() }, modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth().railFocus(), ring = false, focusScale = 1.02f) { focused ->
            Row(
                Modifier.fillMaxWidth().background(if (focused) C.Focus else Color.Transparent).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (active != null) Avatar(active.name, active.color, 32.dp)
                if (expanded && active != null) Column {
                    Text(active.name, color = if (focused) C.Bg else C.Fg, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text("Switch profile", color = if (focused) C.Bg.copy(alpha = 0.7f) else C.Dim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
        }
        // The sections sit in the middle of the rail, the profile above them and Settings below.
        Spacer(Modifier.weight(1f))
        railItems.forEach { RailEntry(it, route == it.route, expanded, requesters.getValue(it.route)) { StartFocus.home = false; onPick(it.route); navigator.topLevel(it.route) } }
        Spacer(Modifier.weight(1f))
        RailEntry(settingsItem, route == settingsItem.route, expanded, requesters.getValue(settingsItem.route)) { StartFocus.home = false; onPick(settingsItem.route); navigator.topLevel(settingsItem.route) }
    }
}

// ---------------------------------------------------------------------------------------------
// TV: the same menu along the top, for those who choose it in Settings
// ---------------------------------------------------------------------------------------------

/** How far down a screen starts under the top bar (its own top padding adds to this). */
private val TOP_BAR_INSET = 46.dp

/** Whether the active profile's menu runs along the top: its own choice, else everyone's. */
@Composable
fun navOnTop(): Boolean {
    val everyone by di.settings.navTop.collectAsState()
    val own by di.settings.profileNav.collectAsState()
    val id by di.library.activeId.collectAsState()
    return own[id] ?: everyone
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TvTopBar(route: String?, requesters: Map<String, FocusRequester>, content: FocusRequester, onFocused: (Boolean) -> Unit, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val navigator = nav()
    val profiles by di.library.profiles.collectAsState()
    val active = profiles.firstOrNull { it.id == di.library.activeId.collectAsState().value }
    val selected = requesters[route] ?: requesters.getValue(Routes.Home)
    // Down has to be spelled out: on Home the screen runs on under the bar, so it isn't "below" it.
    val below = Modifier.focusProperties { down = content }
    fun pick(item: RailItem) {
        StartFocus.home = false
        onPick(item.route)
        navigator.topLevel(item.route)
    }

    Row(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to C.Bg.copy(alpha = 0.92f), 0.7f to C.Bg.copy(alpha = 0.7f), 1f to Color.Transparent))
            .onFocusChanged { onFocused(it.hasFocus) }
            // Left from the first poster of a row would otherwise land on the avatar. Anything else gets in:
            // when a screen goes away Android hands the focus over here, and refusing it left nothing focused.
            .focusProperties { enter = { if (it == FocusDirection.Left || it == FocusDirection.Right) FocusRequester.Cancel else selected } }
            .focusGroup()
            .padding(horizontal = LocalDimens.current.pad - 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Focusable(shape = CircleShape, onClick = { di.library.switchProfile() }, modifier = below.padding(end = 10.dp).railFocus()) {
            if (active != null) Avatar(active.name, active.color, 32.dp)
        }
        railItems.forEach { item -> TopEntry(item, route == item.route, requesters.getValue(item.route), below) { pick(item) } }
        Spacer(Modifier.weight(1f))
        TopEntry(settingsItem, route == settingsItem.route, requesters.getValue(settingsItem.route), below, iconOnly = true) { pick(settingsItem) }
    }
}

@Composable
private fun TopEntry(item: RailItem, selected: Boolean, requester: FocusRequester, below: Modifier, iconOnly: Boolean = false, onClick: () -> Unit) {
    Focusable(onClick = onClick, modifier = below.focusRequester(requester).railFocus(), shape = RoundedCornerShape(50), ring = false, focusScale = 1.05f) { focused ->
        val tint = if (focused) C.Bg else if (selected) C.Fg else C.Muted
        Row(
            Modifier.height(32.dp).background(if (focused) C.Focus else if (selected) C.Container else Color.Transparent).padding(horizontal = if (iconOnly) 9.dp else 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (iconOnly || item.route == Routes.Search) Icon(item.icon, item.label, tint = tint, modifier = Modifier.size(if (iconOnly) 20.dp else 16.dp))
            if (!iconOnly) Text(item.label, color = tint, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}

/** Keeps the rail out of reach while the focus is between screens (see [LiveUi.closing]). */
private fun Modifier.railFocus() = focusProperties { canFocus = !LiveUi.closing }

@Composable
private fun RailEntry(item: RailItem, selected: Boolean, expanded: Boolean, requester: FocusRequester, onClick: () -> Unit) {
    Focusable(onClick = onClick, modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth().focusRequester(requester).railFocus(), shape = RoundedCornerShape(50), ring = false, focusScale = 1.02f) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) C.Focus else if (selected) C.Container else Color.Transparent).padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(item.icon, item.label, tint = if (focused) C.Bg else if (selected) C.Fg else C.Muted, modifier = Modifier.size(22.dp))
            if (expanded) Text(item.label, color = if (focused) C.Bg else if (selected) C.Fg else C.Muted, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Phone: the usual bottom bar
// ---------------------------------------------------------------------------------------------

@Composable
private fun PhoneBar(route: String?) {
    val navigator = nav()
    val items = listOf(
        RailItem(Routes.Home, "Home", Icons.Home),
        RailItem(Routes.Browse, "Browse", Icons.Grid),
        RailItem(Routes.Search, "Search", Icons.Search),
        RailItem(Routes.MyList, "My list", Icons.Bookmark),
        RailItem(Routes.More, "More", Icons.More),
    )
    // Franchises, Upcoming, Surprise and Settings live under "More".
    val current = if (route in setOf(Routes.Franchises, Routes.Upcoming, Routes.Surprise, Routes.Playlists, Routes.Settings)) Routes.More else route
    NavigationBar(containerColor = C.Surface, contentColor = C.Fg) {
        items.forEach { item ->
            NavigationBarItem(
                selected = current == item.route,
                onClick = { navigator.topLevel(item.route) },
                icon = { Icon(item.icon, item.label, modifier = Modifier.size(24.dp)) },
                label = { Text(item.label, style = MaterialTheme.typography.bodySmall) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = C.Bg, selectedTextColor = C.Fg, indicatorColor = C.Accent,
                    unselectedIconColor = C.Muted, unselectedTextColor = C.Muted,
                ),
            )
        }
    }
}
