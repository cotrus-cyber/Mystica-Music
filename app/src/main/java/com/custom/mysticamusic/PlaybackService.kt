package com.custom.mysticamusic

import android.content.ComponentName
import android.content.Context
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}

class PlayerEngine(ctx: Context, private val ratingStore: RatingStore) {
    private var controller: MediaController? = null
    private var queue: List<AudioTrack> = emptyList()
    private var lastCountedId: String? = null

    var currentTrack by mutableStateOf<AudioTrack?>(null)
    var isPlaying by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var shuffleEnabled by mutableStateOf(false)
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    var sleepEndTimeMs by mutableLongStateOf(0L)
    var ratingBumpTrigger by mutableIntStateOf(0)

    init {
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        future.addListener({
            val ctrl = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = ctrl
            ctrl.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val idx = ctrl.currentMediaItemIndex
                    if (idx in queue.indices) {
                        currentTrack = queue[idx]
                        lastCountedId = null
                    }
                }
                override fun onRepeatModeChanged(mode: Int) {
                    repeatMode = mode
                }
                override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                    shuffleEnabled = enabled
                }
            })
        }, MoreExecutors.directExecutor())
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
            MediaItem.Builder()
                .setMediaId(t.id)
                .setUri(t.uri)
                .setMediaMetadata(meta)
                .build()
        }
        ctrl.setMediaItems(items, safeIdx, 0L)
        ctrl.prepare()
        ctrl.play()
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
    }

    fun next() { controller?.seekToNextMediaItem() }
    fun prev() { controller?.seekToPreviousMediaItem() }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms)
        positionMs = ms
    }

    fun toggleShuffle() {
        val ctrl = controller ?: return
        ctrl.shuffleModeEnabled = !ctrl.shuffleModeEnabled
    }

    fun cycleRepeat() {
        val ctrl = controller ?: return
        ctrl.repeatMode = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun setSleepMinutes(minutes: Int) {
        sleepEndTimeMs = if (minutes <= 0) 0L else System.currentTimeMillis() + minutes * 60_000L
    }

    fun tick() {
        val ctrl = controller ?: return
        isPlaying = ctrl.isPlaying
        positionMs = ctrl.currentPosition.coerceAtLeast(0L)
        val d = ctrl.duration
        durationMs = if (d > 0L) d else (currentTrack?.durationMs ?: 0L)

        val cur = currentTrack
        if (cur != null && isPlaying && positionMs >= 15_000L && lastCountedId != cur.id) {
            lastCountedId = cur.id
            ratingStore.increment(cur.id)
            ratingBumpTrigger++
        }
        if (sleepEndTimeMs > 0L && System.currentTimeMillis() >= sleepEndTimeMs) {
            sleepEndTimeMs = 0L
            if (ctrl.isPlaying) ctrl.pause()
        }
    }

    fun release() {
        controller?.release()
        controller = null
    }
}
