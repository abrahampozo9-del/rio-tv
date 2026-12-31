package tv.aliosa

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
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
import kotlinx.coroutines.withContext

/** PÓDCAST: lo que está a medias, los que se siguen y los más escuchados por temas. También el resultado de buscar. */
class PodcastsActivity : Screen() {

    private var popular = emptyList<Row>()
    private var found: Row? = null // lo que se ha buscado; Atrás vuelve a lo de siempre
    private var shown: List<Row>? = null
    private var opened: Pair<String?, String>? = null // fila y tarjeta por la que se va
    private var job: Job? = null
    private lateinit var heading: Heading

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_podcasts)
        // Alto fijo: así las filas no saltan cuando cambia el texto de arriba
        if (!Phone.on) findViewById<View>(R.id.header).layoutParams.height = ((if (Prefs.bigText) 238 else 222) * resources.displayMetrics.density).toInt()
        findViewById<RecyclerView>(R.id.rows).run {
            layoutManager = RowsLayoutManager(context)
            isFocusable = false
        }
        heading = Heading(findViewById(R.id.header), brief = true)
        heading.text("PÓDCAST")
        if (Prefs.bigText) findViewById<TextView>(R.id.overview).maxLines = 2
        findViewById<View>(R.id.search).setOnClickListener { askWords() }
    }

    override fun onStart() {
        super.onStart()
        if (popular.isNotEmpty() || found != null) show() // lo que se ha escuchado o seguido mientras tanto
        if (popular.isEmpty() && job?.isActive != true) job = CoroutineScope(Dispatchers.Main).launch { while (!load()) delay(10_000) }
    }

    override fun onStop() {
        job?.cancel()
        super.onStop()
    }

    /** Falso si no ha llegado nada y conviene probar otra vez. */
    private suspend fun load(): Boolean {
        popular = coroutineScope {
            val ivoox = async { orNothing { Podcasts.ivoox().filter { it.topics.isNotEmpty() } } }
            val rows = Podcasts.TOPICS.map { (_, topic) -> async { orNothing { Podcasts.top(topic) } } }.awaitAll()
            val theirs = ivoox.await()
            withContext(Dispatchers.Default) { Podcasts.mix(rows, theirs) }.filter { it.second.isNotEmpty() }.map { (title, all) -> row(title, all) }
        }
        findViewById<View>(R.id.loading).visibility = View.GONE
        if (found == null) show()
        return popular.isNotEmpty()
    }

    /** Si una lista falla, las demás salen igual. */
    private suspend fun orNothing(ask: suspend () -> List<Podcast>) = try {
        ask()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    private fun row(title: String, all: List<Podcast>) = Row(title, all.map { Card(it.id, it.title, it.image, 0, it) }, R.layout.card_podcast)

    private fun show() {
        val rows = found?.let { listOf(it) } ?: (listOf(
            Row("Seguir escuchando", Podcasts.started.map { Card(it.episode.id, it.episode.title, it.podcast.image, it.percent, it) }, R.layout.card_podcast),
            row("Los que sigues", Podcasts.followed)
        ).filter { it.cards.isNotEmpty() } + popular)
        status(if (popular.isEmpty() && found == null) Podcasts.OFFLINE else "")
        if (rows == shown) return
        shown = rows
        val r = rows.indexOfFirst { it.title == opened?.first }.coerceAtLeast(0)
        val c = rows.getOrNull(r)?.cards?.indexOfFirst { it.id == opened?.second } ?: 0
        val list = findViewById<RecyclerView>(R.id.rows)
        list.adapter = RowsAdapter(rows, Spot(r, c.coerceAtLeast(0)), { row, card ->
            opened = row.title to card.id
            if (!Phone.on) showHero(card) // en el móvil, arriba solo va el nombre de la pantalla
        }, ::open)
        list.scrollToPosition(r)
    }

    private fun status(text: String) = findViewById<TextView>(R.id.status).run {
        this.text = text
        visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showHero(card: Card) = when (val what = card.value) {
        is Listening -> heading.show(what.episode.title, listOfNotNull(what.podcast.title, what.left).joinToString("  ·  "), ListenActivity.plain(what.episode.about))
        is Podcast -> heading.show(what.title, what.facts, ListenActivity.plain(what.about))
        else -> Unit
    }

    private fun open(row: Row, card: Card) {
        opened = row.title to card.id
        startActivity(when (val what = card.value) {
            is Listening -> what.intent(this)
            else -> Intent(this, PodcastActivity::class.java).putExtra("podcast", (what as Podcast).toJson().toString())
        })
    }

    private fun askWords() {
        val field = EditText(this).apply {
            hint = "Nombre del pódcast o dirección de su RSS"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val margin = (24 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply {
            setPadding(margin, margin / 2, margin, 0)
            addView(field)
        }
        val dialog = AlertDialog.Builder(this).setTitle("Buscar un pódcast").setView(box)
            .setPositiveButton("Buscar") { _, _ -> search(field.text.toString()) }.setNegativeButton("Cancelar", null).create()
        field.setOnEditorActionListener { _, _, _ ->
            dialog.dismiss()
            search(field.text.toString())
            true
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        field.requestFocus()
    }

    private fun search(words: String) {
        if (words.isBlank()) return
        job?.cancel()
        findViewById<View>(R.id.loading).visibility = View.VISIBLE
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                val all = Podcasts.search(words)
                if (all.isEmpty()) status("No se ha encontrado «${words.trim()}». Prueba con menos palabras.") else {
                    found = row("Resultados de «${words.trim()}»", all)
                    opened = null
                    show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status(
                    if ("://" in words) "En esa dirección no hay ningún pódcast, o no contesta." else "No se ha podido buscar. Mira la conexión a internet."
                )
            }
            findViewById<View>(R.id.loading).visibility = View.GONE
            if (popular.isEmpty()) while (!load()) delay(10_000)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (found == null) @Suppress("DEPRECATION") return super.onBackPressed()
        found = null
        opened = null
        show()
    }
}
