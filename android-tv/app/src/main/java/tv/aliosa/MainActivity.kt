package tv.aliosa

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextClock
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Inicio: TV y CINE SERIES en grande y, debajo, CÁMARA, PÓDCAST y AJUSTES. Cada una cuenta por dónde se iba. */
class MainActivity : Screen() {

    private var cineJob: Job? = null
    private var tvJob: Job? = null
    private var accessJob: Job? = null
    private var news: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Prefs.loggedIn && !Prefs.disk && !Prefs.onlyTv) {
            startActivity(Intent(this, if (Tunnel.on) AccessActivity::class.java else SettingsActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        option(R.id.tv, LiveActivity::class.java)
        option(R.id.cine, CatalogActivity::class.java)
        option(R.id.camera, CameraActivity::class.java, 1.03f)
        option(R.id.podcasts, PodcastsActivity::class.java, 1.03f)
        option(R.id.settings, SettingsActivity::class.java)
        val pattern = DateFormat.getBestDateTimePattern(Locale("es"), "EEEEdMMMM")
        findViewById<TextClock>(R.id.date).apply { format12Hour = pattern; format24Hour = pattern }
        focus(findViewById(R.id.tv))
        if (savedInstanceState == null) Images.trimDisk()
    }

    /** Al volver de ver algo, lo que se cuenta aquí ya es otra cosa. */
    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        cineJob = CoroutineScope(Dispatchers.Main).launch {
            try {
                val started = Movies.started()
                findViewById<TextView>(R.id.cineInfo).text = started?.title ?: "Tus películas y series"
                showMore(R.id.cineMore, started?.let { it.left ?: "Seguir viendo" })
                showProgress(R.id.cineProgress, started?.progressPercent ?: 0)
                // Se decora con lo que se está viendo o lo último añadido; si el PC está apagado, se queda el color
                val item = started ?: (if (Prefs.loggedIn) Jellyfin.latest() else null) ?: return@launch
                Images.load(Movies.backdrop(item), findViewById<ImageView>(R.id.cineImage), 960, keepOld = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        // Si el dueño del PC le ha quitado el permiso a este móvil, hay que volver a pedirlo
        if (Tunnel.on && Prefs.loggedIn) accessJob = CoroutineScope(Dispatchers.Main).launch {
            while (true) {
                val state = withContext(Dispatchers.IO) { Tunnel.state() }
                if (state.ready) return@launch
                if (state.needsOk) return@launch startActivity(Intent(this@MainActivity, AccessActivity::class.java))
                delay(1000)
            }
        }
        // Mientras se elige, se van preparando los canales y la programación: así TV se abre al momento
        tvJob = CoroutineScope(Dispatchers.Main).launch {
            delay(500)
            try {
                val channels = Live.load().flatMap { it.channels }
                Guide.load()
                val last = channels.firstOrNull { it.name == Prefs.lastChannel } ?: return@launch
                while (true) {
                    showChannel(last)
                    delay(60_000)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        news = News.show(this) ?: news
        // De una en una: si ya hay un aviso, se pregunta la próxima vez
        if (Prefs.askShare && Reports.available && news?.isShowing != true && !Reports.asking) Reports.ask(this)
    }

    override fun onDestroy() {
        news?.dismiss()
        super.onDestroy()
    }

    override fun onStop() {
        cineJob?.cancel()
        tvJob?.cancel()
        accessJob?.cancel()
        super.onStop()
    }

    private fun showChannel(channel: Channel) {
        val now = Guide.now(channel.guide)
        findViewById<TextView>(R.id.tvInfo).text = now?.title ?: Live.label(channel)
        showMore(R.id.tvMore, now?.let { "${Live.label(channel)}  ·  hasta las ${Guide.hour(it.end)}" })
        findViewById<View>(R.id.tvLive).visibility = View.VISIBLE
        showProgress(R.id.tvProgress, now?.progress() ?: 0)
        val logo = findViewById<ImageView>(R.id.tvImage)
        Images.load(channel.logo, logo, onFail = { logo.visibility = View.GONE }) { bmp ->
            logo.background.mutate().setTint(Images.background(channel.logo, bmp) ?: Color.parseColor("#E60A0D13"))
            logo.visibility = View.VISIBLE
        }
    }

    private fun showMore(id: Int, text: String?) = findViewById<TextView>(id).run {
        this.text = text
        visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun showProgress(id: Int, percent: Int) = findViewById<ProgressBar>(id).run {
        visibility = if (percent in 1..99) View.VISIBLE else View.GONE
        progress = percent
    }

    private fun option(id: Int, screen: Class<*>, zoom: Float = 1.05f) {
        val v = findViewById<View>(id)
        zoomOnFocus(v, zoom)
        v.setOnClickListener {
            // Entró a ver la tele sin esperar el permiso: las películas lo necesitan
            val pending = id == R.id.cine && Tunnel.on && !Prefs.loggedIn && !Prefs.disk
            startActivity(Intent(this, if (pending) AccessActivity::class.java else screen))
        }
    }
}
