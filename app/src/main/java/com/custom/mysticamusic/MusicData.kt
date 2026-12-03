package com.custom.mysticamusic

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AudioTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val folder: String,
    val durationMs: Long,
    val uri: Uri,
    val artUri: Uri? = null,
    val isRadio: Boolean = false
)

data class UserPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String>
)

fun fmtTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}

fun loadAllAudio(ctx: Context): List<AudioTrack> {
    val list = mutableListOf<AudioTrack>()
    val collection = if (Build.VERSION.SDK_INT >= 29) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }
    val proj = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATA
    )
    val sel = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 15000"
    ctx.contentResolver.query(collection, proj, sel, null, "${MediaStore.Audio.Media.TITLE} ASC")?.use { c ->
        val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val albumIdCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
        val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val dataCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
        val artBase = Uri.parse("content://media/external/audio/albumart")

        while (c.moveToNext()) {
            val id = c.getLong(idCol)
            val rawTitle = c.getString(titleCol).orEmpty().trim()
            val rawArtist = c.getString(artistCol).orEmpty().trim()
            val album = c.getString(albumCol).orEmpty().trim().ifBlank { "Без альбома" }
            val albumId = c.getLong(albumIdCol)
            val dur = c.getLong(durCol)
            val path = c.getString(dataCol).orEmpty()
            val folder = File(path).parentFile?.name?.ifBlank { "Music" } ?: "Music"
            val fileName = File(path).nameWithoutExtension
            val title = rawTitle.ifBlank { fileName }.ifBlank { "Трек #$id" }
            val artist = if (rawArtist.isBlank() || rawArtist.equals("<unknown>", true)) "Неизвестный исполнитель" else rawArtist
            val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            val artUri = if (albumId > 0L) ContentUris.withAppendedId(artBase, albumId) else null
            list.add(AudioTrack(id.toString(), title, artist, album, folder, dur, contentUri, artUri, false))
        }
    }
    return list
}

object CoverFetcher {
    private val memCache = ConcurrentHashMap<String, String>()
    private val gate = Semaphore(3)

    private fun cleanQuery(track: AudioTrack): String? {
        var title = track.title
            .replace(Regex("\\.(mp3|flac|m4a|wav|ogg|aac)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\d{1,3}[.\\-_\\s]+"), "")
            .replace(Regex("\\([^)]*(kbps|mp3|official|audio|video|lyric|remix|bass|www|http|\\.[a-z]{2,4})[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[[^]]*]"), "")
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

        val hasArtist = !track.artist.equals("Неизвестный исполнитель", true) &&
            !track.artist.equals("<unknown>", true) &&
            track.artist.isNotBlank()

        val raw = if (hasArtist) "${track.artist} $title" else title
        val cleaned = raw.replace(Regex("\\s+"), " ").trim()
        if (cleaned.length < 3) return null
        if (cleaned.matches(Regex("^(track|audio|rec|record|звук|аудио|дорожка)[\\s_\\-]*\\d+$", RegexOption.IGNORE_CASE))) return null
        return cleaned
    }

    suspend fun resolveCover(ctx: Context, track: AudioTrack): String? {
        if (track.isRadio) return track.artUri?.toString()
        memCache[track.id]?.let { return it.ifEmpty { null } }

        val prefs = ctx.getSharedPreferences("mystica_covers_v1", Context.MODE_PRIVATE)
        if (prefs.contains(track.id)) {
            val saved = prefs.getString(track.id, "").orEmpty()
            memCache[track.id] = saved
            return saved.ifEmpty { null }
        }

        val query = cleanQuery(track)
        if (query == null) {
            memCache[track.id] = ""
            prefs.edit { putString(track.id, "") }
            return null
        }

        return withContext(Dispatchers.IO) {
            gate.withPermit {
                memCache[track.id]?.let { return@withPermit it.ifEmpty { null } }
                val foundUrl = runCatching {
                    val enc = URLEncoder.encode(query, "UTF-8")
                    val url = URL("https://itunes.apple.com/search?term=$enc&media=music&entity=song&limit=1")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        setRequestProperty("User-Agent", "MysticaMusic/1.0")
                    }
                    if (conn.responseCode == 200) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val results = JSONObject(body).optJSONArray("results")
                        if (results != null && results.length() > 0) {
                            results.getJSONObject(0).optString("artworkUrl100")
                                .replace("100x100bb", "600x600bb")
                        } else ""
                    } else ""
                }.getOrDefault("")

                memCache[track.id] = foundUrl
                prefs.edit { putString(track.id, foundUrl) }
                foundUrl.ifEmpty { null }
            }
        }
    }
}

