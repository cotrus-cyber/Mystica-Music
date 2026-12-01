package com.custom.mysticamusic

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject

data class AudioTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val folder: String,
    val uri: Uri,
    val artUri: Uri?,
    val durationMs: Long,
    val isRadio: Boolean = false,
    val genre: String = ""
)

data class UserPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String>
)

class FolderFilterStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_music_folders", Context.MODE_PRIVATE)
    fun hasCustomFilter(): Boolean = prefs.getBoolean("enabled", false)
    fun loadAllowed(): Set<String> = prefs.getStringSet("allowed", emptySet()) ?: emptySet()
    fun saveAllowed(folders: Set<String>) {
        prefs.edit().putBoolean("enabled", true).putStringSet("allowed", folders).apply()
    }
    fun resetAll() {
        prefs.edit().putBoolean("enabled", false).remove("allowed").apply()
    }
}

class RatingStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_music_rating", Context.MODE_PRIVATE)
    fun getScore(id: String): Int = prefs.getInt("r_$id", 0)
    fun increment(id: String): Int {
        val next = getScore(id) + 1
        prefs.edit().putInt("r_$id", next).apply()
        return next
    }
    fun loadAllScores(): Map<String, Int> =
        prefs.all.mapNotNull { (k, v) -> if (k.startsWith("r_") && v is Int) k.removePrefix("r_") to v else null }.toMap()
}

class FavStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_music_favs", Context.MODE_PRIVATE)
    fun loadIds(): Set<String> = prefs.getStringSet("ids", emptySet()) ?: emptySet()
    fun toggle(track: AudioTrack): Set<String> {
        val next = loadIds().toMutableSet()
        if (!next.add(track.id)) {
            next.remove(track.id)
            if (track.isRadio) removeSavedRadio(track.id)
        } else if (track.isRadio) {
            saveRadio(track)
        }
        prefs.edit().putStringSet("ids", next).apply()
        return next
    }
    private fun saveRadio(t: AudioTrack) {
        val list = loadSavedRadios().filterNot { it.id == t.id } + t
        writeRadios(list)
    }
    private fun removeSavedRadio(id: String) {
        writeRadios(loadSavedRadios().filterNot { it.id == id })
    }
    private fun writeRadios(list: List<AudioTrack>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("title", it.title); put("artist", it.artist)
                put("uri", it.uri.toString()); put("art", it.artUri?.toString() ?: ""); put("genre", it.genre)
            })
        }
        prefs.edit().putString("saved_radios", arr.toString()).apply()
    }
    fun loadSavedRadios(): List<AudioTrack> {
        val raw = prefs.getString("saved_radios", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val art = o.optString("art", "")
                AudioTrack(
                    id = o.getString("id"), title = o.getString("title"), artist = o.optString("artist", "Radio"),
                    album = "Радио", folder = "Радио", uri = Uri.parse(o.getString("uri")),
                    artUri = if (art.isNotEmpty()) Uri.parse(art) else null, durationMs = 0L,
                    isRadio = true, genre = o.optString("genre", "")
                )
            }
        }.getOrDefault(emptyList())
    }
}

class PlaylistStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_music_playlists", Context.MODE_PRIVATE)
    fun load(): List<UserPlaylist> {
        val raw = prefs.getString("data", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val idsArr = o.getJSONArray("tracks")
                val ids = (0 until idsArr.length()).map { j -> idsArr.getString(j) }
                UserPlaylist(o.getString("id"), o.getString("name"), ids)
            }
        }.getOrDefault(emptyList())
    }
    private fun save(list: List<UserPlaylist>) {
        val arr = JSONArray()
        list.forEach { pl ->
            arr.put(JSONObject().apply {
                put("id", pl.id); put("name", pl.name)
                put("tracks", JSONArray(pl.trackIds))
            })
        }
        prefs.edit().putString("data", arr.toString()).apply()
    }
    fun create(name: String): List<UserPlaylist> {
        val clean = name.trim().ifEmpty { "Мой плейлист" }
        val next = load() + UserPlaylist("pl_${System.currentTimeMillis()}", clean, emptyList())
        save(next); return next
    }
    fun delete(playlistId: String): List<UserPlaylist> {
        val next = load().filterNot { it.id == playlistId }
        save(next); return next
    }
    fun addTrack(playlistId: String, trackId: String): List<UserPlaylist> {
        val next = load().map { pl ->
            if (pl.id == playlistId && trackId !in pl.trackIds) pl.copy(trackIds = pl.trackIds + trackId) else pl
        }
        save(next); return next
    }
    fun removeTrack(playlistId: String, trackId: String): List<UserPlaylist> {
        val next = load().map { pl ->
            if (pl.id == playlistId) pl.copy(trackIds = pl.trackIds.filterNot { it == trackId }) else pl
        }
        save(next); return next
    }
}

fun fmtTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%d:%02d".format(m, s)
}

fun loadAllAudio(ctx: Context): List<AudioTrack> {
    val result = mutableListOf<AudioTrack>()
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val proj = mutableListOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        proj.add(MediaStore.Audio.Media.BUCKET_DISPLAY_NAME)
    }
    val artBase = Uri.parse("content://media/external/audio/albumart")
    ctx.contentResolver.query(collection, proj.toTypedArray(), null, null, "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
        val idC = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val tC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val arC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val alC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val alIdC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
        val durC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val bC = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) c.getColumnIndex(MediaStore.Audio.Media.BUCKET_DISPLAY_NAME) else -1
        while (c.moveToNext()) {
            val dur = c.getLong(durC)
            if (dur < 3000L) continue
            val id = c.getLong(idC)
            val albumId = c.getLong(alIdC)
            val rawArtist = c.getString(arC)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Неизвестный исполнитель"
            result.add(
                AudioTrack(
                    id = "loc_$id",
                    title = c.getString(tC)?.takeIf { it.isNotBlank() } ?: "Без названия",
                    artist = rawArtist,
                    album = c.getString(alC) ?: "",
                    folder = if (bC >= 0) (c.getString(bC) ?: "Музыка") else "Музыка",
                    uri = ContentUris.withAppendedId(collection, id),
                    artUri = if (albumId > 0L) ContentUris.withAppendedId(artBase, albumId) else null,
                    durationMs = dur
                )
            )
        }
    }
    return result
}
