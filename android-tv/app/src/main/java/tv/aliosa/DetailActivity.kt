package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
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

class DetailActivity : Screen() {

    private lateinit var item: Item
    private lateinit var heading: Heading
    private var shownEpisodes: List<Item>? = null
    private var openedId: String? = null
    private var casting = false // el próximo episodio que se toque va al Chromecast
    private var loadJob: Job? = null
    private var trailer: Trailer? = null
    private var trailerJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        item = Item.from(intent.getBundleExtra("item")!!)
        heading = Heading(findViewById(R.id.info))
        heading.show(item)
        findViewById<TextView>(R.id.overview).maxLines =
            if (Phone.on && item.type == "Series") 3 else if (Prefs.bigText) 4 else 6 // para que los botones quepan siempre
        CoroutineScope(Dispatchers.Main).launch {
            Images.load(Movies.backdrop(item), findViewById(R.id.backdrop), 1280, onFail = ::showPoster)
        }
        val play = findViewById<Button>(R.id.play)
        findViewById<Button>(R.id.cast)?.setOnClickListener {
            when {
                casting -> showCasting(false)
                item.type == "Series" -> showCasting(true) // falta saber qué episodio
                else -> castItem(item)
            }
        }
        findViewById<RecyclerView>(R.id.episodes).layoutManager = LinearLayoutManager(this)

