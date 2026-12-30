package tv.aliosa

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Una cámara. `stream` es cuál de sus rutas posibles funcionó; -1, aún no se sabe. */
data class Camera(
    val name: String, val address: String, val user: String, val pass: String, val stream: Int = -1
) {
    fun urls() = urls(address, user, pass)

    companion object {
        // Cada marca pone el vídeo en una ruta distinta
        private val paths = listOf(
            "/stream1", // Tapo y otras de TP-Link
            "/Streaming/Channels/101", // Hikvision y Ezviz
            "/h264/ch1/main/av_stream", // Ezviz y Hikvision antiguas
            "/cam/realmonitor?channel=1&subtype=0", // Dahua e Imou
            "/h264Preview_01_main", // Reolink
            "/onvif1", "/live/ch00_0", "/11", "/live", "/"
        )

        /** Lo que hay que probar: la ruta escrita o, si solo se dio la dirección, las de las marcas más comunes. */
        fun urls(address: String, user: String, pass: String): List<String> {
            val uri = Uri.parse(if ("://" in address) address.trim() else "rtsp://${address.trim()}")
            val host = uri.encodedAuthority?.substringAfterLast("@").orEmpty()
            if (host.isEmpty()) return emptyList()
            val login = if (user.isEmpty()) "" else "${Uri.encode(user)}:${Uri.encode(pass)}@"
            val path = uri.encodedPath.orEmpty() + (uri.encodedQuery?.let { "?$it" } ?: "")
            return (if (path.length > 1) listOf(path) else paths).map { "rtsp://$login$host$it" }
        }

        fun listToJson(cameras: List<Camera>): String = JSONArray(cameras.map {
            JSONObject().put("name", it.name).put("address", it.address).put("user", it.user)
                .put("pass", it.pass).put("stream", it.stream)
        }).toString()

        fun listFromJson(json: String): List<Camera> = JSONArray(json).let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it) }.map {
                Camera(it.getString("name"), it.getString("address"), it.getString("user"), it.getString("pass"), it.getInt("stream"))
            }
        }
    }
}

private fun Throwable.causes() = generateSequence(this) { it.cause }.take(8)

/** La cámara no acepta el usuario o la contraseña. */
internal fun PlaybackException.isRefused() =
    causes().any { c -> c.message?.let { "401" in it || "403" in it } == true }

internal fun PlaybackException.isUnreachable() = causes().any {
    it is ConnectException || it is NoRouteToHostException || it is UnknownHostException || it is SocketTimeoutException
}

/**
 * CÁMARA: la imagen en directo de las cámaras de casa, sin pasar por internet.
 * Si hay varias, se empieza eligiendo una y Atrás vuelve ahí.
 * Viendo una, arriba y abajo cambian de cámara, como los canales, y OK abre un menú para añadir o cambiar datos.
 */
class CameraActivity : Screen() {

    private var player: ExoPlayer? = null
    private var previews: List<CameraPreview> = emptyList()
    private var visible = false
    private var cameras: List<Camera> = emptyList()
    private var index = 0
    private var editing = 0 // cámara del formulario; la siguiente a la última es una nueva
    private var urls: List<String> = emptyList()
    private var current = 0
    private var seen = false // ya se ha visto con estos datos
    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { play() }
    private val hideName = Runnable { message(null) }
    private val stalled = Runnable {
        unavailable()
        player?.stop()
        play()
    }

