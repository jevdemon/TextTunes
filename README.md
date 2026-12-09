# TextTunes

A text-only, D-pad driven YouTube Music player for keypad Android phones (built for a TCL Flip 2, Android 11).

- No artwork, no thumbnails, no video ensures fast performance. The focus is on the music, not the UI or graphics.
- Audio-only playback in a background service, so music keeps playing with the phone closed.
- No Google account, no API key, no Google Play Services.

## Screens
<table border=0>
<tr><td border=0>
<img src="screenshots/home.png" alt="TextTunes home screen" width="300">
</td><td border=0><img src="screenshots/search.png" alt="TextTunes search screen" width="300"></td><td border=0><img src="screenshots/playlist.png" alt="TextTunes playlist screen" width="300"></td></tr>
</table>

```
TextTunes
  Search songs     -> type, OK -> song list -> OK plays from that song
  Search albums    -> album list -> track list -> OK plays the album from that track
  Search artists   -> artist -> "Songs by ..." + albums & singles
  Saved songs / Saved albums / Saved artists
  Playlists
  Recent searches  (last 10; OK runs it again)
  Now playing / queue
  Stop and exit
```

A "More…" row at the bottom of a list loads the next page.

## Keys

|Key|Action|
|-|-|
|Up / Down|Move|
|OK|Open / play|
|Back|Up one screen (from the home screen: leave the app, music keeps playing)|
|5|Play the highlighted artist, album, playlist or song list (shuffle on: random song first). If that is what's already playing, pause/resume. On menu rows: pause/resume|
|4|Previous (restarts the song if more than 5 seconds in)|
|6|Next|
|0|Now playing / queue|
|1|Save / remove the highlighted song, album or artist (saved items show `*`). Inside a playlist: remove the song from it. On the Playlists screen: press twice to delete a playlist|
|2|Add the highlighted song to a playlist (pick one, or "New playlist…")|
|3|On a song list or the queue: shuffle on/off. The chosen song plays first, the rest in random order; the setting is remembered.|

The number keys only act as controls when you're not typing in the search box.

## Saved items

Saved songs, albums, artists, playlists and recent searches are stored on the phone only
(no account). They survive updates installed with `adb install -r`; uninstalling the app erases them.

## Build

Open the folder in Android Studio and let it sync (it downloads Gradle 9.9.1, AGP 9.1.0,
Android SDK 36 if missing, and the libraries). Then:

```
.\gradlew assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## How it works

|Part|What it does|
|-|-|
|`NewPipeExtractor` v0.27.1|Search, albums, artists and stream URLs from YouTube / YouTube Music (same version NewPipe ships)|
|`HttpDownloader.kt`|HTTP layer for the extractor (Android's built-in HttpURLConnection, modeled on NewPipe's `DownloaderImpl`)|
|`YoutubeHttpDataSource.java`|Copied from NewPipe: adds the request headers and parameters YouTube's audio servers expect|
|`AudioSource.kt`|Picks the original-language M4A audio stream and builds the ExoPlayer source (never a video stream)|
|`PlayerService.kt`|ExoPlayer, the queue, and a text-only notification|
|`MainActivity.kt`|The text screens and key handling|
|`Library.kt`|Saved songs, albums, artists, playlists and recent searches (on-phone JSON storage)|
|`SearchActivity.kt`|The search typing screen (kept separate so list screens have no text box)|

This is an unofficial client. When YouTube changes something, the extractor breaks until NewPipe
releases a fix; update the `NewPipeExtractor` version in `app/build.gradle.kts` to pick it up.

## License

GPL-3.0 (see `LICENSE`). NewPipeExtractor and `YoutubeHttpDataSource.java` are GPL-3.0, so this
app must be too.