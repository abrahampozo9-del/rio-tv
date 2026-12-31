package tv.aliosa

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Mandar una película del móvil a un Chromecast. Solo en la versión de móvil. */
object Cast {
    data class Device(val id: String, val name: String, val host: String, val port: Int, val model: String = "")

    enum class Phase { OFF, CONNECTING, ON }

    /** Todo esto se lee y se cambia en el hilo de la pantalla. */
    var phase = Phase.OFF
        private set
    var item: Item? = null
        private set
    var device: Device? = null
        private set
    var playing = false
        private set
    var waiting = false // cargando
        private set
    var problem: String? = null
        private set
    var duration = 0.0
        private set
    private var seconds = 0.0
    private var secondsAt = 0L
    var onChange: (() -> Unit)? = null

    /** Por dónde va. El Chromecast solo lo dice cada pocos segundos. */
    val position: Double
        get() = (seconds + if (playing) (now() - secondsAt) / 1000.0 else 0.0).let { if (duration > 0) it.coerceAtMost(duration) else it }

    val active get() = phase != Phase.OFF

    /** Con qué calidad se está mandando; vacío si no se sabe. */
    val picture get() = stats.picture

    private val handler = Handler(Looper.getMainLooper())
    private var link: CastLink? = null
    private var server: CastServer? = null
    private var session = "" // la del PC
    private var quality = 0 // la del PC, de Playable.castProfile
    private val cuts = ArrayDeque<Long>() // cuándo se ha quedado cargando
    private var movedAt = 0L // la última vez que se ha empezado o saltado: ahí cargar es lo normal
    var note: String? = null // por qué puede ir a tirones
        private set
    private var copy: Item? = null // la del PC que se manda en lugar de la guardada en el móvil
    private var stats = CastStats()
    private var path = "" // cómo se llega al PC (Tunnel.State)
    private var watch = Watch()
    private var about = JSONObject() // qué Chromecast es (CastModel), si se comparten datos técnicos
    private val losses = ArrayDeque<Long>() // cuándo se ha cortado
    private var ended = "" // por qué ha acabado mal, para los datos técnicos
    private var seen = false // ha llegado a verse algo

    fun start(movie: Item, to: Device) {
        losses.clear()
        start(movie, to, null, null)
    }

