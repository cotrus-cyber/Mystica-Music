package com.custom.mysticamusic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.math.sin

val GreenAccent = Color(0xFF10B981)
val GreenDark = Color(0xFF059669)
val GreenSoft = Color(0xFFECFDF5)

suspend fun extractPastelAccentColor(ctx: Context, track: AudioTrack): Color = withContext(Dispatchers.IO) {
    val bmp: Bitmap? = run {
        val local = if (!track.isRadio && track.artUri != null) {
            runCatching {
                ctx.contentResolver.openInputStream(track.artUri)?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        } else null

        local ?: run {
            val urlStr = if (track.isRadio) track.artUri?.toString() else CoverFetcher.resolveCover(ctx, track)
            if (!urlStr.isNullOrBlank()) {
                runCatching {
                    URL(urlStr).openStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            } else null
        }
    }

    if (bmp == null) return@withContext GreenSoft

    val scaled = Bitmap.createScaledBitmap(bmp, 16, 16, true)
    var rSum = 0L
    var gSum = 0L
    var bSum = 0L
    var count = 0

    for (x in 0 until scaled.width) {
        for (y in 0 until scaled.height) {
            val px = scaled.getPixel(x, y)
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val lum = (r + g + b) / 3
            if (lum in 25..235) {
                rSum += r
                gSum += g
                bSum += b
                count++
            }
        }
    }

    if (count == 0) return@withContext GreenSoft
    val rawColor = Color(
        red = (rSum / count) / 255f,
        green = (gSum / count) / 255f,
        blue = (bSum / count) / 255f
    )
    lerp(Color.White, rawColor, 0.24f)
}

@Composable
fun AudioWaveBar(engine: PlayerEngine, modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "waveFallback")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val bands = engine.waveBands
        for (i in 0 until 28) {
            val targetRatio = when {
                !engine.isPlaying -> 0.14f
                engine.hasRealAudioData && i < bands.size -> bands[i]
                else -> {
                    // Плавная органическая волна, если поток без FFT (например, радио)
                    val envelope = sin((i / 27f) * Math.PI).toFloat()
                    val ripple = (sin(phase + i * 0.45f) + 1f) * 0.5f
                    (0.16f + envelope * ripple * 0.78f).coerceIn(0.14f, 1f)
                }
            }
            val animatedHeight by animateFloatAsState(
                targetValue = targetRatio,
                animationSpec = tween(durationMillis = 110, easing = FastOutSlowInEasing),
                label = "bar_$i"
            )
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight(animatedHeight)
                    .clip(CircleShape)
                    .background(
                        if (engine.isPlaying) GreenAccent.copy(alpha = 0.45f + animatedHeight * 0.55f)
                        else GreenDark.copy(alpha = 0.22f)
                    )
            )
        }
    }
}

