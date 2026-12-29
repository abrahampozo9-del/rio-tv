package tv.aliosa

import kotlinx.coroutines.CancellationException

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
        if (Disk.owns(id)) "No se encuentra en el disco. Mira que siga enchufado." else Jellyfin.explain(e)
}
