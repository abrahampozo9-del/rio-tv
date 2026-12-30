package tv.aliosa

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** El reproductor de una película o un episodio, que puede ir cargando antes de que se vea. */
class MoviePlayer(hidden: Boolean) {
    val dataSource: DefaultHttpDataSource.Factory = DefaultHttpDataSource.Factory()
        .setUserAgent("AliosaTV/1.0").setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15_000)
    var started = false
    var sessionId = ""
        private set
    private var opened: Pair<String, Long>? = null // qué hay cargado y desde qué minuto
    private var openedAt = 0L
    val voices = Voices()
    private val renderers = HdrRenderersFactory(App.ctx, voices).also { it.hidden = hidden }
    private val cushion = Cushion().also { if (hidden) it.limit = HIDDEN_BYTES }
    val player: ExoPlayer = ExoPlayer.Builder(App.ctx, renderers)
        .setMediaSourceFactory(LiveSources(DefaultDataSource.Factory(App.ctx, dataSource)).also { it.setLoadErrorHandlingPolicy(Patient { started }) })
        .setLoadControl(cushion)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .build()
        .also { Subtitles.turnOff(it) }

    fun open(movie: Item, url: String, session: String) {
        sessionId = session
        opened = movie.id to movie.positionTicks
        openedAt = SystemClock.elapsedRealtime()
        // Si la envía tal cual, un silencio largo es un corte; convertirla sí puede tardar en empezar
        dataSource.setReadTimeoutMs(if (Movies.isDirect(url)) 15_000 else 90_000)
        dataSource.setDefaultRequestProperties(
            if (url.startsWith(Prefs.server)) mapOf("Authorization" to Jellyfin.authHeader()) else emptyMap()
        )
        player.setMediaItem(MediaItem.fromUri(url), movie.positionTicks / 10_000)
        player.prepare()
    }

    fun has(movie: Item) = opened == movie.id to movie.positionTicks && player.playerError == null &&
        SystemClock.elapsedRealtime() - openedAt < 20 * 60_000

    /** Pasa a verse: ya puede usar el vídeo de la tele y toda la memoria. */
    fun show() {
        renderers.hidden = false
        cushion.limit = Int.MAX_VALUE
    }

    private companion object {
        const val HIDDEN_BYTES = 24 * 1024 * 1024
    }
}

/**
 * Mientras se mira una carátula o se lee la ficha, esa película (o el episodio que toca) se va cargando desde el minuto en que se dejó.
 * Solo una a la vez, y solo las que el PC manda sin convertir. Se usa desde el hilo principal.
 */
object Ready {
    private const val SETTLE_MS = 200L // al pasar deprisa por las carátulas no se carga ninguna
    private val main = Handler(Looper.getMainLooper())
    private val drop = Runnable { release() }
    private var movie: MoviePlayer? = null
    private var job: Job? = null
    private var screens = 0

    fun soon(item: Item) {
        job?.cancel()
        if (screens == 0) return // ya se ha salido: nadie la soltaría
        if (item.type !in listOf("Movie", "Episode", "Series") || movie?.has(item) == true) return
        val first = job == null
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                if (!first) delay(SETTLE_MS) // la primera, nada más entrar
                // De una serie, el episodio por el que se va
                val next = if (item.type == "Series") upNext(Movies.episodes(item.id)) ?: return@launch else item
                if (movie?.has(next) == true) return@launch
                val (url, session) = Movies.playbackUrl(next)
                if (!Movies.isDirect(url)) return@launch // cargarla haría trabajar al PC para nada
                (movie ?: MoviePlayer(hidden = true).also { movie = it }).open(next, url, session)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // El PC puede estar apagado: al darle a Reproducir ya se dirá
            }
        }
    }

    /** Por dónde se iba: el episodio empezado o el primero sin ver. */
    fun upNext(episodes: List<Item>): Item? =
        episodes.firstOrNull { it.positionTicks > 0 } ?: episodes.firstOrNull { !it.played } ?: episodes.firstOrNull()

    /** Entrega la película si es la que está cargada; si no, deja sitio a la que se va a ver. */
    fun take(item: Item): MoviePlayer? {
        job?.cancel()
        val ready = movie?.takeIf { it.has(item) }
        if (ready == null) release() else movie = null
        return ready
    }

    fun enter() {
        screens++
        main.removeCallbacks(drop)
    }

    /** Fuera de CINE SERIES no se guarda nada: esa memoria hace falta para la tele. */
    fun leave() {
        screens--
        if (screens == 0) main.postDelayed(drop, 1500)
    }

    private fun release() {
        job?.cancel()
        job = null
        movie?.player?.release()
        movie = null
    }
}
