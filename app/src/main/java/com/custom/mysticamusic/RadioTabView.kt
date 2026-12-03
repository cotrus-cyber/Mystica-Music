@file:OptIn(ExperimentalLayoutApi::class)

package com.custom.mysticamusic

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

const val POPULAR_ID = "smart_popular"
const val UNHEARD_ID = "smart_unheard"
const val NEVER_PLAYED_ID = "smart_never_played"

fun importBackupFromJsonUri(ctx: Context, uri: Uri): Boolean {
    return runCatching {
        val jsonStr = ctx.contentResolver.openInputStream(uri)?.bufferedReader().use { it?.readText() } ?: return false
        val root = JSONObject(jsonStr)
        val ratings = root.optJSONObject("ratings")
        val lastPlayed = root.optJSONObject("last_played")
        val favs = root.optJSONArray("favs")
        val playlists = root.optJSONArray("playlists")

        val rPrefs = ctx.getSharedPreferences("mystica_ratings", Context.MODE_PRIVATE)
        rPrefs.edit().clear().apply()
        ratings?.keys()?.forEach { k -> rPrefs.edit().putInt(k, ratings.getInt(k)).apply() }

        val lpPrefs = ctx.getSharedPreferences("mystica_last_played", Context.MODE_PRIVATE)
        lpPrefs.edit().clear().apply()
        lastPlayed?.keys()?.forEach { k -> lpPrefs.edit().putLong(k, lastPlayed.getLong(k)).apply() }

        val fPrefs = ctx.getSharedPreferences("mystica_favs", Context.MODE_PRIVATE)
        val favSet = mutableSetOf<String>()
        if (favs != null) {
            for (i in 0 until favs.length()) favSet.add(favs.getString(i))
        }
        fPrefs.edit().putStringSet("fav_ids", favSet).apply()

        if (playlists != null) {
            val plList = mutableListOf<UserPlaylist>()
            for (i in 0 until playlists.length()) {
                val obj = playlists.getJSONObject(i)
                val id = obj.optString("id")
                val name = obj.optString("name")
                val tArr = obj.optJSONArray("tracks")
                val tIds = mutableListOf<String>()
                if (tArr != null) {
                    for (j in 0 until tArr.length()) tIds.add(tArr.getString(j))
                }
                if (id.isNotBlank()) plList.add(UserPlaylist(id, name, tIds))
            }
            val raw = plList.joinToString("\n") { "${it.id}:::${it.name}:::${it.trackIds.joinToString(",")}" }
            ctx.getSharedPreferences("mystica_playlists", Context.MODE_PRIVATE).edit().putString("data", raw).apply()
        }
        true
    }.getOrDefault(false)
}