    private val form: View get() = findViewById(R.id.form)
    private val menu: LinearLayout get() = findViewById(R.id.menu)
    private val picker: View get() = findViewById(R.id.picker)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera)
        findViewById<View>(R.id.save).setOnClickListener { save() }
        findViewById<View>(R.id.remove).setOnClickListener { remove() }
        cameras = Prefs.cameras
        index = Prefs.lastCamera.coerceIn(0, maxOf(0, cameras.size - 1))
        findViewById<View>(R.id.add).setOnClickListener { showForm(cameras.size, "") }
        when {
            cameras.size > 1 -> showPicker()
            cameras.isEmpty() || cameras[0].user.isEmpty() -> showForm(0, "")
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        when {
            picker.visibility == View.VISIBLE -> preview()
            form.visibility != View.VISIBLE -> start()
        }
    }

    override fun onStop() {
        visible = false
        stop()
        super.onStop()
    }

    /** En el móvil, tocar la imagen hace lo que OK en el mando y deslizar el dedo, lo que arriba y abajo. */
    private val touch by lazy {
        Phone.Touch(this, ::showMenu) { if (cameras.size > 1) watch((index + it + cameras.size) % cameras.size) }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!Phone.on) return super.dispatchTouchEvent(event)
        if (listOf(form, picker, menu).none { it.visibility == View.VISIBLE }) {
            touch.detector.onTouchEvent(event)
            return super.dispatchTouchEvent(event)
        }
        if (menu.visibility == View.VISIBLE && event.action == MotionEvent.ACTION_UP) {
            val top = IntArray(2).also { menu.getLocationInWindow(it) }[1]
            if (event.y < top) menu.visibility = View.GONE // tocar fuera del menú lo cierra
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> 1
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> -1
            else -> 0
        }
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        val back = event.keyCode == KeyEvent.KEYCODE_BACK
        when {
            form.visibility == View.VISIBLE -> {
                // Atrás cierra el formulario si detrás hay una cámara que ver
                if (!back || cameras.isEmpty() || cameras.size == 1 && cameras[0].user.isEmpty()) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP) if (cameras.size > 1) showPicker() else closeForm()
            }
            picker.visibility == View.VISIBLE -> return super.dispatchKeyEvent(event)
            menu.visibility == View.VISIBLE -> {
                if (!back) return super.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP) menu.visibility = View.GONE
            }
            back && cameras.size > 1 -> if (event.action == KeyEvent.ACTION_UP) showPicker()
            ok -> if (event.action == KeyEvent.ACTION_UP) showMenu()
            step != 0 -> if (down && cameras.size > 1) watch((index + step + cameras.size) % cameras.size)
            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    /** Las cámaras en tarjetas, una al lado de la otra. */
    private fun showPicker() {
        stop()
        message(null)
        menu.visibility = View.GONE
        form.visibility = View.GONE
        val cards = findViewById<LinearLayout>(R.id.cards)
        cards.removeAllViews()
        cameras.forEachIndexed { i, camera ->
            val card = layoutInflater.inflate(R.layout.card_camera, cards, false)
            card.findViewById<TextView>(R.id.cameraName).text = camera.name
            card.setOnClickListener { watch(i) }
            card.clipToOutline = true
            cards.addView(card)
        }
        picker.visibility = View.VISIBLE
        cards.getChildAt(index).requestFocus()
        if (visible) preview() // al abrir, lo hace onStart
        cards.post { cards.getChildAt(index)?.requestFocus() } // al abrir, Android pone el foco en la primera
    }

    /** Cada tarjeta enseña lo que ve su cámara. */
    private fun preview() {
        val cards = findViewById<LinearLayout>(R.id.cards)
        previews = cameras.mapIndexed { i, camera -> CameraPreview(cards.getChildAt(i), camera) }
    }

    private fun showMenu() {
        if (Phone.on) message(null) // van en el mismo sitio
        menu.removeAllViews()
        val options = cameras.mapIndexed { i, c -> c.name to { watch(i) } } +
            ("Cambiar datos" to { showForm(index, "") }) + ("+ Añadir cámara" to { showForm(cameras.size, "") })
        options.forEach { (text, action) ->
            val button = layoutInflater.inflate(R.layout.button_option, menu, false) as Button
            button.text = text
            button.setOnClickListener {
                menu.visibility = View.GONE
                action()
            }
            menu.addView(button)
        }
        menu.visibility = View.VISIBLE
        menu.getChildAt(index).requestFocus()
    }

    private fun watch(i: Int) {
        stop() // las cámaras admiten pocas conexiones a la vez
        index = i
        picker.visibility = View.GONE
        start()
    }

    private fun save() {
        val address = findViewById<EditText>(R.id.address).text.toString().trim()
        val user = findViewById<EditText>(R.id.user).text.toString().trim()
        val typed = findViewById<EditText>(R.id.pass).text.toString()
        val name = findViewById<EditText>(R.id.name).text.toString().trim().ifEmpty { defaultName(editing) }
        val error = findViewById<TextView>(R.id.error)
        if (Camera.urls(address, user, typed).isEmpty()) {
            error.text = "Escribe la dirección de la cámara."
            return
        }
        if ("@" in user || "@" in typed) {
            // Fallo del reproductor (media3 1.4.1): con una @ se equivoca de dirección
            error.text = "RIO TV no admite el símbolo @ en el usuario ni en la contraseña. Cámbialos en la app de la cámara."
            return
        }
        // Con la casilla vacía vale la contraseña que ya había, en esta cámara o en otra con el mismo usuario
        val old = cameras.getOrNull(editing)
        val pass = typed.ifEmpty {
            (listOfNotNull(old) + cameras).firstOrNull { it.user == user && it.pass.isNotEmpty() }?.pass ?: ""
        }
        val camera = Camera(name, address, user, pass)
        cameras = if (old == null) cameras + camera else cameras.map { if (it === old) camera else it }
        Prefs.cameras = cameras
        index = cameras.indexOf(camera)
        closeForm()
    }

    private fun remove() {
        cameras = cameras.filterIndexed { i, _ -> i != editing }
        Prefs.cameras = cameras
        index = 0
        if (cameras.size > 1) showPicker() else closeForm()
    }

    private fun closeForm() {
        form.visibility = View.GONE
        start()
    }

    private fun defaultName(i: Int) = when (i) {
        0 -> "Casa"
        else -> "Cámara ${i + 1}"
    }

    private fun showForm(i: Int, error: String) {
        stop()
        editing = i
        message(null)
        val camera = cameras.getOrNull(i)
        findViewById<TextView>(R.id.error).text = error
        findViewById<EditText>(R.id.name).setText(camera?.name ?: defaultName(i))
        findViewById<EditText>(R.id.address).setText(camera?.address ?: "")
        findViewById<EditText>(R.id.user).setText(camera?.user ?: cameras.firstOrNull()?.user ?: "")
        findViewById<EditText>(R.id.pass).apply {
            setText("")
            hint = if (cameras.any { it.pass.isNotEmpty() }) "Vacía: la misma que ya está guardada" else ""
        }
        findViewById<View>(R.id.remove).visibility = if (camera != null && cameras.size > 1) View.VISIBLE else View.GONE
        picker.visibility = View.GONE
        menu.visibility = View.GONE // puede estar abierto si la cámara rechaza la contraseña en ese momento
        form.visibility = View.VISIBLE
        // Si la dirección ya está puesta, lo que falta es lo siguiente
        findViewById<View>(if (camera == null) R.id.address else R.id.user).requestFocus()
    }

    private fun start() {
        val camera = cameras[index]
        val all = camera.urls()
        urls = all.getOrNull(camera.stream)?.let { listOf(it) } ?: all
        seen = camera.stream in all.indices
        current = 0
        Prefs.lastCamera = index
        message("Conectando con ${camera.name}…")
        play()
    }

    private fun play() {
        handler.removeCallbacks(retry)
        val p = player ?: ExoPlayer.Builder(this).build().also {
            it.addListener(listener)
            findViewById<PlayerView>(R.id.player).player = it
            player = it
        }
        // Por TCP: la imagen no se rompe aunque el wifi sea flojo
        p.setMediaSource(
            RtspMediaSource.Factory().setForceUseRtpTcp(true).setTimeoutMs(8000)
                .createMediaSource(MediaItem.fromUri(urls[current]))
        )
        p.prepare()
        p.play()
    }

    private fun stop() {
        previews.forEach { it.release() }
        previews = emptyList()
        handler.removeCallbacks(retry)
        handler.removeCallbacks(stalled)
        findViewById<PlayerView>(R.id.player).player = null
        player?.release()
        player = null
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            findViewById<PlayerView>(R.id.player).keepScreenOn = isPlaying
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) {
                if (!seen) {
                    cameras = cameras.mapIndexed { i, c -> if (i == index) c.copy(stream = current) else c }
                    Prefs.cameras = cameras
                }
                seen = true
                handler.removeCallbacks(stalled)
                message(cameras[index].name + if (cameras.size > 1) Phone.text("   ▲ ▼ para cambiar de cámara", "  ·  Toca para cambiar de cámara") else "")
                handler.postDelayed(hideName, 4000)
            } else if (state == Player.STATE_BUFFERING) {
                // Con mal wifi la cámara puede callarse sin que conste ningún fallo
                handler.removeCallbacks(stalled)
                handler.postDelayed(stalled, STALLED_MS)
            } else if (state == Player.STATE_ENDED) {
                handler.removeCallbacks(stalled)
                message("Recuperando la cámara…")
                handler.postDelayed(retry, RETRY_MS)
            }
        }

        override fun onPlayerError(error: PlaybackException) = failed(error)
    }

    private fun unavailable() =
        message("No se puede ver ${cameras[index].name}. Sigo intentándolo. ${Phone.text("Pulsa OK", "Toca la pantalla")} para revisar sus datos.")

    private fun failed(error: PlaybackException) {
        handler.removeCallbacks(stalled)
        when {
            // No se insiste: varias cámaras se bloquean tras unos cuantos intentos
            error.isRefused() -> showForm(
                index, if (cameras[index].user.isEmpty()) "Escribe el usuario y la contraseña de la cámara."
                else "La cámara no acepta ese usuario o contraseña. Fíjate en las mayúsculas."
            )
            error.isUnreachable() || seen -> {
                unavailable()
                handler.postDelayed(retry, RETRY_MS)
            }
            current < urls.size - 1 -> {
                current++
                play()
            }
            else -> showForm(index, "La cámara responde, pero no da imagen. Puede que haya que activar RTSP en su app.")
        }
    }

    private fun message(text: String?) {
        handler.removeCallbacks(hideName)
        findViewById<TextView>(R.id.message).apply {
            this.text = text
            visibility = if (text == null) View.GONE else View.VISIBLE
        }
    }

    private companion object {
        const val RETRY_MS = 5000L
        const val STALLED_MS = 20_000L
    }
}
