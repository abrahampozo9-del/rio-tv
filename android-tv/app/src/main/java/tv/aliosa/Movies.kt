package tv.aliosa

import kotlinx.coroutines.CancellationException
import java.text.Normalizer
import kotlin.math.abs

/** Las películas y series, vengan del servidor (Jellyfin) o de un disco USB (Disk). */
object Movies {

    suspend fun item(id: String): Item = if (Disk.owns(id)) Disk.item(id) else Jellyfin.item(id)

    suspend fun episodes(seriesId: String): List<Item> =
        if (Disk.owns(seriesId)) Disk.episodes(seriesId) else Jellyfin.episodes(seriesId)

    /** La dirección para reproducirlo y la sesión del servidor, que en un disco no hay. */
    suspend fun playbackUrl(item: Item, convert: Convert = Convert.NOTHING, voices: Int? = null): Pair<String, String> =
        if (Disk.owns(item.id)) Disk.url(item.id) to "" else Jellyfin.playbackUrl(item, convert, voices)

    /** El archivo tal cual, sin que ningún PC lo convierta. */
    fun isDirect(url: String) = url.startsWith("content://") || Jellyfin.isDirect(url)

    suspend fun backdrop(item: Item): String? {
        val id = item.seriesId ?: item.id
        // La marca del final la distingue de la misma imagen en pequeño
        return if (Disk.owns(id)) Disk.image(id)?.plus("#fondo") else Jellyfin.backdropUrl(item)
    }

    /**
     * La misma película o episodio que `movie` entre los de otro sitio. El nombre de un archivo no trae los dos puntos ni
     * las tildes de la ficha: «Dune Parte Dos» es «Dune: Parte Dos». Ante la duda, ninguna.
     */
    fun same(movie: Item, others: List<Item>): Item? {
        val name = plain(if (movie.type == "Episode") movie.seriesName.orEmpty() else movie.name)
        if (name.isEmpty()) return null
        return others.filter { o ->
            if (movie.type == "Episode") plain(o.seriesName.orEmpty()) == name && movie.indexNumber != null &&
                o.indexNumber == movie.indexNumber && o.parentIndexNumber == movie.parentIndexNumber
            // Según el país, el estreno baila un año
            else plain(o.name) == name && (movie.year == null || o.year == null || abs(movie.year - o.year) <= 1)
        }.singleOrNull()
    }

    /** Demasiado para un Chromecast antiguo: una copia de Blu-ray (30 GB) va dos veces por el wifi, del móvil al router y de ahí a la tele. */
    fun isHeavy(bytes: Long, runtimeTicks: Long) = runtimeTicks > 0 && bytes * 8 / (runtimeTicks / 1e7) > 12_000_000 // bits por segundo

    private fun plain(name: String) = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).filter { it.isLetterOrDigit() }

    /** Lo que se dejó a medias más recientemente, del servidor o del disco. */
    suspend fun started(): Item? {
        val server = if (Prefs.loggedIn) try {
            Jellyfin.resume().firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } else null
        return server ?: if (Prefs.disk) Disk.library().resume.firstOrNull() else null
    }

    fun explain(id: String, e: Exception): String =
        if (Disk.owns(id)) Phone.text("No se encuentra en el disco. Mira que siga enchufado.", "Ya no está en el móvil. Puede que se haya borrado o movido.") else Jellyfin.explain(e)
}
