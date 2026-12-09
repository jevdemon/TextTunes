package org.evdemon.texttunes

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A saved album or artist: enough to reopen it without searching. */
data class SavedRef(val url: String, val name: String, val artist: String = "")

/** A recent search: the text typed plus which kind of search it was. */
data class RecentSearch(val query: String, val filter: String)

/**
 * Everything the user saves, kept on the phone in one JSON blob in SharedPreferences.
 * No account, no network. Survives app updates installed with `adb install -r`;
 * uninstalling the app erases it.
 */
object Library {

    private const val PREFS = "library"
    private const val KEY = "data"
    private const val MAX_RECENT = 10

    private lateinit var prefs: SharedPreferences

    val songs = mutableListOf<Track>()
    val albums = mutableListOf<SavedRef>()
    val artists = mutableListOf<SavedRef>()
    val playlists = linkedMapOf<String, MutableList<Track>>()   // insertion order kept
    val recent = mutableListOf<RecentSearch>()                   // newest first

    /** Shuffle play order on/off, remembered between uses. */
    var shuffle = false
        private set

    fun saveShuffle(on: Boolean) {
        shuffle = on
        save()
    }

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        load()
    }

    // ---- songs / albums / artists: each call toggles; returns true if now saved

    fun isSongSaved(url: String) = songs.any { it.url == url }
    fun isAlbumSaved(url: String) = albums.any { it.url == url }
    fun isArtistSaved(url: String) = artists.any { it.url == url }

    fun toggleSong(t: Track): Boolean = toggle(songs, t) { it.url == t.url }
    fun toggleAlbum(r: SavedRef): Boolean = toggle(albums, r) { it.url == r.url }
    fun toggleArtist(r: SavedRef): Boolean = toggle(artists, r) { it.url == r.url }

    private fun <T> toggle(list: MutableList<T>, item: T, same: (T) -> Boolean): Boolean {
        val i = list.indexOfFirst(same)
        val nowSaved = if (i >= 0) {
            list.removeAt(i); false
        } else {
            list.add(item); true
        }
        save()
        return nowSaved
    }

    // ---- playlists

    /** Adds [t] to [name], creating the playlist if needed. False if it was already there. */
    fun addToPlaylist(name: String, t: Track): Boolean {
        val pl = playlists.getOrPut(name) { mutableListOf() }
        if (pl.any { it.url == t.url }) return false
        pl.add(t)
        save()
        return true
    }

    fun removeFromPlaylist(name: String, url: String) {
        playlists[name]?.removeAll { it.url == url }
        save()
    }

    fun deletePlaylist(name: String) {
        playlists.remove(name)
        save()
    }

    // ---- recent searches

    fun addRecent(query: String, filter: String) {
        recent.removeAll { it.query.equals(query, ignoreCase = true) && it.filter == filter }
        recent.add(0, RecentSearch(query, filter))
        while (recent.size > MAX_RECENT) recent.removeAt(recent.size - 1)
        save()
    }

    // ---- JSON storage

    private fun trackJson(t: Track) = JSONObject()
        .put("url", t.url).put("title", t.title).put("artist", t.artist).put("dur", t.durationSec)

    private fun trackFrom(o: JSONObject) = Track(
        o.getString("url"), o.optString("title"), o.optString("artist"), o.optLong("dur")
    )

    private fun refJson(r: SavedRef) = JSONObject()
        .put("url", r.url).put("name", r.name).put("artist", r.artist)

    private fun refFrom(o: JSONObject) =
        SavedRef(o.getString("url"), o.optString("name"), o.optString("artist"))

    private fun save() {
        val root = JSONObject()
        root.put("songs", JSONArray().apply { songs.forEach { put(trackJson(it)) } })
        root.put("albums", JSONArray().apply { albums.forEach { put(refJson(it)) } })
        root.put("artists", JSONArray().apply { artists.forEach { put(refJson(it)) } })
        root.put("playlists", JSONArray().apply {
            playlists.forEach { (name, tracks) ->
                put(JSONObject().put("name", name)
                    .put("tracks", JSONArray().apply { tracks.forEach { put(trackJson(it)) } }))
            }
        })
        root.put("shuffle", shuffle)
        root.put("recent", JSONArray().apply {
            recent.forEach { put(JSONObject().put("q", it.query).put("f", it.filter)) }
        })
        prefs.edit().putString(KEY, root.toString()).apply()
    }

    private fun load() {
        val text = prefs.getString(KEY, null) ?: return
        try {
            val root = JSONObject(text)
            root.optJSONArray("songs")?.forEachObject { songs += trackFrom(it) }
            root.optJSONArray("albums")?.forEachObject { albums += refFrom(it) }
            root.optJSONArray("artists")?.forEachObject { artists += refFrom(it) }
            root.optJSONArray("playlists")?.forEachObject { p ->
                val tracks = mutableListOf<Track>()
                p.optJSONArray("tracks")?.forEachObject { tracks += trackFrom(it) }
                playlists[p.getString("name")] = tracks
            }
            shuffle = root.optBoolean("shuffle", false)
            root.optJSONArray("recent")?.forEachObject {
                recent += RecentSearch(it.getString("q"), it.getString("f"))
            }
        } catch (e: Exception) {
            // Corrupt data: start empty rather than crash. Leave the stored text untouched
            // until the next change overwrites it.
        }
    }

    private inline fun JSONArray.forEachObject(action: (JSONObject) -> Unit) {
        for (i in 0 until length()) action(getJSONObject(i))
    }
}
