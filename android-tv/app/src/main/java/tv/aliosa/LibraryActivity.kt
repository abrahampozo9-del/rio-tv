package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class LibraryActivity : Screen() {

    private var mode = "movies"
    private var shown: List<Item>? = null
    private var openedId: String? = null
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)
        mode = intent.getStringExtra("mode") ?: "movies"
        findViewById<TextView>(R.id.title).text = intent.getStringExtra("title") ?: "Aliosa TV"
        findViewById<RecyclerView>(R.id.grid).layoutManager = GridLayoutManager(this, 5)
        findViewById<TextView>(R.id.status).text = "Cargando…"
    }

    /** Se recarga cada vez que se vuelve a esta pantalla, para que el progreso esté al día. */
    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    private fun load() {
        val status = findViewById<TextView>(R.id.status)
        val grid = findViewById<RecyclerView>(R.id.grid)
        loadJob?.cancel()
        loadJob = CoroutineScope(Dispatchers.Main).launch {
            try {
                val items = when (mode) {
                    "resume" -> Jellyfin.resume()
                    "series" -> Jellyfin.items("Series")
                    "music" -> Jellyfin.items("Audio")
                    else -> Jellyfin.items("Movie")
                }
                val before = shown
                if (items == before) return@launch
                shown = items
                if (items.isEmpty()) {
                    grid.adapter = null
                    status.visibility = View.VISIBLE
                    status.text = when (mode) {
                        "resume" -> "Nada a medias todavía. Cuando dejes una película o serie empezada, aparecerá aquí."
                        "series" -> "Aún no hay series en tu servidor."
                        "music" -> "Aún no hay música en tu servidor."
                        else -> "Aún no hay películas en tu servidor."
                    }
                } else {
                    status.visibility = View.GONE
                    val focus = focusIndex(items, before)
                    grid.adapter = PosterAdapter(items, focus) { item -> openDetail(item) }
                    grid.scrollToPosition(focus)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Si ya había algo en pantalla, se deja como estaba
                if (shown == null) status.text = "No se pudo cargar. Revisa que el PC esté encendido y en la misma red. (${e.message})"
            }
        }
    }

    /** Deja el foco en lo último que se abrió o, si ya no está en la lista, en su hueco. */
    private fun focusIndex(items: List<Item>, before: List<Item>?): Int {
        val same = items.indexOfFirst { it.id == openedId }
        if (same >= 0) return same
        val old = before?.indexOfFirst { it.id == openedId } ?: 0
        return old.coerceIn(0, items.size - 1)
    }

    private fun openDetail(item: Item) {
        openedId = item.id
        startActivity(Intent(this, DetailActivity::class.java).putExtra("item", itemToBundle(item)))
    }

    companion object {
        fun itemToBundle(i: Item) = Bundle().apply {
            putString("id", i.id); putString("name", i.name); putString("type", i.type)
            putInt("year", i.year ?: -1); putString("overview", i.overview)
            putString("seriesName", i.seriesName)
            putInt("index", i.indexNumber ?: -1); putInt("parentIndex", i.parentIndexNumber ?: -1)
            putLong("pos", i.positionTicks); putLong("runtime", i.runtimeTicks)
            putString("seriesId", i.seriesId)
        }
        fun itemFromBundle(b: Bundle) = Item(
            id = b.getString("id")!!, name = b.getString("name") ?: "",
            type = b.getString("type") ?: "",
            year = b.getInt("year", -1).takeIf { it > 0 },
            overview = b.getString("overview"), seriesName = b.getString("seriesName"),
            indexNumber = b.getInt("index", -1).takeIf { it >= 0 },
            parentIndexNumber = b.getInt("parentIndex", -1).takeIf { it >= 0 },
            positionTicks = b.getLong("pos"), runtimeTicks = b.getLong("runtime"),
            playedPercentage = null, seriesId = b.getString("seriesId")
        )
    }
}

class PosterAdapter(
    private val items: List<Item>,
    private var focusPosition: Int,
    private val onClick: (Item) -> Unit
) : RecyclerView.Adapter<PosterAdapter.Holder>() {

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val poster: ImageView = v.findViewById(R.id.poster)
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
        val progress: ProgressBar = v.findViewById(R.id.progress)
    }

    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.name.text = item.name
        holder.sub.text = item.subtitle
        Images.load(Jellyfin.imageUrl(item.id), holder.poster)
        val pct = item.progressPercent
        holder.progress.visibility = if (pct in 1..99) View.VISIBLE else View.GONE
        holder.progress.progress = pct
        holder.itemView.setOnClickListener { onClick(item) }
        if (position == focusPosition) {
            focusPosition = -1 // solo la primera vez, para no robar el foco al desplazarse
            holder.itemView.post { holder.itemView.requestFocus() }
        }
    }
}
