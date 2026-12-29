package tv.aliosa

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Application
import android.app.ApplicationExitInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.security.MessageDigest

/**
 * Datos técnicos para mejorar la app, solo si quien la usa pulsa «Aceptar». Nunca lleva títulos, nombres de
 * archivo, canales, direcciones, cuentas ni cámaras: qué aparato es, cómo le va y qué partes de la app se usan.
 *
 * Se apuntan en el aparato y se mandan cifrados (Sealed) al PC de Jellyfin, como un registro más de esa sesión.
 * Solo al PC de quien hace la app: en otro servidor, ni se pregunta ni se apunta nada.
 */
object Reports {
    var publicKey = "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAhhyv1Xfc+plbgZ6BwAEqXGe4p0/ode/K1BeESfj55RoEySpQQCaQy4Y7jPRZW0YzKQ2d8LWDzKe1wtv6+IJsxxIXzMkNtUjJrNQcBzygLZ55B0P7A3eI1dsDhcbvRneUouw4sxGoILVWyMGxS1AOWWJfU7qQqp2Ztk8jmLn+WGiVkHG+OPfajRyw0ol00/v3wA3UgpYp73hfIKRWjxtnKn6fICWPhZ/M2no68sGQZcMcCpulBkUDOhHOpPkdBLMZOy68b5BvspjfUbW7l9HMApzbc1rL88AwRTFoEmoYJ8az4uZUFa4OEvUngCWC03FGjuJo4p0Y0XjKgvZJpfqjKanLuFHXgDbLOLVfxk8SrU0Viayacqr3YRyXDzW4WCEDeLXHxDEQ+E+/IKGZkDr4kDCpYM4c9U1+cLqDmO0iPIbg29SPKnBQZ7ERQA75VCgd9Y9RSik3UAi9z+lZMofkNfBpq8m4ggZT/DgP8hG2bDwqLVGZ/JiysgCKCsM+d/KDAgMBAAE="
    var server = "0faa06d65b0ac3666deafefede85d424ab3e4daa273c4c6b2aa890667d18da82" // SHA-256 del Id de ese Jellyfin

    val available get() = Prefs.loggedIn && Prefs.reportsHere

    /** Se ha aceptado y este es el PC que los recibe. */
    val on get() = available && Prefs.share

    private val file get() = File(App.ctx.filesDir, "informes.jsonl")

    /** `done` se llama al elegir; salir con Atrás cuenta como no, hasta que se cambie en «Ajustes». */
    fun ask(screen: Activity, done: () -> Unit = {}) {
        fun choose(yes: Boolean) {
            askingIn = null
            Prefs.share = yes
            Prefs.askShare = false
            if (!yes) synchronized(this) { file.delete() }
            done()
        }
        askingIn = WeakReference(screen)
        AlertDialog.Builder(screen)
            .setTitle("¿Compartir datos técnicos para mejorar RIO TV?")
            .setMessage(
                "Se manda cifrado al PC de casa: el modelo del aparato, su memoria y su conexión; cuánto tarda en empezar lo que " +
                    "pones, cuánto dura, en qué formato está, los cortes y los fallos; si lee el disco USB y cuántos vídeos tiene; " +
                    "y qué partes de la app se usan y a qué hora.\n\n" +
                    Phone.text("", "Si pones una película en un Chromecast: qué modelo es, cómo le llega el wifi y a qué velocidad va.\n\n") +
                    "No se envía: qué películas o canales ves, nombres de archivos, tu servidor, tu cuenta ni las cámaras.\n\n" +
                    "Puedes cambiarlo cuando quieras en «Ajustes»."
            )
            .setPositiveButton("Aceptar") { _, _ -> choose(true) }
            .setNegativeButton("Denegar") { _, _ -> choose(false) }
            .setOnCancelListener { choose(false) }
            .show()
            .apply { if (Build.VERSION.SDK_INT >= 26) findViewById<TextView>(android.R.id.message)?.typeface = screen.resources.getFont(R.font.figtree) }
            .getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus() // aceptar tiene que ser a propósito
    }

