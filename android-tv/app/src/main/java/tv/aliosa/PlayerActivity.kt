package tv.aliosa

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class PlayerActivity : Screen() {

    private var player: ExoPlayer? = null
    private var item: Item? = null
    private var movie: MoviePlayer? = null
    private val onDisk get() = item?.let { Disk.owns(it.id) } == true
    private var liveNames: List<String> = emptyList()
    private var liveKeys: List<String> = emptyList()
    private var liveIds: List<String> = emptyList()
    private var liveStreams: List<List<Stream>> = emptyList()
    private val dataSource = DefaultHttpDataSource.Factory()
    private var zapper: LiveZapper? = null
    private var started = false
    private var stopReported = false
    private val handler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null
    private val hideName = Runnable { findViewById<TextView>(R.id.channelName).visibility = View.GONE }
    private val nextLive = Runnable { zapper?.let { it.skip(); playLive() } }
    private val retryLive = Runnable { playLive() }
    private val liveTimeout = Runnable { liveFailed() }
    private val retryMovie = Runnable { player?.prepare() }
    private val slowMovie = Runnable {
        showName(
            if (onDisk) "El disco no responde. Mira que siga enchufado: la película seguirá sola."
            else "El wifi va lento. Sigue sola en un momento…",
            keep = true
        )
    }
    private var guideJob: Job? = null
    private var movieRetries = 0
    private var unsupported = Convert.NOTHING // lo que falta en una película del disco, que ningún PC convierte
    private var convert = Convert.NOTHING // lo que se le ha pedido al PC que convierta
    private var inFront = false
    private var resumePlaying = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        val view = findViewById<PlayerView>(R.id.player)
        var ready = false
        if (intent.hasExtra("liveNames")) {
            dataSource.setUserAgent(USER_AGENT).setAllowCrossProtocolRedirects(true)
            player = ExoPlayer.Builder(this, HdrRenderersFactory(this))
                .setMediaSourceFactory(LiveSources(dataSource))
                .setLoadControl(liveBuffer())
                .build()
        } else {
            val wanted = LibraryActivity.itemFromBundle(intent.getBundleExtra("item")!!).let {
                it.copy(positionTicks = savedInstanceState?.getLong("position") ?: it.positionTicks)
            }
            item = wanted
            val loaded = Ready.take(wanted)
            ready = loaded != null
            movie = loaded ?: MoviePlayer(hidden = false)
            player = movie!!.player
        }
        player?.addListener(listener)
        view.player = player
        if (movie != null) {
            view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { showSubtitleButton() })
            findViewById<Button>(R.id.subtitles).setOnClickListener { changeSubtitles() }
        }
        view.requestFocus()

        val names = intent.getStringArrayListExtra("liveNames")
        if (names != null) {
            liveNames = names
            liveKeys = intent.getStringArrayListExtra("liveKeys") ?: emptyList()
            liveIds = intent.getStringArrayListExtra("liveIds") ?: emptyList()
            liveStreams = (intent.getStringArrayListExtra("liveStreams") ?: emptyList<String>())
                .map { Stream.listFromJson(it) }
            // Algunos canales (Historia) traen los subtítulos marcados para salir siempre
            player?.let {
                it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            }
            view.controllerAutoShow = false // los controles, solo al pulsar OK
            if (liveStreams.isNotEmpty()) {
                val index = savedInstanceState?.getInt("liveIndex") ?: intent.getIntExtra("liveIndex", 0)
                zapper = LiveZapper(liveStreams.map { it.size }, index)
            }
        } else {
            if (ready) showReady() else openMovie(item!!)
        }
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        zapper?.let { state.putInt("liveIndex", it.index) }
        if (item != null && started) player?.let { state.putLong("position", it.currentPosition * 10_000) }
    }

    /** En la tele en directo no hay nada que adelantar: se empieza con un segundo, para cambiar de canal deprisa. */
    private fun liveBuffer() = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            DefaultLoadControl.DEFAULT_MIN_BUFFER_MS, DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, 1000,
            DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
        )
        .setTargetBufferBytes((Runtime.getRuntime().maxMemory() / 3).coerceAtMost(128L * 1024 * 1024).toInt())
        .build()

    /** Ya venía cargada desde la carátula o la ficha: solo falta enseñarla. */
    private fun showReady() {
        findViewById<PlayerView>(R.id.player).useController = false
        movie!!.show()
        resumePlaying = true // empieza en onResume
        // Lo que pasó antes de llegar aquí no se vuelve a avisar solo
        player?.let {
            listener.onTracksChanged(it.currentTracks)
            if (it.playbackState == Player.STATE_READY) listener.onPlaybackStateChanged(Player.STATE_READY)
        }
    }

    private fun openMovie(what: Item) {
        findViewById<PlayerView>(R.id.player).useController = false // hasta que empiece, para no tapar el aviso
        showName("Preparando…", keep = true)
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val (url, session) = Movies.playbackUrl(what, convert)
                val p = player ?: return@launch
                movie?.open(what, url, session)
                // Si mientras tanto se ha salido con el botón de inicio, no debe sonar por detrás
                if (inFront) p.play() else resumePlaying = true
            } catch (e: Exception) {
                showName(Movies.explain(what.id, e), keep = true)
            }
        }
    }

    /** Un corte del wifi se recupera solo, y lo que la tele no entiende se le pide convertido al PC. */
    private fun movieFailed(error: PlaybackException) {
        val p = player ?: return
        handler.removeCallbacks(slowMovie)
        findViewById<PlayerView>(R.id.player).useController = false // taparía el mensaje
        val more = when (error.errorCode) {
            in 3000..4999 -> Convert.ALL
            in 5000..5999 -> Convert.AUDIO
            else -> null
        }
        when {
            // Con un disco no hay PC que lo convierta
            more != null && onDisk -> showName("Este aparato no sabe reproducir este vídeo.", keep = true)
            more != null && more > convert -> convertMovie(more)
            more == null && started && movieRetries < 5 -> {
                movieRetries++
                showName("Se ha cortado. Recuperando…", keep = true)
                handler.postDelayed(retryMovie, 3000)
            }
            else -> showName("No se pudo reproducir. Pulsa Atrás y prueba otra vez.", keep = true)
        }
    }

    private fun convertMovie(what: Convert) {
        convert = what
        player?.stop()
        openMovie(item!!.copy(positionTicks = (player?.currentPosition ?: 0) * 10_000))
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Sin esto el salvapantallas de la tele salta en mitad de un programa
            findViewById<PlayerView>(R.id.player).keepScreenOn = isPlaying
        }

        /** Lo que la tele no entiende no siempre da error: puede quedarse sin imagen o sin sonido. */
        override fun onTracksChanged(tracks: Tracks) {
            if (movie != null) showSubtitleButton()
            fun missing(type: Int) = tracks.containsType(type) && !tracks.isTypeSupported(type, true)
            val what = when {
                zapper != null -> return
                missing(C.TRACK_TYPE_VIDEO) -> Convert.ALL
                missing(C.TRACK_TYPE_AUDIO) -> Convert.AUDIO
                else -> return
            }
            if (onDisk) {
                unsupported = what
                return
            }
            // Después de que el reproductor acabe de avisar: cambiarle la película a medias lo confunde
            if (what > convert) handler.post { if (what > convert) convertMovie(what) }
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    if (zapper == null) {
                        handler.removeCallbacks(slowMovie)
                        when (unsupported) {
                            Convert.NOTHING -> showName("")
                            Convert.AUDIO -> showName("Este aparato no sabe reproducir el sonido de esta película.")
                            Convert.ALL -> showName("Este aparato no sabe reproducir la imagen de esta película.", keep = true)
                        }
                        findViewById<PlayerView>(R.id.player).useController = true
                        if (!started) reportStart()
                    }
                    started = true
                    movie?.started = true
                    zapper?.let {
                        handler.removeCallbacks(liveTimeout)
                        it.working(SystemClock.elapsedRealtime())
                        Prefs.lastChannel = liveKeys.getOrNull(it.index)
                        Prefs.lastSection = intent.getStringExtra("liveSection")
                    }
                }
                // Un canal que se queda cargando tampoco emite
                Player.STATE_BUFFERING -> if (zapper != null) armLiveTimeout() else if (started) {
                    handler.removeCallbacks(slowMovie)
                    handler.postDelayed(slowMovie, 3000)
                }
                // Una emisión en directo no debería terminar
                // Y al acabar una película o un episodio, se vuelve a su ficha
                Player.STATE_ENDED -> if (zapper != null) liveFailed() else finish()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            when {
                zapper == null -> movieFailed(error)
                error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    player?.seekToDefaultPosition()
                    player?.prepare()
                }
                else -> liveFailed()
            }
        }
    }

    private fun playLive() {
        val z = zapper ?: return
        handler.removeCallbacks(nextLive)
        handler.removeCallbacks(retryLive)
        val stream = liveStreams[z.index][z.stream]
        dataSource.setUserAgent(stream.userAgent ?: USER_AGENT)
        dataSource.setDefaultRequestProperties(stream.referrer?.let { mapOf("Referer" to it) } ?: emptyMap())
        player?.setMediaItem(MediaItem.fromUri(stream.url))
        player?.prepare()
        player?.play()
        armLiveTimeout()
        val name = liveNames.getOrElse(z.index) { "" }
        Log.i("RioTV", "Canal ${z.index + 1} de ${liveStreams.size}: $name (señal ${z.stream + 1})")
        showName(withProgramme(name, liveIds.getOrNull(z.index)))
    }

    private fun armLiveTimeout() {
        handler.removeCallbacks(liveTimeout)
        // Si hay otra señal que probar, se espera menos
        handler.postDelayed(liveTimeout, if (zapper?.hasSpare == true) 9_000 else LIVE_TIMEOUT_MS)
    }

    private fun zap(step: Int) {
        zapper?.zap(step)
        playLive()
    }

    /** Falla la señal: se dice qué pasa y se sigue solo, sin dejar nunca la pantalla en negro. */
    private fun liveFailed() {
        val z = zapper ?: return
        handler.removeCallbacks(liveTimeout)
        handler.removeCallbacks(nextLive)
        handler.removeCallbacks(retryLive)
        player?.stop()
        if (!hasInternet()) {
            // La culpa no es del canal: se espera en él a que vuelva la conexión
            showName("Sin conexión a internet. Reintentando…", keep = true)
            handler.postDelayed(retryLive, 5000)
            return
        }
        val name = liveNames.getOrElse(z.index) { "Este canal" }
        when (z.failed(SystemClock.elapsedRealtime())) {
            LiveZapper.Next.RETRY -> {
                showName("Recuperando la señal de $name…", keep = true)
                handler.postDelayed(retryLive, 2000)
            }
            LiveZapper.Next.SPARE -> {
                showName("Buscando otra señal de $name…", keep = true)
                handler.postDelayed(retryLive, 300)
            }
            LiveZapper.Next.SKIP -> {
                showName("$name no emite ahora. Pasando al siguiente…", keep = true)
                handler.postDelayed(nextLive, 2500)
            }
            LiveZapper.Next.WAIT -> {
                showName(
                    "Varios canales seguidos no funcionan. Pulsa ▲ ▼ para probar otro; mientras, sigo intentándolo.",
                    keep = true
                )
                handler.postDelayed(retryLive, 20_000)
            }
        }
    }

    private fun hasInternet(): Boolean {
        val cm = App.ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /** El nombre del canal y, debajo y más pequeño, lo que están echando. */
    private fun withProgramme(name: String, id: String?): CharSequence {
        val now = id?.let { Guide.now(it) } ?: return name
        return SpannableString("$name\n${now.title}  ·  hasta las ${Guide.hour(now.end)}").apply {
            setSpan(RelativeSizeSpan(0.65f), name.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** El botón de subtítulos sale y se va con los controles, y solo si la película los trae. */
    private fun showSubtitleButton() {
        val view = findViewById<PlayerView>(R.id.player)
        val button = findViewById<Button>(R.id.subtitles)
        val options = Subtitles.options(player?.currentTracks ?: Tracks.EMPTY)
        button.text = "Subtítulos: ${options.firstOrNull { it.isOn }?.name ?: "no"}"
        val visible = view.isControllerFullyVisible && options.isNotEmpty()
        if (!visible && button.isFocused) view.requestFocus()
        button.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** Cada pulsación pasa a los siguientes; tras los últimos, se quitan. */
    private fun changeSubtitles() {
        val p = player ?: return
        val options = Subtitles.options(p.currentTracks)
        val next = options.getOrNull(options.indexOfFirst { it.isOn } + 1)
        if (next == null) Subtitles.turnOff(p) else Subtitles.turnOn(p, next)
    }

    private fun showName(text: CharSequence, keep: Boolean = false) {
        val tv = findViewById<TextView>(R.id.channelName)
        tv.text = text
        tv.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        handler.removeCallbacks(hideName)
        if (!keep) handler.postDelayed(hideName, 4000)
    }

    /** Se avisa cuando ya se ve algo: un intento fallido no debe contar como empezado. */
    private fun reportStart() {
        val p = player ?: return
        val it = item ?: return
        stopReported = false
        if (!onDisk) CoroutineScope(Dispatchers.Main).launch {
            Jellyfin.report(Jellyfin.Event.START, it.id, movie!!.sessionId, p.currentPosition * 10_000, !p.playWhenReady)
        }
        if (progressRunnable == null) startProgressReports()
    }

    private fun startProgressReports() {
        progressRunnable = object : Runnable {
            override fun run() {
                if (player == null) return
                if (player?.isPlaying == true) movieRetries = 0
                reportProgress()
                handler.postDelayed(this, 10_000)
            }
        }
        handler.postDelayed(progressRunnable!!, 10_000)
    }

    private fun reportProgress() {
        val p = player ?: return
        val it = item ?: return
        if (!started || stopReported) return
        val ticks = p.currentPosition * 10_000
        savePosition(it, ticks)
        if (onDisk) return
        val paused = !p.playWhenReady
        CoroutineScope(Dispatchers.Main).launch {
            Jellyfin.report(Jellyfin.Event.PROGRESS, it.id, movie!!.sessionId, ticks, paused)
        }
    }

    /**
     * Arriba pasa al canal siguiente y abajo al anterior, como en cualquier tele. Se atiende aquí y no en onKeyDown porque PlayerView
     * se queda con la primera pulsación cuando sus controles están ocultos.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> 1
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> -1
            else -> 0
        }
        if (findViewById<View>(R.id.subtitles).isFocused) {
            val view = findViewById<PlayerView>(R.id.player)
            view.showController() // que no se escondan mientras se está eligiendo
            if (view.dispatchMediaKeyEvent(event)) return true
        }
        if (zapper == null || step == 0) return super.dispatchKeyEvent(event)
        // Una pulsación, un canal: la tecla mantenida se repite sola y pasaría varios de golpe
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) zap(step)
        return true
    }

    override fun onStart() {
        super.onStart()
        playLive()
        // Si la tele lleva horas encendida o en reposo, la programación se queda vieja
        if (zapper != null) guideJob = CoroutineScope(Dispatchers.Main).launch { Guide.load() }
        if (item != null && started && stopReported) {
            player?.prepare() // en el mismo minuto, y en pausa
            reportStart()
        }
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        // Vuelve de algo que tapó la pantalla un momento, como el asistente de Google: sigue solo
        if (resumePlaying) player?.play()
        resumePlaying = false
    }

    override fun onPause() {
        super.onPause()
        inFront = false
        resumePlaying = player?.playWhenReady == true
        player?.pause()
        // Al salir se avisa ya, para que la pantalla anterior encuentre el minuto actualizado
        if (isFinishing) reportStopped()
    }

    override fun onStop() {
        guideJob?.cancel()
        handler.removeCallbacks(liveTimeout)
        handler.removeCallbacks(nextLive)
        handler.removeCallbacks(retryLive)
        handler.removeCallbacks(retryMovie)
        handler.removeCallbacks(slowMovie)
        // Si se sale con el botón de inicio o se apaga la tele, el sistema puede cerrar la app sin avisar
        reportStopped()
        // Deja libre el vídeo de la tele para otras apps
        if (zapper != null || started) {
            resumePlaying = false
            player?.stop()
        }
        super.onStop()
    }

    private fun reportStopped() {
        val p = player ?: return
        val it = item ?: return
        // Si no llegó a verse nada, no se toca el minuto guardado
        if (!started || stopReported) return
        stopReported = true
        val ticks = p.currentPosition * 10_000
        savePosition(it, ticks)
        if (!onDisk) Jellyfin.reportStopped(it.id, movie!!.sessionId, ticks)
    }

    /** Copia en la tele de por dónde se iba, por si el servidor lo pierde. Al principio y al final no cuenta. */
    private fun savePosition(item: Item, ticks: Long) {
        // De un vídeo del disco, Android no siempre sabe cuánto dura; el reproductor sí
        val total = item.runtimeTicks.takeIf { it > 0 } ?: ((player?.duration ?: 0).coerceAtLeast(0) * 10_000)
        if (Disk.owns(item.id)) Prefs.saveDisk(item.id, System.currentTimeMillis(), total > 0 && ticks >= total / 10 * 9)
        Prefs.savePosition(item.id, if (total > 0 && ticks > total / 20 && ticks < total / 10 * 9) ticks else 0)
    }

    override fun onDestroy() {
        reportStopped()
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }

    private companion object {
        const val USER_AGENT = "AliosaTV/1.0"
        const val LIVE_TIMEOUT_MS = 15_000L
    }
}
