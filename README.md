<p align="center"><img src="docs/logo.png" alt="Filmy logo: a cinema ticket next to the word filmy" width="480"></p>

# Filmy for Android (native)

A fully native Android app for Filmy, written in Kotlin with Jetpack Compose. One app, two layouts: **Android TV** (remote control, left
navigation rail, "what's selected" hero) and **phones / tablets** (touch, bottom navigation bar).

**Play** on a film or an episode uses a native HLS player (AndroidX Media3) fed by your own streaming server.

**Before you run it, set `Config.BASE_URL`** in [app/src/main/java/app/filmy/Config.kt](app/src/main/java/app/filmy/Config.kt)
to your server's address. It ships as a placeholder, and nothing will play from a server until you change it.

Web views remain in two places: YouTube's embedded player for trailers and official free copies (**Watch free**),
which YouTube only allows inside a web view, and the TMDB page under **More** on a film page.

## Screenshots

On Android TV:

| | |
| :---: | :---: |
| ![Home](docs/screenshots/home.jpg) | ![Film page](docs/screenshots/details.jpg) |
| **Home** | **Film page** |
| ![Browse](docs/screenshots/browse.jpg) | ![Playlists](docs/screenshots/playlists.jpg) |
| **Browse** | **Playlists** |
| ![Live TV](docs/screenshots/live.jpg) | ![Search](docs/screenshots/search.jpg) |
| **Live TV** | **Search** |