@Composable
fun PlaylistsTabView(
    playlists: List<UserPlaylist>,
    allTracks: List<AudioTrack>,
    popularTracks: List<AudioTrack>,
    unheardTracks: List<AudioTrack>,
    neverPlayedTracks: List<AudioTrack>,
    openedPlaylistId: String?,
    engine: PlayerEngine,
    scores: Map<String, Int>,
    favIds: Set<String>,
    onOpenPlaylist: (String) -> Unit,
    onPlaySmartMix: () -> Unit,
    onCreateClick: () -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onRemoveTrack: (String, String) -> Unit,
    onToggleFav: (AudioTrack) -> Unit,
    onAddToPlaylist: (AudioTrack) -> Unit
) {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val success = importBackupFromJsonUri(ctx, uri)
            Toast.makeText(ctx, if (success) "Бэкап восстановлен! Перезапусти плеер." else "Ошибка чтения файла", Toast.LENGTH_LONG).show()
        }
    }

    val activePl = playlists.firstOrNull { it.id == openedPlaylistId }
    if (openedPlaylistId == POPULAR_ID) {
        TrackListView(popularTracks, engine, scores, favIds, onToggleFav, onAddToPlaylist)
    } else if (openedPlaylistId == UNHEARD_ID) {
        TrackListView(unheardTracks, engine, scores, favIds, onToggleFav, onAddToPlaylist)
    } else if (openedPlaylistId == NEVER_PLAYED_ID) {
        TrackListView(neverPlayedTracks, engine, scores, favIds, onToggleFav, onAddToPlaylist)
    } else if (activePl == null) {
        LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Button(
                    onClick = onPlaySmartMix,
                    colors = ButtonDefaults.buttonColors(containerColor = GreenAccent),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("Микс дня (30 треков)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(GreenSoft).clickable { onOpenPlaylist(POPULAR_ID) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(44.dp).background(GreenAccent, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.EmojiEvents, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Самые популярные", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = GreenDark)
                        Text("${popularTracks.size} треков · без лимита", fontSize = 12.sp, color = GreenDark.copy(alpha = 0.8f))
                    }
                    Icon(Icons.Filled.ChevronRight, null, tint = GreenDark)
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF0FDF4)).clickable { onOpenPlaylist(UNHEARD_ID) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(44.dp).background(Color(0xFF10B981), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.History, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Давно не слышал", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = GreenDark)
                        Text("${unheardTracks.size} треков · редкие прослушивания", fontSize = 12.sp, color = GreenDark.copy(alpha = 0.8f))
                    }
                    Icon(Icons.Filled.ChevronRight, null, tint = GreenDark)
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF0FDF4)).clickable { onOpenPlaylist(NEVER_PLAYED_ID) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(44.dp).background(Color(0xFF059669), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.NewReleases, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Ни разу не слушал", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = GreenDark)
                        Text("${neverPlayedTracks.size} треков · ждут первого запуска", fontSize = 12.sp, color = GreenDark.copy(alpha = 0.8f))
                    }
                    Icon(Icons.Filled.ChevronRight, null, tint = GreenDark)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onCreateClick, colors = ButtonDefaults.buttonColors(containerColor = GreenSoft), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(46.dp)) {
                        Icon(Icons.Filled.Add, null, tint = GreenDark); Spacer(Modifier.width(6.dp))
                        Text("Создать плейлист", color = GreenDark, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = {
                            val ok = exportBackupToJson(ctx)
                            Toast.makeText(ctx, if (ok) "Бэкап сохранён в Downloads" else "Ошибка сохранения", Toast.LENGTH_SHORT).show()
                        }, colors = ButtonDefaults.buttonColors(containerColor = GreenSoft), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(46.dp)) {
                            Icon(Icons.Outlined.Download, null, tint = GreenDark, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Экспорт", color = GreenDark, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        Button(onClick = {
                            launcher.launch("application/json")
                        }, colors = ButtonDefaults.buttonColors(containerColor = GreenSoft), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(46.dp)) {
                            Icon(Icons.Outlined.Upload, null, tint = GreenDark, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Импорт", color = GreenDark, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
            items(playlists) { pl ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF9FAFB)).clickable { onOpenPlaylist(pl.id) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(44.dp).background(GreenSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.QueueMusic, null, tint = GreenDark)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(pl.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("${pl.trackIds.size} треков", fontSize = 12.sp, color = Color(0xFF6B7280))
                    }
                    IconButton(onClick = { onDeletePlaylist(pl.id) }) { Icon(Icons.Outlined.Delete, null, tint = Color(0xFF9CA3AF)) }
                }
            }
        }
    } else {
        val map = allTracks.associateBy { it.id }
        TrackListView(activePl.trackIds.mapNotNull { map[it] }, engine, scores, favIds, onToggleFav, onAddToPlaylist) {
            onRemoveTrack(activePl.id, it.id)
        }
    }
}

