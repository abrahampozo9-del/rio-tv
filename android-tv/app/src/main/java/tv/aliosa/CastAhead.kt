package tv.aliosa

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Los trozos de la película que el Chromecast va a pedir, ya traídos del PC: así un bajón de la conexión no la para.
 * `open` abre en el PC la dirección de un trozo.
 */
class CastAhead(private val folder: File, private val stats: CastStats = CastStats(), private val open: (String) -> HttpURLConnection) {
    private class Piece(val file: File) {
        lateinit var ready: Future<Boolean>
        @Volatile var dropped = false
    }

    private var order = emptyList<String>()
    private val pieces = HashMap<String, Piece>()
    private val pool = Executors.newFixedThreadPool(3) // cada conexión con el PC tiene su tope: juntas traen más
    private var made = 0

    init {
        folder.mkdirs()
    }

    /** La lista de trozos que se le acaba de dar al Chromecast. */
    @Synchronized fun list(path: String, text: String) {
        val base = path.substringBefore('?').substringBeforeLast('/')
        val all = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        // La primera lista solo lleva a la de verdad
        if (all.any { ".m3u8" in it.substringBefore('?') }) return
        order = all.map { if (it.startsWith("/")) it else "$base/$it" }
    }

    /** El trozo, si se había pedido ya; espera a que acabe de llegar. Null, hay que ir a por él. Y se piden los siguientes. */
    fun take(path: String): File? {
        val piece = synchronized(this) {
            val at = order.indexOf(path)
            if (at < 0) return null
            val near = order.subList(at, minOf(order.size, at + AHEAD + 1))
            // Lo ya visto y, si se ha saltado a otro minuto, lo que iba detrás del anterior. El último se guarda por si lo repite
            val keep = near + listOfNotNull(order.getOrNull(at - 1))
            pieces.keys.filter { it !in keep }.forEach { pieces.remove(it)?.let(::drop) }
            near.drop(1).forEach { if (it !in pieces) pieces[it] = fetch(it) }
            pieces[path]
        } ?: return null
        val asked = System.nanoTime()
        val ok = try { piece.ready.get() } catch (_: Exception) { false }
        stats.late((System.nanoTime() - asked) / 1_000_000)
        if (!ok) synchronized(this) { if (pieces[path] === piece) pieces.remove(path) }
        return piece.file.takeIf { ok }
    }

    private fun fetch(path: String): Piece {
        val piece = Piece(File(folder, "${made++}"))
        piece.ready = pool.submit<Boolean> { !piece.dropped && try { load(path, piece) } catch (_: Exception) { piece.file.delete(); false } }
        return piece
    }

    private fun load(path: String, piece: Piece): Boolean {
        val conn = open(path)
        try {
            if (conn.responseCode != 200) return false
            val size = conn.getHeaderField("Content-Length")?.toLongOrNull()
            val began = System.nanoTime()
            conn.inputStream.use { from ->
                piece.file.outputStream().use { to ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (piece.dropped) throw IOException("Ya no hace falta")
                        val n = from.read(buffer)
                        if (n < 0) break
                        to.write(buffer, 0, n)
                    }
                }
            }
            if (size != null && piece.file.length() != size) throw IOException("Cortado")
            stats.fromPc(piece.file.length(), System.nanoTime() - began)
            return true
        } finally {
            conn.disconnect()
        }
    }

    private fun drop(piece: Piece) {
        piece.dropped = true
        piece.file.delete()
    }

    @Synchronized fun close() {
        order = emptyList()
        pieces.values.forEach(::drop)
        pieces.clear()
        pool.shutdownNow()
        folder.deleteRecursively()
    }

    private companion object {
        const val AHEAD = 20 // entre uno y dos minutos, unos 100 MB como mucho
    }
}