Film artwork and details come from [TMDB](https://www.themoviedb.org). This product uses the TMDB API but is not endorsed or certified by TMDB.

## What's in it

| Screen | Notes |
| --- | --- |
| Who's watching | Profiles with their own watchlist, history and resume points. Add / edit / delete. |
| Home | Hero that follows the selected poster (TV). Continue watching, Picked for you, Watchlist, Because you watched…, Top 10, mood shortcuts, Viral & good, Coming soon, best-of-genre and language rows. |
| Browse | Genre (multi), language, sort, rating, hide-seen filters; endless grid. On TV, Coming soon, Franchises and Surprise me are tabs here. |
| Live TV | TV only. Channels from India (from [iptv-org](https://github.com/iptv-org/iptv)): search by name; groups by favourites, recent, language and category; a live preview; full-screen channel zapping. Channels with listings on [open-epg.com](https://www.open-epg.com) or [iptv-epg.org](https://iptv-epg.org) show what's on now and next. |
| Search | TV: on-screen keyboard (or the TV's own keyboard / voice). Typo-tolerant ("Showing results for…"), finds people too. |
| Details | Backdrop, ratings (+ IMDb / Rotten Tomatoes with an OMDb key), cast & crew, facts, similar films, franchise, trailer, **Watch free** when an official free copy exists. |
| Player | HLS from your server, or your own video sources, or YouTube for trailers and free copies; resume where you stopped; marked seen at 90%. |
| Person, Franchises, Franchise page, Coming soon, Surprise me, My list, Settings | As in the web app. |

Not ported from the web app (they were visual extras): awards, the character map, the actor
constellation, "How are they connected", Watch together, release-day reminders and file sync.

## Playing from your server

**Provider lists fill themselves.** The lists in `Config.kt` start empty. The first time you play something of a
kind (film, series, anime), the app asks your server which providers it has and remembers the answer. You can
instead fill `movieProviders`, `tvProviders` or `animeProviders` yourself, in the order they should be tried;
a filled list always wins. **Try again** on the error screen asks the server again if every remembered one fails, and **Choose server** opens the player with the provider list so you can try one yourself.

- Providers are tried one at a time (6 s to connect, 10 s to read, 12 s in all). One that fails, or whose stream
  won't play, is skipped.
- In the player: **Audio and subtitles**, **Server** and **Quality** open a list on the right. Back closes it.
- Skip intro / Skip outro appears when the server says where they are.
- Profiles, watchlists, history and resume points are copied to the server (`data/Sync.kt`): everything already on
  the device the first time, then each change. It uses `Config.BASE_URL`, or the server your video sources play from.
  Profiles added on the server appear here, but their libraries are not downloaded. Removing a profile here leaves
  the server's copy.
- A film or episode found in your own video sources (below) plays from there first.
- If your server asks for sign-in, enter one of its API keys under Settings (**Server key** on a phone, **Server** on a TV). The key is sent only to the server address in use when you save it, so save it again if that address changes.
- Anime: the player and the API calls are there (`Navigator.playAnime(anilistId, episode, malId)`), but no screen
  calls it yet, because the app's catalogue has no AniList ids.

## TV series

- **Home**: "Series for you" (from what you watch and save, else your languages and genres) and "Top 10 series this week"; Continue watching includes the episode you are on or the next one.
- **Browse → Series** (and **All series** on Home): filter by genre, language, rating and sort.
- **Search** lists matching series above films.
- **Series page**: seasons and episodes, resume, mark watched, watchlist, trailer, cast, similar series. Hold OK on an episode for more.
- **Playback**: like films, your own sources, else your server. A YouTube copy you linked (hold OK on the episode) is under **Watch free copy**.

## Your own video sources

Copy [sources.example.json](sources.example.json) to `sources.json` (kept out of git) and put your server's address in it.
It is packed into the app at build time as the default, and explains each field in its
`_help` lines. Settings → Your video sources loads another JSON file, by web address (easiest on a TV) or imported,
so a new server or a changed API needs no new build; **Remove** goes back to the built-in one.

- `movie` and `episode` are addresses with `{tmdbId}`, and for episodes `{season}` and `{episode}` (`{season2}` / `{episode2}` for 01, 02…).
- `movieServers` / `episodeServers` (or `servers` for both) fill `{server}` and are tried in order. With none, the address is used as it is.
- Each address must answer with a video file or stream, or JSON pointing to one. `stream` says where that link is (default `url`; dots for nesting, such as `data.files.0.link`). Web pages and web players are refused. 404 means "I don't have it".
- Sources are tried in order, before your server. The **Server** button in the player switches between them. If they all fail, the screen says why and offers **Choose server** and **Use built-in server**.
- https is required, except for a server on your home network.
- The web app reads the older form only (`name`, `movie`, `episode`, `{tmdbId}`), not servers or `stream`.
- Use it for your own files or a service you're licensed to use.
- Test server: `npm run movie-server` (to reach it from a TV, set `HOST=0.0.0.0`).

## Using it on a TV

| Remote | Does |
| --- | --- |
| D-pad | Moves the focus (a bright ring and a slight grow show where you are). |
| OK | Opens / presses. **Press and hold OK on a poster** for quick actions (save, seen, details). |
| Back | From a row: goes to the left rail. From the rail: back to Home, then out of the app. In a film page: back. |
| Left (on the first poster) | Opens the rail: profile, Search, Home, Browse, Live TV, My list, Settings. |
| Play/Pause, ⏩ ⏪ | Control the player. In the player: Left/Right skip 10 s, OK pauses, Up/Down show the controls. |

**Live TV:** rest on a channel to preview it and press OK for full screen (hold OK to add a favourite). In full screen,
Up / Down or CH + / - change channel, OK or Left opens the channel list over the picture, holding OK returns to the
last channel, Right marks a favourite and Back returns to the list. Many streams are unofficial and any can be offline.

Free YouTube films can start with an ad. If one needs a click, choose **Skip ad / YouTube controls**
in the player, use the remote on the video, and press Back to return to Filmy's controls.

## API keys

The app reads `../.env` at build time (the same file as the web app):

```
VITE_TMDB_API_KEY=…      # films, posters, search (required)
VITE_YOUTUBE_API_KEY=…   # finds free official full movies (optional)
VITE_OMDB_API_KEY=…      # IMDb / Rotten Tomatoes ratings (optional)
```

They can also be typed in the app under Settings. Keys built in are readable by anyone who has the APK.

## Build

Needs JDK 17 and the Android SDK (platform 35). From this folder:

```
gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
gradlew assembleRelease    # smaller, minified; signed with the debug key so it installs directly
```

Set `Config.BASE_URL` first (see above).

Install on a TV: enable developer options, then
`adb connect <tv-ip>` and `adb install -r app/build/outputs/apk/release/app-release.apk`.
The app id is `app.filmy.tv`.

## Code map

```
app/src/main/java/app/filmy/
  Config  your server's address and the optional provider lists
  player/ The server player: API calls, provider fallback, side sheets, remote media keys
  data/   Tmdb, FreeMovies (YouTube lookup), Library (profiles, watchlist, progress), Discovery
          (recommendations, typo-tolerant search, surprise, franchises), Fuzzy, Settings
  ui/     Theme, Components (focus-aware cards / rows / buttons), Dialogs, Shell (TV rail + phone bar), Nav
  ui/screens/  Home, Browse, Search, Details, Series, Player, Lists (My list, Franchises, Person, Coming soon, Surprise, Settings), Profiles
```

On a TV the layout is scaled to a 960 dp-wide design whatever density the TV reports, so every TV looks the same.
