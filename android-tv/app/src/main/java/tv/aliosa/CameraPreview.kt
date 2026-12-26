package tv.aliosa

import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView

/**
 * La imagen en directo y sin sonido de una cámara dentro de su tarjeta.
 * Mientras no llega, o si se corta, se ve el icono: nunca una imagen parada que parezca actual.
 */
class CameraPreview(card: View, camera: Camera) {
    private val view = card.findViewById<PlayerView>(R.id.preview)
    private val cover = card.findViewById<View>(R.id.cameraCover)
    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { play() }
    private val stalled = Runnable { again() }

    // Solo con la ruta que ya funcionó, y primero en pequeño: pesa mucho menos en el wifi y en la tele
    private var urls = camera.urls().getOrNull(camera.stream)?.let { listOfNotNull(small(it), it) }.orEmpty()
    private var player: ExoPlayer? = null

    init {
        if (urls.isNotEmpty()) {
            player = ExoPlayer.Builder(card.context).build().also {
                it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                it.addListener(listener())
                view.player = it
            }
            play()
        }
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        view.player = null
        player?.release()
        player = null
    }

    private fun play() {
        val p = player ?: return
        p.setMediaSource(
            RtspMediaSource.Factory().setForceUseRtpTcp(true).setTimeoutMs(8000)
                .createMediaSource(MediaItem.fromUri(urls[0]))
        )
        p.prepare()
        p.play()
    }

    private fun again() {
        cover.visibility = View.VISIBLE
        handler.removeCallbacksAndMessages(null)
        player?.stop()
        player?.clearMediaItems()
        handler.postDelayed(retry, RETRY_MS)
    }

    private fun listener() = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            cover.visibility = View.GONE
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> handler.removeCallbacks(stalled)
                Player.STATE_BUFFERING -> {
                    handler.removeCallbacks(stalled)
                    handler.postDelayed(stalled, STALLED_MS)
                }
                Player.STATE_ENDED -> again()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            when {
                // No se insiste: varias cámaras se bloquean tras unos cuantos intentos
                error.isRefused() -> {
                    cover.visibility = View.VISIBLE
                    handler.removeCallbacksAndMessages(null)
                }
                !error.isUnreachable() && urls.size > 1 -> {
                    urls = urls.drop(1)
                    play()
                }
                else -> again()
            }
        }
    }

    private companion object {
        const val RETRY_MS = 10_000L
        const val STALLED_MS = 12_000L

        /** Las TP-Link dan la misma imagen en pequeño en /stream2. */
        fun small(url: String) = if (url.endsWith("/stream1")) url.removeSuffix("1") + "2" else null
    }
}
