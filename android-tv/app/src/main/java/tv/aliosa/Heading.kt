package tv.aliosa

import android.graphics.Bitmap
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import java.util.Locale

/** La cabecera de una película o serie (`cabecera.xml`): el título o su logo, los datos y la sinopsis. `brief`: la de CINE SERIES, con el alto justo. */
class Heading(root: View, private val brief: Boolean = false) {
    private val title: TextView = root.findViewById(R.id.title)
    private val logo: ImageView = root.findViewById(R.id.titleLogo)
    private val score: TextView = root.findViewById(R.id.score)
    private val meta: TextView = root.findViewById(R.id.meta)
    private val rating: TextView = root.findViewById(R.id.rating)
    private val quality: TextView = root.findViewById(R.id.quality)
    private val genres: TextView = root.findViewById(R.id.genres)
    private val languages: TextView = root.findViewById(R.id.languages)
    private val overview: TextView = root.findViewById(R.id.overview)

    init {
        val size = (15 * root.resources.displayMetrics.scaledDensity).toInt()
        val star = root.context.getDrawable(R.drawable.ic_estrella)!!.mutate()
        star.setTint(score.currentTextColor)
        star.setBounds(0, 0, size, size)
        score.setCompoundDrawablesRelative(star, null, null, null)
        if (brief) {
            title.maxLines = 1
            logo.maxHeight = (60 * root.resources.displayMetrics.density).toInt()
        }
    }

    /** `left`: en vez de lo que dura, lo que falta por ver. */
    fun show(item: Item, left: Boolean = false) {
        title.text = item.title
        showLogo(item)
        show(score, item.score.takeIf { it > 0 }?.let { String.format(Locale("es"), "%.1f", it) })
        meta.text = listOfNotNull(item.details.ifEmpty { null }, item.left.takeIf { left }).joinToString("  ·  ")
        show(rating, age(item.rating))
        show(quality, item.quality)
        show(genres, item.genres.take(3).joinToString(", "))
        show(languages, item.languages.takeUnless { brief })
        show(overview, item.overview)
    }

    fun text(what: String) {
        Images.load(null, logo)
        logo.visibility = View.GONE
        title.visibility = View.VISIBLE
        title.text = what
        meta.text = ""
        listOf(score, rating, quality, genres, languages, overview).forEach { show(it, null) }
    }

    /** Lo que no es ni película ni serie. */
    fun show(name: String, facts: String, about: String) {
        text(name)
        meta.text = facts
        show(overview, about)
    }

    fun overview(what: String) = show(overview, what)

    private fun showLogo(item: Item) {
        val url = if (Disk.owns(item.id)) null else Jellyfin.logoUrl(item)
        fun written() {
            logo.visibility = View.GONE
            title.visibility = View.VISIBLE
        }
        if (url == null) written() else {
            // Mientras llega no se escribe el título, para que no cambie a la vista
            logo.visibility = View.VISIBLE
            title.visibility = View.INVISIBLE
        }
        Images.load(url, logo, 600, onFail = ::written) { if (isDark(url, it)) written() }
    }

    /** Un logo negro no se vería sobre el fondo de la app: mejor el título escrito. */
    private fun isDark(url: String?, bmp: Bitmap) = Images.background(url, bmp) != null

    private fun show(view: TextView, text: String?) {
        view.text = text ?: ""
        view.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    companion object {
        /** «ES-12» y «12» son lo mismo; «A» y «TP», para todos. Las de otros países no se entienden aquí. */
        fun age(rating: String?): String? {
            val r = rating?.uppercase()?.removePrefix("ES-") ?: return null
            return when {
                r in listOf("A", "AI", "APTA", "TP", "A/I", "A/FIG") -> "TP"
                r.trimStart('+').toIntOrNull() in 1..18 -> "+${r.trimStart('+')}"
                else -> null
            }
        }
    }
}
