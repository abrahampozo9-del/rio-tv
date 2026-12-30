package tv.aliosa

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.Collator
import java.util.Locale

/** Un vídeo del disco. `path` es su carpeta y su nombre: Android cambia `uri` cada vez que se enchufa el disco. */
data class DiskVideo(val path: String, val uri: Uri, val durationMs: Long)

/**
 * Las películas y series de un disco USB enchufado al aparato, sin servidor. La lista la hace Android, que
 * repasa el disco al enchufarlo; el minuto por el que se va se guarda en la tele.
 */
object Disk {
    private const val VIDEO = "usb:"
    private const val SERIES = "usbserie:"

    fun owns(id: String) = id.startsWith(VIDEO) || id.startsWith(SERIES)

    val permission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    val allowed: Boolean
        get() = App.ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    data class Library(val resume: List<Item>, val movies: List<Item>, val series: List<Item>, private val images: Map<String, String>) {
        val videos get() = images.keys.count { it.startsWith(VIDEO) }

        fun image(item: Item): String? = images[item.seriesId ?: item.id]
    }

    suspend fun library(): Library = withContext(Dispatchers.IO) { arrange(videos()) }

    /** Una película o un episodio, con el minuto al día. */
    suspend fun item(id: String): Item = withContext(Dispatchers.IO) { toItem(find(id)) }

    suspend fun episodes(seriesId: String): List<Item> = withContext(Dispatchers.IO) {
        val all = videos().map { toItem(it) }.filter { it.seriesId == seriesId }
        if (all.isEmpty()) throw IOException("No está")
        inOrder(all)
    }

    suspend fun url(id: String): String = withContext(Dispatchers.IO) { find(id).uri.toString() }

    /** La imagen de una película o de una serie, o null si ya no está. */
    suspend fun image(id: String): String? = withContext(Dispatchers.IO) {
        try {
            videos().firstOrNull { v -> toItem(v).let { it.id == id || it.seriesId == id } }?.uri?.toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun find(id: String) = videos().firstOrNull { VIDEO + it.path == id } ?: throw IOException("No está")

    fun arrange(videos: List<DiskVideo>): Library {
        val collator = Collator.getInstance(Locale("es"))
        val items = videos.map { toItem(it) }
        val uris = videos.associate { VIDEO + it.path to it.uri.toString() }
        val (episodes, movies) = items.partition { it.type == "Episode" }
        val series = episodes.groupBy { it.seriesId!! }.mapValues { inOrder(it.value) }
        return Library(
            resume = items.filter { it.positionTicks > 0 }.sortedByDescending { Prefs.diskTime(it.id) },
            movies = movies.sortedWith { a, b -> collator.compare(a.name, b.name) },
            series = series.map { (id, list) ->
                Item(id, list.first().seriesName!!, "Series", null, null, null, null, null, 0, 0, null)
            }.sortedWith { a, b -> collator.compare(a.name, b.name) },
            images = uris + series.map { (id, list) -> id to uris.getValue(list.first().id) }
        )
    }

    private fun inOrder(episodes: List<Item>) =
        episodes.sortedWith(compareBy({ it.parentIndexNumber }, { it.indexNumber }, { it.id }))

    private fun toItem(video: DiskVideo): Item {
        val parts = video.path.split('/').filter { it.isNotEmpty() }
        val name = VideoName.parse(parts.last(), parts.dropLast(1))
        val id = VIDEO + video.path
        return Item(
            id = id,
            name = if (name.isEpisode) name.episodeTitle ?: "Episodio ${name.episode}" else name.title,
            type = if (name.isEpisode) "Episode" else "Movie",
            year = name.year,
            overview = null,
            seriesName = name.title.takeIf { name.isEpisode },
            indexNumber = name.episode, parentIndexNumber = name.season,
            positionTicks = Prefs.position(id),
            runtimeTicks = video.durationMs * 10_000,
            playedPercentage = null,
            seriesId = if (name.isEpisode) SERIES + name.title.lowercase() else null,
            played = Prefs.diskSeen(id)
        )
    }

    /** Todos los vídeos de los discos. En la tele, sin los de la memoria del aparato; en el móvil, también los que parecen películas. */
    private fun videos(): List<DiskVideo> {
        if (!allowed) return emptyList()
        val media = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val modern = Build.VERSION.SDK_INT >= 29
        val columns = mutableListOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION
        ).apply {
            if (modern) add(MediaStore.Video.Media.VOLUME_NAME)
            add(if (modern) MediaStore.Video.Media.RELATIVE_PATH else MediaStore.Video.Media.DATA)
            add(MediaStore.Video.Media.SIZE)
        }
        @Suppress("DEPRECATION") val inside = Environment.getExternalStorageDirectory().path + "/"
        val found = mutableListOf<DiskVideo>()
        App.ctx.contentResolver.query(media, columns.toTypedArray(), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val own: Boolean // en la memoria del aparato
                val path = if (modern) {
                    own = c.getString(3) == MediaStore.VOLUME_EXTERNAL_PRIMARY
                    (c.getString(4) ?: "") + (c.getString(1) ?: continue)
                } else {
                    val full = c.getString(3) ?: continue
                    own = full.startsWith(inside)
                    if (own) full.removePrefix(inside) else full.removePrefix("/storage/").substringAfter('/')
                }
                if (own && !(Phone.on && isDownloaded(path, c.getLong(2), c.getLong(columns.lastIndex)))) continue
                if (isMovie(path)) found += DiskVideo(path, ContentUris.withAppendedId(media, c.getLong(0)), c.getLong(2))
            }
        }
        return found
    }