    /** `lower` es la calidad a la que se baja; null, se elige sola. `fromPc` es la misma película en el PC, para no mandar la del móvil. */
    private fun start(movie: Item, to: Device, lower: Int?, fromPc: Item?) {
        if (active) finish(null, keepTv = to == device)
        quality = lower ?: 0
        ended = ""
        cuts.clear()
        stats = CastStats()
        watch = Watch().apply { open(now()) }
        if (to != device) about = JSONObject()
        movedAt = now()
        note = null
        item = movie
        copy = null
        device = to
        phase = Phase.CONNECTING
        problem = null
        playing = false
        waiting = true
        seen = false
        seconds = movie.positionTicks / 10_000_000.0
        secondsAt = now()
        duration = movie.runtimeTicks / 10_000_000.0
        CastService.start()
        changed()
        val speeds = stats
        if (Reports.on && about.length() == 0) CoroutineScope(Dispatchers.Main).launch {
            val told = withContext(Dispatchers.IO) { CastModel.read(to.host) }
            if (device == to) about = told
        }
        CoroutineScope(Dispatchers.Main).launch {
            var opened: CastLink? = null
            var made: CastServer? = null
            try {
                val file = if (Disk.owns(movie.id)) Uri.parse(Disk.url(movie.id)) else null
                withContext(Dispatchers.IO) {
                    // La guardada en el móvil que el Chromecast no entiende, o que pesa demasiado para el wifi, se manda desde el
                    // PC si también está allí. Si solo es por el peso, tiene que oírse en el mismo idioma
                    val fits = file?.let { fromPc == null && fits(it) } == true
                    val heavy = file != null && fits && Movies.isHeavy(size(file), movie.runtimeTicks)
                    val there = fromPc ?: if (file != null && (!fits || heavy)) onPc(movie) else null
                    val audio = if (file != null && there != null) audioLike(file, there) else null
                    val local = file?.takeIf { fits && (there == null || audio == null) }
                    val source = if (file == null || local != null) movie else there ?: throw IOException(UNFIT)
                    val level = lower ?: if (local != null) 0 else maxOf(Prefs.castQuality(to.id), Playable.castFor(Jellyfin.speed()))
                    val (url, id) = if (local == null) Jellyfin.castUrl(source, level, audio) else "" to ""
                    lateinit var mine: CastLink
                    // Lo que diga una conexión que ya no es la de ahora no cuenta
                    mine = CastLink(to.host, to.port,
                        { s -> handler.post { if (link === mine) status(s) } }, { e -> handler.post { if (link === mine) lost(e) } })
                    opened = mine
                    mine.open()
                    if (local != null) speeds.picture = picture(local, movie.runtimeTicks)
                    val web = CastServer(source.id.takeIf { local == null }, local, speeds)
                    made = web
                    val host = mine.myAddress
                    withContext(Dispatchers.Main) {
                        if (item !== movie || phase != Phase.CONNECTING) throw IOException("Cancelado")
                        link = mine
                        server = web
                        session = id
                        copy = source.takeIf { it !== movie }
                        quality = level
                        if (heavy && local != null) note = "Esta copia pesa mucho para mandarla por el wifi y puede ir a tirones."
                    }
                    val name = if (movie.seriesName != null) "${movie.seriesName} · ${movie.name}" else movie.name
                    if (local != null) mine.load(web.local(host), type(local), name, null, movie.positionTicks / 1e7, movie.runtimeTicks / 1e7)
                    else mine.load(web.pc(host, url), "application/x-mpegURL", name, source.poster?.let { web.pc(host, Jellyfin.posterUrl(source)!!) },
                        movie.positionTicks / 1e7, movie.runtimeTicks / 1e7)
                }
            } catch (e: Exception) {
                opened?.close()
                made?.close()
                if (item === movie && phase == Phase.CONNECTING) finish(
                    if (e.message == UNFIT) UNFIT else if (opened == null) Movies.explain(movie.id, e)
                    else "No se pudo conectar con «${to.name}». Mira que esté encendido y en el mismo wifi que el móvil.")
            }
        }
    }

    val canLighten get() = phase == Phase.ON && Prefs.loggedIn && quality < Playable.worstCast

    /**
     * Va a tirones: se vuelve a mandar con menos calidad, por donde iba. La guardada en el móvil, desde el PC, que es quien puede
     * aligerarla. Si no lo ha pedido nadie (`asked`), solo si allí se oye en el mismo idioma.
     */
    fun lighten(asked: Boolean = true) {
        val movie = item ?: return
        val to = device ?: return
        if (!canLighten) return
        CoroutineScope(Dispatchers.Main).launch {
            val local = Disk.owns(movie.id)
            val source = if (local) copy ?: withContext(Dispatchers.IO) {
                onPc(movie)?.takeIf { asked || audioLike(Uri.parse(Disk.url(movie.id)), it) != null }
            } else null
            if (item !== movie || phase != Phase.ON) return@launch // mientras tanto se ha quitado
            if (local && source == null) {
                note = if (asked) "No la encuentro en el PC, que es quien puede aligerarla."
                else "Esta copia pesa mucho para mandarla por el wifi y puede ir a tirones."
                changed()
            } else {
                val ticks = (position * 1e7).toLong()
                val lower = (quality + 1).coerceAtMost(Playable.worstCast)
                Prefs.saveCastQuality(to.id, lower) // con este Chromecast, la próxima ya empieza así
                start(movie.copy(positionTicks = ticks), to, lower, source?.copy(positionTicks = ticks))
            }
        }
    }

