package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** TV: entra directamente en el último canal que se vio; con Atrás sale la lista de canales. */
class LiveActivity : Screen() {

    private var loadJob: Job? = null
    private var rows: List<Row> = emptyList()
    private var sections: List<Section> = emptyList() // la de cada fila
    private var focused: Channel? = null
    private var opened = false
    private var loadedAt = 0L
    private val clock = Handler(Looper.getMainLooper())

    /** Con la lista delante, el programa y su raya se ponen al día solos. */
    private val minute = object : Runnable {
        override fun run() {
            showNow()
            clock.postDelayed(this, 60_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live)
        opened = savedInstanceState != null
        // Alto fijo: así la lista no salta cuando un canal no tiene programación
        if (!Phone.on) findViewById<View>(R.id.header).layoutParams.height = textDp(152)
        val list = findViewById<RecyclerView>(R.id.rows)
        list.layoutManager = RowsLayoutManager(this)
        list.isFocusable = false
    }

    /** Se carga al entrar; si falla, se insiste mientras la pantalla esté delante. */
    override fun onResume() {
        super.onResume()
        clock.postDelayed(minute, 60_000)
        // La app puede quedarse abierta días con la tele en reposo: la lista se renueva
        if (rows.isNotEmpty() && SystemClock.elapsedRealtime() - loadedAt > RELOAD_MS) rows = emptyList()
        if (Phone.on && rows.isNotEmpty()) {
            showNow()
            return
        }
        if (rows.isNotEmpty()) {
            // Se vuelve de ver la tele: el foco va al canal que se estaba viendo
            val last = lastSpot()?.let { rows[it.row].cards[it.card].value }
            if (last != null && last != focused) show()
            else focused?.let { showProgramme(it) }
            return
        }
        if (loadJob?.isActive == true) return
        val status = findViewById<TextView>(R.id.status)
        loadJob = CoroutineScope(Dispatchers.Main).launch {
            while (rows.isEmpty()) {
                try {
                    fill(Live.load())
                    loadedAt = SystemClock.elapsedRealtime()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    findViewById<View>(R.id.loading).visibility = View.GONE
                    // Recién encendida, la tele puede tardar en tener conexión: se sigue probando
                    status.text = "No se pudo cargar la lista de canales. Revisa la conexión a internet. " +
                        "Sigo intentándolo… (${e.message})"
                    delay(5000)
                }
            }
            status.visibility = View.GONE
            findViewById<View>(R.id.loading).visibility = View.GONE
            show()
            if (!opened && !Phone.on) lastSpot()?.let { play(it) }
            opened = true
            Guide.load()
            showNow()
        }
    }

    override fun onPause() {
        clock.removeCallbacksAndMessages(null)
        super.onPause()
    }

    override fun onStop() {
        if (rows.isEmpty()) loadJob?.cancel() // sin nadie delante no se insiste
        super.onStop()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    /** «Los de siempre» se ve entero, en varias líneas; las demás categorías, en una fila cada una. */
    private fun fill(all: List<Section>) {
        val pairs = all.flatMap { section ->
            val cards = section.channels.map { Card(it.name, Live.label(it), it.logo, 0, it) }
            val lines = if (section.title == Live.FAVOURITES) cards.chunked(if (Phone.on) 1 else PER_LINE) else listOf(cards)
            val layout = if (Phone.on && section.title == Live.FAVOURITES) R.layout.card_channel_line else R.layout.card_channel
            lines.mapIndexed { i, line ->
                Row(if (i == 0) section.title else null, line, layout) to section
            }
        }
        rows = pairs.map { it.first }
        sections = pairs.map { it.second }
    }

    private fun show() {
        if (Phone.on) {
            showPhone()
            return
        }
        val spot = lastSpot() ?: Spot(0, 0)
        val list = findViewById<RecyclerView>(R.id.rows)
        list.adapter = RowsAdapter(rows, spot, { _, card ->
            focused = card.value as Channel
            showProgramme(card.value)
        }) { row, card -> play(Spot(rows.indexOfFirst { it === row }, row.cards.indexOf(card))) }
        list.scrollToPosition(spot.row)
    }

    private fun showNow() {
        if (Phone.on) (findViewById<RecyclerView>(R.id.rows).adapter as? RowsAdapter)?.refreshProgrammes()
        else focused?.let { showProgramme(it) }
    }

    /** En el móvil cada canal dice qué echa, y arriba hay un botón por categoría para ir a ella. */
    private fun showPhone() {
        val list = findViewById<RecyclerView>(R.id.rows)
        list.adapter = RowsAdapter(rows, null) { row, card ->
            play(Spot(rows.indexOfFirst { it === row }, row.cards.indexOf(card)))
        }
        val bar = findViewById<ViewGroup>(R.id.sections)
        bar.removeAllViews()
        rows.forEachIndexed { i, row ->
            if (row.title == null) return@forEachIndexed
            val button = layoutInflater.inflate(R.layout.button_option, bar, false) as Button
            button.text = row.title
            button.setOnClickListener {
                list.stopScroll()
                (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(i, 0)
            }
            bar.addView(button)
        }
    }

    /** Dónde está el último canal visto, en la misma lista desde la que se vio si aún existe. */
    private fun lastSpot(): Spot? {
        val name = Prefs.lastChannel ?: return null
        val found = rows.indices.mapNotNull { r ->
            rows[r].cards.indexOfFirst { it.id == name }.takeIf { it >= 0 }?.let { Spot(r, it) }
        }
        return found.firstOrNull { sections[it.row].title == Prefs.lastSection } ?: found.firstOrNull()
    }

    private fun showProgramme(ch: Channel) {
        val now = Guide.now(ch.guide)
        val next = Guide.next(ch.guide)
        findViewById<TextView>(R.id.title).text = Live.label(ch)
        findViewById<TextView>(R.id.meta).text = now?.title ?: "En directo"
        findViewById<View>(R.id.onAir).visibility = if (now == null) View.INVISIBLE else View.VISIBLE
        findViewById<TextView>(R.id.overview).text = next?.let { "Después: ${it.title}" } ?: ""
        if (now == null) return
        findViewById<TextView>(R.id.from).text = Guide.hour(now.start)
        findViewById<TextView>(R.id.to).text = Guide.hour(now.end)
        findViewById<ProgressBar>(R.id.progress).progress = now.progress()
    }

    private fun play(spot: Spot) {
        val section = sections[spot.row]
        val ch = rows[spot.row].cards[spot.card].value as Channel
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("liveSection", section.title)
            putExtra("liveNames", ArrayList(section.channels.map { Live.label(it) }))
            putExtra("liveKeys", ArrayList(section.channels.map { it.name }))
            putExtra("liveIds", ArrayList(section.channels.map { it.guide }))
            putExtra("liveLogos", ArrayList(section.channels.map { it.logo }))
            putExtra("liveStreams", ArrayList(section.channels.map { Stream.listToJson(it.streams) }))
            putExtra("liveIndex", section.channels.indexOf(ch).coerceAtLeast(0))
        })
    }

    private companion object {
        const val PER_LINE = 6
        const val RELOAD_MS = 6 * 3_600_000L
    }
}
