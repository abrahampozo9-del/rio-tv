package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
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
    private var shownEpisodes: List<Item>? = null
    private var openedId: String? = null
    private var loadJob: Job? = null
    private var trailer: Trailer? = null
    private var trailerJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        item = LibraryActivity.itemFromBundle(intent.getBundleExtra("item")!!)
        findViewById<TextView>(R.id.name).text = item.seriesName ?: item.name
        findViewById<TextView>(R.id.meta).text = item.details
        findViewById<TextView>(R.id.overview).text = item.overview ?: ""
        if (Prefs.bigText) { // para que el botón quepa siempre
            findViewById<TextView>(R.id.name).maxLines = 2
            findViewById<TextView>(R.id.overview).maxLines = 4
        }
        CoroutineScope(Dispatchers.Main).launch {
            Images.load(Movies.backdrop(item), findViewById(R.id.backdrop), 960)
        }
        val play = findViewById<Button>(R.id.play)
        findViewById<RecyclerView>(R.id.episodes).layoutManager = LinearLayoutManager(this)

        if (item.type == "Series") {
            play.visibility = View.GONE
        } else {
            showPosition()
            play.setOnClickListener { playItem(item) }
            play.requestFocus()
            // La dirección del tráiler la guarda el servidor: las del disco no tienen
            if (!Disk.owns(item.id)) trailer = Trailer(findViewById(R.id.trailer))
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
                    showPosition()
                    Ready.soon(item)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Una película se puede intentar ver igual; una serie sin episodios no dice nada
                if (item.type == "Series" && shownEpisodes == null) {
                    findViewById<TextView>(R.id.overview).text = Movies.explain(item.id, e)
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

    private fun showPosition() {
        val min = item.positionTicks / 10_000_000 / 60
        findViewById<Button>(R.id.play).text =
            if (item.positionTicks > 0) "▶  Continuar (min $min)" else "▶  Reproducir"
    }

    private fun showEpisodes(eps: List<Item>) {
        if (eps == shownEpisodes) return
        shownEpisodes = eps
        // Lo último que se abrió; si no, por donde se iba
        val focus = maxOf(0, eps.indexOf(eps.firstOrNull { it.id == openedId } ?: Ready.upNext(eps)))
        val list = findViewById<RecyclerView>(R.id.episodes)
        list.adapter = EpisodeAdapter(eps, focus, Ready::soon) { ep ->
            openedId = ep.id
            playItem(ep)
        }
        list.scrollToPosition(focus)
    }

    private fun playItem(item: Item) {
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("item", LibraryActivity.itemToBundle(item)))
    }
}

class EpisodeAdapter(
    private val items: List<Item>,
    private var focusPosition: Int,
    private val onFocus: (Item) -> Unit,
    private val onClick: (Item) -> Unit
) : RecyclerView.Adapter<EpisodeAdapter.Holder>() {

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
        val logo: ImageView = v.findViewById(R.id.logo)
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_row, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val ep = items[position]
        val tag = listOfNotNull(
            ep.parentIndexNumber?.let { "T$it" },
            ep.indexNumber?.let { "E$it" }
        ).joinToString(" ")
        holder.name.text = if (tag.isEmpty()) ep.name else "$tag · ${ep.name}"
        holder.sub.text = when {
            ep.progressPercent in 1..99 -> "Empezado (${ep.progressPercent}%)"
            ep.played -> "Visto"
            else -> ""
        }
        holder.sub.visibility = if (holder.sub.text.isEmpty()) View.GONE else View.VISIBLE
        holder.logo.visibility = View.GONE
        holder.itemView.setOnClickListener { onClick(ep) }
        holder.itemView.setOnFocusChangeListener { _, focused -> if (focused) onFocus(ep) }
        if (position == focusPosition) {
            focusPosition = -1
            holder.itemView.post { holder.itemView.requestFocus() }
        }
    }
}
