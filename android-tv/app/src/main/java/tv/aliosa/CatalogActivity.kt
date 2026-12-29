package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** CINE SERIES: arriba lo que está enfocado; debajo, filas de carátulas. */
class CatalogActivity : Screen() {

    private var shown: List<Row>? = null
    private var opened: Pair<String?, String>? = null // fila y tarjeta por la que se va
    private var server: List<Row>? = null // lo último que dijo el servidor
    private var serverDone = false
    private var problem: Exception? = null // por qué no contesta el servidor
    private var loadJob: Job? = null
    private var heroJob: Job? = null
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var heading: Heading

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_catalog)
        // Alto fijo: así las filas no saltan cuando cambia el texto de arriba
        if (!Phone.on) findViewById<View>(R.id.header).layoutParams.height = ((if (Prefs.bigText) 238 else 222) * resources.displayMetrics.density).toInt()
        findViewById<RecyclerView>(R.id.rows).apply {
            layoutManager = RowsLayoutManager(context)
            isFocusable = false
        }
        heading = Heading(findViewById(R.id.header), brief = true)
        heading.text("CINE SERIES")
        findViewById<View>(R.id.overview).layoutParams.width = (480 * resources.displayMetrics.density).toInt()
        if (Prefs.bigText) findViewById<TextView>(R.id.overview).maxLines = 2
        // Lo que haya descargado en el móvil sale aquí también. Se pregunta una vez; luego está en «Ajustes»
        if (Phone.on && !Prefs.askedVideos && !Prefs.disk) {
            Prefs.askedVideos = true
            if (Disk.allowed) Prefs.disk = true else requestPermissions(arrayOf(Disk.permission), 0)
        }
    }

    /** Al cerrarse la pregunta de Android vuelve onResume, que lo carga. */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (Disk.allowed) Prefs.disk = true
    }

    /** Se recarga cada vez que se vuelve, para que «Continuar viendo» esté al día. */
    override fun onResume() {
        super.onResume()
        loadJob?.cancel()
        loadJob = CoroutineScope(Dispatchers.Main).launch {
            serverDone = !Prefs.loggedIn
            // Mientras no haya nada que enseñar se insiste: el PC puede estar arrancando.
            // Con un disco se sigue mirando siempre: Android tarda en repasarlo, y se puede enchufar o quitar
            while (!load() || Prefs.disk) delay(10_000)
        }
    }

    /** Falso si no se pudo y conviene probar otra vez. */
    private suspend fun load(): Boolean {
        // Sin internet, el PC tarda en darse por perdido: lo del móvil no lo espera
        if (Phone.on && Prefs.disk && shown == null && !serverDone) diskRows().let { if (it.isNotEmpty()) show(it) }
        if (!serverDone) try {
            val began = SystemClock.elapsedRealtime()
            try {
                server = serverRows()
                Reports.server(began, server!!.sumOf { it.cards.size })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Reports.server(began, 0, e)
                throw e
            }
            serverDone = true
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e
            if (e.message == "HTTP 401") serverDone = true // hay que entrar otra vez: insistir no lo arregla
        }
        val disk = if (Prefs.disk) diskRows() else emptyList()
        // Si ya había algo en pantalla, se deja como estaba
        val failed = problem
        if (failed != null && server == null && disk.isEmpty()) {
            if (shown == null) {
                findViewById<View>(R.id.loading).visibility = View.GONE
                findViewById<TextView>(R.id.status).text = Jellyfin.explain(failed)
            }
        } else {
            show(server.orEmpty() + disk)
            if (Phone.on && failed != null && server == null) findViewById<TextView>(R.id.status).run {
                text = "El PC de las películas no contesta. Mientras, aquí tienes las de este móvil."
                visibility = View.VISIBLE
            }
        }
        return serverDone || (shown != null && !Prefs.disk)
    }

    private suspend fun serverRows(): List<Row> {
        val (resume, movies, series) = coroutineScope {
            listOf(
                async { Jellyfin.resume() },
                async { Jellyfin.items("Movie") },
                async { Jellyfin.items("Series") }
            ).awaitAll()
        }
        // Con pocas películas se ven todas de un vistazo y no hace falta
        val recent = if (movies.size < MANY) emptyList() else movies.sortedByDescending { it.added ?: "" }.take(12)
        return listOf(
            row("Continuar viendo", resume, R.layout.card_wide), row("Añadidas hace poco", recent),
            row("Películas", movies), row("Series", series)
        ).filter { it.cards.isNotEmpty() }
    }

    private suspend fun diskRows(): List<Row> {
        val disk = try {
            Disk.library().also { Reports.disk(Disk.state().name, it.videos) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList() // el disco se acaba de quitar
        }
        fun row(title: String, items: List<Item>) = Row(
            // Con servidor, las filas de los dos no pueden llamarse igual
            if (Prefs.loggedIn) "$title · ${Phone.text("Disco USB", "En este móvil")}" else title,
            items.map { Card(it.id, it.title, disk.image(it), it.progressPercent, it) },
            R.layout.card_frame
        )
        return listOf(
            row("Continuar viendo", disk.resume), row("Películas", disk.movies), row("Series", disk.series)
        ).filter { it.cards.isNotEmpty() }
    }

    private fun show(rows: List<Row>) {
        findViewById<View>(R.id.loading).visibility = View.GONE
        val status = findViewById<TextView>(R.id.status)
        status.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        status.text = when {
            Prefs.disk && !(Phone.on && Prefs.loggedIn) -> Disk.explain()
            Prefs.loggedIn -> "Aún no hay películas ni series en tu servidor."
            else -> "Todavía no hay de dónde sacar películas. En «Ajustes» puedes conectar el servidor de casa o ${Phone.text("un disco USB", "ver las de este móvil")}."
        }
        if (rows == shown) return
        val before = shown
        shown = rows
        val spot = spot(rows, before)
        val list = findViewById<RecyclerView>(R.id.rows)
        list.adapter = RowsAdapter(rows, spot, { r, c ->
            opened = r.title to c.id
            if (!Phone.on) showHero(c.value as Item) // en el móvil, arriba solo va el nombre de la pantalla
        }, ::open)
        list.scrollToPosition(spot.row)
        if (rows.isEmpty()) clearHero()
    }

    private fun clearHero() {
        handler.removeCallbacksAndMessages(null)
        heroJob?.cancel()
        heading.text("CINE SERIES")
        Images.load(null, findViewById(R.id.backdrop))
    }

    override fun onStart() {
        super.onStart()
        Ready.enter()
    }

    override fun onStop() {
        loadJob?.cancel()
        Ready.leave()
        super.onStop()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        heroJob?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun row(title: String, items: List<Item>, layout: Int = R.layout.card_poster) = Row(title, items.map {
        val image = if (layout == R.layout.card_wide) Jellyfin.wideUrl(it) else Jellyfin.posterUrl(it)
        Card(it.id, it.title, image, it.progressPercent, it)
    }, layout)

    /** Vuelve a lo último que se abrió o, si ya no está en su fila, a su hueco. */
    private fun spot(rows: List<Row>, before: List<Row>?): Spot {
        val (title, id) = opened ?: return Spot(0, 0)
        val r = rows.indexOfFirst { it.title == title }
        if (r < 0) return Spot(0, 0)
        val c = rows[r].cards.indexOfFirst { it.id == id }
        if (c >= 0) return Spot(r, c)
        val old = before?.firstOrNull { it.title == title }?.cards?.indexOfFirst { it.id == id } ?: 0
        return Spot(r, old.coerceIn(0, rows[r].cards.size - 1))
    }

    private fun showHero(item: Item) {
        heading.show(item, left = true)
        // Al pasar deprisa por las carátulas no se pide el fondo de cada una
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            heroJob?.cancel()
            heroJob = CoroutineScope(Dispatchers.Main).launch {
                Images.load(Movies.backdrop(item), findViewById(R.id.backdrop), 1280, keepOld = true)
            }
        }, 250)
        Ready.soon(item)
    }

    private fun open(row: Row, card: Card) {
        opened = row.title to card.id
        startActivity(Intent(this, DetailActivity::class.java)
            .putExtra("item", (card.value as Item).toBundle()))
    }

    private companion object {
        const val MANY = 16
    }
}
