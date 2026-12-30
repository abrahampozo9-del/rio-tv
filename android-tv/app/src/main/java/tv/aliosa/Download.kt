package tv.aliosa

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Archivos de internet que se guardan en el Chromecast: listas de canales y programación. */
object Download {
    private val locks = mutableMapOf<String, Any>()
    @Synchronized private fun lock(name: String) = locks.getOrPut(name) { Any() }
    private val refreshing = mutableSetOf<String>()

    /**
     * Devuelve el archivo al día. Si no se puede bajar, vale el último que se bajó bien.
     * Si tiene menos de `staleMs`, se devuelve tal cual y se renueva por detrás, sin hacer esperar.
     * Con `save` se guarda solo la parte que interesa de lo que llega, y `start` es como debe empezar.
     */
    fun file(
        name: String, url: String, maxAgeMs: Long, staleMs: Long = 0, start: String = "",
        save: (InputStream, File) -> Unit = { input, to -> to.outputStream().use { input.copyTo(it) } }
    ): File {
        val saved = File(App.ctx.filesDir, name)
        if (saved.isYounger(maxAgeMs)) return saved
        if (saved.isYounger(staleMs)) {
            refresh(name) { download(saved, url, maxAgeMs, start, save) }
            return saved
        }
        return download(saved, url, maxAgeMs, start, save)
    }

    private fun File.isYounger(ms: Long) = exists() && System.currentTimeMillis() - lastModified() in 0 until ms

    private fun refresh(name: String, download: () -> Unit) {
        synchronized(refreshing) { if (!refreshing.add(name)) return }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                download()
            } catch (_: Exception) {
            } finally {
                synchronized(refreshing) { refreshing.remove(name) }
            }
        }
    }

    private fun download(
        saved: File, url: String, maxAgeMs: Long, start: String, save: (InputStream, File) -> Unit
    ): File = synchronized(lock(saved.name)) {
        if (saved.isYounger(maxAgeMs)) return saved // lo acaba de bajar otro
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            // Se escribe aparte y se renombra: un corte a medias no estropea el que había
            val part = File(saved.path + ".part")
            try {
                conn.connectTimeout = 10000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", "AliosaTV/1.0")
                if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
                save(conn.inputStream, part)
            } finally {
                conn.disconnect() // sin esperar a lo que quede por llegar
            }
            if (part.length() < 100) throw IOException("respuesta vacía")
            // Hay redes que contestan a todo con su propia página
            if (part.reader().use { r -> start.any { r.read() != it.code } }) throw IOException("respuesta no válida")
            if (!part.renameTo(saved)) throw IOException("no se pudo guardar")
        } catch (e: Exception) { // sin conexión, o una guía que llega mal escrita
            if (!saved.exists()) throw e
        }
        saved
    }
}
