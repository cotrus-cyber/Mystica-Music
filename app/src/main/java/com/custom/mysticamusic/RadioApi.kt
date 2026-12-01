package com.custom.mysticamusic

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

val RADIO_STYLES = listOf(
    "Electronic", "Deep House", "Lo-Fi", "Ambient",
    "Chillout", "Jazz", "Rock", "Synthwave",
    "Techno", "Classical", "Hip-Hop", "Indie",
    "Lounge", "Trance", "Drum and Bass", "Blues"
)

private val RADIO_HOSTS = listOf(
    "https://de1.api.radio-browser.info",
    "https://nl1.api.radio-browser.info",
    "https://at1.api.radio-browser.info"
)

suspend fun fetchStationsByStyle(style: String, limit: Int = 60): List<AudioTrack> = withContext(Dispatchers.IO) {
    val encoded = URLEncoder.encode(style.trim().lowercase(), "UTF-8")
    val path = "/json/stations/bytag/$encoded?hidebroken=true&order=votes&reverse=true&limit=$limit"
    queryRadioHosts(path)
}

suspend fun fetchRandomRadio(style: String? = null): AudioTrack? = withContext(Dispatchers.IO) {
    val path = if (!style.isNullOrBlank()) {
        val encoded = URLEncoder.encode(style.trim().lowercase(), "UTF-8")
        "/json/stations/bytag/$encoded?hidebroken=true&order=random&limit=25"
    } else {
        "/json/stations/search?hidebroken=true&order=random&bitrateMin=96&limit=25"
    }
    val list = queryRadioHosts(path)
    list.randomOrNull()
}

private fun queryRadioHosts(path: String): List<AudioTrack> {
    for (host in RADIO_HOSTS) {
        val parsed = runCatching {
            val conn = (URL(host + path).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "MysticaMusic/1.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            parseStationsJson(body)
        }.getOrNull()
        if (!parsed.isNullOrEmpty()) return parsed
    }
    return emptyList()
}

private fun parseStationsJson(raw: String): List<AudioTrack> {
    val arr = JSONArray(raw)
    val out = mutableListOf<AudioTrack>()
    val seenUrls = HashSet<String>()
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        if (o.optInt("lastcheckok", 1) != 1) continue
        val streamUrl = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
        if (streamUrl.isEmpty() || !seenUrls.add(streamUrl)) continue
        val uuid = o.optString("stationuuid").ifBlank { streamUrl.hashCode().toString() }
        val name = o.optString("name").trim().ifBlank { "Online Radio" }
        val tags = o.optString("tags").split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(" · ")
        val bitrate = o.optInt("bitrate", 0)
        val favicon = o.optString("favicon").trim()
        val subtitle = buildString {
            if (tags.isNotEmpty()) append(tags)
            if (bitrate > 0) {
                if (isNotEmpty()) append(" • ")
                append("${bitrate} kbps")
            }
            if (isEmpty()) append("Live Stream")
        }
        out.add(
            AudioTrack(
                id = "rad_$uuid",
                title = name,
                artist = subtitle,
                album = "Онлайн-радио",
                folder = "Радио",
                uri = Uri.parse(streamUrl),
                artUri = if (favicon.startsWith("http")) Uri.parse(favicon) else null,
                durationMs = 0L,
                isRadio = true,
                genre = tags
            )
        )
    }
    return out
}