    /** Se ha quedado cargando sin que nadie lo tocara: a la segunda en tres minutos se baja la calidad sola. */
    private fun cut() {
        val t = now()
        if (t - movedAt < SETTLING) return
        watch.buffering(t)
        cuts += t
        while (t - cuts.first() > 3 * 60_000) cuts.removeFirst()
        if (cuts.size < 2) return
        cuts.clear()
        lighten(asked = false)
    }

    fun toggle() {
        movedAt = now()
        val on = playing
        settle(position)
        playing = !on
        if (on) link?.pause() else link?.play()
        changed()
    }

    fun seek(to: Double) {
        val target = to.coerceIn(0.0, if (duration > 0) maxOf(0.0, duration - 5) else Double.MAX_VALUE)
        settle(target)
        movedAt = now()
        waiting = true
        link?.seek(target)
        changed()
    }

    /** Lo quita de la tele. */
    fun stop() = finish(null)

    private fun settle(at: Double) {
        seconds = at
        secondsAt = now()
    }

    private fun status(s: CastLink.Status) {
        if (s.state == "IDLE") {
            return when (s.reason) {
                "FINISHED" -> {
                    settle(duration)
                    finish(null)
                }
                "ERROR" -> broken()
                else -> finish(null) // lo han parado desde otro sitio
            }
        }
        val first = !seen
        if (seen && playing && s.state == "BUFFERING") cut()
        if (!active) return
        playing = s.state == "PLAYING"
        if (playing) {
            watch.shown(now())
            watch.ready(now())
            watch.play(now())
        } else if (s.state == "PAUSED") watch.pause(now())
        waiting = s.state == "BUFFERING" || s.state == "LOADING"
        // Al empezar, mientras carga dice que va por el principio
        if (playing || s.state == "PAUSED") {
            phase = Phase.ON
            seen = true
            settle(s.seconds)
        }
        if (s.duration > 0) duration = s.duration
        if (first && seen) {
            movedAt = now()
            report(Jellyfin.Event.START)
            handler.postDelayed(progress, PROGRESS)
        }
        changed()
    }

    private val progress = object : Runnable {
        override fun run() {
            if (Tunnel.on && Reports.on) CoroutineScope(Dispatchers.Main).launch { path = withContext(Dispatchers.IO) { Tunnel.state().path } }
            report(Jellyfin.Event.PROGRESS)
            save()
            handler.postDelayed(this, PROGRESS)
        }
    }

    /** Se ha cortado sin que nadie lo pidiera: en cuanto el Chromecast vuelve a contestar, sigue por donde iba. */
    private fun lost(e: CastLink.Lost) {
        ended = e.code
        if (e.cut) again(e.why) else finish(e.why)
    }

    /** El Chromecast ha dejado de poder con el vídeo. */
    private fun broken() {
        ended = "error"
        val why = "El Chromecast no ha podido con este vídeo."
        val movie = item ?: return
        val to = device ?: return
        if (seen) return again(why)
        if (!Disk.owns(movie.id) || copy != null) return finish(why)
        // La del móvil no la entiende: se prueba con la del PC, que se la convierte
        CoroutineScope(Dispatchers.Main).launch {
            val there = withContext(Dispatchers.IO) { onPc(movie) }
            if (item !== movie || !active) return@launch
            if (there == null) finish(why) else start(movie, to, null, there)
        }
    }

    private fun again(why: String) {
        val movie = item ?: return
        val to = device ?: return
        val old = link
        val t = now()
        losses.removeAll { t - it > 10 * 60_000 }
        // En pausa no se vuelve a poner sola
        if (!seen || !(playing || waiting) || losses.size >= 3) return finish(why)
        losses += t
        val ticks = (position * 1e7).toLong()
        settle(position)
        playing = false
        waiting = true
        changed()
        CoroutineScope(Dispatchers.Main).launch {
            repeat(8) {
                delay(2_000)
                val there = withContext(Dispatchers.IO) {
                    try { Socket().use { it.connect(InetSocketAddress(to.host, to.port), 3_000) }; true } catch (_: IOException) { false }
                }
                if (item !== movie || link !== old || !active) return@launch // mientras tanto se ha quitado
                if (there) return@launch start(movie.copy(positionTicks = ticks), to, quality, copy?.copy(positionTicks = ticks))
            }
            finish(why)
        }
    }

