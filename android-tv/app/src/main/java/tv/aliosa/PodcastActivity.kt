package tv.aliosa

import android.os.Bundle
import android.view.LayoutInflater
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
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Un pódcast: de qué va, el botón de seguirlo y sus episodios. */
class PodcastActivity : Screen() {

    private lateinit var podcast: Podcast
    private var episodes: List<PodcastEpisode>? = null
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_podcast)
        podcast = Podcast.from(JSONObject(intent.getStringExtra("podcast")!!))
        findViewById<RecyclerView>(R.id.episodes).run {
            layoutManager = LinearLayoutManager(context)
            itemAnimator = null
        }
        val follow = findViewById<Button>(R.id.follow)
        follow.setOnClickListener {
            Podcasts.follow(podcast, !Podcasts.follows(podcast))
            showPodcast()
        }
        findViewById<View>(R.id.retry).setOnClickListener { load() }
        showPodcast()
        focus(follow)
        load()
    }

    /** Al volver de escuchar uno, por dónde se ha quedado. */
    override fun onStart() {
        super.onStart()
        (findViewById<RecyclerView>(R.id.episodes).adapter as? PodcastEpisodes)?.refresh()
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    private fun load() {
        job?.cancel()
        findViewById<View>(R.id.loading).visibility = View.VISIBLE
        findViewById<View>(R.id.retry).visibility = View.GONE
        status("")
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                val (complete, all) = Podcasts.open(podcast)
                podcast = complete
                showPodcast()
                episodes = all
                showEpisodes(all)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status("No se han podido cargar los episodios. Mira la conexión a internet.")
                findViewById<View>(R.id.retry).visibility = View.VISIBLE
            }
            findViewById<View>(R.id.loading).visibility = View.GONE
        }
    }

    private fun status(text: String) = findViewById<TextView>(R.id.status).run {
        this.text = text
        visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showPodcast() {
        findViewById<TextView>(R.id.title).text = podcast.title
        findViewById<TextView>(R.id.meta).text = podcast.facts
        findViewById<TextView>(R.id.overview).text = ListenActivity.plain(podcast.about)
        findViewById<Button>(R.id.follow).text = if (Podcasts.follows(podcast)) "Dejar de seguir" else "Seguir"
        Images.load(podcast.image, findViewById(R.id.image), 600, keepOld = true)
    }

    private fun showEpisodes(all: List<PodcastEpisode>) {
        if (all.isEmpty()) return status("Este pódcast no tiene episodios que se puedan escuchar aquí.")
        val list = findViewById<RecyclerView>(R.id.episodes)
        // Por el que se iba; si no, el primero
        val at = Podcasts.started.firstNotNullOfOrNull { s -> all.indexOfFirst { it.id == s.episode.id }.takeIf { it >= 0 } } ?: 0
        // Si ya se ha movido con el mando, no se le quita de donde está
        val free = currentFocus == null || currentFocus?.id == R.id.follow
        list.adapter = PodcastEpisodes(all, if (free && !Phone.on) at else -1) { startActivity(Listening(podcast, it).intent(this)) }
        list.scrollToPosition(at)
    }

    companion object {
        fun facts(e: PodcastEpisode) =
            listOfNotNull(Podcasts.day(e.date), e.seconds.takeIf { it > 0 }?.let { Podcasts.duration(it) }, "Solo un avance".takeIf { e.preview }).joinToString("  ·  ")
    }
}

private class PodcastEpisodes(
    private val all: List<PodcastEpisode>, private var focusPosition: Int, private val onClick: (PodcastEpisode) -> Unit
) : RecyclerView.Adapter<PodcastEpisodes.Holder>() {
    private var started = emptyMap<String, Listening>()
    private var heard = emptySet<String>()

    init {
        read()
    }

    private fun read() {
        started = Podcasts.started.associateBy { it.episode.id }
        heard = Podcasts.heard
    }

    /** Con el aviso de qué cambia, la fila es la misma y no pierde el foco. */
    fun refresh() {
        read()
        notifyItemRangeChanged(0, all.size, "progreso")
    }

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
        val progress: ProgressBar = v.findViewById(R.id.progress)
    }

    override fun getItemCount() = all.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_podcast_episode, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val e = all[position]
        val at = started[e.id]
        holder.name.text = e.title
        holder.sub.text = listOfNotNull(
            if (at?.left != null) Podcasts.day(e.date) else PodcastActivity.facts(e).ifEmpty { null },
            at?.left ?: "Escuchado".takeIf { e.id in heard }
        ).joinToString("  ·  ")
        holder.progress.visibility = if (at != null && at.percent in 1..99) View.VISIBLE else View.GONE
        holder.progress.progress = at?.percent ?: 0
        holder.itemView.setOnClickListener { onClick(e) }
        if (position == focusPosition) {
            focusPosition = -1
            holder.itemView.post { holder.itemView.requestFocus() }
        }
    }
}
