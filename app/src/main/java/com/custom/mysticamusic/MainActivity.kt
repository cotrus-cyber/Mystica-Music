@file:OptIn(ExperimentalMaterial3Api::class)

package com.custom.mysticamusic

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val MusicScheme = lightColorScheme(
    primary = GreenAccent, onPrimary = Color.White, background = Color.White,
    onBackground = Color(0xFF111827), surface = Color.White, onSurface = Color(0xFF111827),
    secondaryContainer = GreenSoft, onSecondaryContainer = GreenDark
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT), SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE))
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = MusicScheme) { MysticaMusicApp() } }
    }
}

@Composable
fun MysticaMusicApp() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val folderStore = remember { FolderFilterStore(ctx) }
    val ratingStore = remember { RatingStore(ctx) }
    val lastPlayedStore = remember { LastPlayedStore(ctx) }
    val favStore = remember { FavStore(ctx) }
    val playlistStore = remember { PlaylistStore(ctx) }
    val engine = remember { PlayerEngine(ctx, ratingStore, lastPlayedStore) }

    val audioPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    var hasPerm by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, audioPerm) == PackageManager.PERMISSION_GRANTED) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        hasPerm = res[audioPerm] == true || ContextCompat.checkSelfPermission(ctx, audioPerm) == PackageManager.PERMISSION_GRANTED
        if (res[Manifest.permission.RECORD_AUDIO] == true || ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            engine.initVisualizerIfPermitted()
        }
    }

    var allTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var hasFolderFilter by remember { mutableStateOf(folderStore.hasCustomFilter()) }
    var allowedFolders by remember { mutableStateOf(folderStore.loadAllowed()) }
    var scores by remember { mutableStateOf(ratingStore.loadAllScores()) }
    var lastPlayedMap by remember { mutableStateOf(lastPlayedStore.loadAll()) }
    var favIds by remember { mutableStateOf(favStore.loadIds()) }
    var savedRadios by remember { mutableStateOf(favStore.loadSavedRadios()) }
    var playlists by remember { mutableStateOf(playlistStore.load()) }

    var tab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var openedFolder by remember { mutableStateOf<String?>(null) }
    var openedPlaylistId by remember { mutableStateOf<String?>(null) }
    var fullPlayerOpen by remember { mutableStateOf(false) }
    var showFolderSettings by remember { mutableStateOf(false) }
    var trackForPlaylist by remember { mutableStateOf<AudioTrack?>(null) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var selectedStyle by remember { mutableStateOf<String?>(null) }
    var radioStations by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var radioLoading by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }

    DisposableEffect(Unit) { onDispose { engine.release() } }
    LaunchedEffect(Unit) { while (true) { engine.tick(); delay(350) } }
    LaunchedEffect(engine.ratingBumpTrigger) {
        if (engine.ratingBumpTrigger > 0) {
            scores = ratingStore.loadAllScores()
            lastPlayedMap = lastPlayedStore.loadAll()
        }
    }
    LaunchedEffect(showSearch) { if (showSearch) runCatching { searchFocus.requestFocus() } }
    LaunchedEffect(hasPerm) {
        if (hasPerm) {
            val loaded = withContext(Dispatchers.IO) { loadAllAudio(ctx) }
            allTracks = loaded
            engine.restoreLastSession(loaded)
        }
        val req = buildList {
            if (!hasPerm) add(audioPerm)
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (req.isNotEmpty()) permLauncher.launch(req.toTypedArray())
        else engine.initVisualizerIfPermitted()
    }

    fun loadStyle(style: String) { selectedStyle = style; radioLoading = true; scope.launch { radioStations = fetchStationsByStyle(style); radioLoading = false } }
    fun playRandomRadio() { radioLoading = true; scope.launch { val st = fetchRandomRadio(selectedStyle); radioLoading = false; if (st != null) engine.playList(listOf(st), 0) } }

    BackHandler(fullPlayerOpen || showSearch || openedFolder != null || openedPlaylistId != null || (tab == 4 && selectedStyle != null)) {
        when {
            fullPlayerOpen -> fullPlayerOpen = false
            showSearch -> { showSearch = false; searchQuery = "" }
            openedFolder != null -> openedFolder = null
            openedPlaylistId != null -> openedPlaylistId = null
            tab == 4 && selectedStyle != null -> { selectedStyle = null; radioStations = emptyList() }
        }
    }

    val filteredTracks = remember(allTracks, hasFolderFilter, allowedFolders) { if (!hasFolderFilter) allTracks else allTracks.filter { it.folder in allowedFolders } }
    val allFolderStats = remember(allTracks) { allTracks.groupBy { it.folder }.mapValues { it.value.size }.toList().sortedByDescending { it.second } }

    val popularTracks = remember(filteredTracks, scores) { filteredTracks.filter { (scores[it.id] ?: 0) > 0 }.sortedByDescending { scores[it.id] ?: 0 } }
    val unheardTracks = remember(filteredTracks, scores, lastPlayedMap) {
        filteredTracks.filter { (scores[it.id] ?: 0) > 0 }.sortedBy { lastPlayedMap[it.id] ?: 0L }
    }
    val neverPlayedTracks = remember(filteredTracks, scores) {
        filteredTracks.filter { (scores[it.id] ?: 0) == 0 }
    }

    fun playSmartMix() {
        val partPop = popularTracks.shuffled().take(10)
        val usedIds = partPop.map { it.id }.toMutableSet()
        val partUnheard = unheardTracks.filter { it.id !in usedIds }.shuffled().take(10).also { list -> usedIds.addAll(list.map { it.id }) }
        val partNew = neverPlayedTracks.filter { it.id !in usedIds }.shuffled().take(10).also { list -> usedIds.addAll(list.map { it.id }) }
        val mix = (partPop + partUnheard + partNew).toMutableList()
        if (mix.size < 30) {
            mix.addAll(filteredTracks.filter { it.id !in usedIds }.shuffled().take(30 - mix.size))
        }
        val finalMix = mix.shuffled()
        if (finalMix.isNotEmpty()) {
            engine.playList(finalMix, 0)
            fullPlayerOpen = true
            Toast.makeText(ctx, "Запущен Микс дня (${finalMix.size} треков)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(ctx, "Нет доступных треков для микса", Toast.LENGTH_SHORT).show()
        }
    }

    val visibleTracks = remember(filteredTracks, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) filteredTracks else filteredTracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }
    }

    if (fullPlayerOpen && engine.currentTrack != null) {
        val cur = engine.currentTrack!!
        FullPlayerScreen(engine, cur.id in favIds, scores[cur.id] ?: 0, { favIds = favStore.toggle(cur); savedRadios = favStore.loadSavedRadios() }, { trackForPlaylist = cur }, { playRandomRadio() }, { fullPlayerOpen = false })
    } else {
        Scaffold(
            topBar = {
                if (showSearch) {
                    TopAppBar(
                        title = {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it; if (tab != 1) { tab = 1; openedFolder = null; openedPlaylistId = null } },
                                placeholder = { Text("Название, артист или альбом...") },
                                singleLine = true,
                                trailingIcon = { if (searchQuery.isNotEmpty()) IconButton({ searchQuery = "" }) { Icon(Icons.Filled.Close, null) } },
                                modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GreenAccent, cursorColor = GreenAccent)
                            )
                        },
                        navigationIcon = { IconButton({ showSearch = false; searchQuery = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White)
                    )
                } else {
                    val barTitle = openedFolder ?: when (openedPlaylistId) {
                        POPULAR_ID -> "Самые популярные"
                        UNHEARD_ID -> "Давно не слышал"
                        NEVER_PLAYED_ID -> "Ни разу не слушал"
                        else -> playlists.firstOrNull { it.id == openedPlaylistId }?.name ?: if (tab == 4 && selectedStyle != null) selectedStyle!! else "Mystica Music"
                    }
                    val hasBack = openedFolder != null || openedPlaylistId != null || (tab == 4 && selectedStyle != null)
                    TopAppBar(
                        title = { Text(barTitle, fontWeight = FontWeight.Bold, fontSize = 20.sp) },
                        navigationIcon = { if (hasBack) IconButton({ when { openedFolder != null -> openedFolder = null; openedPlaylistId != null -> openedPlaylistId = null; else -> { selectedStyle = null; radioStations = emptyList() } } }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                        actions = {
                            if (tab in 0..3) IconButton({ showSearch = true; tab = 1; openedFolder = null; openedPlaylistId = null }) { Icon(Icons.Outlined.Search, null) }
                            IconButton({ showFolderSettings = true }) { Icon(Icons.Outlined.FolderSpecial, null, tint = if (hasFolderFilter) GreenAccent else Color(0xFF374151)) }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White)
                    )
                }
            },
            bottomBar = {
                Column {
                    MiniPlayerBar(engine, engine.currentTrack?.id in favIds, { engine.currentTrack?.let { favIds = favStore.toggle(it); savedRadios = favStore.loadSavedRadios() } }, { fullPlayerOpen = true })
                    HorizontalDivider(thickness = 0.5.dp, color = Color(0xFFE5E7EB))
                    NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                        listOf(Triple(0, "Плейлисты", Icons.Outlined.QueueMusic), Triple(1, "Треки", Icons.Outlined.MusicNote), Triple(2, "Папки", Icons.Outlined.Folder), Triple(3, "Избранное", Icons.Outlined.FavoriteBorder), Triple(4, "Радио", Icons.Outlined.Radio)).forEach { (idx, label, icon) ->
                            NavigationBarItem(selected = tab == idx, onClick = { tab = idx; openedFolder = null; openedPlaylistId = null }, icon = { Icon(icon, null) }, label = { Text(label, fontSize = 10.sp, maxLines = 1) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = GreenDark, selectedTextColor = GreenDark, indicatorColor = GreenSoft))
                        }
                    }
                }
            },
            containerColor = Color.White
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                if (!hasPerm && tab != 4) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Нужен доступ к аудиофайлам", color = Color(0xFF6B7280)); Spacer(Modifier.height(12.dp))
                        Button({ permLauncher.launch(arrayOf(audioPerm)) }, colors = ButtonDefaults.buttonColors(containerColor = GreenAccent)) { Text("Разрешить", color = Color.White) }
                    }
                } else when (tab) {
                    0 -> PlaylistsTabView(playlists, allTracks, popularTracks, unheardTracks, neverPlayedTracks, openedPlaylistId, engine, scores, favIds, { openedPlaylistId = it }, { playSmartMix() }, { showNewPlaylistDialog = true }, { playlists = playlistStore.delete(it) }, { plId, trId -> playlists = playlistStore.removeTrack(plId, trId) }, { favIds = favStore.toggle(it) }, { trackForPlaylist = it })
                    1 -> TrackListView(visibleTracks, engine, scores, favIds, { favIds = favStore.toggle(it) }, { trackForPlaylist = it })
                    2 -> if (openedFolder == null) {
                        val folders = filteredTracks.groupBy { it.folder }.toList().sortedByDescending { it.second.size }
                        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(folders) { (fName, fTracks) ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF9FAFB)).clickable { openedFolder = fName }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(44.dp).background(GreenSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Folder, null, tint = GreenDark) }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) { Text(fName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp); Text("${fTracks.size} треков", fontSize = 12.sp, color = Color(0xFF6B7280)) }
                                    Icon(Icons.Filled.ChevronRight, null, tint = Color(0xFF9CA3AF))
                                }
                            }
                        }
                    } else TrackListView(filteredTracks.filter { it.folder == openedFolder }, engine, scores, favIds, { favIds = favStore.toggle(it) }, { trackForPlaylist = it })
                    3 -> TrackListView(filteredTracks.filter { it.id in favIds } + savedRadios.filter { it.id in favIds }, engine, scores, favIds, { favIds = favStore.toggle(it); savedRadios = favStore.loadSavedRadios() }, { trackForPlaylist = it })
                    4 -> RadioTabView(selectedStyle, radioStations, radioLoading, engine, scores, favIds, { loadStyle(it) }, { playRandomRadio() }, { favIds = favStore.toggle(it); savedRadios = favStore.loadSavedRadios() })
                }
            }
        }
    }

    if (showFolderSettings) FolderFilterDialog(allFolderStats, allowedFolders, hasFolderFilter, { folderStore.saveAllowed(it); allowedFolders = it; hasFolderFilter = true }, { folderStore.resetAll(); hasFolderFilter = false }, { showFolderSettings = false })
    if (showNewPlaylistDialog) {
        var plName by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { showNewPlaylistDialog = false }, containerColor = Color.White, title = { Text("Новый плейлист", fontWeight = FontWeight.SemiBold) }, text = { OutlinedTextField(plName, { plName = it }, placeholder = { Text("Название") }, singleLine = true, colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GreenAccent)) }, confirmButton = { Button({ playlists = playlistStore.create(plName); showNewPlaylistDialog = false }, colors = ButtonDefaults.buttonColors(containerColor = GreenAccent)) { Text("Создать", color = Color.White) } })
    }
    if (trackForPlaylist != null) {
        val target = trackForPlaylist!!
        AlertDialog(onDismissRequest = { trackForPlaylist = null }, containerColor = Color.White, title = { Text("В плейлист", fontWeight = FontWeight.SemiBold) }, text = { if (playlists.isEmpty()) Text("Сначала создай плейлист.", color = Color(0xFF6B7280)) else Column { playlists.forEach { pl -> TextButton({ playlists = playlistStore.addTrack(pl.id, target.id); trackForPlaylist = null }, Modifier.fillMaxWidth()) { Text(pl.name, color = Color(0xFF111827), modifier = Modifier.fillMaxWidth()) } } } }, confirmButton = { TextButton({ trackForPlaylist = null }) { Text("Закрыть", color = GreenDark) } })
    }
}