    /** El aviso está en pantalla. */
    val asking get() = askingIn?.get()?.isDestroyed == false
    private var askingIn: WeakReference<Activity>? = null

    /** Cómo está el disco; una vez por estado y apertura de la app. */
    fun disk(state: String, videos: Int) {
        val now = "$state:$videos"
        if (now == lastDisk) return
        lastDisk = now
        send("disk", JSONObject().put("state", state).put("videos", videos))
    }
    private var lastDisk = ""

    /** Una película que empieza o que no se ha podido ver. */
    fun play(onDisk: Boolean, tracks: Tracks, error: PlaybackException? = null, more: JSONObject = JSONObject()) {
        val detail = more.put("from", if (onDisk) "disk" else "server")
        for ((name, type) in listOf("video" to C.TRACK_TYPE_VIDEO, "audio" to C.TRACK_TYPE_AUDIO)) {
            val group = tracks.groups.filter { it.type == type }.let { all -> all.firstOrNull { it.isSelected } ?: all.firstOrNull() }
                ?: continue
            val f = HdrRenderersFactory.withColor(group.getTrackFormat(0))
            detail.put(name, f.sampleMimeType).put("${name}_ok", group.isSupported)
            if (type == C.TRACK_TYPE_VIDEO) detail.put("size", "${f.width}x${f.height}").put("hdr", f.colorInfo?.colorTransfer ?: 0)
        }
        error?.let { detail.put("error", it.errorCodeName) }
        send("play", detail)
    }

    /** Cómo ha ido el rato que se ha estado viendo algo. */
    fun watched(kind: String, watch: Watch) = send(kind, watch.toJson())

    /** Cómo ha ido una película en el Chromecast, y qué Chromecast es. */
    fun cast(detail: JSONObject) = send("cast", detail, andUpload = true)

    /** Si el servidor contesta, y en cuánto. */
    fun server(startedAt: Long, items: Int, error: Exception? = null) {
        val now = error?.let { it.message?.takeIf { m -> m.startsWith("HTTP ") } ?: it.javaClass.simpleName } ?: "ok"
        if (now == lastServer) return // solo cuando cambia
        lastServer = now
        send("server", JSONObject().put("result", now).put("ms", SystemClock.elapsedRealtime() - startedAt).put("items", items))
    }
    private var lastServer = ""