@Composable
fun RadioTabView(
    selectedStyle: String?, radioStations: List<AudioTrack>, radioLoading: Boolean,
    engine: PlayerEngine, scores: Map<String, Int>, favIds: Set<String>,
    onSelectStyle: (String) -> Unit, onRandomRadio: () -> Unit, onToggleFav: (AudioTrack) -> Unit
) {
    var customTag by remember { mutableStateOf("") }
    if (selectedStyle == null) {
        LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Button(onClick = onRandomRadio, colors = ButtonDefaults.buttonColors(containerColor = GreenAccent), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Outlined.Casino, null, tint = Color.White); Spacer(Modifier.width(8.dp))
                    Text("Случайное радио мира", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(customTag, { customTag = it }, placeholder = { Text("Свой стиль (dub, metal, 80s...)") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GreenAccent))
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = { if (customTag.isNotBlank()) onSelectStyle(customTag.trim()) }, modifier = Modifier.size(50.dp).background(GreenSoft, RoundedCornerShape(12.dp))) { Icon(Icons.Filled.Search, null, tint = GreenDark) }
                }
            }
            item {
                Text("Выбор стиля", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color(0xFF374151))
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RADIO_STYLES.forEach { st ->
                        Surface(onClick = { onSelectStyle(st) }, shape = RoundedCornerShape(12.dp), color = GreenSoft) {
                            Text(st, color = GreenDark, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        }
                    }
                }
            }
        }
    } else if (radioLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = GreenAccent) }
    } else if (radioStations.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("Станции по стилю «$selectedStyle» не найдены", color = Color(0xFF6B7280), fontSize = 15.sp)
            Spacer(Modifier.height(12.dp))
            Button(onClick = { onSelectStyle(selectedStyle) }, colors = ButtonDefaults.buttonColors(containerColor = GreenAccent)) {
                Text("Попробовать снова", color = Color.White)
            }
        }
    } else {
        TrackListView(radioStations, engine, scores, favIds, onToggleFav, null, headerContent = {
            Button(onClick = onRandomRadio, colors = ButtonDefaults.buttonColors(containerColor = GreenSoft), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.Outlined.Casino, null, tint = GreenDark); Spacer(Modifier.width(6.dp))
                Text("Случайная волна: $selectedStyle", color = GreenDark, fontWeight = FontWeight.SemiBold)
            }
        })
    }
}

@Composable
fun TrackListView(
    tracks: List<AudioTrack>, engine: PlayerEngine, scores: Map<String, Int>, favIds: Set<String>,
    onToggleFav: (AudioTrack) -> Unit, onAddToPlaylist: ((AudioTrack) -> Unit)?,
    headerContent: (@Composable () -> Unit)? = null, onRemoveFromPlaylist: ((AudioTrack) -> Unit)? = null
) {
    if (tracks.isEmpty()) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Список пуст", color = Color(0xFF9CA3AF), fontSize = 15.sp) }; return }
    LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
        if (headerContent != null) item { headerContent() }
        itemsIndexed(tracks, key = { idx, t -> "${t.id}_$idx" }) { index, track ->
            val isCurrent = engine.currentTrack?.id == track.id
            val score = scores[track.id] ?: 0
            Row(
                Modifier.fillMaxWidth().background(if (isCurrent) GreenSoft.copy(alpha = 0.65f) else Color.Transparent).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.weight(1f).clickable {
                        if (track.isRadio) engine.playList(listOf(track), 0)
                        else engine.playList(tracks, index)
                    }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrackArt(track, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(track.title, fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium, color = if (isCurrent) GreenDark else Color(0xFF111827), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (score > 0 && !track.isRadio) Text("★ $score · ", fontSize = 12.sp, color = GreenDark, fontWeight = FontWeight.SemiBold)
                            Text(if (track.isRadio) track.artist else "${track.artist} · ${fmtTime(track.durationMs)}", fontSize = 12.sp, color = Color(0xFF6B7280), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Box(Modifier.size(38.dp).clip(CircleShape).clickable { onToggleFav(track) }, contentAlignment = Alignment.Center) {
                    Icon(if (track.id in favIds) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, tint = if (track.id in favIds) GreenAccent else Color(0xFF9CA3AF), modifier = Modifier.size(20.dp))
                }
                if (onAddToPlaylist != null && !track.isRadio) {
                    Box(Modifier.size(38.dp).clip(CircleShape).clickable { onAddToPlaylist(track) }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.PlaylistAdd, null, tint = Color(0xFF374151), modifier = Modifier.size(22.dp))
                    }
                }
                if (onRemoveFromPlaylist != null) {
                    Box(Modifier.size(38.dp).clip(CircleShape).clickable { onRemoveFromPlaylist(track) }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.RemoveCircleOutline, null, tint = Color(0xFFEF4444), modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
