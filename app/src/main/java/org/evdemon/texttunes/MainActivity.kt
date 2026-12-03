package org.evdemon.texttunes

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.Executors

/**
 * Text-only, D-pad driven browser: every screen is a list of text rows.
 * Up/Down moves, OK selects, Back goes up one screen.
 * 1 saves/removes the highlighted item, 2 adds the highlighted song to a playlist.
 */
class MainActivity : Activity() {

    /** What a row refers to, so keys 1 and 2 know what to save. */
    private sealed class Ref {
        class Song(val track: Track) : Ref()
        class Album(val ref: SavedRef) : Ref()
        class Artist(val ref: SavedRef) : Ref()
        class Playlist(val name: String) : Ref()
    }

    /** A text row. The label is recomputed on every render so saved markers stay current. */
    private class Row(val label: () -> String, val ref: Ref?, val onSelect: () -> Unit) {
        constructor(text: String, onSelect: () -> Unit) : this({ text }, null, onSelect)
    }

    /** One screen on the navigation stack. */
    private class Screen(val title: String) {
        val rows = mutableListOf<Row>()
        val tracks = mutableListOf<Track>()    // playable items on this screen, in order
        var loadMore: (() -> Unit)? = null      // set when another page exists
        var selection = 0
        var loading = false
        var playlist: String? = null            // set on a playlist's own screen
        var rebuild: ((Screen) -> Unit)? = null // set on screens built from saved data
    }

    private val stack = ArrayDeque<Screen>()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val yt = ServiceList.YouTube

    private lateinit var nowPlaying: TextView
    private lateinit var titleView: TextView
    private lateinit var list: ListView
    private lateinit var keyHint: TextView
    private lateinit var adapter: ArrayAdapter<String>

    private var player: PlayerService? = null

    // Song waiting for a new playlist name from the typing screen
    private var pendingTrack: Track? = null