        if (item.type == "Series") {
            findViewById<View>(R.id.buttons).visibility = View.GONE
            findViewById<View>(R.id.episodes).visibility = View.VISIBLE
        } else {
            showPosition()
            play.setOnClickListener { playItem(item) }
            findViewById<View>(R.id.restart).setOnClickListener { playItem(item.copy(positionTicks = 0, playedPercentage = null)) }
            focus(play)
            // La dirección del tráiler la guarda el servidor: las del disco no tienen
            if (!Disk.owns(item.id)) trailer = Trailer(findViewById(R.id.trailer), findViewById(R.id.poster))
        }
    }

    /** Al volver del reproductor se pregunta al servidor por dónde se quedó. */
    override fun onResume() {
        super.onResume()
        loadJob?.cancel()
        loadJob = CoroutineScope(Dispatchers.Main).launch {
            try {
                if (item.type == "Series") {
                    showEpisodes(Movies.episodes(item.id))
                } else {
                    item = Movies.item(item.id)
                    heading.show(item) // ahora también se sabe la calidad de la imagen
                    showPosition()
                    Ready.soon(item)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Una película se puede intentar ver igual; una serie sin episodios no dice nada
                if (item.type == "Series" && shownEpisodes == null) {
                    heading.overview(Movies.explain(item.id, e))
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Ready.enter()
        // Solo la primera vez: al volver de la película ya se sabe de qué va
        if (trailer != null && trailerJob == null) trailerJob = CoroutineScope(Dispatchers.Main).launch {
            delay(1000) // quien entra y le da a Reproducir no espera por él
            try {
                trailer?.play(Trailer.choose(Jellyfin.trailers(item.id)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sin tráiler, la ficha queda como siempre
            }
        }
    }

    /** La película necesita el vídeo, el sonido y la memoria que usa el tráiler. */
    override fun onPause() {
        loadJob?.cancel() // si contestara ahora, cargaría la película otra vez por detrás de la que se está viendo
        trailerJob?.cancel()
        trailer?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        Ready.leave()
    }

    /** Una película sin imagen de fondo: se enseña su cartel. En las series, ese sitio es de los episodios. */
    private fun showPoster() {
        if (item.type == "Series" || Disk.owns(item.id)) return
        val poster = findViewById<ImageView>(R.id.poster)
        Images.load(Jellyfin.posterUrl(item), poster) { poster.visibility = View.VISIBLE }
    }

    private fun showPosition() {
        val started = item.positionTicks > 0
        findViewById<Button>(R.id.play).text = if (started) "Continuar" else "Reproducir"
        // Si se estaba en «Desde el principio» y desaparece, el foco vuelve a «Reproducir»
        val restart = findViewById<View>(R.id.restart)
        if (!started && restart.isFocused) findViewById<View>(R.id.play).requestFocus()
        restart.visibility = if (started) View.VISIBLE else View.GONE
        findViewById<View>(R.id.watched).visibility = if (started && item.left != null) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.left).text = item.left ?: ""
        findViewById<ProgressBar>(R.id.progress).progress = item.progressPercent
    }

    private fun showEpisodes(eps: List<Item>) {
        if (eps == shownEpisodes) return
        shownEpisodes = eps
        // Lo último que se abrió; si no, por donde se iba
        val focus = maxOf(0, eps.indexOf(eps.firstOrNull { it.id == openedId } ?: Ready.upNext(eps)))
        val list = findViewById<RecyclerView>(R.id.episodes)
        list.adapter = EpisodeAdapter(eps, focus, Ready::soon) { ep ->
            openedId = ep.id
            if (casting) castItem(ep) else playItem(ep)
        }
        list.scrollToPosition(focus)
    }

    private fun showCasting(on: Boolean) {
        casting = on
        findViewById<Button>(R.id.cast).text = if (on) "Toca el episodio que quieras ver" else "Ver en el Chromecast"
    }

    private fun castItem(movie: Item) {
        showCasting(false)
        val same = Cast.active && Cast.item?.id == movie.id // ya se está viendo: solo el mando
        startActivity(Intent(this, CastActivity::class.java).apply { if (!same) putExtra("item", movie.toBundle()) })
    }

    private fun playItem(item: Item) {
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("item", item.toBundle()))
    }
}

class EpisodeAdapter(
    private val items: List<Item>,
    private var focusPosition: Int,
    private val onFocus: (Item) -> Unit,
    private val onClick: (Item) -> Unit
) : RecyclerView.Adapter<EpisodeAdapter.Holder>() {

    private val seasons = items.map { it.parentIndexNumber }.distinct().size > 1

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val season: TextView = v.findViewById(R.id.season)
        val row: View = v.findViewById(R.id.row)
        val number: TextView = v.findViewById(R.id.number)
        val image: ImageView = v.findViewById(R.id.image)
        val progress: ProgressBar = v.findViewById(R.id.progress)
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val ep = items[position]
        // El nombre de la temporada, encima de su primer episodio
        val first = seasons && (position == 0 || items[position - 1].parentIndexNumber != ep.parentIndexNumber)
        holder.season.visibility = if (first) View.VISIBLE else View.GONE
        holder.season.text = when (ep.parentIndexNumber) {
            null -> "Otros episodios"
            0 -> "Especiales"
            else -> "Temporada ${ep.parentIndexNumber}"
        }
        holder.number.text = ep.indexNumber?.toString() ?: ""
        holder.name.text = ep.indexNumber?.let { "$it. ${ep.name}" } ?: ep.name
        holder.sub.text = ep.left ?: listOfNotNull(
            ep.length, "Visto".takeIf { ep.played }
        ).joinToString("  ·  ")
        holder.sub.visibility = if (holder.sub.text.isEmpty()) View.GONE else View.VISIBLE
        holder.progress.visibility = if (ep.progressPercent in 1..99) View.VISIBLE else View.GONE
        holder.progress.progress = ep.progressPercent
        Images.load(if (Disk.owns(ep.id)) null else ep.still?.let { Jellyfin.wideUrl(ep) }, holder.image)
        holder.row.contentDescription = holder.name.text
        holder.row.setOnClickListener { onClick(ep) }
        holder.row.setOnFocusChangeListener { _, focused -> if (focused) onFocus(ep) }
        if (position == focusPosition) {
            focusPosition = -1
            holder.row.post { holder.row.requestFocus() }
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.image.tag = null
    }
}