    private fun report(event: Jellyfin.Event) {
        val movie = copy ?: item ?: return
        if (Disk.owns(movie.id)) return
        val ticks = (position * 1e7).toLong()
        val id = session
        val paused = !playing
        CoroutineScope(Dispatchers.Main).launch { Jellyfin.report(event, movie.id, id, ticks, paused) }
    }

    private fun save() {
        val movie = item ?: return
        val total = (duration * 1e7).toLong()
        val ticks = (position * 1e7).toLong()
        if (Disk.owns(movie.id)) Prefs.saveDisk(movie.id, System.currentTimeMillis(), total > 0 && ticks >= total / 10 * 9)
        Prefs.savePosition(movie.id, if (total > 0 && ticks > total / 20 && ticks < total / 10 * 9) ticks else 0)
    }

    private fun finish(why: String?, keepTv: Boolean = false) {
        if (!active) return
        handler.removeCallbacks(progress)
        if (seen) {
            save()
            (copy ?: item)?.let { if (!Disk.owns(it.id)) Jellyfin.reportStopped(it.id, session, (position * 1e7).toLong()) }
        }
        learn(why != null)
        link?.let { if (keepTv) it.close() else it.stop() }
        link = null
        server?.close()
        server = null
        phase = Phase.OFF
        playing = false
        waiting = false
        problem = why
        if (!keepTv) CastService.stop()
        changed()
    }

