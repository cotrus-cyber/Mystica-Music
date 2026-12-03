package com.custom.mysticamusic

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

val RADIO_STYLES = listOf(
    "Metal", "Rock", "Pop", "Electronic", "Ambient", "Lo-Fi",
    "Chillout", "Jazz", "Blues", "Classical", "Hip-Hop", "Synthwave",
    "Reggae", "Dub", "80s", "90s", "Techno", "House", "Trance", "Indie"
)

private val API_MIRRORS = listOf(
    "https://de1.api.radio-browser.info",
    "https://nl1.api.radio-browser.info",
    "https://at1.api.radio-browser.info",
    "https://fr1.api.radio-browser.info"
)

suspend fun fetchStationsByStyle(style: String): List<AudioTrack> = withContext(Dispatchers.IO) {
    val encoded = URLEncoder.encode(style.trim().lowercase(), "UTF-8")
    val path = "/json/stations/bytag/$encoded?limit=100&order=random&lastcheckok=1&hidebroken=true"
    parseStationsJson(fetchFromMirrors(path))
}

suspend fun fetchRandomRadio(style: String? = null): AudioTrack? = withContext(Dispatchers.IO) {
    val path = if (style.isNullOrBlank()) {
        "/json/stations/search?limit=35&order=random&lastcheckok=1&hidebroken=true"
    } else {
        val encoded = URLEncoder.encode(style.trim().lowercase(), "UTF-8")
        "/json/stations/bytag/$encoded?limit=50&order=random&lastcheckok=1&hidebroken=true"
    }
    parseStationsJson(fetchFromMirrors(path)).randomOrNull()
}

private fun fetchFromMirrors(path: String): String {
    for (base in API_MIRRORS) {
        val res = runCatching {
            val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "MysticaMusic/1.0")
            }
            if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
        }.getOrNull()
        if (!res.isNullOrBlank() && res.startsWith("[")) return res
    }
    return "[]"
}

private fun parseStationsJson(raw: String): List<AudioTrack> {
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val list = mutableListOf<AudioTrack>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        if (o.optInt("lastcheckok", 1) != 1) continue
        val resolved = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
        val low = resolved.lowercase()
        if (resolved.isBlank() || !low.startsWith("http") || low.endsWith(".m3u") || low.endsWith(".m3u8") || low.endsWith(".pls")) continue
        val uuid = o.optString("stationuuid").ifBlank { resolved.hashCode().toString() }
        val name = o.optString("name").trim().ifBlank { "Radio Station" }
        val country = o.optString("country").trim()
        val tags = o.optString("tags").split(",").take(2).joinToString(", ").trim()
        val sub = listOf(country, tags).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Онлайн-радио" }
        val favicon = o.optString("favicon").trim()
        list.add(
            AudioTrack(
                id = "radio_$uuid",
                title = name,
                artist = sub,
                album = "Radio",
                folder = "Radio",
                durationMs = 0L,
                uri = Uri.parse(resolved),
                artUri = if (favicon.startsWith("http")) Uri.parse(favicon) else null,
                isRadio = true
            )
        )
    }
    return list
}
