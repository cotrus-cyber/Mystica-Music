package com.custom.mysticamusic

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.audiofx.Visualizer
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URL
import kotlin.math.hypot

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build())

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val extras = Bundle().apply {
            putInt("audio_session_id", player.audioSessionId)
        }

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openIntent)
            .setSessionExtras(extras)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.run { player.release(); release() }
        mediaSession = null
        super.onDestroy()
    }
}

class PlayerEngine(
    private val ctx: Context,
    private val ratingStore: RatingStore,
    private val lastPlayedStore: LastPlayedStore
) {
    private var controller: MediaController? = null
    private var visualizer: Visualizer? = null
    private var queue: List<AudioTrack> = emptyList()
    private var lastCountedId: String? = null
    private var lastCountedTimestamp: Long = 0L
    private var lastSavedPosMs: Long = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val resumePrefs = ctx.getSharedPreferences("mystica_resume", Context.MODE_PRIVATE)

    var currentTrack by mutableStateOf<AudioTrack?>(null)
    var isPlaying by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var shuffleEnabled by mutableStateOf(false)
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    var ratingBumpTrigger by mutableIntStateOf(0)
    var waveBands by mutableStateOf(List(28) { 0.12f })
    var hasRealAudioData by mutableStateOf(false)

    init {
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        future.addListener({
            val ctrl = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = ctrl
            val sessionId = ctrl.sessionExtras.getInt("audio_session_id", 0)
            if (sessionId > 0) setupVisualizer(sessionId)

            ctrl.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    runCatching { visualizer?.enabled = playing }
                    if (!playing) {
                        saveResumeState()
                        waveBands = List(28) { 0.12f }
                    }
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // Игнорируем техническое обновление обложки, чтобы не сбрасывать счётчик
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
                    val idx = ctrl.currentMediaItemIndex
                    if (idx in queue.indices) {
                        val nextTrack = queue[idx]
                        if (currentTrack?.id != nextTrack.id || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                            lastCountedId = null
                        }
                        currentTrack = nextTrack
                        saveResumeState()
                        pushArtworkToSession(nextTrack, idx)
                    }
                }
                override fun onRepeatModeChanged(mode: Int) { repeatMode = mode }
                override fun onShuffleModeEnabledChanged(enabled: Boolean) { shuffleEnabled = enabled }
            })
        }, MoreExecutors.directExecutor())
    }

    fun initVisualizerIfPermitted() {
        val sessionId = controller?.sessionExtras?.getInt("audio_session_id", 0) ?: 0
        if (sessionId > 0 && visualizer == null) {
            setupVisualizer(sessionId)
        }
    }

    private fun setupVisualizer(audioSessionId: Int) {
        runCatching {
            visualizer?.release()
            val vis = Visualizer(audioSessionId).apply {
                captureSize = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft == null || fft.size < 60) return
                        hasRealAudioData = true
                        val bands = FloatArray(28)
                        for (i in 0 until 28) {
                            val idx = (i + 1) * 2
                            if (idx + 1 < fft.size) {
                                val re = fft[idx].toFloat()
                                val im = fft[idx + 1].toFloat()
                                val mag = hypot(re, im)
                                val boost = 1f + (i / 28f) * 0.8f
                                bands[i] = ((mag * boost) / 48f).coerceIn(0.12f, 1.0f)
                            } else {
                                bands[i] = 0.12f
                            }
                        }
                        waveBands = bands.toList()
                    }
                }, Visualizer.getMaxCaptureRate() / 2, false, true)
                enabled = isPlaying
            }
            visualizer = vis
        }
    }

    private fun saveResumeState() {
        val t = currentTrack ?: return
        if (t.isRadio) return
        resumePrefs.edit()
            .putString("track_id", t.id)
            .putLong("pos_ms", positionMs.coerceAtLeast(0L))
            .apply()
    }

    fun restoreLastSession(allTracks: List<AudioTrack>) {
        if (currentTrack != null || allTracks.isEmpty()) return
        val savedId = resumePrefs.getString("track_id", null) ?: return
        val savedPos = resumePrefs.getLong("pos_ms", 0L)
        val idx = allTracks.indexOfFirst { it.id == savedId }
        if (idx < 0) return

        val ctrl = controller
        if (ctrl == null) {
            currentTrack = allTracks[idx]
            positionMs = savedPos
            durationMs = allTracks[idx].durationMs
            scope.launch {
                kotlinx.coroutines.delay(500)
                preparePausedQueue(allTracks, idx, savedPos)
            }
        } else {
            preparePausedQueue(allTracks, idx, savedPos)
        }
    }

    private fun preparePausedQueue(tracks: List<AudioTrack>, startIndex: Int, startPosMs: Long) {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) return
        queue = tracks
        currentTrack = tracks[startIndex]
        lastCountedId = tracks[startIndex].id
        positionMs = startPosMs
        durationMs = tracks[startIndex].durationMs
        val items = tracks.map { t ->
            val meta = MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setAlbumTitle(t.album)
                .setArtworkUri(t.artUri)
                .build()
            MediaItem.Builder().setMediaId(t.id).setUri(t.uri).setMediaMetadata(meta).build()
        }
        ctrl.setMediaItems(items, startIndex, startPosMs)
        ctrl.prepare()
        pushArtworkToSession(tracks[startIndex], startIndex)
    }

    fun playList(tracks: List<AudioTrack>, startIndex: Int) {
        val ctrl = controller ?: return
        if (tracks.isEmpty()) return
        queue = tracks
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        currentTrack = tracks[safeIdx]
        lastCountedId = null
        val items = tracks.map { t ->
            val meta = MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setAlbumTitle(t.album)
                .setArtworkUri(t.artUri)
                .build()
            MediaItem.Builder().setMediaId(t.id).setUri(t.uri).setMediaMetadata(meta).build()
        }
        ctrl.setMediaItems(items, safeIdx, 0L)
        ctrl.prepare()
        ctrl.play()
        saveResumeState()
        pushArtworkToSession(tracks[safeIdx], safeIdx)
    }

    private fun pushArtworkToSession(track: AudioTrack, index: Int) {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                val localBmp = track.artUri?.let { uri ->
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                }
                val bmp = localBmp ?: run {
                    val urlStr = CoverFetcher.resolveCover(ctx, track)
                    if (!urlStr.isNullOrBlank()) {
                        runCatching {
                            URL(urlStr).openStream().use { BitmapFactory.decodeStream(it) }
                        }.getOrNull()
                    } else null
                }
                bmp?.let {
                    val out = ByteArrayOutputStream()
                    it.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    out.toByteArray()
                }
            }
            if (bytes != null && currentTrack?.id == track.id) {
                val ctrl = controller ?: return@launch
                if (index in 0 until ctrl.mediaItemCount) {
                    val oldItem = ctrl.getMediaItemAt(index)
                    val newMeta = oldItem.mediaMetadata.buildUpon()
                        .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        .build()
                    ctrl.replaceMediaItem(index, oldItem.buildUpon().setMediaMetadata(newMeta).build())
                }
            }
        }
    }

    fun togglePlayPause() {
        controller?.let {
            if (it.isPlaying) {
                it.pause()
                saveResumeState()
            } else {
                it.play()
            }
        }
    }
    fun next() { controller?.seekToNextMediaItem() }
    fun prev() { controller?.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { controller?.seekTo(ms); positionMs = ms; saveResumeState() }
    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun cycleRepeat() {
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    fun tick() {
        val ctrl = controller ?: return
        isPlaying = ctrl.isPlaying
        positionMs = ctrl.currentPosition.coerceAtLeast(0L)
        val d = ctrl.duration
        durationMs = if (d > 0L) d else (currentTrack?.durationMs ?: 0L)
        val cur = currentTrack
        if (cur != null && !cur.isRadio && isPlaying) {
            if (kotlin.math.abs(positionMs - lastSavedPosMs) >= 4_000L) {
                lastSavedPosMs = positionMs
                saveResumeState()
            }
            val now = System.currentTimeMillis()
            // Засчитываем строго 1 раз за прослушивание и не чаще одного раза в 25 секунд
            if (positionMs in 10_000L..25_000L && lastCountedId != cur.id && (now - lastCountedTimestamp) > 25_000L) {
                lastCountedId = cur.id
                lastCountedTimestamp = now
                ratingStore.increment(cur.id)
                lastPlayedStore.update(cur.id)
                ratingBumpTrigger++
            }
        }
    }

    fun release() {
        saveResumeState()
        runCatching { visualizer?.release() }
        visualizer = null
        controller?.release()
        controller = null
    }
}
