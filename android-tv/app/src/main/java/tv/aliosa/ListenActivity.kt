package tv.aliosa

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.text.HtmlCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerControlView
import com.google.common.util.concurrent.ListenableFuture
import androidx.media3.ui.R as MediaR

/** El episodio que se escucha: la carátula, de qué va y los controles. */
class ListenActivity : Screen() {

    private var connecting: ListenableFuture<MediaController>? = null
    private var player: MediaController? = null
    private var wanted: Listening? = null // lo que se ha elegido; null, si se viene del aviso de Android
    private var start = false // empieza a sonar en cuanto se pueda

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_listen)
        wanted = Listening.from(intent.getStringExtra("listening"))
        start = savedInstanceState == null && wanted != null
        wanted?.let(::show)
        findViewById<DefaultTimeBar>(MediaR.id.exo_progress).setKeyTimeIncrement(ListenService.FORWARD_MS)
        focus(findViewById(MediaR.id.exo_play_pause))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        wanted = Listening.from(intent.getStringExtra("listening")) ?: return
        start = true
        wanted?.let(::show)
    }

    override fun onStart() {
        super.onStart()
        val future = MediaController.Builder(this, SessionToken(this, ComponentName(this, ListenService::class.java))).buildAsync()
        connecting = future
        future.addListener({
            if (connecting === future && !future.isCancelled) try {
                connected(future.get())
            } catch (_: Exception) {
                message("No se ha podido abrir el pódcast.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun connected(p: MediaController) {
        player = p
        p.addListener(listener)
        findViewById<PlayerControlView>(R.id.controls).player = p
        val current = ListenService.listening(p.currentMediaItem)
        val what = wanted ?: current ?: return finish()
        if (current?.episode?.id != what.episode.id) {
            // Lo último que se guardó: puede haber avanzado desde que se abrió esta pantalla
            val second = Podcasts.started.firstOrNull { it.episode.id == what.episode.id }?.second ?: 0
            p.setMediaItem(ListenService.mediaItem(what), second * 1000L)
            p.prepare()
        } else if (start) {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
        }
        if (start) p.play()
        start = false
        show(what)
        listener.onIsPlayingChanged(p.isPlaying)
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // En el móvil la pantalla se puede apagar; en la tele saltaría el salvapantallas
            if (Phone.on) return
            if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        override fun onPlaybackStateChanged(state: Int) = message(
            when (state) {
                Player.STATE_BUFFERING -> "Cargando…"
                Player.STATE_ENDED -> "Ha terminado."
                Player.STATE_IDLE -> if (player?.playerError != null) FAILED else ""
                else -> ""
            }
        )

        override fun onPlayerError(error: PlaybackException) = message(FAILED)
    }

    private fun message(text: String) {
        findViewById<TextView>(R.id.status).text = text
    }

    private fun show(what: Listening) {
        findViewById<TextView>(R.id.podcast).text = what.podcast.title
        findViewById<TextView>(R.id.title).text = what.episode.title
        findViewById<TextView>(R.id.meta).text = PodcastActivity.facts(what.episode)
        findViewById<TextView>(R.id.overview).text = plain(what.episode.about)
        Images.load(what.podcast.image, findViewById(R.id.image), 600)
    }

    /** Se apunta ya, para que la pantalla de detrás lo encuentre al día. */
    override fun onPause() {
        super.onPause()
        player?.let { p ->
            ListenService.listening(p.currentMediaItem)?.let { Podcasts.remember(it.podcast, it.episode, p.currentPosition, p.duration) }
            if (!Phone.on) p.pause()
        }
    }

    override fun onStop() {
        findViewById<PlayerControlView>(R.id.controls).player = null
        player?.removeListener(listener)
        if (!Phone.on) player?.clearMediaItems() // en la tele no se queda nada sonando ni ocupando memoria
        player = null
        connecting?.let(MediaController::releaseFuture)
        connecting = null
        super.onStop()
    }

    companion object {
        private const val FAILED = "Se ha cortado. Mira la conexión a internet y pulsa ▶ para seguir."

        /** Las descripciones suelen venir como un trozo de página web. */
        fun plain(html: String) = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "")
            .replace(Regex("\\n{3,}"), "\n\n").trim()
    }
}