    /** Un cierre se apunta en el momento y se envía al abrir la app otra vez. */
    fun start(app: Application) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                note("crash", crash(e))
            } catch (_: Throwable) {
            }
            before?.uncaughtException(thread, e)
        }
        if (Prefs.sharedBefore) {
            Prefs.share = false
            Prefs.askShare = true
        }
        app.registerActivityLifecycleCallbacks(Session)
        connect()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                exits()
            } catch (_: Exception) {
            }
        }
    }

    /** Las veces que Android cerró la app: por falta de memoria, por colgarse… */
    private fun exits() {
        if (Build.VERSION.SDK_INT < 30 || !available || !Prefs.share) return
        val all = App.ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
        for (exit in all.filter { it.timestamp > Prefs.lastExit }.reversed()) {
            val why = when (exit.reason) {
                ApplicationExitInfo.REASON_ANR -> "anr"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "native"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "memory"
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "resources"
                else -> continue // los fallos nuestros ya se apuntan solos, y lo demás es normal
            }
            note("exit", JSONObject().put("why", why).put("when", exit.timestamp).put("mb", exit.pss / 1024)
                .put("visible", exit.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND))
        }
        all.maxOfOrNull { it.timestamp }?.let { Prefs.lastExit = it }
    }

    /** Desde que se abre RIO TV hasta que se deja: qué pantallas, cuánto rato y cómo está el aparato. */
    private object Session : Application.ActivityLifecycleCallbacks {
        private var visible = 0
        private var since = 0L
        private var lastConnect = SystemClock.elapsedRealtime()
        private val opened = linkedMapOf<String, Int>()

        override fun onActivityCreated(a: Activity, state: Bundle?) {
            val name = a.javaClass.simpleName.removeSuffix("Activity").lowercase()
            if (state == null) opened[name] = (opened[name] ?: 0) + 1
        }

        override fun onActivityStarted(a: Activity) {
            if (visible++ > 0) return
            since = SystemClock.elapsedRealtime()
            // La app puede seguir abierta días: lo apuntado se manda al volver a ella
            if (since - lastConnect > 3600_000) {
                lastConnect = since
                connect()
            }
        }

        override fun onActivityStopped(a: Activity) {
            if (--visible > 0 || a.isChangingConfigurations) return
            val memory = ActivityManager.MemoryInfo()
            App.ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
            val cm = App.ctx.getSystemService(ConnectivityManager::class.java)
            val net = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            val heap = Runtime.getRuntime()
            send("session", andUpload = true, detail = JSONObject().put("minutes", (SystemClock.elapsedRealtime() - since) / 60_000)
                .put("screens", JSONObject(opened as Map<*, *>)).put("big_text", Prefs.bigText).put("disk", Prefs.disk)
                .put("ram_mb", memory.totalMem shr 20).put("ram_free_mb", memory.availMem shr 20)
                .put("app_mb", (heap.totalMemory() - heap.freeMemory()) shr 20)
                .put("storage_free_mb", App.ctx.filesDir.usableSpace shr 20)
                .put("net", when {
                    net == null -> "none"
                    net.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "cable"
                    net.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    else -> "other"
                }).put("net_signal", if (Build.VERSION.SDK_INT >= 29) net?.signalStrength ?: 0 else 0)
                .put("net_mbps", (net?.linkDownstreamBandwidthKbps ?: 0) / 1000))
            opened.clear()
        }

        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, state: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }

    /** Mira si este es el servidor que los recibe y, si se aceptó, manda lo que haya. */
    fun connect() {
        if (Prefs.loggedIn) CoroutineScope(Dispatchers.IO).launch {
            // En el móvil, la conexión privada puede estar aún abriéndose
            for (again in 0..(if (Phone.on) 2 else 0)) try {
                if (again > 0) delay(15_000)
                val id = JSONObject(Jellyfin.get("/System/Info/Public")).getString("Id")
                val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
                Prefs.reportsHere = hash == server
                upload()
                break
            } catch (_: Exception) {
                // El PC está apagado: se manda otro día
            }
        }
    }

    /** Va siempre todo lo apuntado: el PC borra sus registros a los pocos días. */
    private fun upload() {
        if (!available || !Prefs.share) return
        val all = synchronized(this) { if (file.exists()) file.readText() else "" }
        val hash = all.hashCode()
        if (all.isEmpty() || hash == Prefs.reportsSent) return
        Jellyfin.sendLog(Sealed.seal(all, publicKey))
        Prefs.reportsSent = hash
    }

    /** El tipo de fallo y dónde; el mensaje no, que puede llevar una dirección o un nombre de archivo. */
    fun crash(e: Throwable): JSONObject {
        val root = generateSequence(e) { it.cause }.take(10).last()
        val where = root.stackTrace.take(3) + root.stackTrace.drop(3).filter { it.className.startsWith("tv.aliosa") }.take(5)
        return JSONObject().put("type", root.javaClass.name)
            .put("where", where.joinToString(" < ") { "${it.className}.${it.methodName}:${it.lineNumber}" }.take(1200))
    }

    private fun send(kind: String, detail: JSONObject, andUpload: Boolean = false) {
        if (!available || !Prefs.share) return
        CoroutineScope(Dispatchers.IO).launch {
            try {
                note(kind, detail)
                if (andUpload) upload()
            } catch (_: Exception) {
            }
        }
    }

    /** Las últimas 400 líneas, una por suceso. */
    private fun note(kind: String, detail: JSONObject) {
        if (!available || !Prefs.share) return
        val line = JSONObject().put("at", System.currentTimeMillis()).put("kind", kind).put("app", Updater.installedName)
            .put("android", Build.VERSION.SDK_INT).put("device", "${Build.MANUFACTURER} ${Build.MODEL}".take(80)).put("detail", detail)
        synchronized(this) {
            val lines = (if (file.exists()) file.readLines() else emptyList()).takeLast(399) + line.toString()
            file.writeText(lines.joinToString("\n"))
        }
    }
}
