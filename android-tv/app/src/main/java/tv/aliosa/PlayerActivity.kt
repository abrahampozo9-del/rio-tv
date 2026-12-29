package tv.aliosa

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as MediaR
import androidx.media3.ui.TimeBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PlayerActivity : Screen() {

    private var player: ExoPlayer? = null
    private var item: Item? = null
    private var movie: MoviePlayer? = null
    private val onDisk get() = item?.let { Disk.owns(it.id) } == true
    private var liveNames: List<String> = emptyList()
    private var liveKeys: List<String> = emptyList()
    private var liveIds: List<String> = emptyList()
    private var liveLogos: List<String?> = emptyList()
    private var liveStreams: List<List<Stream>> = emptyList()
    private val dataSource = DefaultHttpDataSource.Factory()
    private var zapper: LiveZapper? = null
    private var page: OfficialPage? = null // la web de la cadena, cuando no queda otra señal
    private var backAt = -BACK_TWICE_MS
    private var started = false
    private var stopReported = false
    private val handler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null
    private val hideName = Runnable { findViewById<View>(R.id.banner).visibility = View.GONE }
    private val nextLive = Runnable { zapper?.let { it.skip(); playLive() } }
    private val retryLive = Runnable { playLive() }
    private val backToChannels = Runnable { finish() }
    private val liveTimeout = Runnable { liveFailed() }
    private val retryMovie = Runnable { player?.prepare() }
    private val slowMovie = Runnable {
        showMessage(
            if (onDisk) Phone.text("El disco no responde. Mira que siga enchufado: la película seguirá sola.", "No se puede leer el archivo. Puede que se haya borrado o que no esté entero.")
            else "El wifi va lento. Sigue sola en un momento…",
            keep = true
        )
    }
    private var guideJob: Job? = null
    private val watch = Watch()
    private var playReported = false
    private var preloaded = false
    private var seekedAt = -SEEK_QUIET_MS
    private val now get() = SystemClock.elapsedRealtime()
    private var movieRetries = 0
    private var unreadable = false // el reproductor no ha entendido ni el archivo: suele estar a medio descargar
    private var unsupported = Convert.NOTHING // lo que falta en una película del disco, que ningún PC convierte
    private var convert = Convert.NOTHING // lo que se le ha pedido al PC que convierta
    private var voicesTrack: Int? = null // con «Voces claras», la pista que el PC convierte porque este aparato no la abre
    private var changingVoices = false // la carga que viene no es culpa del wifi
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
            val wanted = Item.from(intent.getBundleExtra("item")!!).let {
                it.copy(positionTicks = savedInstanceState?.getLong("position") ?: it.positionTicks)
            }
            item = wanted
            val loaded = Ready.take(wanted)
            ready = loaded != null
            preloaded = ready
            movie = loaded ?: MoviePlayer(hidden = false)
            player = movie!!.player
        }
        if (Phone.on) player?.run {
            // Una llamada u otra app con sonido lo paran, y al desenchufar los auriculares no sigue por el altavoz
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setHandleAudioBecomingNoisy(true)
        }
        player?.addListener(listener)
        player?.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(time: AnalyticsListener.EventTime, count: Int, ms: Long) {
                watch.dropped += count
            }

            override fun onRenderedFirstFrame(time: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) = shown()
        })
        Images.trimMemory(all = false) // esa memoria la aprovecha el vídeo
        view.player = player
        if (movie != null) prepareMovieControls(view) else prepareLiveControls(view)
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { 
            if (it == View.VISIBLE) showControls()
            placeSubtitles()
        })
        findViewById<View>(MediaR.id.exo_center_controls).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeSubtitles() }
        view.requestFocus()

        val names = intent.getStringArrayListExtra("liveNames")
        if (names != null) {
            liveNames = names
            liveKeys = intent.getStringArrayListExtra("liveKeys") ?: emptyList()
            liveIds = intent.getStringArrayListExtra("liveIds") ?: emptyList()
            liveLogos = intent.getStringArrayListExtra("liveLogos") ?: emptyList()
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
        watch.open(now)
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
        showMessage(if (changingVoices) CHANGING else "Preparando…", keep = true)
        watch.open(now)
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val (url, session) = Movies.playbackUrl(what, convert, voicesTrack)
                val p = player ?: return@launch
                movie?.open(what, url, session)
                // Si mientras tanto se ha salido con el botón de inicio, no debe sonar por detrás
                if (inFront) p.play() else resumePlaying = true
            } catch (e: Exception) {
                showMessage(Movies.explain(what.id, e), keep = true)
            }
        }
    }

    /** Un corte del wifi se recupera solo, y lo que la tele no entiende se le pide convertido al PC. */
    private fun movieFailed(error: PlaybackException) {
        val p = player ?: return
        handler.removeCallbacks(slowMovie)
        findViewById<PlayerView>(R.id.player).useController = false // taparía el mensaje
        if (error.errorCode in 3000..3999) unreadable = true
        val more = when (error.errorCode) {
            in 3000..4999 -> Convert.ALL
            in 5000..5999 -> Convert.AUDIO
            else -> null
        }
        when {
            // Con un disco no hay PC que lo convierta
            more != null && onDisk -> {
                Reports.play(true, p.currentTracks, error)
                showMessage(if (unreadable) DAMAGED else "Este aparato no sabe reproducir este vídeo.", keep = true)
            }
            more != null && more > convert -> convertMovie(more)
            more == null && started && movieRetries < 5 -> {
                movieRetries++
                watch.failures++
                showMessage("Se ha cortado. Recuperando…", keep = true)
                handler.postDelayed(retryMovie, 3000)
            }
            else -> {
                Reports.play(onDisk, p.currentTracks, error)
                showMessage(if (unreadable) DAMAGED else "No se pudo reproducir. Pulsa Atrás y prueba otra vez.", keep = true)
            }
        }
    }

    private fun convertMovie(what: Convert) {
        convert = what
        player?.stop()
        openMovie(item!!.copy(positionTicks = (player?.currentPosition ?: 0) * 10_000))
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) watch.play(now) else if (player?.playbackState == Player.STATE_READY) watch.pause(now)
            // Sin esto el salvapantallas de la tele salta en mitad de un programa
            findViewById<PlayerView>(R.id.player).keepScreenOn = isPlaying
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) seekedAt = now
            showEnd(new.positionMs)
        }

        /** Lo que la tele no entiende no siempre da error: puede quedarse sin imagen o sin sonido. */
        override fun onTracksChanged(tracks: Tracks) {
            if (movie != null) {
                showSubtitleButton()
                showVoicesButton()
            }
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
                    watch.ready(now)
                    if (player?.currentTracks?.isTypeSelected(C.TRACK_TYPE_VIDEO) != true) shown() // solo hay sonido
                    unreadable = false
                    changingVoices = false
                    if (zapper == null) {
                        handler.removeCallbacks(slowMovie)
                        when (unsupported) {
                            Convert.NOTHING -> showMessage("")
                            Convert.AUDIO -> showMessage("Este aparato no sabe reproducir el sonido de esta película.")
                            Convert.ALL -> showMessage("Este aparato no sabe reproducir la imagen de esta película.", keep = true)
                        }
                        findViewById<PlayerView>(R.id.player).useController = true
                        if (!started) reportStart()
                    }
                    started = true
                    movie?.started = true
                    zapper?.let {
                        handler.removeCallbacks(liveTimeout)
                        it.working(SystemClock.elapsedRealtime())
                        rememberChannel(it)
                    }
                }
                // Un canal que se queda cargando tampoco emite
                Player.STATE_BUFFERING -> if (zapper != null) {
                    watch.buffering(now)
                    armLiveTimeout()
                } else if (started) {
                    watch.buffering(now, asked = now - seekedAt < SEEK_QUIET_MS)
                    handler.removeCallbacks(slowMovie)
                    if (changingVoices) showMessage(CHANGING, keep = true) else handler.postDelayed(slowMovie, 3000)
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

    /** Sale la primera imagen de lo que se ha puesto. */
    private fun shown() {
        watch.shown(now)
        if (item == null || playReported) return
        playReported = true
        player?.let {
            Reports.play(onDisk, it.currentTracks, more = JSONObject().put("start_ms", watch.lastStartMs)
                .put("preloaded", preloaded).put("convert", convert.name))
        }
    }

    private fun playLive() {
        val z = zapper ?: return
        handler.removeCallbacks(nextLive)
        handler.removeCallbacks(retryLive)
        handler.removeCallbacks(backToChannels)
        val stream = liveStreams[z.index][z.stream]
        closePage()
        if (stream.web) {
            openPage(stream.url)
            return
        }
        dataSource.setUserAgent(stream.userAgent ?: USER_AGENT)
        dataSource.setDefaultRequestProperties(stream.referrer?.let { mapOf("Referer" to it) } ?: emptyMap())
        watch.open(now)
        player?.setMediaItem(MediaItem.fromUri(stream.url))
        player?.prepare()
        player?.play()
        armLiveTimeout()
        val name = liveNames.getOrElse(z.index) { "" }
        Log.i("RioTV", "Canal ${z.index + 1} de ${liveStreams.size}: $name (señal ${z.stream + 1})")
        showChannel(name, liveIds.getOrNull(z.index), liveLogos.getOrNull(z.index))
    }

    /** Las señales no van: la página oficial de la cadena, sin salir de la app. */
    private fun openPage(url: String) {
        val z = zapper ?: return
        val name = liveNames.getOrElse(z.index) { "" }
        handler.removeCallbacks(liveTimeout) // la página lleva su propia espera
        watch.pause(now)
        player?.stop()
        player?.clearMediaItems()
        findViewById<View>(R.id.player).visibility = View.GONE
        Log.i("RioTV", "Canal ${z.index + 1} de ${liveStreams.size}: $name (página oficial)")
        showMessage("$name: abriendo su página oficial…", keep = true)
        page = OfficialPage(findViewById(R.id.page), url, onReady = {
            z.working(SystemClock.elapsedRealtime(), remember = false)
            rememberChannel(z)
        }, onShown = {
            showMessage("$name, en su página oficial. ${Phone.text("Muévete con las flechas y OK.", "Tócala para usarla.")} Atrás vuelve a los canales.")
        }, onCookies = {
            askCookies(name, OfficialPage.onlyNeeded(url))
        }, onPlaying = {
            hideCookies()
            showChannel(name, liveIds.getOrNull(z.index), liveLogos.getOrNull(z.index))
        }, onFailed = { liveFailed() }).also { it.open() }
    }

    /** El aviso de cookies de la web, con un botón grande que se pulsa con OK. */
    private fun askCookies(name: String, onlyNeeded: Boolean) {
        findViewById<ViewGroup>(R.id.page).descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        findViewById<TextView>(R.id.cookiesTitle).text =
            if (onlyNeeded) "Para ver $name, contesta al aviso de cookies de su web"
            else "Para ver $name, acepta las cookies de su web"
        findViewById<TextView>(R.id.cookiesText).setText(if (onlyNeeded) R.string.cookies_necesarias else R.string.cookies_todas)
        findViewById<TextView>(R.id.cookiesOptions).text =
            if (onlyNeeded) "Ver todas las opciones" else "Ver las opciones o rechazarlas"
        findViewById<View>(R.id.cookiesOptions).setOnClickListener {
            hideCookies()
            page?.showOptions()
        }
        findViewById<View>(R.id.cookies).visibility = View.VISIBLE
        findViewById<TextView>(R.id.cookiesAccept).run {
            text = if (onlyNeeded) "Solo las necesarias y ver" else "Aceptar y ver el canal"
            setOnClickListener {
                hideCookies()
                showMessage("$name: abriendo su página oficial…", keep = true)
                page?.acceptCookies()
            }
            requestFocus()
        }
    }

    private fun hideCookies() {
        findViewById<View>(R.id.cookies).visibility = View.GONE
        findViewById<ViewGroup>(R.id.page).descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    }

    private val askingCookies get() = findViewById<View>(R.id.cookies).visibility == View.VISIBLE

    private fun closePage() {
        val old = page ?: return
        page = null
        hideCookies()
        old.close()
        findViewById<View>(R.id.player).run {
            visibility = View.VISIBLE
            requestFocus()
        }
    }

    private fun rememberChannel(z: LiveZapper) {
        Prefs.lastChannel = liveKeys.getOrNull(z.index)
        Prefs.lastSection = intent.getStringExtra("liveSection")
    }

    /** En la página oficial, Atrás retrocede en ella; dos veces seguidas, sale a los canales. */
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val again = now - backAt < BACK_TWICE_MS
        backAt = now
        if (page != null && !again && !askingCookies && page!!.back()) return
        super.onBackPressed()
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
        closePage()
        player?.stop()
        if (!hasInternet()) {
            // La culpa no es del canal: se espera en él a que vuelva la conexión
            showMessage("Sin conexión a internet. Reintentando…", keep = true)
            handler.postDelayed(retryLive, 5000)
            return
        }
        watch.failures++
        val name = liveNames.getOrElse(z.index) { "Este canal" }
        val wasPage = liveStreams[z.index][z.stream].web
        val next = z.failed(SystemClock.elapsedRealtime())
        if (wasPage && (next == LiveZapper.Next.SKIP || next == LiveZapper.Next.WAIT)) {
            // Ya no queda nada que probar: pasar al siguiente abriría otra página, así que se vuelve a los canales
            showMessage("$name no se puede ver ahora. Volviendo a los canales…", keep = true)
            handler.postDelayed(backToChannels, 4000)
            return
        }
        when (next) {
            LiveZapper.Next.RETRY -> {
                showMessage("Recuperando la señal de $name…", keep = true)
                handler.postDelayed(retryLive, 2000)
            }
            LiveZapper.Next.SPARE -> {
                showMessage("Buscando otra señal de $name…", keep = true)
                handler.postDelayed(retryLive, 300)
            }
            LiveZapper.Next.SKIP -> {
                showMessage("$name no emite ahora. Pasando al siguiente…", keep = true)
                handler.postDelayed(nextLive, 2500)
            }
            LiveZapper.Next.WAIT -> {
                showMessage(
                    "Varios canales seguidos no funcionan. ${Phone.text("Pulsa ▲ ▼", "Desliza el dedo arriba o abajo")} para probar otro; mientras, sigo intentándolo.",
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

    private fun prepareMovieControls(view: PlayerView) {
        findViewById<Button>(R.id.subtitles).setOnClickListener { changeSubtitles() }
        findViewById<Button>(R.id.voices).setOnClickListener { changeVoices() }
        // De diez en diez segundos; con la tecla mantenida se avanza deprisa
        findViewById<DefaultTimeBar>(MediaR.id.exo_progress).run {
            setKeyTimeIncrement(SEEK_MS)
            addListener(object : TimeBar.OnScrubListener {
                override fun onScrubStart(bar: TimeBar, position: Long) = showEnd(position)
                override fun onScrubMove(bar: TimeBar, position: Long) = showEnd(position)
                override fun onScrubStop(bar: TimeBar, position: Long, canceled: Boolean) {}
            })
        }
        view.setShowNextButton(false)
        view.setShowPreviousButton(false)
        val what = item ?: return
        findViewById<TextView>(R.id.playing).text = what.title
        showMovieInfo(what)
    }

    /** El episodio y la calidad a la que se está viendo, que puede no ser la del archivo si lo convierte el PC. */
    private fun showMovieInfo(what: Item) {
        val episode = if (what.seriesName == null) emptyList() else
            listOfNotNull(what.parentIndexNumber?.let { t -> what.indexNumber?.let { "T$t E$it" } }, what.name)
        val picture = player?.videoFormat?.takeIf { it.width > 0 }?.let {
            Playable.picture(it.width, hdr = HdrRenderersFactory.withColor(it).colorInfo?.colorTransfer in listOf(C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG))
        }
        showInfo(R.id.playingInfo, (episode + listOfNotNull(picture)).joinToString("  ·  "))
    }

    /** En directo no hay por dónde avanzar: solo qué echan y la pausa. */
    private fun prepareLiveControls(view: PlayerView) {
        view.setShowRewindButton(false)
        view.setShowFastForwardButton(false)
        view.setShowNextButton(false)
        view.setShowPreviousButton(false)
        findViewById<View>(R.id.timeline).visibility = View.GONE
        findViewById<View>(R.id.ends).visibility = View.GONE
        findViewById<View>(R.id.live).visibility = View.VISIBLE
        for ((id, step) in listOf(R.id.channelNext to 1, R.id.channelPrevious to -1)) findViewById<View>(id)?.run {
            visibility = View.VISIBLE
            setOnClickListener { zap(step) }
        }
    }

    /** Al salir los controles se pone al día lo que cambia solo. */
    private fun showControls() {
        val z = zapper
        if (z != null) {
            findViewById<View>(R.id.banner).visibility = View.GONE // dirían lo mismo dos veces
            findViewById<TextView>(R.id.playing).text = liveNames.getOrElse(z.index) { "" }
            showInfo(R.id.playingInfo, liveIds.getOrNull(z.index)?.let { Guide.now(it) }
                ?.let { "${it.title}  ·  hasta las ${Guide.hour(it.end)}" } ?: "")
            return
        }
        item?.let(::showMovieInfo)
        showSubtitleButton()
        showVoicesButton()
        showEnd(player?.currentPosition ?: return)
    }

    private fun showEnd(position: Long) {
        if (zapper != null || item == null) return // en directo no hay final
        val total = player?.duration ?: return
        showInfo(R.id.ends, if (total <= 0 || position > total) "" else "Termina a las ${CLOCK.format(Date(System.currentTimeMillis() + total - position))}")
    }

    /** Con los controles a la vista, los subtítulos suben para que no se pisen. */
    private fun placeSubtitles() {
        val view = findViewById<PlayerView>(R.id.player)
        val panel = findViewById<View>(MediaR.id.exo_center_controls)
        val up = if (view.isControllerFullyVisible || panel.isShown) panel.height - panel.paddingTop else 0
        view.subtitleView?.translationY = -up.toFloat()
    }

    private fun showInfo(id: Int, text: String) = findViewById<TextView>(id).run {
        this.text = text
        visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    /** El botón de subtítulos, solo si la película los trae. */
    private fun showSubtitleButton() {
        val button = findViewById<Button>(R.id.subtitles)
        val options = Subtitles.options(player?.currentTracks ?: Tracks.EMPTY)
        button.text = "Subtítulos: ${options.firstOrNull { it.isOn }?.name ?: "no"}"
        if (options.isEmpty() && button.isFocused) findViewById<View>(MediaR.id.exo_play_pause).requestFocus()
        button.visibility = if (options.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Cada pulsación pasa a los siguientes; tras los últimos, se quitan. */
    private fun changeSubtitles() {
        val p = player ?: return
        val options = Subtitles.options(p.currentTracks)
        val next = options.getOrNull(options.indexOfFirst { it.isOn } + 1)
        if (next == null) Subtitles.turnOff(p) else Subtitles.turnOn(p, next)
    }

    private fun audioPlaying(): Tracks.Group? =
        player?.currentTracks?.groups?.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }

    private fun Tracks.Group.selected() = (0 until length).first { isTrackSelected(it) }

    /** Sin sonido no hace falta, y con un disco no hay PC que abra lo que este aparato no sabe. */
    private fun showVoicesButton() {
        val button = findViewById<Button>(R.id.voices)
        val on = movie?.voices?.on == true
        val audio = audioPlaying()
        val useful = on || audio != null && (!onDisk || Voices.canOpen(audio.getTrackFormat(audio.selected())))
        button.text = if (on) "Voces claras: sí" else "Voces claras: no"
        if (!useful && button.isFocused) findViewById<View>(MediaR.id.exo_play_pause).requestFocus()
        button.visibility = if (useful) View.VISIBLE else View.GONE
    }

    /** La película sigue por donde iba, tras un momento de carga. */
    private fun changeVoices() {
        val p = player ?: return
        val voices = movie?.voices ?: return
        if (p.playbackState != Player.STATE_READY) return // aún está con el cambio anterior
        val converting = movie?.sessionId
        if (voices.on) {
            voices.on = false
            changingVoices = true
            if (voicesTrack != null) {
                voicesTrack = null
                Jellyfin.stopConverting(converting ?: "") // si no, el PC sigue un rato para nada
                convertMovie(Convert.NOTHING)
                return
            }
        } else {
            val audio = audioPlaying() ?: return
            val track = audio.selected()
            voices.on = true
            changingVoices = true
            if (!Voices.canOpen(audio.getTrackFormat(track))) {
                voicesTrack = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.indexOf(audio)
                convertMovie(Convert.AUDIO)
                return
            }
            // La misma pista: al dejar de ir tal cual a la tele podría elegir otra, en otro idioma
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(audio.mediaTrackGroup, track)).build()
        }
        seekedAt = now // esta carga la ha pedido quien mira: no es un corte
        showVoicesButton()
        p.stop()
        p.prepare()
    }

    private fun showMessage(text: String, keep: Boolean = false) {
        findViewById<TextView>(R.id.channelName).text = text
        listOf(R.id.onAir, R.id.channelLogo, R.id.hour).forEach { findViewById<View>(it).visibility = View.GONE }
        showBanner(text.isNotEmpty(), keep)
    }

    /** El rótulo del canal: cómo se llama, qué echan, cuánto lleva y qué viene después. */
    private fun showChannel(name: String, id: String?, logo: String?) {
        findViewById<TextView>(R.id.channelName).text = name
        findViewById<View>(R.id.hour).visibility = View.VISIBLE
        val image = findViewById<ImageView>(R.id.channelLogo)
        image.visibility = View.GONE
        Images.load(logo, image) { bmp ->
            // Puede llegar cuando ya hay un aviso en su sitio
            if (findViewById<TextView>(R.id.channelName).text != name) return@load
            image.background.mutate().setTint(Images.background(logo, bmp) ?: getColor(R.color.tarjeta))
            image.visibility = View.VISIBLE
        }
        val now = id?.let { Guide.now(it) }
        findViewById<View>(R.id.onAir).visibility = if (now == null) View.GONE else View.VISIBLE
        if (now != null) {
            findViewById<TextView>(R.id.programme).text = now.title
            findViewById<TextView>(R.id.from).text = Guide.hour(now.start)
            findViewById<TextView>(R.id.to).text = Guide.hour(now.end)
            findViewById<ProgressBar>(R.id.progress).progress = now.progress()
            showInfo(R.id.next, Guide.next(id)?.let { "Después: ${it.title}" } ?: "")
        }
        showBanner(true, keep = false)
    }

    private fun showBanner(visible: Boolean, keep: Boolean) {
        val banner = findViewById<View>(R.id.banner)
        if (visible) findViewById<PlayerView>(R.id.player).hideController() // van en el mismo sitio
        banner.visibility = if (visible) View.VISIBLE else View.GONE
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
                player?.let { showEnd(it.currentPosition) } // en pausa, cada vez acaba más tarde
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
        if (zapper == null) return seekKey(event) || super.dispatchKeyEvent(event)
        // El navegador se queda con el primer Atrás para quitar la pantalla completa, y no se notaría nada
        if (event.keyCode == KeyEvent.KEYCODE_BACK && page != null) {
            @Suppress("DEPRECATION")
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBackPressed()
            return true
        }
        // Con la página oficial a la vista las flechas la recorren; mientras carga y con su vídeo puesto, cambian de canal
        val arrow = event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        if (step == 0 || arrow && (askingCookies || page?.needsArrows == true)) {
            if (!askingCookies) page?.touched()
            return super.dispatchKeyEvent(event)
        }
        // Una pulsación, un canal: la tecla mantenida se repite sola y pasaría varios de golpe
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) zap(step)
        return true
    }

    /** En una película, izquierda y derecha avanzan ya con la primera pulsación, sin sacar antes los controles. */
    private fun seekKey(event: KeyEvent): Boolean {
        val view = findViewById<PlayerView>(R.id.player)
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_LEFT && event.keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false
        if (!view.useController || view.isControllerFullyVisible) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        view.showController()
        val bar = findViewById<View>(MediaR.id.exo_progress)
        bar.requestFocus()
        return bar.dispatchKeyEvent(event)
    }

    /** En el móvil, deslizar el dedo hace lo que arriba y abajo en el mando. */
    private val touch by lazy { Phone.Touch(this) { if (page?.isFullScreen != false && !askingCookies) zap(it) } }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (Phone.on && zapper != null) {
            if (event.action == MotionEvent.ACTION_DOWN && !askingCookies) page?.touched()
            touch.detector.onTouchEvent(event)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Phone.hideBars(this)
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
        page?.resume()
        if (resumePlaying) player?.play()
        resumePlaying = false
    }

    override fun onPause() {
        super.onPause()
        inFront = false
        resumePlaying = player?.playWhenReady == true
        player?.pause()
        page?.pause()
        // Al salir se avisa ya, para que la pantalla anterior encuentre el minuto actualizado
        if (isFinishing) reportStopped()
    }

    override fun onStop() {
        guideJob?.cancel()
        closePage() // al volver se abre de nuevo, con la sesión que hubiera
        handler.removeCallbacks(liveTimeout)
        handler.removeCallbacks(nextLive)
        handler.removeCallbacks(retryLive)
        handler.removeCallbacks(backToChannels)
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
        watch.pause(now)
        if (watch.any) Reports.watched(if (item == null) "live" else "movie", watch)
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }

    private companion object {
        const val USER_AGENT = "AliosaTV/1.0"
        const val LIVE_TIMEOUT_MS = 15_000L
        const val BACK_TWICE_MS = 1500L
        const val SEEK_MS = 10_000L
        const val SEEK_QUIET_MS = 3000L // cargar justo después de avanzar no es un corte
        const val CHANGING = "Cambiando el sonido…"
        const val DAMAGED = "Este vídeo no se puede leer: parece dañado o a medio descargar. Pulsa Atrás para elegir otro."
        val CLOCK = SimpleDateFormat("H:mm", Locale("es"))
    }
}