    private val sample = Regex("(?i)(^|[^a-z])sample([^a-z]|$)")

    /** Fuera las muestras y los restos que dejan otros aparatos (los «._» del Mac y las papeleras). */
    fun isMovie(path: String): Boolean {
        val parts = path.split('/')
        return parts.none { it.startsWith(".") || it.startsWith("$") } &&
            !sample.containsMatchIn(parts.last())
    }

    /** En el móvil: una película o un episodio, y no lo grabado con la cámara, de la pantalla o recibido por WhatsApp. */
    fun isDownloaded(path: String, durationMs: Long, bytes: Long): Boolean {
        val folders = path.lowercase().split('/').dropLast(1)
        if (folders.any { f -> f == "dcim" || f == "recordings" || listOf("whatsapp", "camera", "screenrec", "screen rec").any { it in f } }) return false
        // De algunos .mkv Android no sabe cuánto duran
        return if (durationMs > 0) durationMs >= LONG else bytes >= BIG
    }

    private const val LONG = 15 * 60_000L
    private const val BIG = 200_000_000L

    enum class State { NO_PERMISSION, MOUNTED, CHECKING, UNREADABLE, MISSING }

    fun state(): State {
        if (!allowed) return State.NO_PERMISSION
        val states = if (Build.VERSION.SDK_INT >= 24) {
            App.ctx.getSystemService(StorageManager::class.java).storageVolumes.filter { !it.isPrimary }.map { it.state }
        } else emptyList()
        return when {
            states.any { it == Environment.MEDIA_MOUNTED || it == Environment.MEDIA_MOUNTED_READ_ONLY } -> State.MOUNTED
            states.any { it == Environment.MEDIA_CHECKING } -> State.CHECKING
            states.any { it == Environment.MEDIA_UNMOUNTABLE || it == Environment.MEDIA_NOFS } || plugged() -> State.UNREADABLE
            else -> State.MISSING
        }
    }

    /** Por qué no sale nada, dicho de forma que se sepa qué hacer. */
    fun explain(): String = if (Phone.on) {
        if (allowed) "No hay películas guardadas en este móvil. Las que descargues aparecerán aquí solas."
        else "RIO TV no tiene permiso para ver los vídeos de este móvil. Dáselo en «Ajustes»."
    } else when (state()) {
        State.NO_PERMISSION -> "RIO TV no tiene permiso para leer el disco. Dáselo en «Ajustes»."
        State.MOUNTED -> "Todavía no hay películas del disco. Si lo acabas de enchufar, espera un momento: irán saliendo solas."
        State.CHECKING -> "Abriendo el disco…"
        State.UNREADABLE -> "El disco está enchufado, pero este aparato no puede leerlo. Tiene que estar en formato exFAT (se " +
            "cambia en un PC y borra lo que haya)."
        State.MISSING -> "No se ve ningún disco. Enchúfalo al USB; si ya lo está, puede que no le llegue corriente suficiente."
    }

    private fun plugged(): Boolean {
        val usb = App.ctx.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        return usb.deviceList.values.any { d ->
            (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
        }
    }

    /** Un fotograma del propio vídeo: el disco no trae carátulas. */
    fun frame(url: String, maxPx: Int): Bitmap? =
        if (Build.VERSION.SDK_INT < 29) null
        else App.ctx.contentResolver.loadThumbnail(Uri.parse(url).buildUpon().fragment(null).build(), Size(maxPx, maxPx), null)
}
