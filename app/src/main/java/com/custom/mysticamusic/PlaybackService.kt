package com.custom.mysticamusic

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaButtonReceiver
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import androidx.media3.ui.NotificationCompat as Media3NotificationCompat
import com.google.common.util.concurrent.MoreExecutors

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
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

        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openIntent)
            .build()

        // Кастомный провайдер уведомлений для развёрнутого виджета на экране блокировки
        setMediaNotificationProvider(object : androidx.media3.session.MediaNotification.Provider {
            @OptIn(UnstableApi::class)
            override fun createNotification(
                mediaSession: MediaSession,
                customLayout: ImmutableList<androidx.media3.session.CommandButton>,
                actionFactory: androidx.media3.session.MediaNotification.ActionFactory,
                onNotificationChangedCallback: androidx.media3.session.MediaNotification.Provider.Callback
            ): androidx.media3.session.MediaNotification {
                val builder = Media3NotificationCompat.Builder(this@PlaybackService, mediaSession)
                    .setChannelId("mystica_music_playback")
                
                val notification = builder.build()
                
                // Принудительно делаем уведомление важным, чтобы оно разворачивалось на экране блокировки
                notification.flags = notification.flags or Notification.FLAG_INSISTENT or Notification.FLAG_FOREGROUND_SERVICE
                
                return androidx.media3.session.MediaNotification(123, notification)
            }

            override function handleCustomCommand(
                session: MediaSession,
                action: String,
                extras: android.os.Bundle
            ): Boolean = false
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.run { player.release(); release() }
        mediaSession = null
        super.onDestroy()
    }
}

class PlayerEngine(
    ctx: Context,
    private val ratingStore: RatingStore,
    private val lastPlayedStore: LastPlayedStore
) {
    private var controller: MediaController? = null
    private var queue: List<AudioTrack> = emptyList()
    private var lastCountedId: String? = null

    var currentTrack by androidx.compose.runtime.mutableStateOf<AudioTrack?>(null)
    var isPlaying by androidx.compose.runtime.mutableStateOf(false)
    var positionMs by androidx.compose.runtime.mutableLongStateOf(0L)
    var durationMs by androidx.compose.runtime.mutableLongStateOf(0L)
    var shuffleEnabled by androidx.compose.runtime.mutableStateOf(false)
    var repeatMode by androidx.compose.runtime.mutableIntStateOf(Player.REPEAT_MODE_OFF)
    var ratingBumpTrigger by androidx.compose.runtime.mutableIntStateOf(0)

    init {
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        future.addListener({
            val ctrl = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = ctrl
            ctrl.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val idx = ctrl.currentMediaItemIndex
                    if (idx in queue.indices) { currentTrack = queue[idx]; lastCountedId = null }
                }
                override fun onRepeatModeChanged(mode: Int) { repeatMode = mode }
                override fun onShuffleModeEnabledChanged(enabled: Boolean) { shuffleEnabled = enabled }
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
            MediaItem.Builder().setMediaId(t.id).setUri(t.uri).setMediaMetadata(meta).build()
        }
        ctrl.setMediaItems(items, safeIdx, 0L)
        ctrl.prepare()
        ctrl.play()
    }

    fun togglePlayPause() { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
    fun next() { controller?.seekToNextMediaItem() }
    fun prev() { controller?.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { controller?.seekTo(ms); positionMs = ms }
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
        if (cur != null && !cur.isRadio && isPlaying && positionMs >= 10_000L && lastCountedId != cur.id) {
            lastCountedId = cur.id
            ratingStore.increment(cur.id)
            lastPlayedStore.update(cur.id)
            ratingBumpTrigger++
        }
    }

    fun release() { controller?.release(); controller = null }
}
