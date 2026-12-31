package tv.aliosa

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** El pódcast que suena. En el móvil sigue con la pantalla apagada y se maneja desde el aviso de Android; en la tele se para al salir. */
class ListenService : MediaSessionService() {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private val every = object : Runnable {
        override fun run() {
            remember()
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val http = DefaultHttpDataSource.Factory().setUserAgent(Podcasts.AGENT).setAllowCrossProtocolRedirects(true)
        val player = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(BACK_MS).setSeekForwardIncrementMs(FORWARD_MS).build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                handler.removeCallbacks(every)
                if (isPlaying) handler.postDelayed(every, 10_000) else remember()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) remember()
            }
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, ListenActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(object : MediaSession.Callback {
            // La dirección no viaja con lo que se pide: hay que volver a ponerla
            override fun onAddMediaItems(
                session: MediaSession, controller: MediaSession.ControllerInfo, items: List<MediaItem>
            ): ListenableFuture<List<MediaItem>> =
                Futures.immediateFuture(items.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() })
        }).build()
    }

    override fun onGetSession(controller: MediaSession.ControllerInfo) = session

    private fun remember() {
        val player = session?.player ?: return
        val now = listening(player.currentMediaItem) ?: return
        Podcasts.remember(now.podcast, now.episode, player.currentPosition, player.duration)
    }

    /** Se ha quitado la app de las recientes: si no suena nada, sobra. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (session?.player?.isPlaying != true) stopSelf()
    }

    override fun onDestroy() {
        remember()
        handler.removeCallbacksAndMessages(null)
        playing = false
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        const val BACK_MS = 15_000L
        const val FORWARD_MS = 30_000L

        @Volatile
        var playing = false
            private set

        fun mediaItem(what: Listening): MediaItem = MediaItem.Builder().setMediaId(what.episode.id)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(what.episode.url.toUri()).build())
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(what.episode.title).setArtist(what.podcast.title).setArtworkUri(what.podcast.image?.toUri())
                    .setExtras(Bundle().apply { putString("listening", what.toJson().toString()) }).build()
            ).build()

        fun listening(item: MediaItem?): Listening? = Listening.from(item?.mediaMetadata?.extras?.getString("listening"))
    }
}