fun exportBackupToJson(ctx: Context): Boolean {
    return runCatching {
        val root = JSONObject()
        root.put("ratings", JSONObject(RatingStore(ctx).loadAllScores()))
        root.put("last_played", JSONObject(LastPlayedStore(ctx).loadAll()))
        root.put("favs", JSONArray(FavStore(ctx).loadIds()))
        val plArr = JSONArray()
        PlaylistStore(ctx).load().forEach { pl ->
            val obj = JSONObject()
            obj.put("id", pl.id)
            obj.put("name", pl.name)
            obj.put("tracks", JSONArray(pl.trackIds))
            plArr.put(obj)
        }
        root.put("playlists", plArr)

        val jsonStr = root.toString(2)
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = ctx.contentResolver
            val cv = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "mystica_backup_${System.currentTimeMillis()}.json")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = resolver.insert(MediaStore.Files.getContentUri("external"), cv)
            uri?.let { resolver.openOutputStream(it)?.use { os -> os.write(jsonStr.toByteArray()) } }
        }
        true
    }.getOrDefault(false)
}

class FolderFilterStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_folders", Context.MODE_PRIVATE)
    fun hasCustomFilter(): Boolean = prefs.getBoolean("custom_enabled", false)
    fun loadAllowed(): Set<String> = prefs.getStringSet("allowed_folders", emptySet()) ?: emptySet()
    fun saveAllowed(folders: Set<String>) = prefs.edit { putBoolean("custom_enabled", true); putStringSet("allowed_folders", folders) }
    fun resetAll() = prefs.edit { putBoolean("custom_enabled", false); remove("allowed_folders") }
}

class RatingStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_ratings", Context.MODE_PRIVATE)
    fun increment(id: String) = prefs.edit { putInt(id, prefs.getInt(id, 0) + 1) }
    fun loadAllScores(): Map<String, Int> = prefs.all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()
}

class LastPlayedStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_last_played", Context.MODE_PRIVATE)
    fun update(id: String) = prefs.edit { putLong(id, System.currentTimeMillis()) }
    fun loadAll(): Map<String, Long> = prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
}

class FavStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_favs", Context.MODE_PRIVATE)
    fun loadIds(): Set<String> = prefs.getStringSet("fav_ids", emptySet()) ?: emptySet()
    fun loadSavedRadios(): List<AudioTrack> {
        val raw = prefs.getString("saved_radios", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val p = line.split("|||")
            if (p.size >= 3) AudioTrack(p[0], p[1], p[2], "Radio", "Radio", 0L, Uri.parse(p.getOrElse(3) { "" }), null, true) else null
        }
    }
    fun toggle(track: AudioTrack): Set<String> {
        val cur = loadIds().toMutableSet()
        val radios = loadSavedRadios().toMutableList()
        if (track.id in cur) {
            cur.remove(track.id)
            if (track.isRadio) radios.removeAll { it.id == track.id }
        } else {
            cur.add(track.id)
            if (track.isRadio && radios.none { it.id == track.id }) radios.add(track)
        }
        val serialized = radios.joinToString("\n") { "${it.id}|||${it.title}|||${it.artist}|||${it.uri}" }
        prefs.edit { putStringSet("fav_ids", cur); putString("saved_radios", serialized) }
        return cur
    }
}

class PlaylistStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mystica_playlists", Context.MODE_PRIVATE)
    fun load(): List<UserPlaylist> {
        val raw = prefs.getString("data", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val p = line.split(":::")
            if (p.size >= 2) UserPlaylist(p[0], p[1], p.getOrElse(2) { "" }.split(",").filter { it.isNotBlank() }) else null
        }
    }
    private fun save(list: List<UserPlaylist>): List<UserPlaylist> {
        val raw = list.joinToString("\n") { "${it.id}:::${it.name}:::${it.trackIds.joinToString(",")}" }
        prefs.edit { putString("data", raw) }
        return list
    }
    fun create(name: String): List<UserPlaylist> {
        val clean = name.trim().ifBlank { "Плейлист" }
        return save(load() + UserPlaylist("pl_${System.currentTimeMillis()}", clean, emptyList()))
    }
    fun delete(id: String): List<UserPlaylist> = save(load().filterNot { it.id == id })
    fun addTrack(plId: String, trackId: String): List<UserPlaylist> = save(load().map {
        if (it.id == plId && trackId !in it.trackIds) it.copy(trackIds = it.trackIds + trackId) else it
    })
    fun removeTrack(plId: String, trackId: String): List<UserPlaylist> = save(load().map {
        if (it.id == plId) it.copy(trackIds = it.trackIds.filterNot { id -> id == trackId }) else it
    })
}
