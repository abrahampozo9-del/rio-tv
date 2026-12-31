package tv.aliosa

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Un mensaje para el Chromecast: de quién, a quién, de qué tema y el texto. Va en protobuf, con estos campos siempre. */
data class CastMessage(val from: String, val to: String, val topic: String, val text: String) {
    fun encode(): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x08, 0)) // versión del protocolo
        for ((field, value) in listOf(2 to from, 3 to to, 4 to topic)) string(field, value)
        write(byteArrayOf(0x28, 0)) // el contenido es texto
        string(6, text)
    }.toByteArray()

    private fun ByteArrayOutputStream.string(field: Int, value: String) {
        val bytes = value.toByteArray()
        write(field shl 3 or 2)
        var n = bytes.size
        while (n > 127) { write(n and 127 or 128); n = n ushr 7 }
        write(n)
        write(bytes)
    }

    companion object {
        fun decode(data: ByteArray): CastMessage {
            var at = 0
            fun number(): Int {
                var n = 0
                var shift = 0
                while (true) {
                    val b = data[at++].toInt()
                    n = n or (b and 127 shl shift)
                    if (b >= 0) return n
                    shift += 7
                }
            }
            val texts = arrayOfNulls<String>(8)
            while (at < data.size) {
                val tag = number()
                when (tag and 7) {
                    0 -> number()
                    2 -> {
                        val size = number()
                        if (size < 0 || size > data.size - at) throw IOException("Mensaje cortado")
                        if (tag shr 3 < texts.size) texts[tag shr 3] = String(data, at, size)
                        at += size
                    }
                    else -> throw IOException("Mensaje raro")
                }
            }
            return CastMessage(texts[2].orEmpty(), texts[3].orEmpty(), texts[4].orEmpty(), texts[6].orEmpty())
        }
    }
}

/**
 * La conexión con un Chromecast, sin los servicios de Google: abre en él el reproductor que ya trae y le dice qué poner.
 * `onStatus` y `onLost` llegan desde otro hilo.
 */
class CastLink(private val host: String, private val port: Int, private val onStatus: (Status) -> Unit, private val onLost: (Lost) -> Unit) {

    /** PLAYING, PAUSED, BUFFERING o IDLE; con IDLE, `reason` dice por qué se ha parado. */
    data class Status(val state: String, val reason: String, val seconds: Double, val duration: Double)

    /** Por qué se ha acabado. Si es un corte (`cut`), y no que hayan puesto otra cosa, se puede volver a intentar. */
    data class Lost(val why: String, val code: String, val cut: Boolean)

    private val ids = AtomicInteger(1)
    private val writer = Executors.newSingleThreadExecutor()
    private var socket: SSLSocket? = null
    @Volatile private var closed = false
    @Volatile private var app = "" // el reproductor abierto en el Chromecast
    @Volatile private var session = ""
    @Volatile private var media = 0
    @Volatile private var pending: JSONObject? = null
    @Volatile private var heard = 0L

    /** La dirección de este móvil, vista desde el Chromecast. */
    val myAddress: String get() = socket?.localAddress?.hostAddress.orEmpty()