@Composable
fun TrackArt(track: AudioTrack, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var remoteUrl by remember(track.id) { mutableStateOf<String?>(null) }
    var hasLocalArt by remember(track.id) { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(track.id) {
        if (track.isRadio) {
            hasLocalArt = track.artUri != null
            return@LaunchedEffect
        }
        val localExists = withContext(Dispatchers.IO) {
            if (track.artUri == null) false
            else runCatching {
                ctx.contentResolver.openInputStream(track.artUri)?.use { true } ?: false
            }.getOrDefault(false)
        }
        hasLocalArt = localExists
        if (!localExists) {
            remoteUrl = CoverFetcher.resolveCover(ctx, track)
        }
    }

    val model: Any? = when {
        track.isRadio -> track.artUri
        hasLocalArt == true -> track.artUri
        hasLocalArt == false -> remoteUrl
        else -> null
    }

    Box(modifier = modifier.background(GreenSoft), contentAlignment = Alignment.Center) {
        Icon(if (track.isRadio) Icons.Outlined.Radio else Icons.Outlined.MusicNote, null, tint = GreenDark, modifier = Modifier.size(26.dp))
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
    }
}

@Composable
fun MiniPlayerBar(engine: PlayerEngine, isFav: Boolean, onToggleFav: () -> Unit, onOpenFull: () -> Unit) {
    val track = engine.currentTrack ?: return
    val ctx = LocalContext.current
    var tintTarget by remember(track.id) { mutableStateOf(Color.White) }
    LaunchedEffect(track.id) {
        tintTarget = lerp(Color.White, extractPastelAccentColor(ctx, track), 0.45f)
    }
    val barBg by animateColorAsState(targetValue = tintTarget, animationSpec = tween(700), label = "miniBg")

    Surface(color = barBg, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth().clickable { onOpenFull() }) {
        Column {
            if (!track.isRadio && engine.durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { (engine.positionMs.toFloat() / engine.durationMs.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.5.dp), color = GreenAccent, trackColor = GreenSoft
                )
            } else if (track.isRadio) {
                Box(Modifier.fillMaxWidth().height(2.5.dp).background(GreenAccent))
            }
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TrackArt(track, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (track.isRadio) "LIVE · ${track.artist}" else track.artist, fontSize = 12.sp, color = if (track.isRadio) GreenDark else Color(0xFF6B7280), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onToggleFav) {
                    Icon(if (isFav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, tint = if (isFav) GreenAccent else Color(0xFF6B7280))
                }
                IconButton(onClick = { engine.togglePlayPause() }, modifier = Modifier.size(40.dp).background(GreenAccent, CircleShape)) {
                    Icon(if (engine.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.White)
                }
            }
        }
    }
}

@Composable
fun FullPlayerScreen(
    engine: PlayerEngine, isFav: Boolean, ratingScore: Int,
    onToggleFav: () -> Unit, onAddToPlaylist: () -> Unit, onRandomRadio: () -> Unit, onClose: () -> Unit
) {
    val track = engine.currentTrack ?: return
    val ctx = LocalContext.current
    var seekingPos by remember { mutableLongStateOf(-1L) }
    var targetAmbient by remember(track.id) { mutableStateOf(GreenSoft) }

    LaunchedEffect(track.id) {
        targetAmbient = extractPastelAccentColor(ctx, track)
    }

    val animatedTopColor by animateColorAsState(
        targetValue = targetAmbient,
        animationSpec = tween(durationMillis = 800),
        label = "ambientTop"
    )
    val animatedMidColor by animateColorAsState(
        targetValue = lerp(Color.White, targetAmbient, 0.45f),
        animationSpec = tween(durationMillis = 800),
        label = "ambientMid"
    )

    Surface(color = Color.White, modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(animatedTopColor, animatedMidColor, Color.White)
                    )
                )
        ) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.KeyboardArrowDown, null, modifier = Modifier.size(30.dp)) }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (track.isRadio) "МИРОВОЕ РАДИО" else "СЕЙЧАС ИГРАЕТ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = GreenDark, letterSpacing = 1.sp)
                        if (ratingScore > 0 && !track.isRadio) Text("Прослушиваний: $ratingScore", fontSize = 11.sp, color = Color(0xFF4B5563))
                    }
                    Spacer(Modifier.size(48.dp))
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TrackArt(track = track, modifier = Modifier.fillMaxWidth(0.76f).aspectRatio(1f).clip(RoundedCornerShape(26.dp)))
                    Spacer(Modifier.height(14.dp))
                    AudioWaveBar(engine = engine, modifier = Modifier.fillMaxWidth(0.76f))
                }

                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(track.title, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                            Text(track.artist, fontSize = 14.sp, color = Color(0xFF4B5563), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!track.isRadio) IconButton(onClick = onAddToPlaylist) { Icon(Icons.Outlined.PlaylistAdd, null, tint = Color(0xFF374151)) }
                        IconButton(onClick = onToggleFav) {
                            Icon(if (isFav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, tint = if (isFav) GreenAccent else Color(0xFF374151), modifier = Modifier.size(28.dp))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (track.isRadio) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.75f)).padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).background(GreenAccent, CircleShape))
                                Spacer(Modifier.width(8.dp))
                                Text("ПРЯМОЙ ЭФИР", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = GreenDark)
                            }
                            TextButton(onClick = onRandomRadio) {
                                Icon(Icons.Outlined.Casino, null, tint = GreenDark, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Другая волна", color = GreenDark, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
                        val dur = engine.durationMs.coerceAtLeast(1L)
                        val cur = if (seekingPos >= 0L) seekingPos else engine.positionMs
                        Slider(
                            value = cur.toFloat().coerceIn(0f, dur.toFloat()),
                            onValueChange = { seekingPos = it.toLong() },
                            onValueChangeFinished = { if (seekingPos >= 0L) engine.seekTo(seekingPos); seekingPos = -1L },
                            valueRange = 0f..dur.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = GreenAccent, activeTrackColor = GreenAccent, inactiveTrackColor = Color(0xFFD1FAE5))
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(fmtTime(cur), fontSize = 12.sp, color = Color(0xFF4B5563))
                            Text(fmtTime(dur), fontSize = 12.sp, color = Color(0xFF4B5563))
                        }
                    }
                }

                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { engine.toggleShuffle() }) { Icon(Icons.Filled.Shuffle, null, tint = if (engine.shuffleEnabled) GreenAccent else Color(0xFF9CA3AF)) }
                    IconButton(onClick = { engine.prev() }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.SkipPrevious, null, modifier = Modifier.size(36.dp)) }
                    IconButton(onClick = { engine.togglePlayPause() }, modifier = Modifier.size(72.dp).background(GreenAccent, CircleShape)) {
                        Icon(if (engine.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(38.dp))
                    }
                    IconButton(onClick = { engine.next() }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.SkipNext, null, modifier = Modifier.size(36.dp)) }
                    IconButton(onClick = { engine.cycleRepeat() }) {
                        Icon(if (engine.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, null, tint = if (engine.repeatMode != Player.REPEAT_MODE_OFF) GreenAccent else Color(0xFF9CA3AF))
                    }
                }
            }
        }
    }
}

@Composable
fun FolderFilterDialog(
    allFolders: List<Pair<String, Int>>, allowed: Set<String>, hasFilter: Boolean,
    onSave: (Set<String>) -> Unit, onReset: () -> Unit, onDismiss: () -> Unit
) {
    var selected by remember { mutableStateOf(if (hasFilter) allowed else allFolders.map { it.first }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Color.White,
        title = { Text("Папки с музыкой", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text("Отметь папки, которые должны отображаться в плеере:", fontSize = 13.sp, color = Color(0xFF6B7280))
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(allFolders) { (name, count) ->
                        val checked = name in selected
                        Row(Modifier.fillMaxWidth().clickable { selected = if (checked) selected - name else selected + name }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = checked, onCheckedChange = { selected = if (checked) selected - name else selected + name }, colors = CheckboxDefaults.colors(checkedColor = GreenAccent))
                            Text(name, modifier = Modifier.weight(1f), fontSize = 14.sp)
                            Text("$count", fontSize = 12.sp, color = Color(0xFF6B7280))
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = { onReset(); onDismiss() }) { Text("Показать все", color = Color(0xFF6B7280)) } },
        confirmButton = { Button(onClick = { onSave(selected); onDismiss() }, colors = ButtonDefaults.buttonColors(containerColor = GreenAccent)) { Text("Сохранить", color = Color.White) } }
    )
}