    /** Al acabar: si el wifi hasta este Chromecast no da para tanta calidad, la próxima empieza con menos. Y se apunta cómo ha ido. */
    private fun learn(failed: Boolean) {
        val to = device ?: return
        val movie = item ?: return
        val enough = stats.wifi()?.let { Playable.castFor(it) } ?: 0
        if (enough > quality) Prefs.saveCastQuality(to.id, enough)
        if (!Reports.on) return
        watch.pause(now())
        val detail = watch.toJson().put("ended", ended).put("path", path).put("losses", losses.size)
        for (more in listOf(stats.toJson(), about)) more.keys().forEach { detail.put(it, more.get(it)) }
        @Suppress("DEPRECATION")
        val wifi = try { (App.ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo } catch (_: Exception) { null }
        Reports.cast(detail.put("model", to.model.take(40)).put("quality", quality).put("failed", failed).put("seen", seen)
            .put("from", if (Disk.owns((copy ?: movie).id)) "phone" else "pc")
            .put("phone_mhz", wifi?.frequency ?: 0).put("phone_signal", wifi?.rssi ?: 0).put("phone_link_mbps", wifi?.linkSpeed ?: 0))
    }

    private fun changed() {
        CastService.update()
        onChange?.invoke()
    }

    private fun now() = System.nanoTime() / 1_000_000

    private fun type(file: Uri) = if (App.ctx.contentResolver.getType(file) == "video/webm") "video/webm" else "video/mp4"

    /** La misma película o episodio en el PC, por el minuto en que se iba en el móvil. Null si no está o no se llega al PC. */
    private suspend fun onPc(movie: Item): Item? {
        if (!Prefs.loggedIn) return null
        return try {
            Movies.same(movie, Jellyfin.items(if (movie.type == "Episode") "Episode" else "Movie"))?.copy(positionTicks = movie.positionTicks)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** La pista de sonido del PC en el idioma de la copia del móvil. Null si allí no está en ese idioma. */
    private suspend fun audioLike(file: Uri, there: Item): Int? = try {
        val extractor = MediaExtractor()
        val languages = try {
            extractor.setDataSource(App.ctx, file, null)
            (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .filter { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                .mapNotNull { it.getString(MediaFormat.KEY_LANGUAGE) }.filter { it.isNotEmpty() && it != "und" }
        } catch (_: Exception) {
            emptyList()
        } finally {
            extractor.release()
        }
        Jellyfin.audioTrack(there.id, languages.ifEmpty { listOf("spa") })
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** La calidad de la guardada en el móvil, que va tal cual. */
    private fun picture(file: Uri, ticks: Long): String {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(App.ctx, file, null)
            val video = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .first { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            Playable.picture(video.getInteger(MediaFormat.KEY_WIDTH), if (ticks > 0) size(file) * 8 / maxOf(1, ticks / 10_000_000) else 0)
        } catch (_: Exception) {
            ""
        } finally {
            extractor.release()
        }
    }

    private fun size(file: Uri): Long = try {
        App.ctx.contentResolver.openAssetFileDescriptor(file, "r")?.use { it.length } ?: 0
    } catch (_: Exception) {
        0
    }

    /** Si el Chromecast sabe leer el archivo tal cual: el móvil no puede convertirlo. */
    private fun fits(file: Uri): Boolean {
        val kind = App.ctx.contentResolver.getType(file)
        if (kind !in listOf("video/mp4", "video/x-m4v", "video/webm")) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(App.ctx, file, null)
            extractor.trackCount > 0 && (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }.all { f ->
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                when {
                    mime.startsWith("video/") -> mime in VIDEO && f.getInteger(MediaFormat.KEY_WIDTH) <= 1920
                    mime.startsWith("audio/") -> mime in AUDIO
                    else -> true
                }
            }
        } catch (_: Exception) {
            false
        } finally {
            extractor.release()
        }
    }

    private val VIDEO = listOf("video/avc", "video/x-vnd.on2.vp8")
    private val AUDIO = listOf("audio/mp4a-latm", "audio/mpeg", "audio/vorbis", "audio/opus")
    private const val UNFIT = "Esta copia guardada en el móvil está en un formato que el Chromecast no entiende, y no la encuentro en el PC. En el móvil sí se puede ver."
    private const val PROGRESS = 10_000L
    private const val SETTLING = 10_000L

    /** Busca los Chromecast del wifi. Se van diciendo según contestan. */
    class Search(private val onFound: (Device) -> Unit) : NsdManager.DiscoveryListener {
        private val nsd = App.ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
        private val handler = Handler(Looper.getMainLooper())
        private val queue = ArrayDeque<NsdServiceInfo>() // Android solo pregunta de uno en uno
        private var asking = false
        private var on = false

        fun start() {
            on = true
            try { nsd.discoverServices("_googlecast._tcp", NsdManager.PROTOCOL_DNS_SD, this) } catch (_: Exception) { on = false }
        }

        fun stop() {
            if (on) try { nsd.stopServiceDiscovery(this) } catch (_: Exception) { }
            on = false
            queue.clear()
        }

        private fun next() {
            val info = if (asking || !on) return else queue.removeFirstOrNull() ?: return
            asking = true
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) = done(null)
                override fun onServiceResolved(info: NsdServiceInfo) = done(read(info))
                private fun done(device: Device?) {
                    handler.post {
                        asking = false
                        if (on && device != null) onFound(device)
                        next()
                    }
                }
            })
        }

        @Suppress("DEPRECATION")
        private fun read(info: NsdServiceInfo): Device? {
            fun text(name: String) = info.attributes[name]?.decodeToString().orEmpty()
            val sound = text("ca").toIntOrNull()?.let { it and 1 == 0 } ?: false // un altavoz, sin pantalla
            val host = info.host?.hostAddress ?: return null
            return if (sound) null else Device(text("id").ifEmpty { info.serviceName }, text("fn").ifEmpty { "Chromecast" }, host, info.port, text("md"))
        }

        override fun onServiceFound(info: NsdServiceInfo) { handler.post { queue += info; next() } }
        override fun onServiceLost(info: NsdServiceInfo) {}
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onStartDiscoveryFailed(type: String, error: Int) { on = false }
        override fun onStopDiscoveryFailed(type: String, error: Int) {}
    }
}
