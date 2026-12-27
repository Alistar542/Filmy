package app.filmy.data

import android.content.Context
import app.filmy.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Keys(val tmdb: String, val omdb: String, val youtube: String)

/** API keys: what the person typed in Settings, falling back to the ones built in from .env. */
private const val PROFILE_NAV = "navTop."

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("filmy.settings", Context.MODE_PRIVATE)

    private fun read() = Keys(
        tmdb = prefs.getString("tmdbKey", null)?.trim().orEmpty().ifEmpty { BuildConfig.TMDB_KEY },
        omdb = prefs.getString("omdbKey", null)?.trim().orEmpty().ifEmpty { BuildConfig.OMDB_KEY },
        youtube = prefs.getString("youtubeKey", null)?.trim().orEmpty().ifEmpty { BuildConfig.YOUTUBE_KEY },
    )

    private val _keys = MutableStateFlow(read())
    val keys: StateFlow<Keys> = _keys

    private val _navTop = MutableStateFlow(prefs.getBoolean("navTop", false))
    /** TV only: the menu runs along the top instead of down the left side. This is everyone's choice. */
    val navTop: StateFlow<Boolean> = _navTop

    private fun readProfileNav(): Map<String, Boolean> = prefs.all.entries
        .filter { it.key.startsWith(PROFILE_NAV) }
        .mapNotNull { e -> (e.value as? Boolean)?.let { e.key.removePrefix(PROFILE_NAV) to it } }
        .toMap()

    private val _profileNav = MutableStateFlow(readProfileNav())
    /** Profiles with a menu position of their own (true = top), which wins over [navTop]. */
    val profileNav: StateFlow<Map<String, Boolean>> = _profileNav

    /** Null drops the profile's own choice, so it follows everyone's again. */
    fun setProfileNav(profileId: String, top: Boolean?) {
        prefs.edit().apply { if (top == null) remove(PROFILE_NAV + profileId) else putBoolean(PROFILE_NAV + profileId, top) }.apply()
        _profileNav.value = readProfileNav()
    }

    fun setNavTop(top: Boolean) {
        prefs.edit().putBoolean("navTop", top).apply()
        _navTop.value = top
    }

    private val _screensaver = MutableStateFlow(prefs.getInt("screensaverMinutes", 5))
    /** TV only: minutes of nothing going on before the screensaver; 0 is off. */
    val screensaverMinutes: StateFlow<Int> = _screensaver

    fun setScreensaverMinutes(minutes: Int) {
        prefs.edit().putInt("screensaverMinutes", minutes).apply()
        _screensaver.value = minutes
    }

    private val _playlistDays = MutableStateFlow(prefs.getInt("playlistDays", 7))
    /** How often playlists remake themselves: 1 daily, 7 weekly, 0 only when asked. */
    val playlistDays: StateFlow<Int> = _playlistDays

    fun setPlaylistDays(days: Int) {
        prefs.edit().putInt("playlistDays", days).apply()
        _playlistDays.value = days
    }

    private fun readServerKey() = prefs.getString("serverKey", "").orEmpty() to prefs.getString("serverKeyFor", "").orEmpty()

    private val _serverKey = MutableStateFlow(readServerKey())
    /** Your server's API key, and the address it may be sent to (see [ServerKey]). */
    val serverKey: StateFlow<Pair<String, String>> = _serverKey

    fun saveServerKey(key: String, server: String) {
        prefs.edit().putString("serverKey", key).putString("serverKeyFor", server).apply()
        _serverKey.value = readServerKey()
    }

    val hasTmdb get() = _keys.value.tmdb.isNotBlank()

    fun save(tmdb: String, omdb: String, youtube: String) {
        prefs.edit()
            .putString("tmdbKey", tmdb.trim())
            .putString("omdbKey", omdb.trim())
            .putString("youtubeKey", youtube.trim())
            .apply()
        _keys.value = read()
    }

    /** True when a key was typed in the app rather than built in. */
    fun isCustom(name: String) = !prefs.getString(name, null).isNullOrBlank()
}