    // Deleting a playlist needs 1 pressed twice on it within 3 seconds
    private var pendingDelete: String? = null
    private var pendingDeleteAt = 0L

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as PlayerService.LocalBinder).service
            player = svc
            svc.onChange = { refreshNowPlaying(); if (stack.lastOrNull()?.title == QUEUE) showQueue(replace = true) }
            refreshNowPlaying()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            player = null
        }
    }

    // Updates the elapsed time once a second while visible
    private val ticker = object : Runnable {
        override fun run() {
            refreshNowPlaying()
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        nowPlaying = findViewById(R.id.nowPlaying)
        titleView = findViewById(R.id.title)
        list = findViewById(R.id.list)
        keyHint = findViewById(R.id.keyHint)

        adapter = ArrayAdapter(this, R.layout.row, mutableListOf())
        list.adapter = adapter
        list.itemsCanFocus = false
        list.setOnItemClickListener { _, _, position, _ ->
            stack.lastOrNull()?.rows?.getOrNull(position)?.onSelect?.invoke()
        }
        // Keep the bottom hint in step with whatever row is highlighted
        list.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = updateHint()
            override fun onNothingSelected(p: AdapterView<*>?) = updateHint()
        }

        showHome()
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, PlayerService::class.java), connection, Context.BIND_AUTO_CREATE)
        main.post(ticker)
    }

    override fun onStop() {
        main.removeCallbacks(ticker)
        player?.onChange = null
        unbindService(connection)
        player = null
        super.onStop()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- keys

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { player?.togglePause(); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { player?.next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { player?.previous(); return true }
            }
            // No text box on this screen (typing happens in SearchActivity)
            when (event.keyCode) {
                KeyEvent.KEYCODE_5 -> { player?.togglePause(); return true }
                KeyEvent.KEYCODE_6 -> { player?.next(); return true }
                KeyEvent.KEYCODE_4 -> { player?.previous(); return true }
                KeyEvent.KEYCODE_0 -> { showQueue(); return true }
                KeyEvent.KEYCODE_1 -> { onSaveKey(); return true }
                KeyEvent.KEYCODE_2 -> { onPlaylistKey(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Fine for targetSdk 30")
    override fun onBackPressed() {
        if (stack.size > 1) {
            stack.removeLast()
            // Saved-data screens may have changed while we were deeper in
            stack.last().let { it.rebuild?.invoke(it) }
            render()
        } else {
            // Leave the app; playback continues in the service
            moveTaskToBack(true)
        }
    }

    /**
     * The highlighted row. Before the first D-pad press Android reports no selection
     * (the highlight is hidden), so fall back to the row the screen last placed it on.
     */
    private fun selectedRow(): Row? {
        val s = stack.lastOrNull() ?: return null
        val pos = list.selectedItemPosition.takeIf { it >= 0 } ?: s.selection
        return s.rows.getOrNull(pos)
    }

    /** Key 1: save or remove the highlighted item. */
    private fun onSaveKey() {
        val screen = stack.lastOrNull() ?: return
        val row = selectedRow()
        when (val ref = row?.ref) {
            is Ref.Song -> {
                val pl = screen.playlist
                if (pl != null) {
                    Library.removeFromPlaylist(pl, ref.track.url)
                    toast("Removed from $pl")
                } else {
                    toast(if (Library.toggleSong(ref.track)) "Saved song" else "Removed from saved songs")
                }
            }
            is Ref.Album ->
                toast(if (Library.toggleAlbum(ref.ref)) "Saved album" else "Removed from saved albums")
            is Ref.Artist ->
                toast(if (Library.toggleArtist(ref.ref)) "Saved artist" else "Removed from saved artists")
            is Ref.Playlist -> {
                val now = SystemClock.elapsedRealtime()
                if (pendingDelete == ref.name && now - pendingDeleteAt < 3000) {
                    Library.deletePlaylist(ref.name)
                    pendingDelete = null
                    toast("Deleted playlist ${ref.name}")
                } else {
                    pendingDelete = ref.name
                    pendingDeleteAt = now
                    toast("Press 1 again to delete playlist ${ref.name}")
                    return
                }
            }
            null -> { toast("Nothing to save here"); return }
        }
        refresh(screen)
    }

    /** Key 2: add the highlighted song to a playlist. */
    private fun onPlaylistKey() {
        val song = selectedRow()?.ref as? Ref.Song
        if (song == null) {
            toast("Highlight a song first")
            return
        }
        showPlaylistPicker(song.track)
    }

    /** Re-renders [screen] in place, rebuilding it first if it comes from saved data. */
    private fun refresh(screen: Screen) {
        if (stack.lastOrNull() !== screen) return
        list.selectedItemPosition.takeIf { it >= 0 }?.let { screen.selection = it }
        screen.rebuild?.invoke(screen)
        render()
    }

    // ---------------------------------------------------------------- screens

    private fun push(screen: Screen) {
        stack.lastOrNull()?.selection = list.selectedItemPosition.coerceAtLeast(0)
        stack.addLast(screen)
        render()
    }

    private fun popIfTop(title: String) {
        if (stack.size > 1 && stack.last().title == title) {
            stack.removeLast()
            stack.last().let { it.rebuild?.invoke(it) }
            render()
        }
    }

    private fun render() {
        val s = stack.last()
        titleView.text = if (s.loading) "${s.title}  (loading…)" else s.title
        // Home screen: title hidden but its line kept as a blank gap (INVISIBLE keeps the space)
        titleView.visibility = if (stack.size == 1) View.INVISIBLE else View.VISIBLE
        adapter.clear()
        adapter.addAll(s.rows.map { it.label() })
        adapter.notifyDataSetChanged()

        list.requestFocus()
        list.setSelection(s.selection.coerceIn(0, maxOf(0, s.rows.size - 1)))
        updateHint()
    }

    /** Bottom line: says what 1 and 2 will do to the highlighted row right now. */
    private fun updateHint() {
        val screen = stack.lastOrNull()
        val row = selectedRow()
        val one = when (val ref = row?.ref) {
            is Ref.Song -> when {
                screen?.playlist != null -> "1 remove from playlist"
                Library.isSongSaved(ref.track.url) -> "1 remove"
                else -> "1 save"
            }
            is Ref.Album -> if (Library.isAlbumSaved(ref.ref.url)) "1 remove" else "1 save"
            is Ref.Artist -> if (Library.isArtistSaved(ref.ref.url)) "1 remove" else "1 save"
            is Ref.Playlist -> "1 twice: delete"
            null -> null
        }
        val two = if (row?.ref is Ref.Song && screen?.playlist == null) "2 playlist" else null
        keyHint.text = listOfNotNull(one, two, "5 pause", "4/6 skip", "0 queue").joinToString(" · ")
    }

    private fun showHome() {
        val s = Screen("TextTunes")
        s.rows += Row("Search songs") { askSearch("Search songs", YoutubeSearchQueryHandlerFactory.MUSIC_SONGS) }
        s.rows += Row("Search albums") { askSearch("Search albums", YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS) }
        s.rows += Row("Search artists") { askSearch("Search artists", YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS) }
        s.rows += Row({ "Saved songs (${Library.songs.size})" }, null) { showSavedSongs() }
        s.rows += Row({ "Saved albums (${Library.albums.size})" }, null) { showSavedAlbums() }
        s.rows += Row({ "Saved artists (${Library.artists.size})" }, null) { showSavedArtists() }
        s.rows += Row({ "Playlists (${Library.playlists.size})" }, null) { showPlaylists() }
        s.rows += Row("Recent searches") { showRecent() }
        s.rows += Row("Now playing / queue") { showQueue() }
        s.rows += Row("Stop and exit") {
            player?.stopAll()
            finishAndRemoveTask()
        }
        stack.clear()
        push(s)
    }

    // ---- saved data screens (rebuilt from Library whenever shown)

    private fun showSavedSongs() {
        val s = Screen("Saved songs")
        s.rebuild = { sc ->
            sc.rows.clear(); sc.tracks.clear()
            Library.songs.forEach { addTrackRow(sc, it) }
            if (sc.rows.isEmpty()) sc.rows += Row("(none yet: press 1 on a song)") {}
        }
        s.rebuild?.invoke(s)
        push(s)
    }

    private fun showSavedAlbums() {
        val s = Screen("Saved albums")
        s.rebuild = { sc ->
            sc.rows.clear()
            Library.albums.forEach { addAlbumRow(sc, it) }
            if (sc.rows.isEmpty()) sc.rows += Row("(none yet: press 1 on an album)") {}
        }
        s.rebuild?.invoke(s)
        push(s)
    }

    private fun showSavedArtists() {
        val s = Screen("Saved artists")
        s.rebuild = { sc ->
            sc.rows.clear()
            Library.artists.forEach { addArtistRow(sc, it) }
            if (sc.rows.isEmpty()) sc.rows += Row("(none yet: press 1 on an artist)") {}
        }
        s.rebuild?.invoke(s)
        push(s)
    }

    private fun showPlaylists() {
        val s = Screen("Playlists")
        s.rebuild = { sc ->
            sc.rows.clear()
            Library.playlists.keys.toList().forEach { name ->
                sc.rows += Row(
                    { "$name  (${Library.playlists[name]?.size ?: 0} songs)" },
                    Ref.Playlist(name)
                ) { openPlaylist(name) }
            }
            if (sc.rows.isEmpty()) sc.rows += Row("(none yet: press 2 on a song)") {}
        }
        s.rebuild?.invoke(s)
        push(s)
    }

    private fun openPlaylist(name: String) {
        val s = Screen(name)
        s.playlist = name
        s.rebuild = { sc ->
            sc.rows.clear(); sc.tracks.clear()
            Library.playlists[name]?.forEach { addTrackRow(sc, it) }
            if (sc.rows.isEmpty()) sc.rows += Row("(empty: press 2 on a song to add it)") {}
        }
        s.rebuild?.invoke(s)
        push(s)
    }

    private fun showRecent() {
        val s = Screen("Recent searches")
        s.rebuild = { sc ->
            sc.rows.clear()
            Library.recent.toList().forEach { r ->
                sc.rows += Row("${filterLabel(r.filter)}: ${r.query}") { search(r.query, r.filter) }
            }
            if (sc.rows.isEmpty()) sc.rows += Row("(no searches yet)") {}
        }
        s.rebuild?.invoke(s)
        push(s)
    }

    private fun filterLabel(filter: String) = when (filter) {
        YoutubeSearchQueryHandlerFactory.MUSIC_SONGS -> "Songs"
        YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS -> "Albums"
        YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS -> "Artists"
        else -> "Search"
    }

    private fun showPlaylistPicker(track: Track) {
        val s = Screen(PICKER)
        s.rows += Row("New playlist…") {
            pendingTrack = track
            startActivityForResult(
                Intent(this, SearchActivity::class.java)
                    .putExtra(SearchActivity.EXTRA_TITLE, "New playlist name"),
                REQUEST_NEW_PLAYLIST
            )
        }
        Library.playlists.keys.toList().forEach { name ->
            s.rows += Row("$name  (${Library.playlists[name]?.size ?: 0} songs)") {
                val added = Library.addToPlaylist(name, track)
                toast(if (added) "Added to $name" else "Already in $name")
                popIfTop(PICKER)
            }
        }
        push(s)
    }

    // ---- search and browse

    /** Opens the separate typing screen; its result comes back in onActivityResult. */
    private fun askSearch(title: String, filter: String) {
        startActivityForResult(
            Intent(this, SearchActivity::class.java)
                .putExtra(SearchActivity.EXTRA_TITLE, title)
                .putExtra(SearchActivity.EXTRA_FILTER, filter),
            REQUEST_SEARCH
        )
    }

    @Deprecated("Fine for targetSdk 30")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val text = data.getStringExtra(SearchActivity.EXTRA_QUERY) ?: return
        when (requestCode) {
            REQUEST_SEARCH -> {
                val filter = data.getStringExtra(SearchActivity.EXTRA_FILTER) ?: return
                search(text, filter)
            }
            REQUEST_NEW_PLAYLIST -> {
                val track = pendingTrack ?: return
                pendingTrack = null
                val added = Library.addToPlaylist(text, track)
                toast(if (added) "Added to $text" else "Already in $text")
                popIfTop(PICKER)
            }
        }
    }

    private fun search(query: String, filter: String, remember: Boolean = true) {
        if (remember) Library.addRecent(query, filter)
        val screen = Screen("“$query”")
        // fromQuery can throw, so build it on the worker thread inside the loaders
        val handler by lazy { yt.searchQHFactory.fromQuery(query, listOf(filter), "") }
        loadPaged(
            screen,
            first = { SearchInfo.getInfo(yt, handler).let { it.relatedItems to it.nextPage } },
            more = { page -> SearchInfo.getMoreItems(yt, handler, page).let { it.items to it.nextPage } }
        )
    }

    private fun openAlbum(album: SavedRef) {
        val screen = Screen(listOf(album.name, album.artist).filter { it.isNotBlank() }.joinToString(" — "))
        loadPaged(
            screen,
            first = { PlaylistInfo.getInfo(yt, album.url).let { it.relatedItems to it.nextPage } },
            more = { page -> PlaylistInfo.getMoreItems(yt, album.url, page).let { it.items to it.nextPage } }
        )
    }

    private fun openArtist(artist: SavedRef) {
        val screen = Screen(artist.name)
        // Pressing 1 on this first row saves the artist
        screen.rows += Row({ savedMark(Library.isArtistSaved(artist.url)) + "Songs by ${artist.name}" },
            Ref.Artist(artist)
        ) {
            search(artist.name, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS, remember = false)
        }
        // Albums & singles come from the artist's "Releases" tab.
        // `releases` is remembered for this artist only, for its "More…" pages.
        var releases: ListLinkHandler? = null
        loadPaged(
            screen,
            first = {
                val channel = ChannelInfo.getInfo(yt, artist.url)
                val tab = channel.tabs.firstOrNull { ChannelTabs.ALBUMS in it.contentFilters }
                if (tab == null) {
                    emptyList<InfoItem>() to null
                } else {
                    releases = tab
                    ChannelTabInfo.getInfo(yt, tab).let { it.relatedItems to it.nextPage }
                }
            },
            more = { page ->
                ChannelTabInfo.getMoreItems(yt, releases!!, page).let { it.items to it.nextPage }
            }
        )
    }

    /**
     * Pushes [screen], then loads its first page off the main thread. A "More…" row is added
     * whenever the source reports another page.
     */
    private fun loadPaged(
        screen: Screen,
        first: () -> Pair<List<InfoItem>, Page?>,
        more: (Page) -> Pair<List<InfoItem>, Page?>
    ) {
        push(screen)
        fetch(screen, first, more)
    }

    private fun fetch(
        screen: Screen,
        load: () -> Pair<List<InfoItem>, Page?>,
        more: (Page) -> Pair<List<InfoItem>, Page?>
    ) {
        screen.loading = true
        if (stack.lastOrNull() === screen) render()
        io.execute {
            try {
                val (items, nextPage) = load()
                main.post {
                    screen.loading = false
                    // Drop an existing "More…" row before appending
                    if (screen.loadMore != null) {
                        screen.rows.removeAt(screen.rows.size - 1)
                        screen.loadMore = null
                    }
                    val firstNew = screen.rows.size
                    items.forEach { addItem(screen, it) }
                    if (Page.isValid(nextPage)) {
                        val action = { fetch(screen, { more(nextPage!!) }, more) }
                        screen.loadMore = action
                        screen.rows += Row("More…") { action() }
                    }
                    if (screen.rows.isEmpty()) screen.rows += Row("(nothing found)") {}
                    if (stack.lastOrNull() === screen) {
                        screen.selection = if (firstNew > 0) firstNew else 0
                        render()
                    }
                }
            } catch (e: Exception) {
                main.post {
                    screen.loading = false
                    if (stack.lastOrNull() === screen) render()
                    toast("Error: ${e.javaClass.simpleName} ${e.message ?: ""}")
                }
            }
        }
    }

    // ---- rows

    private fun savedMark(saved: Boolean) = if (saved) "* " else ""

    /** Turns one search/browse result into a text row. */
    private fun addItem(screen: Screen, item: InfoItem) {
        when (item) {
            is StreamInfoItem ->
                addTrackRow(screen, Track(item.url, item.name, item.uploaderName ?: "", item.duration))
            is PlaylistInfoItem ->
                addAlbumRow(screen, SavedRef(item.url, item.name, item.uploaderName ?: ""))
            is ChannelInfoItem ->
                addArtistRow(screen, SavedRef(item.url, item.name))
            else -> Unit // comments etc. never shown
        }
    }

    private fun addTrackRow(screen: Screen, t: Track) {
        val pos = screen.tracks.size
        screen.tracks += t
        val dur = if (t.durationSec > 0) "  ${fmt(t.durationSec)}" else ""
        // In a playlist every song is "in" it, so the saved-song marker would only add noise
        val inPlaylist = screen.playlist != null
        screen.rows += Row(
            { (if (inPlaylist) "" else savedMark(Library.isSongSaved(t.url))) + "${t.title}\n   ${t.artist}$dur" },
            Ref.Song(t)
        ) { play(screen.tracks.toList(), pos) }
    }

    private fun addAlbumRow(screen: Screen, a: SavedRef) {
        val by = if (a.artist.isNotBlank()) "\n   ${a.artist}" else ""
        screen.rows += Row({ savedMark(Library.isAlbumSaved(a.url)) + "[Album] ${a.name}$by" }, Ref.Album(a)) {
            openAlbum(a)
        }
    }

    private fun addArtistRow(screen: Screen, a: SavedRef) {
        screen.rows += Row({ savedMark(Library.isArtistSaved(a.url)) + "[Artist] ${a.name}" }, Ref.Artist(a)) {
            openArtist(a)
        }
    }

    private fun play(tracks: List<Track>, start: Int) {
        // Started (not just bound) so playback survives leaving the app
        startService(Intent(this, PlayerService::class.java))
        val svc = player
        if (svc == null) {
            toast("Player not ready, try again")
            return
        }
        svc.playQueue(tracks, start)
    }

    private fun showQueue(replace: Boolean = false) {
        val svc = player
        val screen = Screen(QUEUE)
        if (svc == null || svc.queue.isEmpty()) {
            screen.rows += Row("(nothing queued)") {}
        } else {
            svc.queue.forEachIndexed { i, t ->
                val mark = if (i == svc.index) "> " else "   "
                // Ref lets 1 save and 2 add-to-playlist work from the queue too
                screen.rows += Row({ "$mark${t.title}\n   ${t.artist}" }, Ref.Song(t)) { svc.playIndex(i) }
            }
            screen.selection = svc.index.coerceAtLeast(0)
        }
        if (replace) {
            if (stack.lastOrNull()?.title != QUEUE) return
            val keep = list.selectedItemPosition
            stack.removeLast()
            stack.addLast(screen)
            if (keep >= 0) screen.selection = keep
            render()
        } else {
            if (stack.lastOrNull()?.title == QUEUE) return
            push(screen)
        }
    }

    // ---------------------------------------------------------------- now playing

    private fun refreshNowPlaying() {
        val svc = player
        val t = svc?.current
        nowPlaying.text = when {
            svc == null || t == null -> "Nothing playing"
            svc.status.isNotEmpty() -> "${svc.status}\n${t.title} — ${t.artist}"
            else -> {
                val state = if (svc.player.isPlaying) "▶" else "❚❚"
                val pos = svc.player.currentPosition / 1000
                val len = if (t.durationSec > 0) t.durationSec else svc.player.duration.coerceAtLeast(0) / 1000
                // Time first so a long title can't push it off the two-line header
                "$state ${fmt(pos)} / ${fmt(len)}   (${svc.index + 1}/${svc.queue.size})\n${t.title} — ${t.artist}"
            }
        }
    }

    private fun fmt(sec: Long): String = "%d:%02d".format(sec / 60, sec % 60)

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val QUEUE = "Now playing / queue"
        private const val PICKER = "Add to playlist"
        private const val REQUEST_SEARCH = 1
        private const val REQUEST_NEW_PLAYLIST = 2
    }
}
