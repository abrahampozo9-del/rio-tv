package tv.aliosa

import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * De donde el Chromecast coge la película: este móvil, por el wifi. Él no puede llegar al PC ni leer los archivos del móvil.
 * Solo da el vídeo y el cartel de lo que se ha mandado, y solo a quien sabe la clave que va en la dirección.
 */
class CastServer(private val movie: String?, private val file: Uri?, private val stats: CastStats = CastStats()) {
    private val key = ByteArray(16).also { SecureRandom().nextBytes(it) }.hex()
    private val server = ServerSocket(0)
    private val pool = Executors.newCachedThreadPool()
    // Cada envío, su carpeta, y fuera las de antes por si la app se cerró de golpe
    private val ahead = CastAhead(File(File(App.ctx.cacheDir, "cast").also { it.deleteRecursively() }, key), stats) { open(it, null) }

    init {
        pool.execute {
            while (!server.isClosed) try {
                val s = server.accept()
                pool.execute { s.use { try { answer(it) } catch (_: Exception) { } } }
            } catch (_: Exception) { // se ha cerrado
            }
        }
    }

    fun close() {
        server.close()
        ahead.close()
        pool.shutdownNow()
    }

    private fun base(host: String) = "http://${if (':' in host) "[${host.substringBefore('%')}]" else host}:${server.localPort}/$key"

    /** La dirección que se le da al Chromecast para algo del PC, sin la clave de Jellyfin. */
    fun pc(host: String, url: String) = base(host) + "/pc" + clean(url.removePrefix(Prefs.server))

    fun local(host: String) = base(host) + "/movil"

    private fun answer(s: Socket) {
        s.soTimeout = 20_000
        val input = BufferedInputStream(s.getInputStream())
        val (method, path) = line(input).split(' ').let { it[0] to it.getOrElse(1) { "" } }
        var range: String? = null
        while (true) {
            val header = line(input)
            if (header.isEmpty()) break
            if (header.startsWith("Range:", ignoreCase = true)) range = header.substringAfter(':').trim()
        }
        val out = s.getOutputStream()
        val body = method == "GET"
        if (path.startsWith("/$key/")) stats.asked()
        when {
            method == "OPTIONS" -> head(out, 204)
            method != "GET" && method != "HEAD" -> head(out, 405)
            path == "/$key/movil" && file != null -> file(out, range, body)
            path.startsWith("/$key/pc/") && allowed(path.removePrefix("/$key/pc")) -> pc(out, path.removePrefix("/$key/pc"), range, body)
            else -> head(out, 404)
        }
        out.flush()
    }

    private fun allowed(path: String): Boolean {
        val id = movie ?: return false
        val plain = path.substringBefore('?').lowercase()
        // El id va con guiones o sin ellos, según qué parte de Jellyfin haga la dirección
        val flat = plain.replace("-", "")
        val mine = id.replace("-", "").lowercase()
        return ".." !in plain && '%' !in plain &&
            (flat.startsWith("/videos/$mine/") || (flat.startsWith("/items/") && "/images/" in flat))
    }

    private fun pc(out: OutputStream, path: String, range: String?, body: Boolean) {
        if (range == null && body) ahead.take(path)?.let { piece ->
            piece.inputStream().use {
                head(out, 200, "video/mp2t", it.channel.size())
                val began = System.nanoTime()
                val sent = it.copyTo(out, 64 * 1024)
                stats.toTv(sent, System.nanoTime() - began)
            }
            return
        }
        val conn = open(path, range)
        try {
            val code = conn.responseCode
            val type = conn.contentType ?: "application/octet-stream"
            val from = (if (code < 400) conn.inputStream else conn.errorStream) ?: return head(out, code)
            from.use {
                if ("mpegurl" in type.lowercase()) {
                    val text = clean(it.readBytes().decodeToString())
                    stats.list(text)
                    ahead.list(path, text)
                    val list = text.toByteArray()
                    head(out, code, type, list.size.toLong())
                    if (body) out.write(list)
                } else {
                    head(out, code, type, conn.getHeaderField("Content-Length")?.toLongOrNull(), conn.getHeaderField("Content-Range"))
                    if (body) it.copyTo(out, 64 * 1024)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(path: String, range: String?) = (URL(Prefs.server + path).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 60_000 // el primer trozo espera a que el PC lo convierta
        setRequestProperty("Authorization", Jellyfin.authHeader())
        setRequestProperty("Accept-Encoding", "identity")
        range?.let { setRequestProperty("Range", it) }
    }

    private fun file(out: OutputStream, range: String?, body: Boolean) {
        val resolver = App.ctx.contentResolver
        (resolver.openAssetFileDescriptor(file!!, "r") ?: throw IOException("No está")).use { f ->
            val size = f.length
            val type = resolver.getType(file) ?: "video/mp4"
            val (from, to) = part(range, size) ?: return head(out, 416, more = "bytes */$size")
            head(out, if (range == null) 200 else 206, type, to - from + 1, if (range == null) null else "bytes $from-$to/$size")
            if (!body) return
            f.createInputStream().use { input ->
                input.channel.position(f.startOffset + from)
                val buffer = ByteArray(64 * 1024)
                var left = to - from + 1
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    left -= n
                }
            }
        }
    }

    private fun head(out: OutputStream, code: Int, type: String? = null, length: Long? = null, more: String? = null) {
        val lines = listOfNotNull(
            "HTTP/1.1 $code RIO", type?.let { "Content-Type: $it" }, "Content-Length: $length".takeIf { length != null } ?: "Content-Length: 0".takeIf { type == null },
            more?.let { "Content-Range: $it" }, "Accept-Ranges: bytes",
            // El reproductor del Chromecast es una página web y sin esto no le dejan leer el vídeo
            "Access-Control-Allow-Origin: *", "Access-Control-Allow-Headers: Range, Content-Type, Accept-Encoding",
            "Access-Control-Expose-Headers: Content-Length, Content-Range", "Connection: close"
        )
        out.write((lines.joinToString("\r\n") + "\r\n\r\n").toByteArray())
    }

    private fun line(input: InputStream): String {
        val text = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) return text.toString().trimEnd('\r')
            if (text.length > 8000) throw IOException("Petición rara")
            text.append(c.toChar())
        }
    }

    companion object {
        fun clean(text: String) = text.replace(Regex("(?i)(?<=[?&])(api_?key)=[^&\\s\"]*&?"), "")

        /** Qué trozo se pide, del primer al último byte; null si no existe. */
        fun part(range: String?, size: Long): Pair<Long, Long>? {
            if (range == null) return 0L to size - 1
            val (a, b) = Regex("bytes=(\\d*)-(\\d*)").find(range)?.destructured ?: return null
            val from = if (a.isEmpty()) size - (b.toLongOrNull() ?: return null) else a.toLong()
            val to = if (a.isEmpty() || b.isEmpty()) size - 1 else minOf(b.toLong(), size - 1)
            return if (from in 0..to) from to to else null
        }
    }
}