    /** Bloquea hasta que hay conexión. */
    fun open() {
        // Su certificado lo firma el propio aparato y no hay con qué compararlo: solo cifra
        val anyone = @Suppress("CustomX509TrustManager") object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, type: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, type: String?) {}
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val s = SSLContext.getInstance("TLS").apply { init(null, arrayOf(anyone), SecureRandom()) }.socketFactory.createSocket() as SSLSocket
        s.connect(InetSocketAddress(host, port), 6000)
        s.soTimeout = 5000
        s.startHandshake()
        socket = s
        heard = now()
        Thread({ listen(s) }, "chromecast").start()
        send(PLATFORM, CONNECTION, "CONNECT")
    }

    fun load(url: String, type: String, title: String, image: String?, seconds: Double, duration: Double) {
        pending = JSONObject().put("autoplay", true).put("currentTime", seconds).put("media", JSONObject()
            .put("contentId", url).put("contentType", type).put("streamType", "BUFFERED")
            .apply { if (duration > 0) put("duration", duration) }
            .put("metadata", JSONObject().put("metadataType", 0).put("title", title).apply {
                if (image != null) put("images", org.json.JSONArray().put(JSONObject().put("url", image)))
            }))
        media = 0
        if (app.isEmpty()) send(PLATFORM, RECEIVER, "LAUNCH", JSONObject().put("appId", PLAYER)) else sendPending()
    }

    fun play() = control("PLAY")
    fun pause() = control("PAUSE")
    fun seek(seconds: Double) = control("SEEK", JSONObject().put("currentTime", seconds))

    /** Cierra también el reproductor de la tele. */
    fun stop() {
        if (session.isNotEmpty()) send(PLATFORM, RECEIVER, "STOP", JSONObject().put("sessionId", session))
        close()
    }

    fun close() {
        closed = true
        queue { try { socket?.close() } catch (_: IOException) { } }
        writer.shutdown()
    }

    private fun control(type: String, more: JSONObject = JSONObject()) {
        if (media != 0) send(app, MEDIA, type, more.put("mediaSessionId", media))
    }

    private fun sendPending() {
        val load = pending ?: return
        pending = null
        send(app, MEDIA, "LOAD", load.put("sessionId", session))
    }

    private fun send(to: String, topic: String, type: String, more: JSONObject = JSONObject()) {
        if (topic != CONNECTION && topic != HEARTBEAT) more.put("requestId", ids.getAndIncrement())
        val data = CastMessage(ME, to, topic, more.put("type", type).toString()).encode()
        val size = byteArrayOf((data.size ushr 24).toByte(), (data.size ushr 16).toByte(), (data.size ushr 8).toByte(), data.size.toByte())
        queue {
            try {
                socket?.outputStream?.run { write(size + data); flush() }
            } catch (e: IOException) {
                lost(CUT, "write", cut = true)
            }
        }
    }

    /** Al cortarse la conexión se cierra sola, y quien la usa aún puede mandarle algo o cerrarla otra vez: ya no cuenta. */
    private fun queue(work: () -> Unit) = try {
        writer.execute(work)
    } catch (_: RejectedExecutionException) {
    }

    private fun listen(s: SSLSocket) {
        try {
            val input = DataInputStream(s.inputStream)
            while (!closed) {
                val first = try {
                    input.read()
                } catch (_: java.net.SocketTimeoutException) { // 5 s de silencio
                    if (now() - heard > QUIET) throw IOException(SILENT)
                    send(PLATFORM, HEARTBEAT, "PING")
                    if (media != 0) send(app, MEDIA, "GET_STATUS")
                    continue
                }
                if (first < 0) throw IOException("El Chromecast ha cerrado la conexión")
                s.soTimeout = 10_000 // lo que queda de este mensaje viene seguido
                val size = first shl 24 or (input.readUnsignedByte() shl 16) or (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
                if (size !in 0..1_000_000) throw IOException("Mensaje raro")
                val message = CastMessage.decode(ByteArray(size).also { input.readFully(it) })
                s.soTimeout = 5000
                heard = now()
                receive(message)
            }
        } catch (e: Exception) {
            lost(CUT, if (e.message == SILENT) "silent" else "read", cut = true)
        }
    }

    private fun receive(m: CastMessage) {
        val o = try { JSONObject(m.text) } catch (_: Exception) { return }
        when (o.optString("type")) {
            "PING" -> send(m.from, HEARTBEAT, "PONG")
            "PONG" -> if (media != 0) send(app, MEDIA, "GET_STATUS")
            "CLOSE" -> if (m.from == app || m.from == PLATFORM) lost("Se ha cerrado en la tele", "closed")
            "LAUNCH_ERROR" -> lost("El Chromecast no abre su reproductor", "launch")
            "RECEIVER_STATUS" -> {
                val apps = o.optJSONObject("status")?.optJSONArray("applications")
                val mine = (0 until (apps?.length() ?: 0)).map { apps!!.getJSONObject(it) }.firstOrNull { it.optString("appId") == PLAYER }
                if (mine != null && mine.optString("transportId") != app) {
                    app = mine.optString("transportId")
                    session = mine.optString("sessionId")
                    send(app, CONNECTION, "CONNECT")
                    sendPending()
                } else if (mine == null && app.isNotEmpty()) lost("Se está viendo otra cosa en la tele", "other")
            }
            "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST" ->
                if (media == 0) onStatus(Status("IDLE", "ERROR", 0.0, 0.0))
            "MEDIA_STATUS" -> o.optJSONArray("status")?.optJSONObject(0)?.let {
                val state = it.optString("playerState")
                val id = it.optInt("mediaSessionId")
                // Lo que hubiera puesto antes no cuenta
                if (state == "IDLE" && it.optString("idleReason").isEmpty() || id < media) return
                media = id
                onStatus(Status(state, it.optString("idleReason"), it.optDouble("currentTime", 0.0),
                    it.optJSONObject("media")?.optDouble("duration", 0.0) ?: 0.0))
            }
        }
    }

    private fun lost(why: String, code: String, cut: Boolean = false) {
        if (closed) return
        close()
        onLost(Lost(why, code, cut))
    }

    private fun now() = System.nanoTime() / 1_000_000

    private companion object {
        const val PLAYER = "CC1AD845" // el reproductor de Google que traen todos
        const val ME = "sender-riotv"
        const val PLATFORM = "receiver-0"
        const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val MEDIA = "urn:x-cast:com.google.cast.media"
        const val SILENT = "El Chromecast no contesta"
        const val CUT = "Se ha cortado la conexión con el Chromecast. Mira que el móvil siga en el mismo wifi."
        const val QUIET = 25_000L
    }
}
