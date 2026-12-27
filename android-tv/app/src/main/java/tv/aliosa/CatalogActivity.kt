package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_rows)
        // Alto fijo: así las filas no saltan cuando cambia el texto de arriba
        findViewById<View>(R.id.header).layoutParams.height = (232 * resources.displayMetrics.density).toInt()
        findViewById<RecyclerView>(R.id.rows).apply {
            layoutManager = RowsLayoutManager(context)
            isFocusable = false
        }
        findViewById<TextView>(R.id.title).text = "CINE SERIES"
        findViewById<TextView>(R.id.status).text = "Cargando…"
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
        if (!serverDone) try {
            server = serverRows()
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
            if (shown == null) findViewById<TextView>(R.id.status).text = Jellyfin.explain(failed)
        } else {
            show(server.orEmpty() + disk)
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
        return listOf(
            row("Continuar viendo", resume), row("Películas", movies), row("Series", series)
        ).filter { it.cards.isNotEmpty() }
    }

    private suspend fun diskRows(): List<Row> {
        val disk = try {
            Disk.library()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList() // el disco se acaba de quitar
        }
        fun row(title: String, items: List<Item>) = Row(
            // Con servidor, las filas de los dos no pueden llamarse igual
            if (Prefs.loggedIn) "$title · Disco USB" else title,
            items.map { Card(it.id, it.seriesName ?: it.name, disk.image(it), it.progressPercent, it) },
            R.layout.card_frame
        )
        return listOf(
            row("Continuar viendo", disk.resume), row("Películas", disk.movies), row("Series", disk.series)
        ).filter { it.cards.isNotEmpty() }
    }

    private fun show(rows: List<Row>) {
        val status = findViewById<TextView>(R.id.status)
        status.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        status.text = if (Prefs.disk) Disk.explain() else "Aún no hay películas ni series en tu servidor."
        if (rows == shown) return
        val before = shown
        shown = rows
        val spot = spot(rows, before)
        val list = findViewById<RecyclerView>(R.id.rows)
        list.adapter = RowsAdapter(rows, spot, { r, c ->
            opened = r.title to c.id
            showHero(c.value as Item)
        }, ::open)
        list.scrollToPosition(spot.row)
        if (rows.isEmpty()) clearHero()
    }

    private fun clearHero() {
        handler.removeCallbacksAndMessages(null)
        heroJob?.cancel()
        findViewById<TextView>(R.id.title).text = "CINE SERIES"
        findViewById<TextView>(R.id.meta).text = ""
        findViewById<TextView>(R.id.overview).text = ""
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

    private fun row(title: String, items: List<Item>) = Row(title, items.map {
        // De un episodio se enseña la carátula de su serie
        Card(it.id, it.seriesName ?: it.name, Jellyfin.imageUrl(it.seriesId ?: it.id), it.progressPercent, it)
    }, R.layout.card_poster)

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
        findViewById<TextView>(R.id.title).text = item.seriesName ?: item.name
        findViewById<TextView>(R.id.meta).text = item.details
        findViewById<TextView>(R.id.overview).text = item.overview ?: ""
        // Al pasar deprisa por las carátulas no se pide el fondo de cada una
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            heroJob?.cancel()
            heroJob = CoroutineScope(Dispatchers.Main).launch {
                Images.load(Movies.backdrop(item), findViewById<ImageView>(R.id.backdrop), 960, keepOld = true)
            }
        }, 250)
        Ready.soon(item)
    }

    private fun open(row: Row, card: Card) {
        opened = row.title to card.id
        startActivity(Intent(this, DetailActivity::class.java)
            .putExtra("item", LibraryActivity.itemToBundle(card.value as Item)))
    }
}
