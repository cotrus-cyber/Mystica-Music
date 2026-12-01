@file:OptIn(ExperimentalMaterial3Api::class)

package com.custom.mysticamusic

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
    primary = GreenAccent, onPrimary = Color.White,
    background = Color.White, onBackground = Color(0xFF111827),
    surface = Color.White, onSurface = Color(0xFF111827),
    secondaryContainer = GreenSoft, onSecondaryContainer = GreenDark
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE)
        )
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
    val favStore = remember { FavStore(ctx) }
    val playlistStore = remember { PlaylistStore(ctx) }
    val engine = remember { PlayerEngine(ctx, ratingStore) }

    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    var hasPerm by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPerm = it }

    var allTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var hasFolderFilter by remember { mutableStateOf(folderStore.hasCustomFilter()) }
    var allowedFolders by remember { mutableStateOf(folderStore.loadAllowed()) }
    var scores by remember { mutableStateOf(ratingStore.loadAllScores()) }
    var favIds by remember { mutableStateOf(favStore.loadIds()) }
    var savedRadios by remember { mutableStateOf(favStore.loadSavedRadios()) }
    var playlists by remember { mutableStateOf(playlistStore.load()) }

    var tab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var sortByRating by remember { mutableStateOf(true) }
    var openedFolder by remember { mutableStateOf<String?>(null) }
    var openedPlaylistId by remember { mutableStateOf<String?>(null) }
    var fullPlayerOpen by remember { mutableStateOf(false) }
    var showFolderSettings by remember { mutableStateOf(false) }
    var trackForPlaylist by remember { mutableStateOf<AudioTrack?>(null) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var selectedStyle by remember { mutableStateOf<String?>(null) }
    var radioStations by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var radioLoading by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { engine.release() } }
    LaunchedEffect(Unit) { while (true) { engine.tick(); delay(350) } }
    LaunchedEffect(engine.ratingBumpTrigger) { if (engine.ratingBumpTrigger > 0) scores = ratingStore.loadAllScores() }
    LaunchedEffect(hasPerm) {
        if (hasPerm) allTracks = withContext(Dispatchers.IO) { loadAllAudio(ctx) }
        else permLauncher.launch(perm)
    }

    fun loadStyle(style: String) {
        selectedStyle = style; radioLoading = true
        scope.launch { radioStations = fetchStationsByStyle(style); radioLoading = false }
    }

    fun playRandomRadio() {
        radioLoading = true
        scope.launch {
            val station = fetchRandomRadio(selectedStyle)
            radioLoading = false
            if (station != null) engine.playList(listOf(station), 0)
        }
    }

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
    val sortedTracks = remember(filteredTracks, scores, sortByRating) { if (!sortByRating) filteredTracks else filteredTracks.sortedByDescending { scores[it.id] ?: 0 } }
    val visibleTracks = remember(sortedTracks, searchQuery) { if (searchQuery.isBlank()) sortedTracks else sortedTracks.filter { it.title.contains(searchQuery, true) || it.artist.contains(searchQuery, true) } }

    if (fullPlayerOpen && engine.currentTrack != null) {
        val cur = engine.currentTrack!!
        FullPlayerScreen(engine, cur.id in favIds, scores[cur.id] ?: 0, { favIds = favStore.toggle(cur); savedRadios = favStore.loadSavedRadios() }, { trackForPlaylist = cur }, { playRandomRadio() }, { fullPlayerOpen = false })
        return
    }

    Scaffold(
        topBar = {
            if (showSearch) {
                TopAppBar(
                    title = { OutlinedTextField(searchQuery, { searchQuery = it }, placeholder = { Text("Поиск...") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GreenAccent, cursorColor = GreenAccent)) },
                    navigationIcon = { IconButton({ showSearch = false; searchQuery = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White)
                )
            } else {
                val barTitle = openedFolder ?: playlists.firstOrNull { it.id == openedPlaylistId }?.name ?: if (tab == 4 && selectedStyle != null) selectedStyle!! else "Mystica Music"
                val hasBack = openedFolder != null || openedPlaylistId != null || (tab == 4 && selectedStyle != null)
                TopAppBar(
                    title = { Text(barTitle, fontWeight = FontWeight.Bold, fontSize = 20.sp) },
                    navigationIcon = { if (hasBack) IconButton({ when { openedFolder != null -> openedFolder = null; openedPlaylistId != null -> openedPlaylistId = null; else -> { selectedStyle = null; radioStations = emptyList() } } }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                    actions = {
                        if (tab == 0 && openedFolder == null) IconButton({ sortByRating = !sortByRating }) { Icon(Icons.Outlined.TrendingUp, null, tint = if (sortByRating) GreenAccent else Color(0xFF6B7280)) }
                        if (tab in 0..3) IconButton({ showSearch = true }) { Icon(Icons.Outlined.Search, null) }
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
                    listOf(Triple(0, "Треки", Icons.Outlined.MusicNote), Triple(1, "Папки", Icons.Outlined.Folder), Triple(2, "Плейлисты", Icons.Outlined.QueueMusic), Triple(3, "Избранное", Icons.Outlined.FavoriteBorder), Triple(4, "Радио", Icons.Outlined.Radio)).forEach { (idx, label, icon) ->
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
                    Button({ permLauncher.launch(perm) }, colors = ButtonDefaults.buttonColors(containerColor = GreenAccent)) { Text("Разрешить", color = Color.White) }
                }
            } else when (tab) {
                0 -> TrackListView(visibleTracks, engine, scores, favIds, { favIds = favStore.toggle(it) }, { trackForPlaylist = it })
                1 -> if (openedFolder == null) {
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
                2 -> {
                    val activePl = playlists.firstOrNull { it.id == openedPlaylistId }
                    if (activePl == null) {
                        LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            item { Button({ showNewPlaylistDialog = true }, colors = ButtonDefaults.buttonColors(containerColor = GreenAccent), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(48.dp)) { Icon(Icons.Filled.Add, null, tint = Color.White); Spacer(Modifier.width(6.dp)); Text("Создать плейлист", color = Color.White, fontWeight = FontWeight.SemiBold) } }
                            items(playlists) { pl ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFF9FAFB)).clickable { openedPlaylistId = pl.id }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(44.dp).background(GreenSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.QueueMusic, null, tint = GreenDark) }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) { Text(pl.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp); Text("${pl.trackIds.size} треков", fontSize = 12.sp, color = Color(0xFF6B7280)) }
                                    IconButton({ playlists = playlistStore.delete(pl.id) }) { Icon(Icons.Outlined.Delete, null, tint = Color(0xFF9CA3AF)) }
                                }
                            }
                        }
                    } else {
                        val map = allTracks.associateBy { it.id }
                        TrackListView(activePl.trackIds.mapNotNull { map[it] }, engine, scores, favIds, { favIds = favStore.toggle(it) }, null) { playlists = playlistStore.removeTrack(activePl.id, it.id) }
                    }
                }
                3 -> TrackListView(filteredTracks.filter { it.id in favIds } + savedRadios.filter { it.id in favIds }, engine, scores, favIds, { favIds = favStore.toggle(it); savedRadios = favStore.loadSavedRadios() }, { trackForPlaylist = it })
                4 -> RadioTabView(selectedStyle, radioStations, radioLoading, engine, scores, favIds, { loadStyle(it) }, { playRandomRadio() }, { favIds = favStore.toggle(it); savedRadios = favStore.loadSavedRadios() })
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
        AlertDialog(onDismissRequest = { trackForPlaylist = null }, containerColor = Color.White, title = { Text("В плейлист", fontWeight = FontWeight.SemiBold) }, text = { if (playlists.isEmpty()) Text("Сначала создай плейлист во вкладке «Плейлисты».", color = Color(0xFF6B7280)) else Column { playlists.forEach { pl -> TextButton({ playlists = playlistStore.addTrack(pl.id, target.id); trackForPlaylist = null }, Modifier.fillMaxWidth()) { Text(pl.name, color = Color(0xFF111827), modifier = Modifier.fillMaxWidth()) } } } }, confirmButton = { TextButton({ trackForPlaylist = null }) { Text("Закрыть", color = GreenDark) } })
    }
}
